package com.diba.gateway.terminal.data

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings as AndroidSettings

/** All terminal options, stored on the device. Values here are the defaults shown in the Settings screen. */
class Settings(private val ctx: Context) {
    companion object { const val DEFAULT_SERVER = "https://diba-dev.azurewebsites.net" }

    private val p: SharedPreferences = ctx.getSharedPreferences("terminal", Context.MODE_PRIVATE)

    private fun s(k: String, d: String) = p.getString(k, d) ?: d
    private fun i(k: String, d: Int) = p.getInt(k, d)
    private fun b(k: String, d: Boolean) = p.getBoolean(k, d)
    private fun put(k: String, v: Any) = p.edit().apply {
        when (v) { is String -> putString(k, v); is Int -> putInt(k, v); is Boolean -> putBoolean(k, v); is Long -> putLong(k, v) }
    }.apply()

    var gatewayId: String get() = s("gatewayId", ""); set(v) = put("gatewayId", v.trim())
    var serverUrl: String get() = s("serverUrl", DEFAULT_SERVER); set(v) = put("serverUrl", v.trim().trimEnd('/'))
    /** Serial sent to the gateway. Empty means use the serial the board reports. */
    var deviceSerial: String get() = s("deviceSerial", ""); set(v) = put("deviceSerial", v.trim())
    /** API base the gateway reported as api_endpoint (its client's home zone). Empty until the first configuration call. */
    var gatewayApiEndpoint: String get() = s("gatewayApiEndpoint", ""); set(v) = put("gatewayApiEndpoint", v.trim().trimEnd('/'))
    /** Server to fall back to: the one the gateway reported, else the built-in one. */
    val defaultServer: String get() = gatewayApiEndpoint.ifBlank { DEFAULT_SERVER }
    var secretKey: String get() = s("secretKey", ""); set(v) = put("secretKey", v)
    /** IoT Hub host from acu/configuration ("host"). The device id is the gateway id and the key is [secretKey]. */
    var iotHost: String get() = s("iotHost", ""); set(v) = put("iotHost", v.trim())
    var doorName: String get() = s("doorName", "Main entrance"); set(v) = put("doorName", v)
    var doorLabel: String get() = s("doorLabel", "Door 1"); set(v) = put("doorLabel", v)

    var relaySeconds: Int get() = i("relaySeconds", 3); set(v) = put("relaySeconds", v.coerceIn(1, 10))
    var exitButton: Boolean get() = b("exitButton", false); set(v) = put("exitButton", v)
    var tamperAlarm: Boolean get() = b("tamperAlarm", false); set(v) = put("tamperAlarm", v)
    var wiegandOut: Boolean get() = b("wiegandOut", false); set(v) = put("wiegandOut", v)

    var matchThreshold: Int get() = i("matchThreshold", 65); set(v) = put("matchThreshold", v)
    var minFace: Int get() = i("minFace", 40); set(v) = put("minFace", v)
    var liveness: Boolean get() = b("liveness", true); set(v) = put("liveness", v)
    var livenessThreshold: Int get() = i("livenessThreshold", 65); set(v) = put("livenessThreshold", v)
    var rejectBlur: Boolean get() = b("rejectBlur", true); set(v) = put("rejectBlur", v)
    var rejectPose: Boolean get() = b("rejectPose", true); set(v) = put("rejectPose", v)

    var saverSeconds: Int get() = i("saverSeconds", 60); set(v) = put("saverSeconds", v)
    var showClock: Boolean get() = b("showClock", true); set(v) = put("showClock", v)
    var brightness: Int get() = i("brightness", 80); set(v) = put("brightness", v.coerceIn(10, 100))
    var showName: Boolean get() = b("showName", true); set(v) = put("showName", v)
    /** Picture behind the screensaver clock. Empty keeps the plain black background. */
    var saverBackgroundUrl: String get() = s("saverBackgroundUrl", ""); set(v) = put("saverBackgroundUrl", v.trim())
    /** The URL the stored background file was downloaded from, so a changed URL is fetched again. */
    var saverBackgroundSaved: String get() = s("saverBackgroundSaved", ""); set(v) = put("saverBackgroundSaved", v)

