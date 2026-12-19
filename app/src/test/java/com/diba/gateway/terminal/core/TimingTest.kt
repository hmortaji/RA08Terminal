package com.diba.gateway.terminal.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TimingTest {
    @Test fun splitsHoldAndMatch() {
        val t = TerminalCore.Timing(settledAt = 1_000, readyAt = 1_600, matchedAt = 2_400, attempts = 2, engineMs = 300)
        assertEquals("1.5 s: hold 0.6 s, match 0.8 s (engine 0.3 s), 2 tries", t.text(2_500))
    }
    @Test fun withTheOvalCheckOffThereIsNoHold() {
        val t = TerminalCore.Timing(settledAt = 0, readyAt = 1_000, matchedAt = 1_300, attempts = 1, engineMs = 250)
        assertEquals("0.4 s: match 0.3 s (engine 0.3 s), 1 try", t.text(1_400))
    }
    @Test fun noAttemptsLeavesOutTheTries() {
        val t = TerminalCore.Timing(settledAt = 1_000, readyAt = 1_600, matchedAt = 4_600, attempts = 0, engineMs = 0)
        assertEquals("3.6 s: hold 0.6 s, match 3.0 s", t.text(4_600))
    }
    @Test fun anAnswerDuringTheHoldSaysSo() {
        val t = TerminalCore.Timing(settledAt = 1_000, readyAt = 1_600, matchedAt = 1_610, attempts = 2, engineMs = 400)
        assertEquals("0.7 s: hold 0.6 s, answered during the hold (engine 0.4 s), 2 tries", t.text(1_650))
    }
    @Test fun unknownStartGivesNothing() {
        assertEquals("", TerminalCore.Timing(0, 0, 1_000, 1, 100).text(1_100))
    }
}
