package com.diba.gateway.terminal.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepeatGuardTest {
    @Test fun firstTimeIsNotIgnored() = assertFalse(RepeatGuard().shouldIgnore("p1", 1_000, 10))

    @Test fun samePersonIgnoredInsideWindow() {
        val g = RepeatGuard(); g.record("p1", 0)
        assertTrue(g.shouldIgnore("p1", 9_999, 10))
    }

    @Test fun samePersonAllowedAfterWindow() {
        val g = RepeatGuard(); g.record("p1", 0)
        assertFalse(g.shouldIgnore("p1", 10_000, 10))
    }

    @Test fun otherPersonNotAffected() {
        val g = RepeatGuard(); g.record("p1", 0)
        assertFalse(g.shouldIgnore("p2", 1_000, 10))
    }

    @Test fun zeroSecondsTurnsItOff() {
        val g = RepeatGuard(); g.record("p1", 0)
        assertFalse(g.shouldIgnore("p1", 1, 0))
    }
}
