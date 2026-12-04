package com.diba.gateway.terminal.face

import android.util.Log
import com.diba.gateway.terminal.data.Settings
import mcv.facepass.types.FacePassImage
import mcv.facepass.types.FacePassImageType
import mcv.facepass.types.FacePassLivenessErrorCode
import mcv.facepass.types.FacePassRecognitionState
import mcv.facepass.types.FacePassTrackOptions
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** Camera frames in, decisions out. Detection and matching run on their own threads so the screen stays smooth. */
class Recognizer(private val engine: FaceEngine, private val settings: Settings, private val rotation: () -> Int, private val listener: Listener) {
    interface Listener {
        fun onFaces(count: Int)
        fun onMatch(tokenHex: String, score: Float, trackId: Long)
        fun onReject(liveness: Boolean, trackId: Long)
    }

    private class Job(val message: ByteArray, val opts: Array<FacePassTrackOptions?>)

    @Volatile var enabled = false
    @Volatile private var running = false
    private var frame: ByteArray? = null
    private var frameW = 0; private var frameH = 0
    private val frameReady = Semaphore(0)
    @Volatile private var frameBusy = false
    private val jobs = ArrayBlockingQueue<Job>(3)
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private var feedThread: Thread? = null
    private var matchThread: Thread? = null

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
                val det = h.feedFrame(FacePassImage(buf, frameW, frameH, rotation(), FacePassImageType.NV21))
                frameBusy = false
                val count = det?.faceList?.size ?: 0
                listener.onFaces(count)
                if (det != null && det.message != null && det.message.isNotEmpty() && System.currentTimeMillis() - lastJob > 500) {
                    val opts = arrayOfNulls<FacePassTrackOptions>(det.images.size)
                    for (i in det.images.indices) {
                        opts[i] = FacePassTrackOptions(det.images[i].trackId, settings.matchThreshold.toFloat(),
                            settings.livenessThreshold.toFloat(), 85f, -1f)
                    }
                    jobs.offer(Job(det.message, opts)); lastJob = System.currentTimeMillis()
                }
            } catch (e: InterruptedException) {
                return
            } catch (t: Throwable) {
                frameBusy = false; Log.w("Recognizer", "feed: $t")
            }
        }
    }

    private fun matchLoop() {
        while (running) {
            try {
                val job = jobs.poll(500, TimeUnit.MILLISECONDS) ?: continue
                val h = engine.handler ?: continue
                val groups = h.recognize(FaceEngine.GROUP, job.message, 1, job.opts) ?: continue
                for (row in groups) for (r in row ?: continue) {
                    when (r.recognitionState) {
                        FacePassRecognitionState.RECOGNITION_PASS -> {
                            listener.onMatch(hex(r.faceToken), r.detail?.searchScore ?: 0f, r.trackId)
                            // let the same person be recognised again a moment later
                            timer.schedule({ runCatching { engine.handler?.setMessage(r.trackId, 0) } }, 2, TimeUnit.SECONDS)
                        }
                        FacePassRecognitionState.RECOGNITION_RETRY_EXPIRED ->
                            listener.onReject(r.livenessErrorCode == FacePassLivenessErrorCode.LIVENESS_UNPASS_ERROR_CODE, r.trackId)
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
