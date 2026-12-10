package com.diba.gateway.terminal.device

/**
 * Decides when the white light should be on, from how bright the camera picture is (0 black to 255 white).
 *
 * The white light brightens the picture itself, so once it is on the picture no longer says whether the room is dark.
 * While it is on the light stays on, and every [recheckMs], when no one is in front of the terminal, it is switched off
 * for a moment ([settleMs] for the camera to adjust, then [windowMs] of measuring) to look at the room again.
 * The light comes on when the average level is below [darkLevel], and during that check it stays on until the
 * level is [margin] above it, so it does not flick on and off near the threshold.
 */
class DarkDetector(
    var darkLevel: Int = 50,
    private val margin: Int = 10,
    private val settleMs: Long = 2_000,
    private val windowMs: Long = 2_000,
    private val recheckMs: Long = 5 * 60_000,
    /** No picture for this long (camera stopped) turns the light off. */
    private val staleMs: Long = 3_000,
) {
    enum class Mode { OFF, ON, CHECKING }

    var mode = Mode.OFF; private set
    /** Last measured level while the white light was off, or -1 before the first measurement. */
    var roomLevel = -1; private set

    val lightOn: Boolean get() = mode == Mode.ON

    private var windowStart = -1L
    private var sum = 0L
    private var count = 0
    private var onSince = 0L
    private var checkStart = 0L
    private var lastSample = 0L

    /** Starts measuring again from scratch, for example after the feature was switched on. */
    fun reset(now: Long) { mode = Mode.OFF; startWindow(now); lastSample = now }

    /**
     * One brightness sample. [busy] is true while someone is in front of the terminal or a result is shown;
     * the light is never switched off to check the room then. Returns whether the light should be on.
     */
    fun sample(level: Int, now: Long, busy: Boolean): Boolean {
        lastSample = now
        when (mode) {
            Mode.OFF -> {
                if (windowStart < 0 || now < windowStart) startWindow(now)
                add(level)
                if (now - windowStart >= windowMs) {
                    val avg = average(); roomLevel = avg
                    if (avg < darkLevel) turnOn(now) else startWindow(now)
                }
            }
            Mode.ON -> if (!busy && now - onSince >= recheckMs) { mode = Mode.CHECKING; checkStart = now; sum = 0; count = 0 }
            Mode.CHECKING -> {
                if (now - checkStart >= settleMs) add(level)
                if (now - checkStart >= settleMs + windowMs && count > 0) {
                    val avg = average(); roomLevel = avg
                    if (avg < darkLevel + margin) turnOn(now) else { mode = Mode.OFF; startWindow(now) }
                }
            }
        }
        return lightOn
    }

    /** Called regularly without a picture; turns the light off when the camera has stopped. Returns whether the light should be on. */
    fun tick(now: Long): Boolean {
        if (mode != Mode.OFF && now - lastSample > staleMs) { mode = Mode.OFF; windowStart = -1 }
        return lightOn
    }

    private fun turnOn(now: Long) { mode = Mode.ON; onSince = now }
    private fun startWindow(now: Long) { windowStart = now; sum = 0; count = 0 }
    private fun add(level: Int) { sum += level; count++ }
    private fun average() = if (count == 0) 255 else (sum / count).toInt()

    companion object {
        /** Average brightness of an NV21 picture, from every [step]th pixel of its brightness plane. */
        fun levelOf(nv21: ByteArray, width: Int, height: Int, step: Int = 16): Int {
            val n = minOf(width * height, nv21.size)
            if (n <= 0) return 0
            var sum = 0L; var count = 0; var i = 0
            while (i < n) { sum += nv21[i].toInt() and 0xFF; count++; i += step }
            return (sum / count).toInt()
        }
    }
}
