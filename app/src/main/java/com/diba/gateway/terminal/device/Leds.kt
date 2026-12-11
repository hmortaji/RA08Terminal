package com.diba.gateway.terminal.device

import android.app.smdt.SmdtManagerNew
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The RA08's white, green and red LEDs. Rule: while green or red is lit, white is off.
 *
 * The board lights green and red itself, so a watcher reads their state a few times a second and turns white off
 * as soon as either is on. White is turned back on afterwards only if it was on before this switched it off.
 * Each access decision also turns white off at once, for [onDecision]'s hold time, in case the board does not
 * report the LED state.
 */
class Leds(ctx: Context) {
    private val app = ctx.applicationContext
    private val manager: SmdtManagerNew? by lazy { runCatching { SmdtManagerNew.getInstance(app) }.getOrNull() }

    @Volatile private var holdUntil = 0L
    private var whiteWasOn = false     // white was lit when this turned it off
    private var whiteForcedOff = false
    private var loggedStates = false

    fun start(scope: CoroutineScope) {
        if (manager == null) { Log.i("Leds", "LED control not available on this board"); return }
        scope.launch(Dispatchers.IO) {
            while (true) {
                runCatching { tick() }.onFailure { Log.w("Leds", "LED check failed", it) }
                delay(POLL_MS)
            }
        }
    }

    /** A decision was shown: keep white off for [holdMs], since green or red is about to light. */
    fun onDecision(holdMs: Long) {
        holdUntil = maxOf(holdUntil, System.currentTimeMillis() + holdMs)
        runCatching { synchronized(this) { forceWhiteOff() } }
    }

    @Synchronized private fun tick() {
        val m = manager ?: return
        val green = m.dev_getLedState(GREEN)
        val red = m.dev_getLedState(RED)
        if (!loggedStates) { loggedStates = true; Log.i("Leds", "LED states: green=$green red=$red white=${m.dev_getLedState(WHITE)}") }
        val colourOn = green > 0 || red > 0 || System.currentTimeMillis() < holdUntil
        if (colourOn) forceWhiteOff()
        else if (whiteForcedOff) {
            whiteForcedOff = false
            if (whiteWasOn) m.dev_setLedLighted(WHITE, true)
            whiteWasOn = false
        }
    }

    private fun forceWhiteOff() {
        val m = manager ?: return
        val white = m.dev_getLedState(WHITE)
        // re-check each time: the board may turn white back on while green or red is still lit
        if (!whiteForcedOff) { whiteWasOn = white > 0; whiteForcedOff = true }
        if (white != 0) m.dev_setLedLighted(WHITE, false)
    }

    companion object {
        const val WHITE = "LED_WHITE"
        const val GREEN = "LED_GREEN"
        const val RED = "LED_RED"
        private const val POLL_MS = 150L
    }
}
