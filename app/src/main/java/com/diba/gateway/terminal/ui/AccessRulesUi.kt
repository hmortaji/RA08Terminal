package com.diba.gateway.terminal.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.diba.gateway.terminal.core.TerminalCore
import com.diba.gateway.terminal.data.AccessRule
import com.diba.gateway.terminal.data.PersonRow
import com.diba.gateway.terminal.data.RuleText
import com.diba.gateway.terminal.data.Rules
import com.diba.gateway.terminal.device.Sounds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/*
 * Access rules in Settings: the Access rules page, the rule line on each person in Users, and a person's own page.
 * Nothing here is shown at the door; the scan result is unchanged.
 */

private val AVATARS = listOf(Color(0xFF7FD6E8), Color(0xFF9BE3C0), Color(0xFFF3CF8E), Color(0xFFC6B4F0), Color(0xFFF0A9A0))
private const val LOCK_OPEN = "M5 11h14v10H5z M8 11V7a4 4 0 0 1 7.5-2"
private const val LOCK_SHUT = "M5 11h14v10H5z M8 11V7a4 4 0 0 1 8 0v4"
/** A light purple for "Own rule": readable on the dark panel. */
private val OWN = Color(0xFFC79AF0)

/** What the access-rule screens need, read together off the main thread every two seconds. */
private class RuleData(
    val rules: Map<String, AccessRule> = emptyMap(),
    val defaultId: String = "",
    val loaded: Boolean = false,
    val loadedAt: Long = 0L,
    val counts: Map<String, Int> = emptyMap()
) {
    fun ruleIdOf(p: PersonRow): String? = p.access?.ruleIds?.firstOrNull()
    /** A rule of the person's own: one that is not the gateway's default. Unknown until the rules are fetched. */
    fun isOwn(p: PersonRow): Boolean = loaded && ruleIdOf(p)?.let { it != defaultId } == true
    /**
     * The door refuses this rule: it is not on the terminal, or it is disabled or deleted.
     * Different from no rule at all, which lets the person in at any time.
     */
    fun refuses(id: String?): Boolean = loaded && id != null && rules[id].let { it == null || !it.enabled || it.deleted }
    fun ruleName(id: String?): String = when {
        id == null -> "Always open"
        rules[id] == null -> "No access rule"
        else -> rules[id]!!.name.ifBlank { "Unnamed rule" }
    }
    /** People whose rule the door refuses, across every such rule id. */
    fun refusedCount(): Int = counts.filterKeys { it.isNotEmpty() && refuses(it) }.values.sum()
}

/** The Users filter for people whose rule the door refuses (no real rule id looks like this). */
const val REFUSED_RULES = "\u0000refused"

private fun readRuleData(core: TerminalCore) = RuleData(
    core.db.rules(), core.settings.defaultRuleId, core.settings.rulesLoadedAt > 0, core.settings.rulesLoadedAt, core.db.peoplePerRule()
)

@Composable
private fun rememberRuleData(core: TerminalCore): RuleData {
    var data by remember { mutableStateOf(RuleData()) }
    LaunchedEffect(Unit) { while (true) { data = withContext(Dispatchers.IO) { readRuleData(core) }; delay(2000) } }
    return data
}

/** The hub tile's line: the default rule and how many people have their own. */
fun accessRulesHubLine(core: TerminalCore): String {
    if (core.settings.rulesLoadedAt == 0L) return "Not fetched yet"
    val d = readRuleData(core)
    val own = d.counts.filterKeys { it.isNotEmpty() && it != d.defaultId }.values.sum()
    val default = if (d.defaultId.isBlank()) "Default always open" else "Default ${d.ruleName(d.defaultId)}"
    return "$default \u00b7 $own own ${if (own == 1) "rule" else "rules"}"
}

// ---------------------------------------------------------------- Access rules page

