package com.diba.gateway.terminal.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SoundsTest {
    @Test fun everyChimeHasSoundAndStaysInRange() {
        for (c in Sounds.Chime.values()) {
            val pcm = Sounds.samples(c)
            val peak = pcm.maxOf { abs(it.toInt()) }
            assertTrue("${c.name} is silent", peak > 5_000)
            assertTrue("${c.name} clips", peak <= Short.MAX_VALUE * (Sounds.CHIME_PEAK + 0.01))
            assertTrue("${c.name} does not end quietly", abs(pcm.last().toInt()) < 200)
        }
    }

    @Test fun tapIsShort() = assertTrue(Sounds.samples(Sounds.Chime.TAP).size < 22050 / 10)

    @Test fun wavHeaderMatchesData() {
        val pcm = Sounds.samples(Sounds.Chime.REPEAT)
        val w = Sounds.wav(pcm)
        assertEquals(44 + pcm.size * 2, w.size)
        assertEquals("RIFF", String(w, 0, 4)); assertEquals("WAVE", String(w, 8, 4)); assertEquals("data", String(w, 36, 4))
        val dataLen = (w[40].toInt() and 0xFF) or ((w[41].toInt() and 0xFF) shl 8) or ((w[42].toInt() and 0xFF) shl 16) or ((w[43].toInt() and 0xFF) shl 24)
        assertEquals(pcm.size * 2, dataLen)
    }
}
