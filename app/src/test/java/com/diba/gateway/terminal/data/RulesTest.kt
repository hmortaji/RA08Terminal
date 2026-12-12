package com.diba.gateway.terminal.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RulesTest {
    private val sydney = ZoneId.of("Australia/Sydney")
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int, s: Int = 0) =
        LocalDateTime.of(y, m, d, h, min, s).atZone(sydney).toInstant().toEpochMilli()

    /** "Diba Access Rule" as the access-rules endpoint sends it: cron 0 6-21 * * 1-6 becomes Mon-Sat 06:00-21:00. */
    private fun rule(enabled: Boolean = true, overrides: String = "[]", weekly: String? = null) = Rules.parseRule(JSONObject("""
        {"accessRuleId":"bff22fd3","name":"Diba Access Rule","enabled":$enabled,"deleted":false,
         "activeFromUtc":"2026-08-31T00:00:00+00:00","activeToUtc":"2027-09-29T23:59:59+00:00",
         "timezone":"Australia/Sydney","dateOverrides":$overrides,
         "weeklySchedule":${weekly ?: (1..6).joinToString(",", "[", "]") { """{"day":$it,"start":"06:00","end":"21:00"}""" }}}
    """))
    private val diba = rule()
    private fun person(rules: List<String> = listOf("bff22fd3"), status: String = "active") = PersonAccess("p1", "Jane", status, null, null, rules)
    private fun check(t: Long, r: AccessRule = diba, p: PersonAccess = person()) = Rules.check(p, mapOf(r.id to r), t)

    // 2026-11-09 is a Monday, 2026-11-08 a Sunday
    @Test fun beforeOpening() = assertEquals(Rules.Verdict.OUTSIDE_HOURS, check(at(2026, 11, 9, 5, 59, 59)))
    @Test fun atOpening() = assertEquals(Rules.Verdict.ALLOWED, check(at(2026, 11, 9, 6, 0)))
    @Test fun lastMinuteIsOpen() = assertEquals(Rules.Verdict.ALLOWED, check(at(2026, 11, 9, 21, 0, 59)))
    @Test fun afterClosing() = assertEquals(Rules.Verdict.OUTSIDE_HOURS, check(at(2026, 11, 9, 21, 1)))
    @Test fun saturdayOpen() = assertEquals(Rules.Verdict.ALLOWED, check(at(2026, 11, 14, 12, 0)))
    @Test fun sundayClosed() = assertEquals(Rules.Verdict.OUTSIDE_HOURS, check(at(2026, 11, 8, 12, 0)))

    // activeFromUtc 2026-08-31T00:00Z is 10:00 in Sydney; activeToUtc 2027-09-29T23:59:59Z is 30 Sep 09:59:59
    @Test fun beforeRuleStarts() = assertEquals(Rules.Verdict.NOT_YET_VALID, check(at(2026, 8, 31, 9, 59)))
    @Test fun whenRuleStarts() = assertEquals(Rules.Verdict.ALLOWED, check(at(2026, 8, 31, 10, 0)))
    @Test fun lastSecondOfRule() = assertEquals(Rules.Verdict.ALLOWED, check(at(2027, 9, 30, 9, 59, 59)))
    @Test fun afterRuleEnds() = assertEquals(Rules.Verdict.EXPIRED, check(at(2027, 9, 30, 10, 0)))

    // daylight saving starts 4 Oct 2026 and ends 4 Apr 2027; hours follow the local clock
    @Test fun afterDstStarts() {
        assertEquals(Rules.Verdict.OUTSIDE_HOURS, check(at(2026, 10, 5, 5, 59)))
        assertEquals(Rules.Verdict.ALLOWED, check(at(2026, 10, 5, 6, 0)))
    }
    @Test fun afterDstEnds() {
        assertEquals(Rules.Verdict.OUTSIDE_HOURS, check(at(2027, 4, 5, 5, 59)))
        assertEquals(Rules.Verdict.ALLOWED, check(at(2027, 4, 5, 6, 0)))
    }

    @Test fun overrideOpensClosedDay() {
        val r = rule(overrides = """[{"date":"2026-11-08T00:00:00+00:00","allow":true}]""")
        assertEquals(Rules.Verdict.ALLOWED, check(at(2026, 11, 8, 12, 0), r))
        assertEquals(Rules.Verdict.OUTSIDE_HOURS, check(at(2026, 11, 15, 12, 0), r))
    }
    @Test fun overrideClosesOpenDay() {
        val r = rule(overrides = """[{"date":"2026-11-09T00:00:00Z","allow":false}]""")
        assertEquals(Rules.Verdict.OUTSIDE_HOURS, check(at(2026, 11, 9, 12, 0), r))
        assertEquals(Rules.Verdict.ALLOWED, check(at(2026, 11, 10, 12, 0), r))
    }

    @Test fun overnightWindow() {
        val r = rule(weekly = """[{"day":5,"start":"22:00","end":"06:00"}]""")
        assertEquals(Rules.Verdict.ALLOWED, check(at(2026, 11, 13, 23, 0), r))   // Friday night
        assertEquals(Rules.Verdict.ALLOWED, check(at(2026, 11, 13, 5, 0), r))    // Friday early morning
        assertEquals(Rules.Verdict.OUTSIDE_HOURS, check(at(2026, 11, 13, 12, 0), r))
    }
    @Test fun noScheduleIsAnyTime() {
        val r = Rules.parseRule(JSONObject("""{"accessRuleId":"x","enabled":true,"timezone":"Australia/Sydney","weeklySchedule":null}"""))
        assertEquals(Rules.Verdict.ALLOWED, check(at(2026, 11, 8, 3, 0), r, person(listOf("x"))))
    }

    @Test fun noRuleIdIsAllowed() = assertEquals(Rules.Verdict.ALLOWED, check(at(2026, 11, 8, 3, 0), p = person(emptyList())))
    @Test fun missingRuleDenies() = assertEquals(Rules.Verdict.NO_RULE, Rules.check(person(), emptyMap(), at(2026, 11, 9, 12, 0)))
    @Test fun disabledRuleDenies() = assertEquals(Rules.Verdict.NO_RULE, check(at(2026, 11, 9, 12, 0), rule(enabled = false)))
    @Test fun inactivePersonDenied() = assertEquals(Rules.Verdict.INACTIVE, check(at(2026, 11, 9, 12, 0), p = person(status = "suspended")))
    @Test fun personDatesStillApply() {
        val p = PersonAccess("p1", "Jane", "active", null, "2026-11-01T00:00:00Z", listOf("bff22fd3"))
        assertEquals(Rules.Verdict.EXPIRED, check(at(2026, 11, 9, 12, 0), p = p))
    }
}