/** The gateway's default rule first, then every rule people on this door have as their own. [openUsers] shows a rule's people. */
@Composable
fun AccessRulesTab(core: TerminalCore, openUsers: (String) -> Unit) {
    val d = rememberRuleData(core)
    val fb = LocalFeedback.current
    val clock24 = core.settings.clock24
    val now = System.currentTimeMillis()

    if (!d.loaded) {
        Card { Txt("The access rules have not been fetched from the gateway yet. Until they are, the door lets everyone on its list in at any time.", size = 13, color = T.mute) }
    } else {
        val default = d.rules[d.defaultId]
        when {
            d.defaultId.isBlank() -> Card("Gateway default", Modifier.clip(RoundedCornerShape(14.dp)).clickable { Sounds.tap(); openUsers("") }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Txt("Always open", Modifier.weight(1f), size = 15, weight = FontWeight.SemiBold)
                    Tag("No rule set", T.mute)
                }
                Txt("No access rule is set on this gateway, so people without a rule of their own can enter at any time.", size = 12, color = T.mute)
                RuleFoot(d.counts[""] ?: 0, "everyone without an own rule") { openUsers("") }
            }
            default == null -> Card("Gateway default") {
                Txt("The default rule is not on this terminal yet. It is fetched again with the next sync.", size = 13, color = T.warn)
            }
            else -> RuleCard(default, "Gateway default", d.counts[default.id] ?: 0, "everyone without an own rule", now, clock24) { openUsers(default.id) }
        }
        // rules nobody on this door follows are left out; refused rules are counted together below
        val own = d.rules.values.filter { it.id != d.defaultId && (d.counts[it.id] ?: 0) > 0 && !d.refuses(it.id) }.sortedBy { it.name.lowercase() }
        own.forEach { r -> RuleCard(r, "Own rule", d.counts[r.id] ?: 0, null, now, clock24) { openUsers(r.id) } }
        val refused = d.refusedCount()
        if (refused > 0) Card("Not on this terminal", Modifier.clip(RoundedCornerShape(14.dp)).clickable { Sounds.tap(); openUsers(REFUSED_RULES) }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt("No access rule", Modifier.weight(1f), size = 15, weight = FontWeight.SemiBold)
                Tag("Refused", T.bad)
            }
            Txt("${if (refused == 1) "1 person has" else "$refused people have"} a rule that is disabled, deleted or not fetched yet. The door refuses them until it is back.", size = 12, color = T.mute)
            RuleFoot(refused, null) { openUsers(REFUSED_RULES) }
        }
        if (own.isEmpty() && refused == 0) Txt("Nobody on this door has a rule of their own.", size = 12, color = T.mute)
    }
    val zone = d.rules[d.defaultId]?.timezone ?: d.rules.values.firstOrNull()?.timezone
    Txt(listOfNotNull(
        zone?.let { "Times are in $it." },
        if (d.loadedAt > 0) "Rules fetched ${SimpleDateFormat("d MMM HH:mm", Locale.ENGLISH).format(Date(d.loadedAt))}." else null,
        "They are fetched again when a rule changes, after every users sync and once a day. Rules are edited in the web app."
    ).joinToString(" "), size = 11, color = T.mute)
    DButton("Fetch rules now", { core.sync.syncRules(); fb.toast("Fetching the access rules from the gateway") })
}

@Composable
private fun RuleCard(r: AccessRule, label: String, people: Int, peopleNote: String?, now: Long, clock24: Boolean, onClick: () -> Unit) {
    Card(label, Modifier.clip(RoundedCornerShape(14.dp)).clickable { Sounds.tap(); onClick() }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt(r.name.ifBlank { "Unnamed rule" }, Modifier.weight(1f), size = 15, weight = FontWeight.SemiBold, maxLines = 2)
            OpenTag(r, now)
        }
        val overrides = RuleText.upcomingOverrides(r, now).size
        Txt(RuleText.summary(r, clock24) + if (overrides > 0) " \u00b7 $overrides date override${if (overrides > 1) "s" else ""}" else "", size = 12, color = T.mute)
        RuleFoot(people, peopleNote, onClick)
    }
}

@Composable
private fun RuleFoot(people: Int, note: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Txt("$people ${if (people == 1) "person" else "people"}${note?.let { " \u00b7 $it" } ?: ""}", Modifier.weight(1f), size = 12, color = T.mute, maxLines = 2)
        Txt("View \u203a", Modifier.clip(RoundedCornerShape(8.dp)).clickable { Sounds.tap(); onClick() }.padding(horizontal = 6.dp, vertical = 4.dp),
            size = 12, color = T.brand, weight = FontWeight.SemiBold)
    }
}

