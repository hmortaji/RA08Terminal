package com.diba.gateway.terminal.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * How Settings describes an access rule: its hours, whether it is open now and when that changes.
 * Pure logic, no Android calls. Times are in the rule's own time zone, as [Rules.check] reads them.
 */
object RuleText {
    private val DAY_NAMES = DayOfWeek.values().associateWith { it.name.take(1) + it.name.substring(1, 3).lowercase() }

    fun dayName(d: DayOfWeek): String = DAY_NAMES.getValue(d)

    fun zone(r: AccessRule): ZoneId = try { ZoneId.of(r.timezone) } catch (e: Exception) { ZoneId.of("UTC") }

    fun time(t: LocalTime, clock24: Boolean): String =
        t.format(DateTimeFormatter.ofPattern(if (clock24) "HH:mm" else "h:mm a", Locale.ENGLISH))

    /** One day's hours: "08:00–17:00", "Closed", or "Any time" for a rule without a weekly schedule. */
    fun hours(r: AccessRule, day: DayOfWeek, clock24: Boolean = true): String {
        val weekly = r.weekly ?: return "Any time"
        val (start, end) = weekly[day] ?: return "Closed"
        return "${time(start, clock24)}\u2013${time(end, clock24)}"
    }

    /**
     * The week in one line: runs of days with the same hours, e.g. "Mon–Fri 08:00–17:00 · Sat 09:00–12:00".
     * "Any time" without a schedule, "Closed every day" with an empty one.
     */
    fun summary(r: AccessRule, clock24: Boolean = true): String {
        if (r.weekly == null) return "Any time"
        val days = DayOfWeek.values().toList()
        val parts = ArrayList<String>()
        var i = 0
        while (i < days.size) {
            val h = hours(r, days[i], clock24)
            var j = i
            while (j + 1 < days.size && hours(r, days[j + 1], clock24) == h) j++
            if (h != "Closed") {
                val span = when (j - i) { 0 -> dayName(days[i]); 1 -> "${dayName(days[i])}, ${dayName(days[j])}"; else -> "${dayName(days[i])}\u2013${dayName(days[j])}" }
                parts.add("$span $h")
            }
            i = j + 1
        }
        return if (parts.isEmpty()) "Closed every day" else parts.joinToString(" \u00b7 ")
    }

    /** True when the rule lets people in at [nowMs], exactly as the door decides. */
    fun isOpen(r: AccessRule, nowMs: Long): Boolean = Rules.check(r, nowMs) == Rules.Verdict.ALLOWED

    /**
     * While the rule is open: when today's window closes ("17:00", "end of day" for an override that opens the whole day,
     * "tomorrow 06:00" for a window past midnight). Null when it is open at any time, or closed now.
     */
    fun closes(r: AccessRule, nowMs: Long, clock24: Boolean = true): String? {
        if (!isOpen(r, nowMs)) return null
        val local = Instant.ofEpochMilli(nowMs).atZone(zone(r))
        override(r, local.toLocalDate())?.let { return if (it) "end of day" else null }
        val (start, end) = r.weekly?.get(local.dayOfWeek) ?: return null
        val t = local.toLocalTime().truncatedTo(ChronoUnit.MINUTES)
        return if (start <= end || t <= end) time(end, clock24) else "tomorrow ${time(end, clock24)}"
    }

