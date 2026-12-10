package com.diba.gateway.terminal

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.diba.gateway.terminal.data.ScanUi

/** Debug builds only: `adb shell am broadcast -a com.diba.gateway.terminal.DEBUG_SCAN --es state ok`. Never opens the door. */
class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val core = (context.applicationContext as TerminalApp).core
        val now = System.currentTimeMillis()
        core.previewScan(when (intent.getStringExtra("state")) {
            "ok" -> ScanUi.Granted("Jane Doe", 82, core.settings.relaySeconds, now, true)
            "bad" -> ScanUi.Denied("Not recognised", "Ask reception to add or update your photo", false, now)
            "hours" -> ScanUi.Denied("Outside your hours", "Maria Kovac", true, now)
            "repeat" -> ScanUi.Repeat("debug", "Jane Doe", true, now + 8_000, now)
            "live" -> ScanUi.Denied("Look at the camera", "Face the screen directly, without a photo or phone", true, now)
            else -> ScanUi.Idle
        })
    }
}