@Composable
private fun OpenTag(r: AccessRule, now: Long) = when {
    !r.enabled || r.deleted -> Tag("Disabled", T.mute)
    RuleText.isOpen(r, now) -> Tag("Open now", T.ok)
    else -> Tag("Closed now", T.bad)
}

// ---------------------------------------------------------------- Users

/**
 * People on this terminal with their access rule and whether they can get in now.
 * [ruleFilter]: a rule id to list only its people ("" = people without a rule, [REFUSED_RULES] = people whose rule
 * the door refuses), set from the Access rules page.
 */
@Composable
fun UsersTab(core: TerminalCore, ruleFilter: String?, setRuleFilter: (String?) -> Unit, openPerson: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("all") }
    var list by remember { mutableStateOf(emptyList<PersonRow>()) }
    var withPhoto by remember { mutableStateOf(emptySet<String>()) }
    val info by core.sync.info.collectAsState()
    val fb = LocalFeedback.current
    val d = rememberRuleData(core)
    val clock24 = core.settings.clock24
    LaunchedEffect(query) {
        while (true) {
            withContext(Dispatchers.IO) {
                val l = core.db.people(query)
                list = l; withPhoto = l.filter { core.photos.hasPerson(it.personId) }.map { it.personId }.toSet()
            }
            delay(2000)
        }
    }
    val now = System.currentTimeMillis()
    val shown = list.filter { p ->
        val access = p.access ?: return@filter filter == "all" && ruleFilter == null
        val id = d.ruleIdOf(p)
        (ruleFilter == null || (if (ruleFilter == REFUSED_RULES) d.refuses(id) else (id ?: "") == ruleFilter)) && when (filter) {
            "own" -> d.isOwn(p)
            "closed" -> !RuleText.personNow(access, d.rules, d.loaded, now, clock24).canEnter
            else -> true
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Stat("${info.enrolled}", "Enrolled faces", Modifier.weight(1f))
        Stat("${info.problems}", "Need a new photo", Modifier.weight(1f), if (info.problems > 0) T.warn else T.fg)
    }
    Field("", query, { query = it }, hint = "Search by name")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("all" to "All", "own" to "Own rule", "closed" to "Can't enter now").forEach { (k, l) -> Chip(l, filter == k) { filter = k } }
    }
    if (ruleFilter != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt("Showing: ", size = 12, color = T.mute)
            Txt(when (ruleFilter) { "" -> "Always open (no rule)"; REFUSED_RULES -> "No access rule"; else -> d.ruleName(ruleFilter) }, Modifier.weight(1f, fill = false), size = 12, weight = FontWeight.SemiBold, maxLines = 1)
            Txt("Clear \u2715", Modifier.clip(RoundedCornerShape(8.dp)).clickable { Sounds.tap(); setRuleFilter(null) }.padding(horizontal = 6.dp, vertical = 4.dp),
                size = 12, color = T.brand, weight = FontWeight.SemiBold)
        }
    }
    Card {
        when {
            list.isEmpty() -> Txt(if (core.settings.isConfigured) "No people yet. They appear after the first sync." else "Set the Gateway ID on the Connection tab to load people.", size = 13, color = T.mute)
            shown.isEmpty() -> Txt("No people match.", size = 13, color = T.mute)
        }
        shown.forEachIndexed { i, p ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(T.line))
            PersonListRow(core, p, p.personId in withPhoto, d, now, clock24) { openPerson(p.personId) }
        }
    }
    Txt("Each person shows the access rule they follow on this door and whether it lets them in now. Tap a person for their hours.", size = 11, color = T.mute)
    DButton("Enrol all again", {
        fb.ask("Enrol every face again?", "Every stored face is deleted and made again from its photo. People are not recognised until their photo has been enrolled again, which can take a few minutes.", "Enrol all again") {
            core.reenrolAll(); fb.toast("Enrolling all faces again")
        }
    })
}