    /**
     * While the rule is closed: when it next lets people in, within a week: "today 18:00", "tomorrow 08:00", "Sat 08:00",
     * or a date ("12 Jan") for a rule that has not started yet. Null when nothing opens in the next 7 days.
     */
    fun nextOpen(r: AccessRule, nowMs: Long, clock24: Boolean = true): String? {
        if (!r.enabled || r.deleted) return null
        r.activeTo?.let { if (nowMs > it) return null }
        val zone = zone(r)
        r.activeFrom?.let { if (nowMs < it) return Instant.ofEpochMilli(it).atZone(zone).format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)) }
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val nowT = now.toLocalTime().truncatedTo(ChronoUnit.MINUTES)
        for (i in 0..7) {
            val date = now.toLocalDate().plusDays(i.toLong())
            val opensAt: LocalTime? = when (override(r, date)) {
                true -> if (i == 0) null else LocalTime.MIDNIGHT
                false -> null
                null -> if (r.weekly == null) (if (i == 0) null else LocalTime.MIDNIGHT)
                        else r.weekly[date.dayOfWeek]?.first?.takeIf { i > 0 || it > nowT }
            }
            if (opensAt != null) {
                val at = ZonedDateTime.of(date, opensAt, zone).toInstant().toEpochMilli()
                r.activeTo?.let { if (at > it) return null }
                val day = when (i) { 0 -> "today"; 1 -> "tomorrow"; else -> dayName(date.dayOfWeek) }
                return "$day ${time(opensAt, clock24)}"
            }
        }
        return null
    }

    /** Whether a person can get in now, as the door would decide, with a line saying until when or why not. */
    data class PersonNow(val canEnter: Boolean, val title: String, val detail: String)

    /**
     * [rulesLoaded] false: the terminal has never fetched the rules, so the door ignores them (see TerminalCore).
     * The person's rule is the first of [PersonAccess.ruleIds]; the gateway sends one per person.
     */
    fun personNow(p: PersonAccess, rules: Map<String, AccessRule>, rulesLoaded: Boolean, nowMs: Long, clock24: Boolean = true): PersonNow {
        val access = if (rulesLoaded) p else p.copy(ruleIds = emptyList())
        val rule = access.ruleIds.firstOrNull()?.let { rules[it] }
        return when (Rules.check(access, rules, nowMs)) {
            Rules.Verdict.ALLOWED -> PersonNow(true, "Can enter now", when {
                !rulesLoaded -> "Any time until the access rules are fetched"
                rule == null -> "Any time \u00b7 no access rule on this door"
                else -> closes(rule, nowMs, clock24)?.let { if (it.startsWith("tomorrow") || it == "end of day") "Until $it" else "Until $it today" } ?: "Any time"
            })
            Rules.Verdict.OUTSIDE_HOURS -> PersonNow(false, "Cannot enter now",
                rule?.let { nextOpen(it, nowMs, clock24) }?.let { "Outside their hours \u00b7 next: $it" } ?: "Outside their hours \u00b7 no open hours in the next 7 days")
            Rules.Verdict.NOT_YET_VALID -> {
                // the person's own start date, else the rule's
                val starts = p.validFrom?.let(Rules::parseInstant)?.takeIf { it > nowMs } ?: rule?.activeFrom?.takeIf { it > nowMs }
                PersonNow(false, "Access has not started", starts?.let { "Starts ${date(it)}" } ?: "Their access period has not started")
            }
            Rules.Verdict.EXPIRED -> {
                val ended = p.validTo?.let(Rules::parseInstant)?.takeIf { it < nowMs } ?: rule?.activeTo?.takeIf { it < nowMs }
                PersonNow(false, "Access has ended", ended?.let { "Ended ${date(it)}" } ?: "Their access period is over")
            }
            Rules.Verdict.NO_RULE -> PersonNow(false, "No access rule", "Their rule is disabled, deleted or not on this terminal yet")
            Rules.Verdict.INACTIVE -> PersonNow(false, "Access revoked", "Disabled or revoked on the gateway")
        }
    }

    /** A date in the terminal's own time zone, e.g. "31 Mar 2027". */
    fun date(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(ms).atZone(zone).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))

    /** Date overrides from today on, soonest first: (date, open all day). */
    fun upcomingOverrides(r: AccessRule, nowMs: Long): List<Pair<LocalDate, Boolean>> {
        val zone = zone(r)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return r.dateOverrides.map { Instant.ofEpochMilli(it.first).atZone(zone).toLocalDate() to it.second }
            .filter { !it.first.isBefore(today) }.sortedBy { it.first }
    }

    private fun override(r: AccessRule, date: LocalDate): Boolean? {
        val zone = zone(r)
        return r.dateOverrides.firstOrNull { Instant.ofEpochMilli(it.first).atZone(zone).toLocalDate() == date }?.second
    }
}
