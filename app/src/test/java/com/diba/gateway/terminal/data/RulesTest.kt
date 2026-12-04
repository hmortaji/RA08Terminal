package com.diba.gateway.terminal.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RulesTest {
    private val zone = ZoneId.of("Asia/Dubai")
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int) = LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()
    private fun rule(json: String) = Rules.parseRule(JSONObject(json))
    private val office = rule("""{"ruleId":"r1","days":["MON","TUE","WED","THU","FRI"],"from":"07:00","to":"19:00","timezone":"Asia/Dubai"}""")
    private val night = rule("""{"ruleId":"n1","days":["FRI"],"from":"22:00","to":"06:00","timezone":"Asia/Dubai"}""")
    private fun person(status: String = "active", from: String? = null, to: String? = null, rules: List<String> = listOf("r1")) =
        PersonAccess("p1", "Jane", status, from, to, rules)

    // 2026-11-09 is a Monday, 2026-11-08 a Sunday
    @Test fun allowedInsideOfficeHours() = assertEquals(Rules.Verdict.ALLOWED, Rules.check(person(), mapOf("r1" to office), at(2026, 11, 9, 8, 15)))
    @Test fun deniedAfterHours() = assertEquals(Rules.Verdict.OUTSIDE_HOURS, Rules.check(person(), mapOf("r1" to office), at(2026, 11, 9, 19, 30)))
    @Test fun deniedOnSunday() = assertEquals(Rules.Verdict.OUTSIDE_HOURS, Rules.check(person(), mapOf("r1" to office), at(2026, 11, 8, 10, 0)))
    @Test fun noRulesMeansAlways() = assertEquals(Rules.Verdict.ALLOWED, Rules.check(person(rules = emptyList()), emptyMap(), at(2026, 11, 8, 3, 0)))
    @Test fun inactiveIsDenied() = assertEquals(Rules.Verdict.INACTIVE, Rules.check(person("suspended"), mapOf("r1" to office), at(2026, 11, 9, 8, 0)))
    @Test fun expiredIsDenied() = assertEquals(Rules.Verdict.EXPIRED, Rules.check(person(to = "2026-11-01T00:00:00Z"), mapOf("r1" to office), at(2026, 11, 9, 8, 0)))
    @Test fun notYetValid() = assertEquals(Rules.Verdict.NOT_YET_VALID, Rules.check(person(from = "2026-12-01T00:00:00Z"), mapOf("r1" to office), at(2026, 11, 9, 8, 0)))
    @Test fun overnightStartsOnRuleDay() = assertEquals(Rules.Verdict.ALLOWED, Rules.check(person(rules = listOf("n1")), mapOf("n1" to night), at(2026, 11, 13, 23, 0)))
    @Test fun overnightContinuesPastMidnight() = assertEquals(Rules.Verdict.ALLOWED, Rules.check(person(rules = listOf("n1")), mapOf("n1" to night), at(2026, 11, 14, 5, 0)))
    @Test fun overnightEndsAtSix() = assertEquals(Rules.Verdict.OUTSIDE_HOURS, Rules.check(person(rules = listOf("n1")), mapOf("n1" to night), at(2026, 11, 14, 7, 0)))
    @Test fun anyOfSeveralRulesIsEnough() = assertEquals(Rules.Verdict.ALLOWED, Rules.check(person(rules = listOf("r1", "n1")), mapOf("r1" to office, "n1" to night), at(2026, 11, 13, 23, 30)))
}
