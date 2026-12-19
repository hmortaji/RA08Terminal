package com.diba.gateway.terminal.data

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings as AndroidSettings

/** All terminal options, stored on the device. Values here are the defaults shown in the Settings screen. */
class Settings(private val ctx: Context) {
    companion object {
        const val DEFAULT_SERVER = "https://diba-dev.azurewebsites.net"
        /** Test background for the screensaver, used until one is set in Settings. */
        const val DEFAULT_SAVER_BACKGROUND = "https://dibadev.blob.core.windows.net/public/acu/saver-3.jpeg"
    }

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

    var matchThreshold: Int get() = i("matchThreshold", 80); set(v) = put("matchThreshold", v)
    var minFace: Int get() = i("minFace", 146); set(v) = put("minFace", v)
    var liveness: Boolean get() = b("liveness", true); set(v) = put("liveness", v)
    /** Match only a face held in the oval; people walking past are not checked. Off matches any face the camera sees. */
    var ovalOnly: Boolean get() = b("ovalOnly", true); set(v) = put("ovalOnly", v)
    /** Log photos come out upside down on the RA08: show them turned half a turn (on by default). Applies to the photos already kept too. */
    var flipLogPhotos: Boolean get() = b("flipLogPhotos", true); set(v) = put("flipLogPhotos", v)
    var livenessThreshold: Int get() = i("livenessThreshold", 65); set(v) = put("livenessThreshold", v)
    var rejectBlur: Boolean get() = b("rejectBlur", true); set(v) = put("rejectBlur", v)
    var rejectPose: Boolean get() = b("rejectPose", true); set(v) = put("rejectPose", v)
    /**
     * Match attempts the face engine makes before it calls a face unknown. Fewer answers "Not recognised" sooner;
     * more gives a registered person more chances to be matched from a poor frame. Read when the engine starts.
     */
    var recognitionAttempts: Int get() = i("recognitionAttempts", 3); set(v) = put("recognitionAttempts", v.coerceIn(1, 10))
    /** How long a face may stay in view without an answer before it is called not recognised anyway. */
    val undecidedTimeoutMs: Long get() = maxOf(3_000L, 1_000L + recognitionAttempts * 400L)

    /** Seconds after a person's result during which the same person is ignored (no door, card or log). 0 is off. */
    var repeatSeconds: Int get() = i("repeatSeconds", 10); set(v) = put("repeatSeconds", v.coerceIn(0, 300))

    var saverSeconds: Int get() = i("saverSeconds", 60); set(v) = put("saverSeconds", v)
    var showClock: Boolean get() = b("showClock", true); set(v) = put("showClock", v)
    var brightness: Int get() = i("brightness", 80); set(v) = put("brightness", v.coerceIn(10, 100))
    var showName: Boolean get() = b("showName", true); set(v) = put("showName", v)
    /**
     * Picture behind the screensaver clock. Empty keeps the plain black background. Until it is set on this terminal
     * the test image below is used; "Remove image" stores an empty value, which stays empty.
     */
    var saverBackgroundUrl: String get() = s("saverBackgroundUrl", DEFAULT_SAVER_BACKGROUND); set(v) = put("saverBackgroundUrl", v.trim())
    /** With a background picture, seconds it shows before the plain clock screen takes over for a few seconds. */
    var saverPictureSeconds: Int get() = i("saverPictureSeconds", 20); set(v) = put("saverPictureSeconds", v.coerceIn(5, 120))
    /** The URL the stored background file was downloaded from, so a changed URL is fetched again. */
    var saverBackgroundSaved: String get() = s("saverBackgroundSaved", ""); set(v) = put("saverBackgroundSaved", v)

    /** Chime for each access result. */
    var resultChimes: Boolean get() = b("resultChimes", true); set(v) = put("resultChimes", v)
    /** Spoken line for each access result (Settings, Voice), when the terminal has a text to speech voice. */
    var voicePrompts: Boolean get() = b("voicePrompts", true); set(v) = put("voicePrompts", v)
    /** Language the lines are spoken in: "en" or "ar". */
    var voiceLang: String get() = s("voiceLang", VoiceText.EN); set(v) = put("voiceLang", if (v == VoiceText.AR) VoiceText.AR else VoiceText.EN)
    var voiceMale: Boolean get() = b("voiceMale", false); set(v) = put("voiceMale", v)
    /** Pitch in tenths: 10 is the voice's normal pitch. */
    var voicePitch: Int get() = i("voicePitch", 10); set(v) = put("voicePitch", v.coerceIn(5, 15))
    /** Speed in tenths: 10 is normal speed. */
    var voiceRate: Int get() = i("voiceRate", 10); set(v) = put("voiceRate", v.coerceIn(6, 14))

