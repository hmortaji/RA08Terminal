package com.diba.gateway.terminal.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DarkDetectorTest {
    private fun detector() = DarkDetector(darkLevel = 50, margin = 10, settleMs = 2_000, windowMs = 2_000, recheckMs = 60_000, staleMs = 3_000)

    /** Feeds [level] four times a second from [from] for [ms]; returns the time after the last sample. */
    private fun DarkDetector.feed(level: Int, from: Long, ms: Long, busy: Boolean = false): Long {
        var t = from
        while (t < from + ms) { sample(level, t, busy); t += 250 }
        return t
    }

    @Test fun brightRoomStaysOff() {
        val d = detector(); d.feed(120, 0, 10_000)
        assertFalse(d.lightOn); assertEquals(120, d.roomLevel)
    }

    @Test fun darkRoomTurnsOnAfterOneWindow() {
        val d = detector(); d.feed(30, 0, 2_250)
        assertTrue(d.lightOn); assertEquals(30, d.roomLevel)
    }

    @Test fun ownLightDoesNotTurnItOff() {
        val d = detector(); var t = d.feed(30, 0, 2_250)
        t = d.feed(140, t, 50_000)   // the white light brightens the picture
        assertTrue(d.lightOn)
    }

    @Test fun recheckFindsRoomStillDark() {
        val d = detector(); var t = d.feed(30, 0, 2_250)
        t = d.feed(140, t, 60_000)
        assertEquals(DarkDetector.Mode.CHECKING, d.mode)
        d.feed(35, t, 4_500)
        assertTrue(d.lightOn)
    }

    @Test fun recheckFindsRoomLitAgain() {
        val d = detector(); var t = d.feed(30, 0, 2_250)
        t = d.feed(140, t, 60_000)
        d.feed(100, t, 4_500)
        assertFalse(d.lightOn); assertEquals(100, d.roomLevel)
    }

    @Test fun recheckKeepsLightNearThreshold() {
        val d = detector(); var t = d.feed(30, 0, 2_250)
        t = d.feed(140, t, 60_000)
        d.feed(55, t, 4_500)   // above 50 but within the margin
        assertTrue(d.lightOn)
    }

    @Test fun noRecheckWhileSomeoneIsThere() {
        val d = detector(); var t = d.feed(30, 0, 2_250)
        d.feed(140, t, 120_000, busy = true)
        assertTrue(d.lightOn)
    }

    @Test fun cameraStoppedTurnsOff() {
        val d = detector(); val t = d.feed(30, 0, 2_250)
        assertTrue(d.tick(t + 1_000))
        assertFalse(d.tick(t + 4_000))
    }

    @Test fun levelOfReadsBrightnessPlane() {
        val w = 32; val h = 16
        val nv21 = ByteArray(w * h * 3 / 2) { if (it < w * h) 200.toByte() else 0 }
        assertEquals(200, DarkDetector.levelOf(nv21, w, h))
    }
}