@Composable
private fun PersonListRow(core: TerminalCore, p: PersonRow, hasPhoto: Boolean, d: RuleData, now: Long, clock24: Boolean, onClick: () -> Unit) {
    val pn = p.access?.let { RuleText.personNow(it, d.rules, d.loaded, now, clock24) }
    val line = when {
        pn == null -> p.detail
        !d.loaded -> "Rules not fetched yet"
        else -> {
            val ruleId = d.ruleIdOf(p)
            val state = if (pn.canEnter) "open" else if (pn.title == "Cannot enter now") "closed" else pn.title.lowercase()
            when {
                d.refuses(ruleId) -> "No access rule \u00b7 refused"
                // the person's own dates can still refuse them; otherwise no rule means any time
                ruleId == null -> if (pn.canEnter) "Always open \u00b7 no rule set" else "Always open \u00b7 $state"
                else -> "${d.ruleName(ruleId)} \u00b7 $state"
            }
        }
    }
    val lineColor = when { d.refuses(d.ruleIdOf(p)) -> T.bad; d.isOwn(p) -> OWN; else -> T.mute }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { Sounds.tap(); onClick() }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PersonAvatar(core, p, hasPhoto, 38.dp)
        Column(Modifier.weight(1f)) {
            Txt(p.name, size = 14, weight = FontWeight.SemiBold, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pn != null && d.loaded) Box(Modifier.padding(end = 6.dp).size(7.dp).clip(CircleShape).background(if (pn.canEnter) T.ok else T.bad))
                Txt(line, size = 12, color = lineColor, maxLines = 1)
            }
            // a photo problem stays visible: it is why the person is not recognised at all
            if (p.status != "enrolled") Txt(p.detail, size = 12, color = T.warn, maxLines = 1)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StatusTag(p.status)
            if (d.isOwn(p)) Tag("Own rule", OWN)
        }
    }
}

@Composable
private fun StatusTag(status: String) = when (status) {
    "enrolled" -> Tag("Enrolled", T.ok); "rejected" -> Tag("Rejected", T.bad); "pending" -> Tag("Pending", T.warn); else -> Tag("No photo", T.mute)
}

@Composable
private fun PersonAvatar(core: TerminalCore, p: PersonRow, hasPhoto: Boolean, size: Dp) {
    // the person's photo; their initials until it has been downloaded
    StoredPicture(core.photos, { core.photos.personFile(p.personId) }, p.personId + hasPhoto, 160, Modifier.size(size).clip(CircleShape)) {
        Box(Modifier.fillMaxSize().background(AVATARS[Math.abs(p.name.hashCode()) % AVATARS.size]), contentAlignment = Alignment.Center) {
            Txt(p.name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() },
                size = if (size > 44.dp) 18 else 13, color = T.onBrand, weight = FontWeight.Bold)
        }
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier, color: Color = T.fg) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(T.bg).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Txt(value, size = 22, color = color, mono = true); Txt(label, size = 12, color = T.mute)
    }
}

// ---------------------------------------------------------------- Person

