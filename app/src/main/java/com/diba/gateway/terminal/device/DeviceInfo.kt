package com.diba.gateway.terminal.device

import android.app.smdt.SmdtManagerNew
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.diba.gateway.terminal.data.Settings
import com.diba.gateway.terminal.data.SystemInfo
import java.net.Inet4Address
import java.net.NetworkInterface

/** Board services from smdt.jar plus plain Android facts. Every call is safe to make when the board library is missing. */
class DeviceInfo(private val ctx: Context, private val settings: Settings) {
    private val manager: SmdtManagerNew? by lazy { runCatching { SmdtManagerNew.getInstance(ctx.applicationContext) }.getOrNull() }

    /** Serial the board reports, or one made from the Android ID when it reports none. */
    val hardwareSerial: String by lazy {
        val s = runCatching { manager?.info_getSerialNumber() }.getOrNull()?.trim().orEmpty()
        if (s.isBlank() || s.equals("unknown", true)) settings.fallbackSerial else s
    }

    /** Serial sent to the gateway: the one entered in Connection settings, else the hardware serial. */
    val serial: String get() = settings.deviceSerial.ifBlank { hardwareSerial }

    fun ip(): String = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }?.hostAddress
    }.getOrNull() ?: "No network"

    fun uptime(): String {
        val m = SystemClock.elapsedRealtime() / 60000
        val d = m / 1440; val h = (m % 1440) / 60; val min = m % 60
        return if (d > 0) "$d d $h h" else if (h > 0) "$h h $min min" else "$min min"
    }

    fun system(licensed: Boolean, sdkVersion: String): SystemInfo {
        val pkg = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        return SystemInfo(Build.MODEL, "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", pkg, sdkVersion, licensed, ip(), uptime(), serial)
    }

    /** Hides the Android bars so only the terminal is visible. A true argument to the board call means "show". */
    fun applyKiosk(lock: Boolean) {
        runCatching { manager?.disp_setStatusBar(!lock); manager?.disp_setNavigationBar(!lock); manager?.disp_setStatusBarDrag(!lock) }
            .onFailure { Log.w("DeviceInfo", "kiosk bars: $it") }
    }

    fun setStartAtBoot(enable: Boolean) {
        runCatching { manager?.sys_setSystemBootApp(if (enable) ctx.packageName else "") }.onFailure { Log.w("DeviceInfo", "boot app: $it") }
    }

    fun reboot(): Boolean = runCatching { manager?.sys_setReboot() == 0 }.getOrDefault(false)
}
