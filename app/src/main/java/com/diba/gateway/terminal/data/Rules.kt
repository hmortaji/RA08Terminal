package com.diba.gateway.terminal.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** Decides whether a person may open the door right now. Pure logic, no Android calls. */
object Rules {
    enum class Verdict { ALLOWED, INACTIVE, NOT_YET_VALID, EXPIRED, OUTSIDE_HOURS }

    private val DAYS = mapOf(
        "MON" to DayOfWeek.MONDAY, "TUE" to DayOfWeek.TUESDAY, "WED" to DayOfWeek.WEDNESDAY, "THU" to DayOfWeek.THURSDAY,
        "FRI" to DayOfWeek.FRIDAY, "SAT" to DayOfWeek.SATURDAY, "SUN" to DayOfWeek.SUNDAY
    )

    fun parseRule(o: JSONObject): Rule {
        val days = HashSet<DayOfWeek>()
        val arr = o.optJSONArray("days") ?: JSONArray()
        for (k in 0 until arr.length()) DAYS[arr.getString(k).uppercase().take(3)]?.let(days::add)
        return Rule(
            o.getString("ruleId"), days,
            LocalTime.parse(o.optString("from", "00:00")), LocalTime.parse(o.optString("to", "23:59")),
            o.optString("timezone", "UTC")
        )
    }

    /** A person with no rules is allowed at any time. A window whose end is before its start runs past midnight. */
    fun check(p: PersonAccess, rules: Map<String, Rule>, nowMs: Long): Verdict {
        if (!p.status.equals("active", ignoreCase = true)) return Verdict.INACTIVE
        p.validFrom?.let { if (nowMs < parseInstant(it)) return Verdict.NOT_YET_VALID }
        p.validTo?.let { if (nowMs > parseInstant(it)) return Verdict.EXPIRED }
        val applicable = p.ruleIds.mapNotNull { rules[it] }
        if (applicable.isEmpty()) return Verdict.ALLOWED
        return if (applicable.any { matches(it, nowMs) }) Verdict.ALLOWED else Verdict.OUTSIDE_HOURS
    }

    fun matches(r: Rule, nowMs: Long): Boolean {
        val zone = try { ZoneId.of(r.timezone) } catch (e: Exception) { ZoneId.of("UTC") }
        val t = Instant.ofEpochMilli(nowMs).atZone(zone)
        val time = t.toLocalTime()
        return if (r.from <= r.to) {
            t.dayOfWeek in r.days && time >= r.from && time <= r.to
        } else {
            // overnight window: the part after midnight belongs to the previous day's rule
            (t.dayOfWeek in r.days && time >= r.from) || (t.dayOfWeek.minus(1) in r.days && time <= r.to)
        }
    }

    private fun parseInstant(s: String): Long = try { Instant.parse(s).toEpochMilli() } catch (e: Exception) { 0L }
}
