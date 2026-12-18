package com.diba.gateway.terminal.face

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** RA08: the camera frame is 1280 x 720 and turned 90 degrees into a 720 x 1280 upright picture. */
class OvalGateTest {
    private val o = OvalGate.DEFAULT
    private val W = 1280; private val H = 720

    /** A face of [side] px centred at ([ux], [uy]) in the upright picture, as the camera frame holds it. */
    private fun face(ux: Int, uy: Int, side: Int): OvalGate.Spot {
        val x = uy; val y = H - ux
        return OvalGate.spot(x - side / 2, y - side / 2, x + side / 2, y + side / 2, W, H, 90)
    }
    private val centre = (o.cy * 1280).toInt()

    @Test fun uprightMapping() {
        val s = face(360, centre, 300)
        assertEquals(0.5f, s.nx, 0.01f); assertEquals(o.cy, s.ny, 0.01f); assertEquals(300f / 720, s.size, 0.01f)
    }
    @Test fun faceInTheOvalPasses() {
        val s = face(360, centre, 300)
        assertTrue(OvalGate.inOval(s, o)); assertTrue(OvalGate.bigEnough(s, o))
    }
    @Test fun farAwayFaceIsTooSmall() = assertFalse(OvalGate.bigEnough(face(360, centre, 120), o))
    @Test fun faceAtTheSideIsOutside() = assertFalse(OvalGate.inOval(face(25, centre, 300), o))
    @Test fun faceAtTheBottomIsOutside() = assertFalse(OvalGate.inOval(face(360, 1250, 300), o))
    @Test fun turnedHeadFails() {
        assertTrue(OvalGate.facing(10f, -8f)); assertFalse(OvalGate.facing(40f, 0f)); assertFalse(OvalGate.facing(0f, 35f))
    }
    @Test fun otherRotationsMapToTheSamePlace() {
        // 270: the same upright point comes from the opposite corner of the frame
        val s = OvalGate.spot(554 - 150, 360 - 150, 554 + 150, 360 + 150, W, H, 270)
        assertTrue(OvalGate.inOval(s, o))
        val flat = OvalGate.spot(640 - 150, 360 - 150, 640 + 150, 360 + 150, W, H, 0)
        assertEquals(0.5f, flat.nx, 0.01f); assertEquals(0.5f, flat.ny, 0.01f)
    }

    @Test fun mustHoldStill() {
        val d = OvalGate.Dwell(); val s = face(360, centre, 300)
        assertFalse(d.ready(1, true, s, 0)); assertFalse(d.ready(1, true, s, 300)); assertTrue(d.ready(1, true, s, 650))
    }
    @Test fun walkingPastNeverSettles() {
        val d = OvalGate.Dwell()
        // the face crosses the picture, about 10% of its width every 100 ms
        for (i in 0..9) assertFalse(d.ready(2, true, face(80 + i * 70, centre, 300), i * 100L))
    }
    @Test fun slowSettlingKeepsTheWaitGoing() {
        // stepping up and settling: the face drifts about 2% of the width every 100 ms, 14% in all
        val d = OvalGate.Dwell()
        val ready = (0..7).map { i -> d.ready(4, true, face(300 + i * 13, centre, 300), i * 100L) }
        assertFalse(ready[5]); assertTrue(ready[6]); assertTrue(ready[7])
    }
    @Test fun aQuickMoveStartsAgain() {
        val d = OvalGate.Dwell()
        d.ready(5, true, face(300, centre, 300), 0); d.ready(5, true, face(300, centre, 300), 500)
        // 10% of the width in 100 ms
        assertFalse(d.ready(5, true, face(364, centre, 300), 600)); assertFalse(d.ready(5, true, face(364, centre, 300), 1100))
        assertTrue(d.ready(5, true, face(364, centre, 300), 1250))
    }
    @Test fun leavingTheOvalStartsAgain() {
        val d = OvalGate.Dwell(); val s = face(360, centre, 300)
        d.ready(3, true, s, 0); d.ready(3, false, s, 400)
        assertFalse(d.ready(3, true, s, 700)); assertTrue(d.ready(3, true, s, 1350))
    }

    @Test fun pickMatchesTheBiggestFaceWhenItHeldTheOval() {
        val p = OvalGate.pick(listOf(OvalGate.Face(1, 0.5f, ok = true, ready = true), OvalGate.Face(2, 0.1f, ok = false, ready = false)))
        assertEquals(1L, p.readyTrack); assertFalse(p.crowded)
    }

    @Test fun pickRefusesWhenSomeoneBiggerIsOutsideTheOval() {
        val p = OvalGate.pick(listOf(OvalGate.Face(1, 0.4f, ok = true, ready = true), OvalGate.Face(2, 0.45f, ok = false, ready = false)))
        assertNull(p.readyTrack); assertTrue(p.crowded)
    }

    @Test fun pickSettlesAndIgnoresNoFaces() {
        assertTrue(OvalGate.pick(listOf(OvalGate.Face(1, 0.4f, ok = true, ready = false))).settling)
        assertEquals(OvalGate.Pick(null, false, false), OvalGate.pick(emptyList()))
        assertEquals(OvalGate.Pick(null, false, false), OvalGate.pick(listOf(OvalGate.Face(1, 0.2f, ok = false, ready = false))))
    }
}