/** One person: whether they can get in now, their rule and its hours for the week, and their access period. */
@Composable
fun PersonTab(core: TerminalCore, personId: String) {
    var row by remember { mutableStateOf<PersonRow?>(null) }
    var hasPhoto by remember { mutableStateOf(false) }
    var gone by remember { mutableStateOf(false) }
    val d = rememberRuleData(core)
    val clock24 = core.settings.clock24
    LaunchedEffect(personId) {
        while (true) {
            withContext(Dispatchers.IO) {
                val r = core.db.personRow(personId)
                gone = r == null; if (r != null) { row = r; hasPhoto = core.photos.hasPerson(personId) }
            }
            delay(2000)
        }
    }
    val p = row
    if (p == null) {
        Card { Txt(if (gone) "This person is no longer on this terminal." else "Loading\u2026", size = 13, color = T.mute) }
        return
    }
    val access = p.access ?: return
    val now = System.currentTimeMillis()
    val pn = RuleText.personNow(access, d.rules, d.loaded, now, clock24)
    val ruleId = d.ruleIdOf(p)
    val rule = ruleId?.let { d.rules[it] }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        PersonAvatar(core, p, hasPhoto, 56.dp)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Txt(p.name, size = 18, weight = FontWeight.Bold, maxLines = 2)
            StatusTag(p.status)
        }
    }

    val accent = if (pn.canEnter) T.ok else T.bad
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.12f)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LineIcon(if (pn.canEnter) LOCK_OPEN else LOCK_SHUT, accent, 24.dp)
        Column { Txt(pn.title, size = 15, weight = FontWeight.SemiBold, color = accent); Txt(pn.detail, size = 12, color = T.mute) }
    }

    Card("Access rule") {
        when {
            !d.loaded -> Txt("The access rules have not been fetched yet. Until they are, the door lets this person in at any time.", size = 13, color = T.mute)
            ruleId == null -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Txt("Always open", Modifier.weight(1f), size = 15, weight = FontWeight.SemiBold)
                    Tag("Gateway default", T.mute)
                }
                Txt("No access rule is set for this person or the gateway, so the door lets them in at any time.", size = 12, color = T.mute)
            }
            rule == null -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Txt("No access rule", Modifier.weight(1f), size = 15, weight = FontWeight.SemiBold, color = T.bad)
                    if (d.isOwn(p)) Tag("Own rule", OWN) else Tag("Gateway default", T.mute)
                }
                Txt("Their rule is disabled, deleted or not on this terminal yet. The door refuses this person until it is enabled again or they get another rule.", size = 12, color = T.mute)
            }
            else -> {
                val own = d.isOwn(p)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Txt(rule.name.ifBlank { "Unnamed rule" }, Modifier.weight(1f), size = 15, weight = FontWeight.SemiBold, maxLines = 2)
                    if (own) Tag("Own rule", OWN) else Tag("Gateway default", T.mute)
                }
                if (own) Txt(if (d.defaultId.isBlank()) "Replaces the gateway default, which is always open (no rule set), on this door."
                    else "Replaces the gateway default, ${d.ruleName(d.defaultId)}, on this door.", size = 12, color = T.mute)
                if (!rule.enabled || rule.deleted) Txt("This rule is disabled, so the door does not let this person in.", size = 12, color = T.warn)
                WeekHours(rule, now, clock24)
                val ruleWindow = listOfNotNull(rule.activeFrom?.let { "from ${RuleText.date(it)}" }, rule.activeTo?.let { "until ${RuleText.date(it)}" })
                if (ruleWindow.isNotEmpty()) Kv(listOf("Rule active" to ruleWindow.joinToString(" ")))
                val overrides = RuleText.upcomingOverrides(rule, now).take(5)
                if (overrides.isNotEmpty()) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(T.line))
                    Txt("DATE OVERRIDES", size = 11, color = T.mute, weight = FontWeight.Bold, spacing = 1.2f)
                    overrides.forEach { (date, open) ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Txt(date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)), Modifier.weight(1f), size = 13, mono = true)
                            if (open) Tag("Open all day", T.ok) else Tag("Closed all day", T.bad)
                        }
                    }
                }
            }
        }
    }

    Card("Access period") {
        val from = access.validFrom?.let(Rules::parseInstant); val to = access.validTo?.let(Rules::parseInstant)
        Kv(listOfNotNull(
            "Valid" to when {
                from == null && to == null -> "No end date"
                from == null -> "Until ${RuleText.date(to!!)}"
                to == null -> "From ${RuleText.date(from)}"
                else -> "${RuleText.date(from)} \u2013 ${RuleText.date(to)}"
            },
            if (!access.status.equals("active", true)) "Status" to "Not active" else null
        ))
    }
    if (p.status != "enrolled") Txt("${p.detail}. This person is not recognised until a photo of them is enrolled.", size = 12, color = T.warn)
    Txt("Times are in ${rule?.timezone ?: java.util.TimeZone.getDefault().id}. Change this person's rule in the web app, under Users \u2192 Gateways.", size = 11, color = T.mute)
}

/** Mon to Sun with each day's hours; today, in the rule's time zone, stands out. */
@Composable
private fun WeekHours(r: AccessRule, now: Long, clock24: Boolean) {
    val today = Instant.ofEpochMilli(now).atZone(RuleText.zone(r)).dayOfWeek
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        DayOfWeek.values().forEach { day ->
            val h = RuleText.hours(r, day, clock24); val isToday = day == today
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(RuleText.dayName(day), Modifier.width(48.dp), size = 13, mono = true, color = if (isToday) T.brand else T.mute, weight = if (isToday) FontWeight.Bold else FontWeight.Normal)
                Txt(h + if (isToday) "  \u00b7 today" else "", size = 13, mono = h != "Closed" && h != "Any time",
                    color = if (isToday) T.brand else if (h == "Closed") T.mute else T.fg, weight = if (isToday) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}
