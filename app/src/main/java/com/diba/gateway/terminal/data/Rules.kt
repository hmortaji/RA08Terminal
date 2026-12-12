package com.diba.gateway.terminal.data

import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Decides whether a person may open the door right now. Pure logic, no Android calls. */
object Rules {
    /** NO_RULE: the person's access rule is missing on the terminal, disabled or deleted. */
    enum class Verdict { ALLOWED, INACTIVE, NOT_YET_VALID, EXPIRED, OUTSIDE_HOURS, NO_RULE }

    /**
     * Reads one rule as GET /api/gateway/edge/access-rules sends it:
     * { accessRuleId, name, enabled, deleted, activeFromUtc, activeToUtc, timezone,
     *   weeklySchedule: [{ day: 1 (Mon)..7 (Sun), start: "HH:mm", end: "HH:mm" }] or null (any time),
     *   dateOverrides: [{ date, allow }] }
     * A day missing from weeklySchedule is closed.
     */
    fun parseRule(o: JSONObject): AccessRule {
        val id = o.optString("accessRuleId").ifBlank { o.optString("id") }
        require(id.isNotBlank()) { "rule has no accessRuleId" }
        val weekly: Map<DayOfWeek, Pair<LocalTime, LocalTime>>? = o.optJSONArray("weeklySchedule")?.let { a ->
            HashMap<DayOfWeek, Pair<LocalTime, LocalTime>>().also { m ->
                for (i in 0 until a.length()) {
                    val d = a.optJSONObject(i) ?: continue
                    val day = d.optInt("day", 0).takeIf { it in 1..7 }?.let(DayOfWeek::of) ?: continue
                    m[day] = LocalTime.parse(d.getString("start")) to LocalTime.parse(d.getString("end"))
                }
            }
        }
        val overrides = ArrayList<Pair<Long, Boolean>>()
        o.optJSONArray("dateOverrides")?.let { a ->
            for (i in 0 until a.length()) {
                val d = a.optJSONObject(i) ?: continue
                val at = parseInstant(d.optString("date")) ?: continue
                overrides.add(at to d.optBoolean("allow", false))
            }
        }
        return AccessRule(
            id, o.optString("name"), o.optBoolean("enabled", true), o.optBoolean("deleted", false),
            str(o, "activeFromUtc")?.let(::parseInstant), str(o, "activeToUtc")?.let(::parseInstant),
            str(o, "timezone") ?: "UTC", weekly, overrides
        )
    }

    /**
     * A person with no rule id is allowed at any time (the gateway has no rule for them).
     * A rule id the terminal does not hold, or a disabled or deleted rule, denies.
     */
    fun check(p: PersonAccess, rules: Map<String, AccessRule>, nowMs: Long): Verdict {
        if (!p.status.equals("active", ignoreCase = true)) return Verdict.INACTIVE
        p.validFrom?.let { s -> parseInstant(s)?.let { if (nowMs < it) return Verdict.NOT_YET_VALID } }
        p.validTo?.let { s -> parseInstant(s)?.let { if (nowMs > it) return Verdict.EXPIRED } }
        if (p.ruleIds.isEmpty()) return Verdict.ALLOWED
        val verdicts = p.ruleIds.map { id -> rules[id]?.let { check(it, nowMs) } ?: Verdict.NO_RULE }
        if (Verdict.ALLOWED in verdicts) return Verdict.ALLOWED
        // the most telling reason: hours, then dates, then a missing rule
        return listOf(Verdict.OUTSIDE_HOURS, Verdict.NOT_YET_VALID, Verdict.EXPIRED).firstOrNull { it in verdicts } ?: Verdict.NO_RULE
    }

    fun check(r: AccessRule, nowMs: Long): Verdict {
        if (!r.enabled || r.deleted) return Verdict.NO_RULE
        r.activeFrom?.let { if (nowMs < it) return Verdict.NOT_YET_VALID }
        r.activeTo?.let { if (nowMs > it) return Verdict.EXPIRED }
        val zone = try { ZoneId.of(r.timezone) } catch (e: Exception) { ZoneId.of("UTC") }
        val local = Instant.ofEpochMilli(nowMs).atZone(zone)
        val today: LocalDate = local.toLocalDate()
        r.dateOverrides.firstOrNull { Instant.ofEpochMilli(it.first).atZone(zone).toLocalDate() == today }?.let {
            return if (it.second) Verdict.ALLOWED else Verdict.OUTSIDE_HOURS
        }
        val weekly = r.weekly ?: return Verdict.ALLOWED
        // minutes only, as the access unit compares them: a window ending 21:00 still opens at 21:00:59
        val t = local.toLocalTime().truncatedTo(ChronoUnit.MINUTES)
        weekly[local.dayOfWeek]?.let { (start, end) ->
            val open = if (start <= end) t >= start && t <= end else t >= start || t <= end
            if (open) return Verdict.ALLOWED
        }
        return Verdict.OUTSIDE_HOURS
    }

    private fun str(o: JSONObject, k: String): String? = if (o.has(k) && !o.isNull(k)) o.optString(k).takeIf { it.isNotBlank() } else null

    /** ISO instants with Z or an offset ("2026-08-31T00:00:00+00:00"). Null when unreadable. */
    fun parseInstant(s: String): Long? = try { Instant.parse(s).toEpochMilli() } catch (e: Exception) {
        try { OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (e2: Exception) { null }
    }
}
