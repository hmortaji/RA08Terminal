package com.diba.gateway.terminal

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Best effort start after power on. The board's own "boot app" setting is the reliable route on the RA08. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            runCatching {
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}