    // voice: one spoken line per decision, see VoiceEvent
    var voiceOn: Boolean get() = b("voiceOn", true); set(v) = put("voiceOn", v)
    /** Language the lines are spoken in: "en" or "ar". */
    var voiceLang: String get() = s("voiceLang", VoiceText.EN); set(v) = put("voiceLang", if (v == VoiceText.AR) VoiceText.AR else VoiceText.EN)
    var voiceMale: Boolean get() = b("voiceMale", false); set(v) = put("voiceMale", v)
    /** Pitch in tenths: 10 is the voice's normal pitch. */
    var voicePitch: Int get() = i("voicePitch", 10); set(v) = put("voicePitch", v.coerceIn(5, 15))
    /** Speed in tenths: 10 is normal speed. */
    var voiceRate: Int get() = i("voiceRate", 10); set(v) = put("voiceRate", v.coerceIn(6, 14))
    var voiceVolume: Int get() = i("voiceVolume", 70); set(v) = put("voiceVolume", v.coerceIn(0, 100))
    var voiceChime: Boolean get() = b("voiceChime", true); set(v) = put("voiceChime", v)
    /** Seconds before the same line is spoken again for the same person. 0 never waits. */
    var voiceRepeatSeconds: Int get() = i("voiceRepeatSeconds", 10); set(v) = put("voiceRepeatSeconds", v.coerceIn(0, 300))

    fun voiceEnabled(e: VoiceEvent) = b("voice.${e.key}.on", e.onByDefault)
    fun setVoiceEnabled(e: VoiceEvent, on: Boolean) = put("voice.${e.key}.on", on)
    /** The line for [e] in [lang]; the default until it has been changed. */
    fun voiceLine(e: VoiceEvent, lang: String): String = s("voice.${e.key}.$lang", "").ifBlank { e.default(lang) }
    /** Stores a changed line. A blank line, or the default itself, goes back to following the default. */
    fun setVoiceLine(e: VoiceEvent, lang: String, text: String) {
        val t = text.trim()
        if (t.isEmpty() || t == e.default(lang)) p.edit().remove("voice.${e.key}.$lang").apply() else put("voice.${e.key}.$lang", t)
    }
    /** Every message back to its default text and switch. The voice, pitch and other options stay. */
    fun resetVoiceMessages() {
        p.edit().apply { p.all.keys.filter { it.startsWith("voice.") }.forEach { remove(it) } }.apply()
    }

    var startAtBoot: Boolean get() = b("startAtBoot", true); set(v) = put("startAtBoot", v)
    var lockToApp: Boolean get() = b("lockToApp", true); set(v) = put("lockToApp", v)
    var pin: String get() = s("pin", "1234"); set(v) = put("pin", v)

    /** Days log entries and their snapshots are kept on the terminal. */
    var logRetentionDays: Int get() = i("logRetentionDays", 30); set(v) = put("logRetentionDays", v.coerceIn(1, 365))

    var featureVersion: String get() = s("featureVersion", ""); set(v) = put("featureVersion", v)
    var syncCursor: String get() = s("syncCursor", ""); set(v) = put("syncCursor", v)
    var lastSyncAt: Long get() = p.getLong("lastSyncAt", 0L); set(v) = put("lastSyncAt", v)

    /** Gateway ID entered and server known. */
    val isConfigured: Boolean get() = gatewayId.isNotBlank() && serverUrl.isNotBlank()

    @Suppress("HardwareIds")
    val fallbackSerial: String
        get() = "RA08-" + (AndroidSettings.Secure.getString(ctx.contentResolver, AndroidSettings.Secure.ANDROID_ID) ?: "unknown").takeLast(8).uppercase()
}
