package com.diba.gateway.terminal.device

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import com.diba.gateway.terminal.R
import com.diba.gateway.terminal.data.Settings
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Chimes for access results and button taps, and spoken prompts through Android's text to speech when the
 * terminal has a voice installed. The chimes are made here as short WAV files the first time the app starts.
 * The one sound file the app carries is the startup sound (res/raw/startup.wav), three notes rising from low to
 * high that play once when the app starts.
 */
class Sounds(ctx: Context, private val settings: Settings) {
    enum class Chime { GRANTED, DENIED, WARNING, REPEAT, TAP, PIN_OK, PIN_WRONG }

    companion object {
        private const val TAG = "Sounds"
        private const val RATE = 22050

        /** The terminal's sounds, for the button components that have no access to the core. */
        @Volatile var current: Sounds? = null; private set

        /** A button or switch was pressed. */
        fun tap() { current?.button(Chime.TAP) }

        // ------------------------------------------------------------ synthesis
        private fun note(t: Double, f: Double, decay: Double): Double {
            if (t < 0) return 0.0
            val attack = if (t < 0.006) t / 0.006 else 1.0
            // a bell: the fundamental and a few overtones that die away faster than it does
            var v = 0.0
            val parts = doubleArrayOf(1.0, 1.0, 2.0, 0.32, 3.0, 0.12, 4.16, 0.05)
            var i = 0
            while (i < parts.size) {
                val k = parts[i]; val a = parts[i + 1]
                v += a * sin(2 * PI * f * k * t) * exp(-t * k / decay)
                i += 2
            }
            return attack * v
        }

        /** Notes as (start seconds, frequency, decay seconds, loudness). */
        /** Loudest the result chimes are made, close to full scale so the speaker gives all it can. */
        const val CHIME_PEAK = 0.95

        private fun render(seconds: Double, notes: List<DoubleArray>, peak: Double = CHIME_PEAK): ShortArray {
            val n = (seconds * RATE).toInt()
            val raw = DoubleArray(n) { i -> val t = i.toDouble() / RATE; notes.sumOf { it[3] * note(t - it[0], it[1], it[2]) } }
            val max = raw.maxOf { abs(it) }.coerceAtLeast(1e-6)
            // fade the last 30 ms so the end does not click
            val fade = (0.03 * RATE).toInt()
            return ShortArray(n) { i ->
                val tail = if (i > n - fade) (n - i).toDouble() / fade else 1.0
                (raw[i] / max * peak * tail * Short.MAX_VALUE).toInt().toShort()
            }
        }

        fun samples(c: Chime): ShortArray = when (c) {
            // E major arpeggio going up
            Chime.GRANTED -> render(1.1, listOf(doubleArrayOf(0.0, 659.25, 0.45, 1.0), doubleArrayOf(0.11, 830.61, 0.45, 0.9), doubleArrayOf(0.22, 987.77, 0.6, 0.9)))
            // two lower notes going down
            Chime.DENIED -> render(0.75, listOf(doubleArrayOf(0.0, 440.0, 0.22, 1.0), doubleArrayOf(0.17, 349.23, 0.3, 1.0)))
            // the same note twice
            Chime.WARNING -> render(0.65, listOf(doubleArrayOf(0.0, 587.33, 0.18, 1.0), doubleArrayOf(0.16, 587.33, 0.25, 1.0)))
            // one soft note
            Chime.REPEAT -> render(0.55, listOf(doubleArrayOf(0.0, 783.99, 0.22, 1.0)), peak = 0.55)
            Chime.TAP -> render(0.05, listOf(doubleArrayOf(0.0, 1760.0, 0.012, 1.0)), peak = 0.35)
            Chime.PIN_OK -> render(0.35, listOf(doubleArrayOf(0.0, 1046.5, 0.12, 1.0), doubleArrayOf(0.08, 1567.98, 0.15, 1.0)), peak = 0.6)
            Chime.PIN_WRONG -> render(0.3, listOf(doubleArrayOf(0.0, 233.08, 0.06, 1.0), doubleArrayOf(0.0, 246.94, 0.06, 1.0), doubleArrayOf(0.13, 233.08, 0.06, 1.0), doubleArrayOf(0.13, 246.94, 0.06, 1.0)), peak = 0.6)
        }

        fun wav(pcm: ShortArray): ByteArray {
            val data = pcm.size * 2
            val out = ByteArrayOutputStream(44 + data)
            fun i32(v: Int) { out.write(v and 0xFF); out.write(v shr 8 and 0xFF); out.write(v shr 16 and 0xFF); out.write(v shr 24 and 0xFF) }
            fun i16(v: Int) { out.write(v and 0xFF); out.write(v shr 8 and 0xFF) }
            out.write("RIFF".toByteArray()); i32(36 + data); out.write("WAVE".toByteArray())
            out.write("fmt ".toByteArray()); i32(16); i16(1); i16(1); i32(RATE); i32(RATE * 2); i16(2); i16(16)
            out.write("data".toByteArray()); i32(data)
            for (s in pcm) i16(s.toInt())
            return out.toByteArray()
        }
    }

