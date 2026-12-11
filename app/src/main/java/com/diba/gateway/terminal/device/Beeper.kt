package com.diba.gateway.terminal.device

import android.media.AudioManager
import android.media.ToneGenerator
import android.util.Log

/** Short tones for door decisions, made by the system tone generator so the app needs no sound files. */
class Beeper {
    private val tones: ToneGenerator? by lazy {
        runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80) }.onFailure { Log.w("Beeper", "no tones: $it") }.getOrNull()
    }

    /** Two quick rising beeps: the door opened. */
    fun granted() { play(ToneGenerator.TONE_PROP_ACK, 220) }

    /** One low beep: access refused. */
    fun denied() { play(ToneGenerator.TONE_PROP_NACK, 300) }

    private fun play(tone: Int, ms: Int) { runCatching { tones?.startTone(tone, ms) }.onFailure { Log.w("Beeper", "tone: $it") } }
}
