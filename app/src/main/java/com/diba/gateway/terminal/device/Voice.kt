package com.diba.gateway.terminal.device

import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import com.diba.gateway.terminal.data.Settings
import com.diba.gateway.terminal.data.VoiceEvent
import com.diba.gateway.terminal.data.VoiceText
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Speaks the line set for each result under Settings, Voice, using the board's text-to-speech engine. The result
 * chime (Sounds) plays first and the line follows it. Loudness is the Speaker volume, which Sounds sets on the media
 * stream. Which voices exist depends on the engine: when the chosen female or male voice is not installed for the
 * language, its default voice is used.
 */
class Voice(ctx: Context, private val settings: Settings) {
    /** What the engine can do for the current language and voice choice, for the Voice settings page. */
    data class Status(val ready: Boolean, val languageOk: Boolean, val voiceFound: Boolean, val voiceName: String)

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var ready = false
    private val tts: TextToSpeech = TextToSpeech(ctx.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (!ready) Log.w("Voice", "text-to-speech engine did not start ($status)")
    }

    /** True once the engine has started. Stays false on terminals without text to speech. */
    val isReady: Boolean get() = ready

    /** Speaks [event] after [delayMs] if voice and that message are on. [name] fills {name} when names are shown. */
    fun say(event: VoiceEvent, name: String = "", delayMs: Long = 0) {
        val s = settings
        if (!ready || !s.voicePrompts || !s.voiceEnabled(event)) return
        speak(fillLine(s.voiceLine(event, s.voiceLang), if (s.showName) name else ""), s.voiceLang, delayMs)
    }

    /** Fills a line the way it will be spoken, with this terminal's door name and the current time. */
    fun fillLine(template: String, name: String): String =
        VoiceText.fill(template, name, settings.doorName, LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))

    /** Speaks [text] with the current voice settings, whether or not voice is on. Used by Play and Preview. */
    fun speak(text: String, lang: String = settings.voiceLang, delayMs: Long = 0) {
        if (!ready || text.isBlank()) return
        main.removeCallbacksAndMessages(null)
        main.postDelayed({
            runCatching {
                tts.stop()
                apply(lang)
                // the Speaker volume is set on the media stream itself, so the line plays at full strength within it
                val params = Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, if (settings.soundVolume == 0) 0f else 1f)
                    putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
                }
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "line")
            }.onFailure { Log.w("Voice", "speak failed", it) }
        }, delayMs)
    }

    fun status(lang: String = settings.voiceLang, male: Boolean = settings.voiceMale): Status {
        if (!ready) return Status(false, false, false, "")
        return runCatching {
            val locale = locale(lang)
            val ok = tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE
            val v = pick(locale, male)
            Status(true, ok, v != null, v?.name ?: tts.defaultVoice?.name.orEmpty())
        }.getOrDefault(Status(true, false, false, ""))
    }

    private fun apply(lang: String) {
        val locale = locale(lang)
        // the chosen gender if the engine has it, else any installed voice of the language (en-US when en-GB is missing)
        val v = pick(locale, settings.voiceMale) ?: pickAny(locale)
        if (v != null) { tts.voice = v; Log.i("Voice", "voice ${v.name}") }
        else {
            // no voice list from the engine: try the language with fallbacks, and keep the engine's own language if none works
            val tries = if (lang == VoiceText.AR) listOf(locale, Locale("ar"))
                        else listOf(locale, Locale.getDefault(), Locale.US, Locale.ENGLISH).filter { it.language == "en" }
            val ok = tries.firstOrNull { usable(tts.setLanguage(it)) }
            Log.i("Voice", "language ${ok ?: "engine default"}")
        }
        tts.setPitch(settings.voicePitch / 10f)
        tts.setSpeechRate(settings.voiceRate / 10f)
    }

    /** An installed, offline voice for the language that looks like the chosen gender, or null if none does. */
    private fun pick(locale: Locale, male: Boolean): android.speech.tts.Voice? {
        return installed(locale).filter { genderOf(it.name) == male }
            .sortedWith(compareBy({ it.locale.country != locale.country }, { -it.quality }))
            .firstOrNull()
    }

    /** Any installed, offline voice for the language, the same country first. */
    private fun pickAny(locale: Locale): android.speech.tts.Voice? =
        installed(locale).sortedWith(compareBy({ it.locale.country != locale.country }, { -it.quality })).firstOrNull()

    private fun installed(locale: Locale): List<android.speech.tts.Voice> = runCatching {
        tts.voices.orEmpty().filter {
            it.locale.language == locale.language && !it.isNetworkConnectionRequired &&
                it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true
        }
    }.getOrDefault(emptyList())

    private fun usable(result: Int) = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED

    companion object {
        fun locale(lang: String): Locale = if (lang == VoiceText.AR) Locale("ar", "AE") else Locale.UK

        /**
         * True for a male voice, false for female, null when the name does not say. Engines rarely report gender,
         * so this reads the voice name: words such as "male", and the Google engine's voice codes.
         */
        fun genderOf(name: String): Boolean? {
            val n = name.lowercase(Locale.ROOT)
            if ("female" in n || "woman" in n) return false
            if (Regex("(^|[^a-z])(male|man)([^a-z]|$)").containsMatchIn(n)) return true
            val code = Regex("-x-([a-z]{3})").find(n)?.groupValues?.get(1) ?: return null
            return when (code) {
                in GOOGLE_MALE -> true
                in GOOGLE_FEMALE -> false
                else -> null
            }
        }

        // Google speech services voice codes (best known mapping; Preview on the device is the final check)
        private val GOOGLE_MALE = setOf("gbb", "gbd", "iol", "iom", "tpd", "rjs", "ard", "arz")
        private val GOOGLE_FEMALE = setOf("gba", "gbc", "gbg", "iob", "iog", "sfg", "tpc", "tpf", "fis", "arc", "are")
    }
}
