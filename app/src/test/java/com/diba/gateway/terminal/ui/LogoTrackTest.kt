package com.diba.gateway.terminal.ui

import androidx.compose.animation.core.LinearEasing
import org.junit.Assert.assertEquals
import org.junit.Test

class LogoTrackTest {
    private val stops = floatArrayOf(0f, .5f, 1f)
    private val vals = floatArrayOf(0f, 10f, 4f)

    @Test fun holdsTheEndsOutsideTheAnimation() {
        assertEquals(0f, track(0.5f, 1f, 2f, LinearEasing, stops, vals), 1e-4f)
        assertEquals(4f, track(9f, 1f, 2f, LinearEasing, stops, vals), 1e-4f)
    }

    @Test fun interpolatesEachStretch() {
        assertEquals(5f, track(1.5f, 1f, 2f, LinearEasing, stops, vals), 1e-4f)
        assertEquals(10f, track(2f, 1f, 2f, LinearEasing, stops, vals), 1e-4f)
        assertEquals(7f, track(2.5f, 1f, 2f, LinearEasing, stops, vals), 1e-4f)
    }
}
