package com.diba.gateway.terminal

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.diba.gateway.terminal.data.ScanUi
import com.diba.gateway.terminal.data.VoiceEvent

/**
 * Debug builds only: `adb shell am broadcast -a com.diba.gateway.terminal.DEBUG_SCAN --es state ok`. Never opens the door.
 * Each state also speaks its voice line, if voice and that message are on.
 */
class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val core = (context.applicationContext as TerminalApp).core
        val now = System.currentTimeMillis()
        val state = intent.getStringExtra("state")
        core.previewScan(when (state) {
            "ok" -> ScanUi.Granted("Jane Doe", 82, core.settings.relaySeconds, now, true)
            "bad" -> ScanUi.Denied("Not recognised", "Ask reception to add or update your photo", false, now)
            "hours" -> ScanUi.Denied("Outside your hours", "Maria Kovac", true, now)
            "expired" -> ScanUi.Denied("Access has ended", "Maria Kovac", true, now)
            "notyet" -> ScanUi.Denied("Access has not started", "Maria Kovac", true, now)
            "inactive" -> ScanUi.Denied("Access not allowed", "Maria Kovac", true, now)
            "live" -> ScanUi.Denied("Look at the camera", "Face the screen directly, without a photo or phone", true, now)
            else -> ScanUi.Idle
        })
        when (state) {
            "ok" -> VoiceEvent.GRANTED to "Jane Doe"; "bad" -> VoiceEvent.UNKNOWN to ""; "hours" -> VoiceEvent.OUTSIDE_HOURS to "Maria Kovac"
            "expired" -> VoiceEvent.EXPIRED to "Maria Kovac"; "notyet" -> VoiceEvent.NOT_YET_VALID to "Maria Kovac"
            "inactive" -> VoiceEvent.INACTIVE to "Maria Kovac"; "live" -> VoiceEvent.LIVENESS to ""; "remote" -> VoiceEvent.REMOTE_OPEN to ""
            else -> null
        }?.let { (e, name) -> core.voice.say(e, name, "debug-$now") }
    }
}