    fun voiceEnabled(e: VoiceEvent) = b("voice.${e.key}.on", e.onByDefault)
    fun setVoiceEnabled(e: VoiceEvent, on: Boolean) = put("voice.${e.key}.on", on)
    /** The line for [e] in [lang]; the default until it has been changed. */
    fun voiceLine(e: VoiceEvent, lang: String): String = s("voice.${e.key}.$lang", "").ifBlank { e.default(lang) }
    /** Stores a changed line. A blank line, or the default itself, goes back to following the default. */
    fun setVoiceLine(e: VoiceEvent, lang: String, text: String) {
        val t = text.trim()
        if (t.isEmpty() || t == e.default(lang)) p.edit().remove("voice.${e.key}.$lang").apply() else put("voice.${e.key}.$lang", t)
    }
    /** Every message back to its default text and switch. The voice, pitch and speed stay. */
    fun resetVoiceMessages() {
        p.edit().apply { p.all.keys.filter { it.startsWith("voice.") }.forEach { remove(it) } }.apply()
    }
    /** The startup chime, once when the app starts, with the logo animation. */
    var startupSound: Boolean get() = b("startupSound", true); set(v) = put("startupSound", v)
    /** Click for buttons, switches and PIN keys. */
    var buttonSounds: Boolean get() = b("buttonSounds", true); set(v) = put("buttonSounds", v)
    var soundVolume: Int get() = i("soundVolume", 70); set(v) = put("soundVolume", v.coerceIn(0, 100))

    /** Green light when access is granted, red for every other result. */
    var statusLights: Boolean get() = b("statusLights", true); set(v) = put("statusLights", v)
    /** White light when the camera picture is dark. */
    var whiteLight: Boolean get() = b("whiteLight", true); set(v) = put("whiteLight", v)
    /** Camera picture level (0 black to 255 white) below which the white light comes on. */
    /** Seconds without a face or touch after which the white light goes off even if it is dark. 0 keeps it on. */
    var whiteIdleSeconds: Int get() = i("whiteIdleSeconds", 30); set(v) = put("whiteIdleSeconds", v.coerceIn(0, 600))
    var darkLevel: Int get() = i("darkLevel", 50); set(v) = put("darkLevel", v.coerceIn(5, 150))

    var startAtBoot: Boolean get() = b("startAtBoot", true); set(v) = put("startAtBoot", v)
    var lockToApp: Boolean get() = b("lockToApp", true); set(v) = put("lockToApp", v)
    var pin: String get() = s("pin", "1234"); set(v) = put("pin", v)
    /** Clock on the screensaver and times in the logs: 24-hour (default) or 12-hour with am/pm. */
    var clock24: Boolean get() = b("clock24", true); set(v) = put("clock24", v)

    /** Factory reset: forgets every setting, the gateway connection and the PIN included. */
    fun clearAll() { p.edit().clear().commit() }

    /** Days log entries and their snapshots are kept on the terminal. */
    var logRetentionDays: Int get() = i("logRetentionDays", 30); set(v) = put("logRetentionDays", v.coerceIn(1, 365))

    var featureVersion: String get() = s("featureVersion", ""); set(v) = put("featureVersion", v)
    var syncCursor: String get() = s("syncCursor", ""); set(v) = put("syncCursor", v)
    var lastSyncAt: Long get() = p.getLong("lastSyncAt", 0L); set(v) = put("lastSyncAt", v)
    /** Set after the first successful access-rules fetch. Until then rules are not enforced (a gateway without the endpoint). */
    var rulesLoadedAt: Long get() = p.getLong("rulesLoadedAt", 0L); set(v) = put("rulesLoadedAt", v)
    /** The gateway's default access rule (defaultAccessRuleId of the access-rules call); empty when it has none. */
    var defaultRuleId: String get() = s("defaultRuleId", ""); set(v) = put("defaultRuleId", v)

    /** Gateway ID entered and server known. */
    val isConfigured: Boolean get() = gatewayId.isNotBlank() && serverUrl.isNotBlank()

    @Suppress("HardwareIds")
    val fallbackSerial: String
        get() = "RA08-" + (AndroidSettings.Secure.getString(ctx.contentResolver, AndroidSettings.Secure.ANDROID_ID) ?: "unknown").takeLast(8).uppercase()
}
