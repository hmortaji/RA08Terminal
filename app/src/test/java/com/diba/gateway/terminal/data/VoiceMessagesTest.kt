package com.diba.gateway.terminal.data

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceMessagesTest {
    private fun fill(t: String, name: String) = VoiceText.fill(t, name, "Main entrance", "08:15")

    @Test fun fillsPlaceholders() {
        assertEquals("Welcome, Jane Doe", fill("Welcome, {name}", "Jane Doe"))
        assertEquals("Welcome to Main entrance at 08:15", fill("Welcome to {door} at {time}", ""))
    }

    @Test fun hiddenNameLeavesNoStrayPunctuation() {
        assertEquals("Welcome", fill("Welcome, {name}", ""))
        assertEquals("Sorry, access is not allowed at this time.", fill("Sorry {name}, access is not allowed at this time.", ""))
        assertEquals("أهلاً", fill("أهلاً {name}", ""))
        assertEquals("عذراً، الدخول غير مسموح في هذا الوقت.", fill("عذراً {name}، الدخول غير مسموح في هذا الوقت.", ""))
    }

    @Test fun everyVerdictHasAnEvent() {
        Rules.Verdict.values().forEach { VoiceEvent.forVerdict(it) }
        assertEquals(VoiceEvent.GRANTED, VoiceEvent.forVerdict(Rules.Verdict.ALLOWED))
    }

    @Test fun eventKeysAreUnique() {
        assertEquals(VoiceEvent.values().size, VoiceEvent.values().map { it.key }.toSet().size)
    }
}
