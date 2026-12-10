package com.diba.gateway.terminal.device

import android.app.smdt.SmdtManagerNew
import android.content.Context
import android.util.Log

/**
 * The RA08's lights, switched through the board service. The board knows three: green, red and white
 * (the names come from android.app.smdt.util.VariableUtil). A call returns 0 when the board accepted it.
 */
class Leds(ctx: Context) {
    enum class Color(val board: String) { GREEN("LED_GREEN"), RED("LED_RED"), WHITE("LED_WHITE") }

    private val app = ctx.applicationContext
    private val manager: SmdtManagerNew? by lazy { runCatching { SmdtManagerNew.getInstance(app) }.getOrNull() }
    /** What each light was last set to, so the board is only called when something changes. */
    private val last = HashMap<Color, Boolean>()

    val available: Boolean get() = manager != null

    /** Switches one light. Returns false if the board refused. [force] calls the board even if it was last set the same way. */
    @Synchronized
    fun set(c: Color, on: Boolean, force: Boolean = false): Boolean {
        if (!force && last[c] == on) return true
        val m = manager ?: return false
        return try {
            val r = m.dev_setLedLighted(c.board, on)
            // remembered even when refused, so a light the board does not have is not asked for again on every frame
            last[c] = on
            if (r != 0) Log.w("Leds", "${c.board} on=$on returned $r")
            r == 0
        } catch (t: Throwable) {
            last[c] = on; Log.e("Leds", "${c.board} failed", t); false
        }
    }

    /** Green or red for an access result; null turns both off. */
    fun status(granted: Boolean?) {
        when (granted) {
            true -> { set(Color.RED, false); set(Color.GREEN, true) }
            false -> { set(Color.GREEN, false); set(Color.RED, true) }
            null -> { set(Color.GREEN, false); set(Color.RED, false) }
        }
    }

    fun allOff() { Color.values().forEach { set(it, false, force = true) } }
}
