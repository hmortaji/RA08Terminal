package com.diba.gateway.terminal.device

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import com.diba.gateway.terminal.data.RepeatGate
import com.diba.gateway.terminal.data.Settings
import com.diba.gateway.terminal.data.VoiceEvent
import com.diba.gateway.terminal.data.VoiceText
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Speaks a short line after each decision, using the board's text-to-speech engine. Which voices exist depends on
 * that engine: when the chosen female or male voice is not installed for the language, its default voice is used.
 */
class Voice(ctx: Context, private val settings: Settings) {
    /** What the engine can do for the current language and voice choice, for the Voice settings page. */
    data class Status(val ready: Boolean, val languageOk: Boolean, val voiceFound: Boolean, val voiceName: String)

    private val main = Handler(Looper.getMainLooper())
    private val gate = RepeatGate()
    @Volatile private var ready = false
    private val tts: TextToSpeech = TextToSpeech(ctx.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (!ready) Log.w("Voice", "text-to-speech engine did not start ($status)")
    }

    /** Speaks [event] if voice and that message are on. [who] keys the repeat wait; [name] fills {name}. */
    fun say(event: VoiceEvent, name: String = "", who: String = "") {
        val s = settings
        if (!s.voiceOn || !s.voiceEnabled(event)) return
        if (!gate.allow(event.key + "|" + who, s.voiceRepeatSeconds * 1000L)) return
        speak(fillLine(s.voiceLine(event, s.voiceLang), if (s.showName) name else ""), s.voiceLang, s.voiceChime)
    }

    /** Fills a line the way it will be spoken, with this terminal's door name and the current time. */
    fun fillLine(template: String, name: String): String =
        VoiceText.fill(template, name, settings.doorName, LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))

    /** Speaks [text] now with the current voice settings, whether or not voice is on. Used by Play and Preview. */
    fun speak(text: String, lang: String = settings.voiceLang, chime: Boolean = false) {
        if (!ready || text.isBlank()) return
        main.post {
            runCatching {
                tts.stop()
                apply(lang)
                val volume = settings.voiceVolume / 100f
                val params = Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume)
                    putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
                }
                if (chime && volume > 0f) {
                    chime(volume)
                    main.postDelayed({ tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "line") }, CHIME_MS + 80)
                } else tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "line")
            }.onFailure { Log.w("Voice", "speak failed", it) }
        }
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
        val v = pick(locale, settings.voiceMale)
        if (v != null) tts.voice = v
        else if (tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE && lang == VoiceText.AR) tts.setLanguage(Locale("ar"))
        tts.setPitch(settings.voicePitch / 10f)
        tts.setSpeechRate(settings.voiceRate / 10f)
    }

    /** An installed, offline voice for the language that looks like the chosen gender, or null if none does. */
    private fun pick(locale: Locale, male: Boolean): android.speech.tts.Voice? {
        val all = runCatching { tts.voices }.getOrNull().orEmpty().filter {
            it.locale.language == locale.language && !it.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
        }
        return all.filter { genderOf(it.name) == male }
            .sortedWith(compareBy({ it.locale.country != locale.country }, { -it.quality }))
            .firstOrNull()
    }

    private fun chime(volume: Float) {
        runCatching {
            val g = ToneGenerator(AudioManager.STREAM_MUSIC, (volume * 100).toInt().coerceIn(1, 100))
            g.startTone(ToneGenerator.TONE_PROP_ACK, CHIME_MS.toInt())
            main.postDelayed({ g.release() }, CHIME_MS + 200)
        }
    }

    companion object {
        private const val CHIME_MS = 220L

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
