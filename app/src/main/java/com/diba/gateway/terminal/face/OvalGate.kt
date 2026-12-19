package com.diba.gateway.terminal.face

import kotlin.math.abs
import kotlin.math.max

/**
 * Decides whether a detected face is someone presenting themselves at the oval, or someone walking past.
 * Pure logic, no Android calls. A face must be:
 *  - centred inside the oval shown on screen,
 *  - big enough to fill a fair part of the oval (the person is close),
 *  - turned towards the camera,
 *  - and stay so, without moving quickly, for [DWELL_MS].
 *
 * Moving quickly means the face centre moved more than [MAX_DRIFT] within the last [DRIFT_WINDOW_MS]. Someone walking
 * past moves that far in a fraction of a second; someone stepping up and settling drifts slowly, and their wait goes on
 * instead of starting again with each small step.
 *
 * Face boxes come in the camera frame. They are turned upright with the same rotation as the log snapshot. The
 * screen shows that picture mirrored, and some boards turn the other way, so the oval and its mirror image both
 * count; the size, pose and dwell checks do not depend on the direction at all.
 */
object OvalGate {
    /** The face guide in the upright camera picture: centre and half sizes as fractions of its width and height. */
    data class Oval(val cx: Float, val cy: Float, val rx: Float, val ry: Float)

    /** Where the guide sits on the RA08 in portrait (353 x 443 on a 400 x 711 screen); replaced by the scan screen. */
    val DEFAULT = Oval(0.5f, 0.435f, 0.441f, 0.31f)

    /** The face box side must be at least this share of the oval's width. */
    const val MIN_FILL = 0.4f
    /** Largest head turn, left-right or up-down, in degrees. */
    const val MAX_TURN = 25f
    /** How long a face must stay in the oval before it is matched. */
    const val DWELL_MS = 600L
    /** How far the face centre may move within [DRIFT_WINDOW_MS], as a share of the picture width. */
    const val MAX_DRIFT = 0.08f
    /** The stretch of time [MAX_DRIFT] is measured over. */
    const val DRIFT_WINDOW_MS = 300L

    data class Spot(val nx: Float, val ny: Float, val size: Float)

    /** The face centre and size in the upright picture, as fractions of its width and height. */
    fun spot(left: Int, top: Int, right: Int, bottom: Int, frameW: Int, frameH: Int, rot: Int): Spot {
        val x = (left + right) / 2f; val y = (top + bottom) / 2f
        val side = max(right - left, bottom - top).toFloat()
        return when ((rot % 360 + 360) % 360) {
            90 -> Spot((frameH - y) / frameH, x / frameW, side / frameH)
            180 -> Spot((frameW - x) / frameW, (frameH - y) / frameH, side / frameW)
            270 -> Spot(y / frameH, (frameW - x) / frameW, side / frameH)
            else -> Spot(x / frameW, y / frameH, side / frameW)
        }
    }

    fun inOval(s: Spot, o: Oval): Boolean {
        fun inside(cx: Float, cy: Float): Boolean {
            val dx = (s.nx - cx) / o.rx; val dy = (s.ny - cy) / o.ry
            return dx * dx + dy * dy <= 1f
        }
        return inside(o.cx, o.cy) || inside(1f - o.cx, o.cy) || inside(1f - o.cx, 1f - o.cy) || inside(o.cx, 1f - o.cy)
    }

    fun bigEnough(s: Spot, o: Oval) = s.size >= MIN_FILL * 2 * o.rx

    fun facing(yaw: Float, pitch: Float) = abs(yaw) <= MAX_TURN && abs(pitch) <= MAX_TURN

    /** One face in a frame: its track, its size in the picture, whether it is in place, and whether it has held there. */
    data class Face(val trackId: Long, val size: Float, val ok: Boolean, val ready: Boolean)

    /**
     * What the frame as a whole means. [readyTrack] is the face to match, or null. [crowded]: a face is in the oval, but
     * someone else is bigger in the picture. The engine matches only the biggest face, so the door would open for the
     * wrong person; nobody is matched until the person at the oval is the biggest face.
     */
    data class Pick(val readyTrack: Long?, val settling: Boolean, val crowded: Boolean, val track: Long? = null)

    fun pick(faces: List<Face>): Pick {
        val largest = faces.maxByOrNull { it.size } ?: return Pick(null, false, false)
        if (faces.any { it.ok && it.trackId != largest.trackId }) return Pick(null, false, true)
        return when {
            largest.ready -> Pick(largest.trackId, false, false, largest.trackId)
            // still waiting out the hold: [track] may be matched already, but nothing is done until it is ready
            largest.ok -> Pick(null, true, false, largest.trackId)
            else -> Pick(null, false, false)
        }
    }

    /** Follows each face track over time. Not thread safe: used by the frame thread only. */
    class Dwell {
        private class Seen(val since: Long) { val recent = ArrayDeque<Pair<Long, Spot>>() }
        private val tracks = HashMap<Long, Seen>()

        /** True once [trackId] has been in place long enough. A frame out of place, or a quick move, starts the wait again. */
        fun ready(trackId: Long, ok: Boolean, s: Spot, now: Long): Boolean {
            if (!ok) { tracks.remove(trackId); return false }
            var seen = tracks[trackId]
            if (seen != null) {
                while (seen.recent.isNotEmpty() && now - seen.recent.first().first > DRIFT_WINDOW_MS) seen.recent.removeFirst()
                if (seen.recent.any { (_, p) -> abs(s.nx - p.nx) > MAX_DRIFT || abs(s.ny - p.ny) > MAX_DRIFT }) seen = null
            }
            if (seen == null) {
                if (tracks.size > 20) tracks.clear()
                seen = Seen(now); tracks[trackId] = seen
            }
            seen.recent.addLast(now to s)
            return now - seen.since >= DWELL_MS
        }

        fun clear() = tracks.clear()
    }
}
