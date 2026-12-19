package com.diba.gateway.terminal.face

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.util.Log
import com.diba.gateway.terminal.data.Settings
import mcv.facepass.types.FacePassImage
import mcv.facepass.types.FacePassImageType
import mcv.facepass.types.FacePassLivenessErrorCode
import mcv.facepass.types.FacePassRecognitionState
import mcv.facepass.types.FacePassTrackOptions
import java.io.ByteArrayOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** Camera frames in, decisions out. Detection and matching run on their own threads so the screen stays smooth. */
class Recognizer(
    private val engine: FaceEngine, private val settings: Settings,
    /** Rotation the face engine is told for each frame. */
    private val rotation: () -> Int,
    /** Rotation that turns a frame into the picture shown on screen, used for the log snapshot. */
    private val uprightRotation: () -> Int,
    private val listener: Listener
) {
    interface Listener {
        /** [presence]: whether a face is settling in the guide or held there long enough to match (see [OvalGate]). */
        fun onFaces(count: Int, presence: Presence)
        /** [attempts]: match attempts sent for this face; [engineMs]: how long the engine took on the attempt that matched. */
        fun onMatch(tokenHex: String, score: Float, trackId: Long, attempts: Int, engineMs: Long)
        /** [attempts] and [engineMs] as for [onMatch], for the attempt that ended in the refusal. */
        fun onReject(liveness: Boolean, trackId: Long, attempts: Int, engineMs: Long)
    }

    companion object {
        /**
         * Shortest time between two frames sent for matching. Each one is a match attempt, so with three attempts an
         * unknown face is answered in well under a second and a half.
         */
        const val JOB_INTERVAL_MS = 250L
        /** Clear misses in a row, with the person live, that make a face "Not recognised" before the engine gives up. */
        const val CLEAR_MISSES = 3
        /** A score this far below the match threshold is a clear miss, not a near one. */
        const val CLEAR_MISS_MARGIN = 15f
        /** An answer kept for a face in its hold is dropped if the hold has not ended this long after. */
        const val HELD_MAX_MS = 3000L
    }

    /**
     * NONE: no face in the guide. SETTLING: in the guide, waiting out the hold. READY: held, so it is being matched.
     * CROWDED: a face is in the guide but someone else is bigger in the picture, so nobody is matched.
     */
    enum class Presence { NONE, SETTLING, READY, CROWDED }

    /** [trackId]: the one face this job may match; -1 when the oval check is off. */
    private class Job(val message: ByteArray, val opts: Array<FacePassTrackOptions?>, val trackId: Long, val at: Long = System.currentTimeMillis())

    @Volatile var enabled = false
    /** The guide as the scan screen draws it, in the upright camera picture. */
    @Volatile var oval: OvalGate.Oval = OvalGate.DEFAULT
    private val dwell = OvalGate.Dwell()
    // the face that passed the oval check in the last frame; only the frame thread writes it
    @Volatile private var readyTrack = -1L
    // the face in the oval still waiting out its hold; it is matched meanwhile, so the answer is ready when the hold ends
    @Volatile private var settlingTrack = -1L

    /** An answer for a face still in its hold: given once the hold ends, dropped if the face leaves first. */
    private class Held(val track: Long, val at: Long, val give: () -> Unit)
    private val held = java.util.concurrent.atomic.AtomicReference<Held?>(null)

    /** Gives an answer now if its face is ready (or the oval check is off), else keeps it for when the hold ends. */
    private fun answer(track: Long, give: () -> Unit) {
        if (!settings.ovalOnly || track < 0 || track == readyTrack) { held.set(null); give() }
        else held.set(Held(track, System.currentTimeMillis(), give))
    }
    @Volatile private var running = false
    private var frame: ByteArray? = null
    private var frameW = 0; private var frameH = 0
    private val frameReady = Semaphore(0)
    @Volatile private var frameBusy = false
    // one waiting attempt at most: a newer frame replaces it, so the engine never works through frames already out of date
    private val jobs = ArrayBlockingQueue<Job>(1)
    // match attempts sent per face track, for the timing in the log
    private val attempts = java.util.concurrent.ConcurrentHashMap<Long, Int>()

    /** Match attempts sent for the face in front of the camera so far; 0 before the first. */
    fun attemptsSoFar(): Int = attempts.values.maxOrNull() ?: 0
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private var feedThread: Thread? = null
    private var matchThread: Thread? = null

    // last frame that had a face in it, kept for the log snapshot
    private val snapLock = Any()
    private var snap: ByteArray? = null
    private var snapW = 0; private var snapH = 0; private var snapRotation = 0; private var snapAt = 0L

    fun start() {
        if (running) return
        running = true
        feedThread = Thread({ feedLoop() }, "face-feed").also { it.isDaemon = true; it.start() }
        matchThread = Thread({ matchLoop() }, "face-match").also { it.isDaemon = true; it.start() }
    }

    fun stop() { running = false; feedThread?.interrupt(); matchThread?.interrupt(); feedThread = null; matchThread = null }

    /** Called on the camera thread for every preview frame. Copies into a spare buffer and drops the frame if the engine is still busy. */
    fun offerFrame(data: ByteArray, w: Int, h: Int) {
        if (!enabled || frameBusy || engine.handler == null) return
        var f = frame
        if (f == null || f.size != data.size) { f = ByteArray(data.size); frame = f }
        System.arraycopy(data, 0, f, 0, data.size)
        frameW = w; frameH = h; frameBusy = true
        frameReady.release()
    }

    private fun feedLoop() {
        var lastJob = 0L
        while (running) {
            try {
                frameReady.acquire()
                val buf = frame ?: run { frameBusy = false; null } ?: continue
                val h = engine.handler
                if (h == null || !enabled) { frameBusy = false; continue }
                val rot = rotation()
                val det = h.feedFrame(FacePassImage(buf, frameW, frameH, rot, FacePassImageType.NV21))
                val count = det?.faceList?.size ?: 0
                // turned by the same rotation the face engine uses; the "upright" rotation left them upside down on the RA08
                if (count > 0) keepSnapshot(buf, frameW, frameH, rot)
                frameBusy = false
                val presence = presence(det, rot)
                listener.onFaces(count, presence)
                // an answer that came during the hold is given now that the hold is over, or dropped with its face
                held.get()?.also { h ->
                    when {
                        presence == Presence.READY && h.track == readyTrack -> { if (held.compareAndSet(h, null) && System.currentTimeMillis() - h.at < HELD_MAX_MS) h.give() }
                        presence == Presence.SETTLING && h.track == settlingTrack -> {}
                        else -> { held.compareAndSet(h, null) }
                    }
                }
                // only a face in the oval is matched, from the start of its hold; people walking past are seen but never checked
                val matchable = presence == Presence.READY || (presence == Presence.SETTLING && settings.ovalOnly && settlingTrack >= 0)
                if (matchable && det != null && det.message != null && det.message.isNotEmpty() && System.currentTimeMillis() - lastJob > JOB_INTERVAL_MS) {
                    // with the oval check on, only the face that passed it is sent for matching
                    val track = if (!settings.ovalOnly) -1L else if (presence == Presence.READY) readyTrack else settlingTrack
                    val images = det.images.filter { track < 0 || it.trackId == track }
                    if (images.isNotEmpty()) {
                        val opts = arrayOfNulls<FacePassTrackOptions>(images.size)
                        for (i in images.indices) {
                            opts[i] = FacePassTrackOptions(images[i].trackId, settings.matchThreshold.toFloat(),
                                settings.livenessThreshold.toFloat(), 85f, -1f)
                        }
                        jobs.clear(); jobs.offer(Job(det.message, opts, track)); lastJob = System.currentTimeMillis()
                        images.forEach { attempts.merge(it.trackId, 1, Int::plus) }
                    }
                }
            } catch (e: InterruptedException) {
                return
            } catch (t: Throwable) {
                frameBusy = false; Log.w("Recognizer", "feed: $t")
            }
        }
    }

    /** Where the best face in this frame stands with the guide (always READY with the check turned off in Settings). */
    private fun presence(det: mcv.facepass.types.FacePassDetectionResult?, rot: Int): Presence {
        val faces = det?.faceList
        readyTrack = -1L; settlingTrack = -1L
        if (faces.isNullOrEmpty()) { dwell.clear(); attempts.clear(); return Presence.NONE }
        if (!settings.ovalOnly) return Presence.READY
        val now = System.currentTimeMillis()
        val o = oval
        val seen = ArrayList<OvalGate.Face>(faces.size)
        for (f in faces) {
            val r = f.rect ?: continue
            val s = OvalGate.spot(r.left, r.top, r.right, r.bottom, frameW, frameH, rot)
            val ok = OvalGate.inOval(s, o) && OvalGate.bigEnough(s, o) && (f.pose == null || OvalGate.facing(f.pose.yaw, f.pose.pitch))
            seen += OvalGate.Face(f.trackId, s.size, ok, dwell.ready(f.trackId, ok, s, now))
        }
        val pick = OvalGate.pick(seen)
        pick.readyTrack?.let { readyTrack = it }
        if (pick.settling) pick.track?.let { settlingTrack = it }
        return when {
            pick.crowded -> Presence.CROWDED
            pick.readyTrack != null -> Presence.READY
            pick.settling -> Presence.SETTLING
            else -> Presence.NONE
        }
    }

    private fun keepSnapshot(buf: ByteArray, w: Int, h: Int, rot: Int) = synchronized(snapLock) {
        var s = snap
        if (s == null || s.size != buf.size) { s = ByteArray(buf.size); snap = s }
        System.arraycopy(buf, 0, s, 0, buf.size)
        snapW = w; snapH = h; snapRotation = rot; snapAt = System.currentTimeMillis()
    }

    /**
     * JPEG of the last camera frame that had a face, turned upright and at most [maxPx] on the long side.
     * Null when no face was seen in the last [maxAgeMs].
     */
    fun snapshotJpeg(maxPx: Int = 640, maxAgeMs: Long = 4000): ByteArray? {
        val (nv21, w, h, rot) = synchronized(snapLock) {
            val s = snap ?: return null
            if (System.currentTimeMillis() - snapAt > maxAgeMs) return null
            Quad(s.copyOf(), snapW, snapH, snapRotation)
        }
        return runCatching {
            val raw = ByteArrayOutputStream().also { YuvImage(nv21, android.graphics.ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 90, it) }.toByteArray()
            // decode at roughly the target size so a 1280x720 frame does not need a full-size bitmap
            var sample = 1
            while (maxOf(w, h) / (sample * 2) >= maxPx) sample *= 2
            val src = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val k = minOf(1f, maxPx.toFloat() / maxOf(src.width, src.height))
            val m = Matrix().apply { postScale(k, k); postRotate(rot.toFloat()) }
            val upright = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            if (upright !== src) src.recycle()
            val out = ByteArrayOutputStream().also { upright.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
            upright.recycle()
            out
        }.onFailure { Log.w("Recognizer", "snapshot: $it") }.getOrNull()
    }

    private data class Quad(val a: ByteArray, val w: Int, val h: Int, val r: Int)

    // clear misses per face track; only the match thread uses it
    private val misses = HashMap<Long, Int>()

    /**
     * An attempt the engine will retry. A stranger scores far below the threshold every time, so after [CLEAR_MISSES]
     * such attempts the face is reported now instead of after every retry. If the engine matches the face later,
     * onMatch still opens the door.
     */
    private fun retried(r: mcv.facepass.types.FacePassRecognitionResult, job: Job) {
        val d = r.detail ?: return
        val live = !settings.liveness || d.livenessScore >= d.livenessThreshold
        val clearMiss = live && d.searchScore > 0f && d.searchScore < settings.matchThreshold - CLEAR_MISS_MARGIN
        if (!clearMiss) { misses.remove(r.trackId); return }
        val n = (misses[r.trackId] ?: 0) + 1
        if (misses.size > 50) misses.clear()
        misses[r.trackId] = n
        if (n == CLEAR_MISSES) {
            val tries = attempts[r.trackId] ?: n; val ms = System.currentTimeMillis() - job.at
            answer(r.trackId) { listener.onReject(false, r.trackId, tries, ms) }
        }
    }

    private fun matchLoop() {
        while (running) {
            try {
                val job = jobs.poll(500, TimeUnit.MILLISECONDS) ?: continue
                val h = engine.handler ?: continue
                val groups = h.recognize(FaceEngine.GROUP, job.message, 1, job.opts) ?: continue
                for (row in groups) for (r in row ?: continue) {
                    // a result for any other face than the one held in the oval is ignored
                    if (job.trackId >= 0 && r.trackId != job.trackId) continue
                    when (r.recognitionState) {
                        FacePassRecognitionState.RECOGNITION_PASS -> {
                            misses.remove(r.trackId)
                            val token = hex(r.faceToken); val score = r.detail?.searchScore ?: 0f
                            val tries = attempts.remove(r.trackId) ?: 1; val ms = System.currentTimeMillis() - job.at
                            answer(r.trackId) { listener.onMatch(token, score, r.trackId, tries, ms) }
                            // let the same person be recognised again a moment later
                            timer.schedule({ runCatching { engine.handler?.setMessage(r.trackId, 0) } }, 2, TimeUnit.SECONDS)
                        }
                        FacePassRecognitionState.RECOGNITION_RETRY -> retried(r, job)
                        FacePassRecognitionState.RECOGNITION_RETRY_EXPIRED -> {
                            val early = (misses.remove(r.trackId) ?: 0) >= CLEAR_MISSES
                            val tries = attempts.remove(r.trackId) ?: 1; val ms = System.currentTimeMillis() - job.at
                            val liveness = r.livenessErrorCode == FacePassLivenessErrorCode.LIVENESS_UNPASS_ERROR_CODE
                            if (!early) answer(r.trackId) { listener.onReject(liveness, r.trackId, tries, ms) }
                        }
                        else -> {}
                    }
                }
            } catch (e: InterruptedException) {
                return
            } catch (t: Throwable) {
                Log.w("Recognizer", "match: $t")
            }
        }
    }
}
