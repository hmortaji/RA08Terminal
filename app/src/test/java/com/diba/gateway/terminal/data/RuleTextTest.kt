package com.diba.gateway.terminal.data

import com.diba.gateway.terminal.net.GatewayApi
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId

class RuleTextTest {
    private val sydney = ZoneId.of("Australia/Sydney")
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int) = LocalDateTime.of(y, m, d, h, min).atZone(sydney).toInstant().toEpochMilli()

    private fun rule(weekly: String?, overrides: String = "[]", extra: String = "") = Rules.parseRule(JSONObject("""
        {"accessRuleId":"r1","name":"Office hours","enabled":true,"deleted":false,"timezone":"Australia/Sydney",
         "dateOverrides":$overrides,"weeklySchedule":${weekly ?: "null"}$extra}
    """))
    private fun days(range: IntRange, start: String, end: String) = range.joinToString(",") { """{"day":$it,"start":"$start","end":"$end"}""" }

    private val office = rule("[${days(1..5, "08:00", "17:00")}]")
    private val mixed = rule("[${days(1..5, "08:00", "17:00")},${days(6..6, "09:00", "12:00")}]")
    private val night = rule("[${days(1..5, "22:00", "06:00")}]")
    private val anyTime = rule(null)

    // 2026-11-09 is a Monday; 2026-11-13 a Friday; 2026-11-14 a Saturday
    @Test fun hoursOfADay() {
        assertEquals("08:00\u201317:00", RuleText.hours(office, DayOfWeek.MONDAY))
        assertEquals("Closed", RuleText.hours(office, DayOfWeek.SUNDAY))
        assertEquals("Any time", RuleText.hours(anyTime, DayOfWeek.SUNDAY))
        assertEquals("8:00 AM\u20135:00 PM", RuleText.hours(office, DayOfWeek.MONDAY, clock24 = false))
    }

    @Test fun summaryGroupsRunsOfDays() {
        assertEquals("Mon\u2013Fri 08:00\u201317:00", RuleText.summary(office))
        assertEquals("Mon\u2013Fri 08:00\u201317:00 \u00b7 Sat 09:00\u201312:00", RuleText.summary(mixed))
        assertEquals("Any time", RuleText.summary(anyTime))
        assertEquals("Closed every day", RuleText.summary(rule("[]")))
        assertEquals("Mon, Tue 08:00\u201317:00", RuleText.summary(rule("[${days(1..2, "08:00", "17:00")}]")))
    }

    @Test fun closesTodayWhileOpen() = assertEquals("17:00", RuleText.closes(office, at(2026, 11, 9, 10, 0)))
    @Test fun closesIsNullWhenClosed() = assertNull(RuleText.closes(office, at(2026, 11, 9, 18, 0)))
    @Test fun closesIsNullForAnyTime() = assertNull(RuleText.closes(anyTime, at(2026, 11, 9, 18, 0)))
    @Test fun overnightWindowClosesTomorrow() = assertEquals("tomorrow 06:00", RuleText.closes(night, at(2026, 11, 9, 23, 0)))
    @Test fun overnightWindowEarlyMorningClosesToday() = assertEquals("06:00", RuleText.closes(night, at(2026, 11, 10, 3, 0)))

    @Test fun nextOpenLaterToday() = assertEquals("today 08:00", RuleText.nextOpen(office, at(2026, 11, 9, 7, 0)))
    @Test fun nextOpenTomorrow() = assertEquals("tomorrow 08:00", RuleText.nextOpen(office, at(2026, 11, 9, 18, 0)))
    @Test fun nextOpenAfterTheWeekend() = assertEquals("Mon 08:00", RuleText.nextOpen(office, at(2026, 11, 13, 18, 0)))
    @Test fun nextOpenSkipsAClosedOverride() {
        // Tuesday 10 Nov closed all day: from Monday evening the next opening is Wednesday
        val r = rule("[${days(1..5, "08:00", "17:00")}]", """[{"date":"2026-11-10T00:00:00+11:00","allow":false}]""")
        assertEquals("Wed 08:00", RuleText.nextOpen(r, at(2026, 11, 9, 18, 0)))
    }
    @Test fun nextOpenUsesAnOpenOverride() {
        // Saturday 14 Nov open all day by override
        val r = rule("[${days(1..5, "08:00", "17:00")}]", """[{"date":"2026-11-14T00:00:00+11:00","allow":true}]""")
        assertEquals("tomorrow 00:00", RuleText.nextOpen(r, at(2026, 11, 13, 18, 0)))
        assertEquals("end of day", RuleText.closes(r, at(2026, 11, 14, 12, 0)))
    }
    @Test fun nextOpenForAnyTimeClosedByOverride() {
        val r = rule(null, """[{"date":"2026-11-09T00:00:00+11:00","allow":false}]""")
        assertEquals("tomorrow 00:00", RuleText.nextOpen(r, at(2026, 11, 9, 12, 0)))
    }
    @Test fun nextOpenNullWhenNeverOpen() = assertNull(RuleText.nextOpen(rule("[]"), at(2026, 11, 9, 12, 0)))
    @Test fun nextOpenNullAfterRuleEnds() {
        val r = rule("[${days(1..5, "08:00", "17:00")}]", extra = ""","activeToUtc":"2026-11-09T07:00:00+00:00"""")
        assertNull(RuleText.nextOpen(r, at(2026, 11, 9, 19, 0)))
    }

    @Test fun upcomingOverridesDropPastDates() {
        val r = rule(null, """[{"date":"2026-11-20T00:00:00+11:00","allow":true},{"date":"2026-11-01T00:00:00+11:00","allow":false},{"date":"2026-11-12T00:00:00+11:00","allow":false}]""")
        val list = RuleText.upcomingOverrides(r, at(2026, 11, 9, 12, 0))
        assertEquals(listOf("2026-11-12" to false, "2026-11-20" to true), list.map { it.first.toString() to it.second })
    }

    // ---- a person, as their page and the Users list show them

    private fun person(rules: List<String> = listOf("r1"), status: String = "active", from: String? = null, to: String? = null) =
        PersonAccess("p1", "Jane", status, from, to, rules)
    private val rules = mapOf(office.id to office)

    @Test fun personCanEnterUntilClosing() {
        val n = RuleText.personNow(person(), rules, true, at(2026, 11, 9, 10, 0))
        assertTrue(n.canEnter); assertEquals("Until 17:00 today", n.detail)
    }
    @Test fun personOutsideHoursSaysWhenNext() {
        val n = RuleText.personNow(person(), rules, true, at(2026, 11, 9, 18, 0))
        assertFalse(n.canEnter); assertEquals("Cannot enter now", n.title); assertEquals("Outside their hours \u00b7 next: tomorrow 08:00", n.detail)
    }
    @Test fun personWithoutRuleAnyTime() {
        val n = RuleText.personNow(person(emptyList()), rules, true, at(2026, 11, 9, 23, 0))
        assertTrue(n.canEnter); assertEquals("Any time \u00b7 no access rule on this door", n.detail)
    }
    @Test fun rulesNotFetchedLetsInLikeTheDoor() {
        val n = RuleText.personNow(person(), emptyMap(), false, at(2026, 11, 9, 23, 0))
        assertTrue(n.canEnter)
    }
    @Test fun missingRuleDenies() {
        val n = RuleText.personNow(person(listOf("gone")), rules, true, at(2026, 11, 9, 10, 0))
        assertFalse(n.canEnter); assertEquals("No access rule", n.title)
    }
    @Test fun personNotStartedSaysTheirDate() {
        val n = RuleText.personNow(person(from = "2026-12-01T00:00:00+11:00"), rules, true, at(2026, 11, 9, 10, 0))
        assertEquals("Access has not started", n.title); assertTrue(n.detail.startsWith("Starts "))
    }
    @Test fun personInactive() = assertEquals("Access revoked", RuleText.personNow(person(status = "disabled"), rules, true, at(2026, 11, 9, 10, 0)).title)

    // ---- the access-rules response

    @Test fun responseCarriesTheDefaultRule() {
        val r = GatewayApi.parseAccessRules("""{"gatewayId":12,"defaultAccessRuleId":"r1","accessRules":[{"accessRuleId":"r1"},{"accessRuleId":"r2"}]}""")
        assertEquals("r1", r.defaultRuleId); assertEquals(2, r.rules.size)
    }
    @Test fun responseWithoutDefault() = assertNull(GatewayApi.parseAccessRules("""{"defaultAccessRuleId":null,"accessRules":[]}""").defaultRuleId)
    @Test fun bareListFromOlderGateway() {
        val r = GatewayApi.parseAccessRules("""[{"accessRuleId":"r1"}]""")
        assertNull(r.defaultRuleId); assertEquals(1, r.rules.size)
    }
}
