package com.diba.gateway.terminal.device

import android.app.smdt.SmdtManagerNew
import android.content.Context
import android.util.Log

/** The RA08 has one relay, wired to the door lock. Mode 1 closes it again by itself after the delay. */
class Door(ctx: Context) {
    private val app = ctx.applicationContext
    private val manager: SmdtManagerNew? by lazy { runCatching { SmdtManagerNew.getInstance(app) }.getOrNull() }

    val available: Boolean get() = manager != null

    /** Opens the lock for [seconds]. Returns false if the board refused the command. */
    @Synchronized
    fun open(seconds: Int): Boolean {
        val m = manager ?: return false
        return try {
            val mode = m.custom_setRelayIoMode(1, seconds.coerceIn(1, 10))
            val on = m.custom_setRelayIoEnable(true)
            Log.i("Door", "relay mode=$mode enable=$on seconds=$seconds")
            mode == 0 && on == 0
        } catch (t: Throwable) {
            Log.e("Door", "relay failed", t); false
        }
    }
}