    private val app = ctx.applicationContext
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val pool = SoundPool.Builder().setMaxStreams(3).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    ).build()
    private val ids = HashMap<Chime, Int>()
    private var startupId = 0
    private var startupLoaded = false
    private var startupWanted = false
    private var tts: TextToSpeech? = null

    /** True once a text to speech voice is ready. Stays false on terminals without one. */
    @Volatile var voiceReady = false; private set

    init {
        current = this
        applyVolume()
        pool.setOnLoadCompleteListener { _, id, status ->
            val play = synchronized(ids) {
                if (id != startupId) return@synchronized false
                startupLoaded = status == 0
                (startupLoaded && startupWanted).also { startupWanted = false }
            }
            if (play) playId(id)
        }
        synchronized(ids) { startupId = runCatching { pool.load(app, R.raw.startup, 1) }.getOrDefault(0) }
        Thread({ loadChimes() }, "sounds").start()
        tts = runCatching {
            TextToSpeech(app) { status ->
                val t = tts ?: return@TextToSpeech
                voiceReady = status == TextToSpeech.SUCCESS && runCatching {
                    val r = t.setLanguage(Locale.getDefault())
                    val ok = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                    ok || t.setLanguage(Locale.US).let { it != TextToSpeech.LANG_MISSING_DATA && it != TextToSpeech.LANG_NOT_SUPPORTED }
                }.getOrDefault(false)
                Log.i(TAG, "voice ready=$voiceReady")
            }
        }.getOrNull()
    }

    private fun loadChimes() {
        val dir = File(app.cacheDir, "chimes").apply { mkdirs() }
        for (c in Chime.values()) runCatching {
            // the file name carries a version, so changed sounds are made again
            val f = File(dir, "${c.name.lowercase()}-v2.wav")
            if (!f.exists()) f.writeBytes(wav(samples(c)))
            synchronized(ids) { ids[c] = pool.load(f.path, 1) }
        }.onFailure { Log.w(TAG, "chime ${c.name}: $it") }
    }

    /**
     * Sets the terminal's media volume from [Settings.soundVolume], so the Volume slider is the speaker's real
     * volume and nobody needs Android settings. Called at start and when the slider moves.
     */
    fun applyVolume() {
        runCatching {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val index = Math.round(settings.soundVolume / 100f * max)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
        }.onFailure { Log.w(TAG, "volume: $it") }
    }

    // the speaker volume is set on the media stream itself, so sounds play at full strength within it
    private val volume: Float get() = if (settings.soundVolume == 0) 0f else 1f

    private fun play(c: Chime) {
        val id = synchronized(ids) { ids[c] } ?: return
        playId(id)
    }

    private fun playId(id: Int) {
        val v = volume
        if (v > 0f) pool.play(id, v, v, 1, 0, 1f)
    }

    /** The startup sound, when switched on. Plays as soon as it has loaded if it is not ready yet. */
    fun startup() {
        if (!settings.startupSound) return
        val id = synchronized(ids) {
            if (startupLoaded) startupId else { startupWanted = true; 0 }
        }
        if (id != 0) playId(id)
    }

    /** Plays the startup sound for the settings screen, whatever the switch says. */
    fun testStartup() {
        val id = synchronized(ids) { if (startupLoaded) startupId else 0 }
        if (id != 0) playId(id)
    }

    /** Button and PIN key sounds, when switched on. */
    fun button(c: Chime) { if (settings.buttonSounds) play(c) }

    /** A result chime, then the spoken prompt a moment later. Either is skipped if switched off. */
    fun result(c: Chime, say: String?) {
        if (settings.resultChimes) play(c)
        if (say != null && settings.voicePrompts) main.postDelayed({ speak(say) }, if (settings.resultChimes) 450L else 0L)
    }

    fun speak(text: String) {
        val t = tts ?: return
        if (!voiceReady) return
        val p = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume) }
        runCatching { t.speak(text, TextToSpeech.QUEUE_FLUSH, p, "prompt") }
    }

    /** Plays every result chime in turn and says a sample prompt, for the Test sounds button. */
    fun test() {
        val order = listOf(Chime.GRANTED, Chime.DENIED, Chime.WARNING, Chime.REPEAT)
        order.forEachIndexed { i, c -> main.postDelayed({ play(c) }, i * 1300L) }
        main.postDelayed({ speak("Welcome") }, order.size * 1300L)
    }
}
