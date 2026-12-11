package com.diba.gateway.terminal.ui

import com.diba.gateway.terminal.device.Sounds
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.border
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedContent
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.diba.gateway.terminal.MainActivity
import com.diba.gateway.terminal.core.TerminalCore
import com.diba.gateway.terminal.data.LinkState
import com.diba.gateway.terminal.net.IotLink
import com.diba.gateway.terminal.data.LogRow
import com.diba.gateway.terminal.data.PersonRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SECTIONS = listOf(
    "conn" to "Connection", "users" to "Users", "logs" to "Logs", "door" to "Door", "recog" to "Recognition", "disp" to "Display", "gen" to "General", "sys" to "System"
)
private const val CHEVRON = "M9 6l6 6-6 6"
private const val BACK = "M15 6l-6 6 6 6"

/** Settings home is a grid of tiles. Each tile opens one section, and the back arrow returns to the grid. */
@Composable
fun SettingsScreen(core: TerminalCore, startSection: String? = null, onClose: () -> Unit) {
    var section by rememberSaveable { mutableStateOf(startSection) }
    val fb = remember { Feedback() }
    BackHandler(enabled = section != null && !fb.changePin) { section = null }

    CompositionLocalProvider(LocalFeedback provides fb) { Box(Modifier.fillMaxSize().background(T.bg)) {
        Column(Modifier.align(Alignment.TopCenter).widthIn(max = 620.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                    if (section == null) {
                        DibaMark(Modifier.size(width = 22.dp, height = 29.dp)); Txt("Settings", size = 19, weight = FontWeight.Bold)
                    } else {
                        Box(Modifier.offset(x = (-10).dp).size(44.dp).clip(RoundedCornerShape(12.dp)).clickable { Sounds.tap(); section = null }, contentAlignment = Alignment.Center) {
                            LineIcon(BACK, T.fg, 22.dp)
                        }
                        Txt(SECTIONS.first { it.first == section }.second, Modifier.offset(x = (-10).dp), size = 19, weight = FontWeight.Bold)
                    }
                }
                DButton("Close", onClose, small = true)
            }
            AnimatedContent(
                targetState = section, modifier = Modifier.weight(1f),
                transitionSpec = {
                    if (targetState != null) (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { it / 14 }) togetherWith fadeOut(tween(120))
                    else (fadeIn(tween(220)) + scaleIn(tween(220), initialScale = 0.97f)) togetherWith fadeOut(tween(100))
                }, label = "settings"
            ) { sec ->
                if (sec == null) Hub(core) { section = it }
                else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (sec) {
                        "conn" -> ConnectionTab(core)
                        "users" -> UsersTab(core)
                        "logs" -> LogsTab(core)
                        "door" -> DoorTab(core)
                        "recog" -> RecognitionTab(core)
                        "disp" -> DisplayTab(core)
                        "gen" -> GeneralTab(core)
                        else -> SystemTab(core)
                    }
                }
            }
        }
        FeedbackLayer(fb)
        if (fb.changePin) {
            BackHandler { fb.changePin = false }
            NewPinScreen(onSave = { core.settings.pin = it; fb.changePin = false; fb.toast("PIN changed") }, onCancel = { fb.changePin = false })
        }
    } }
}

@Composable
private fun Hub(core: TerminalCore, open: (String) -> Unit) {
    val s = core.settings
    val link by core.link.collectAsState(); val latency by core.latency.collectAsState()
    val info by core.sync.info.collectAsState()
    var last by remember { mutableStateOf<LogRow?>(null) }
    LaunchedEffect(Unit) { while (true) { last = withContext(Dispatchers.IO) { core.db.logs("all", 1).firstOrNull() }; delay(2000) } }
    val sys = remember { core.device.system(core.engine.licensed, core.engine.version) }
    val zone = remember { Storage.offset(java.util.TimeZone.getDefault()) }

    val tiles = listOf(
        Triple("users", "Users", "${info.enrolled} faces \u00b7 ${info.problems} need a photo"),
        Triple("logs", "Logs", last?.let { "Last: ${it.title} \u00b7 ${fmt(it.ts, "HH:mm")}" } ?: "Nothing logged yet"),
        Triple("door", "Door", "Relay open for ${s.relaySeconds} s"),
        Triple("recog", "Recognition", "Strictness ${s.matchThreshold} \u00b7 live check ${if (s.liveness) "on" else "off"}"),
        Triple("disp", "Display", "Screensaver after ${s.saverSeconds} s"),
        Triple("gen", "General", "${sys.model.take(14)} \u00b7 app ${sys.appVersion} \u00b7 logs ${s.logRetentionDays} days")
    )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cols = if (maxWidth > 520.dp) 3 else 2
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // connection is the one people open most, so it gets a full-width tile with the live link state
            HubTile(Svg.TABS["conn"] ?: "", "Connection", if (s.gatewayId.isBlank()) "Not set up" else s.gatewayId, wide = true, mono = s.gatewayId.isNotBlank(),
                trailing = { ConnPill(link, latency) }) { open("conn") }
            tiles.chunked(cols).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { (key, title, sub) -> HubTile(Svg.TABS[key] ?: "", title, sub, Modifier.weight(1f)) { open(key) } }
                    repeat(cols - row.size) { Box(Modifier.weight(1f)) }
                }
            }
            HubTile(Svg.TABS["sys"] ?: "", "System", "$zone \u00b7 ${if (s.clock24) "24-hour" else "12-hour"} clock \u00b7 storage, recovery", wide = true) { open("sys") }
        }
    }
}

@Composable
private fun HubTile(icon: String, title: String, sub: String, modifier: Modifier = Modifier, wide: Boolean = false, mono: Boolean = false,
                    trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val iconBox: @Composable () -> Unit = {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(T.brand.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { LineIcon(icon, T.brand, 22.dp) }
    }
    if (wide) {
        Row(modifier.fillMaxWidth().clip(shape).background(T.bg2).border(1.dp, T.line, shape).clickable { Sounds.tap(); onClick() }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            iconBox()
            Column(Modifier.weight(1f)) { Txt(title, size = 15, weight = FontWeight.Bold); Txt(sub, size = 12, color = T.mute, mono = mono, maxLines = 1) }
            trailing?.invoke()
            LineIcon(CHEVRON, T.mute, 18.dp)
        }
    } else {
        Box(modifier.heightIn(min = 118.dp).clip(shape).background(T.bg2).border(1.dp, T.line, shape).clickable { Sounds.tap(); onClick() }.padding(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                iconBox()
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Txt(title, size = 15, weight = FontWeight.Bold); Txt(sub, size = 12, color = T.mute) }
            }
            Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-2).dp)) { LineIcon(CHEVRON, T.mute, 18.dp) }
        }
    }
}

private fun fmt(ts: Long, pattern: String) = SimpleDateFormat(pattern, Locale.ENGLISH).format(Date(ts))

@Composable
private fun ConnectionTab(core: TerminalCore) {
    val s = core.settings
    val fb = LocalFeedback.current
    var gw by remember { mutableStateOf(s.gatewayId) }
    var url by remember { mutableStateOf(s.serverUrl) }
    var serial by remember { mutableStateOf(s.deviceSerial) }
    var msg by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val link by core.link.collectAsState(); val latency by core.latency.collectAsState()
    val info by core.sync.info.collectAsState(); val problem by core.sync.message.collectAsState()
    val cloud by core.iot.state.collectAsState(); val cloudDetail by core.iot.detail.collectAsState()
    LaunchedEffect(Unit) {
        var known = s.serverUrl
        while (true) {
            withContext(Dispatchers.IO) { core.sync.refreshCounters() }
            // the gateway can change the server (api_endpoint); show it unless the field is being edited
            if (s.serverUrl != known) { if (url.trim().trimEnd('/') == known) url = s.serverUrl; known = s.serverUrl }
            delay(2000)
        }
    }
    // edits are kept a moment after typing stops, so leaving this page without pressing Save does not lose them
    LaunchedEffect(gw, url, serial) {
        if (gw.trim() != s.gatewayId || url.trim().trimEnd('/') != s.serverUrl || serial.trim() != s.deviceSerial) {
            delay(900); core.saveConnection(gw, url, serial); msg = "Saved"
        }
    }

    Card("Gateway") {
        Field("Gateway ID", gw, { gw = it }, mono = true, hint = "for example gateway-001")
        Field("Server", url, { url = it }, mono = true, hint = s.defaultServer)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Txt("Users are fetched from", size = 12, color = T.mute)
            DButton("Use default server", { url = s.defaultServer }, small = true)
        }
        Txt(url.trim().trimEnd('/') + "/api/gateway/edge/users", size = 11, color = T.fg, mono = true)
        Field("Device serial", serial, { serial = it }, mono = true, hint = core.device.hardwareSerial)
        Txt("Leave empty to use this terminal's own serial, ${core.device.hardwareSerial}", size = 11, color = T.mute)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DButton("Test connection", {
                core.saveConnection(gw, url, serial); msg = "Testing…"
                scope.launch(Dispatchers.IO) { val r = core.sync.test(); withContext(Dispatchers.Main) { msg = r } }
            }, Modifier.weight(1f), primary = true)
            DButton("Save", { core.saveConnection(gw, url, serial); msg = "Saved"; fb.toast("Connection saved") }, Modifier.weight(1f))
        }
        if (msg.isNotEmpty()) Txt(msg, size = 12.5.toInt(), color = if (msg.startsWith("Connected") || msg == "Saved") T.ok else T.mute)
    }
    Card("Status") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            ConnPill(link, latency)
            if (link == LinkState.ONLINE && latency > 0) Txt("$latency ms", size = 12, color = T.mute, mono = true)
        }
        Kv(listOf(
            "Cloud link" to when (cloud) {
                IotLink.State.CONNECTED -> "Connected"
                IotLink.State.CONNECTING -> "Connecting…"
                IotLink.State.RETRYING -> "Reconnecting"
                IotLink.State.OFF -> "Not started"
            },
            "Last users sync" to (if (info.lastSync > 0) fmt(info.lastSync, "d MMM HH:mm:ss") else "Never"),
            "People" to info.people.toString(), "Enrolled" to info.enrolled.toString(), "Photos waiting" to info.pending.toString(),
            "Events waiting" to info.eventsWaiting.toString()
        ))
        if (cloud != IotLink.State.CONNECTED && cloudDetail.isNotEmpty()) Txt("Cloud link: $cloudDetail", size = 12, color = T.mute)
        if (problem.isNotEmpty() && link != LinkState.ONLINE) Txt(problem, size = 12, color = T.warn)
        Txt("Users are fetched when the terminal starts, when the gateway sends a sync, or with this button.", size = 11, color = T.mute)
        DButton("Sync users now", { core.sync.syncUsers(); fb.toast("Fetching the users from the gateway") })
    }
}

private val AVATARS = listOf(Color(0xFF7FD6E8), Color(0xFF9BE3C0), Color(0xFFF3CF8E), Color(0xFFC6B4F0), Color(0xFFF0A9A0))

@Composable
private fun UsersTab(core: TerminalCore) {
    var query by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(emptyList<PersonRow>()) }
    val info by core.sync.info.collectAsState()
    val fb = LocalFeedback.current
    var withPhoto by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(query) {
        while (true) {
            withContext(Dispatchers.IO) {
                val l = core.db.people(query)
                list = l; withPhoto = l.filter { core.photos.hasPerson(it.personId) }.map { it.personId }.toSet()
            }
            delay(2000)
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Stat("${info.enrolled}", "Enrolled faces", Modifier.weight(1f))
        Stat("${info.problems}", "Need a new photo", Modifier.weight(1f), if (info.problems > 0) T.warn else T.fg)
    }
    Field("", query, { query = it }, hint = "Search by name")
    Card {
        if (list.isEmpty()) Txt(if (core.settings.isConfigured) "No people yet. They appear after the first sync." else "Set the Gateway ID on the Connection tab to load people.", size = 13, color = T.mute)
        list.forEachIndexed { i, p ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(T.line))
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // the person's photo; their initials until it has been downloaded
                StoredPicture(core.photos, { core.photos.personFile(p.personId) }, p.personId + (p.personId in withPhoto), 120, Modifier.size(38.dp).clip(CircleShape)) {
                    Box(Modifier.fillMaxSize().background(AVATARS[Math.abs(p.name.hashCode()) % AVATARS.size]), contentAlignment = Alignment.Center) {
                        Txt(p.name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }, size = 13, color = T.onBrand, weight = FontWeight.Bold)
                    }
                }
                Column(Modifier.weight(1f)) { Txt(p.name, size = 14, weight = FontWeight.SemiBold, maxLines = 1); Txt(p.detail, size = 12, color = T.mute, maxLines = 1) }
                when (p.status) {
                    "enrolled" -> Tag("Enrolled", T.ok); "rejected" -> Tag("Rejected", T.bad); "pending" -> Tag("Pending", T.warn); else -> Tag("No photo", T.mute)
                }
            }
        }
    }
    DButton("Enrol all again", {
        fb.ask("Enrol every face again?", "Every stored face is deleted and made again from its photo. People are not recognised until their photo has been enrolled again, which can take a few minutes.", "Enrol all again") {
            core.reenrolAll(); fb.toast("Enrolling all faces again")
        }
    })
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier, color: Color = T.fg) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(T.bg).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Txt(value, size = 22, color = color, mono = true); Txt(label, size = 12, color = T.mute)
    }
}

@Composable
private fun LogsTab(core: TerminalCore) {
    var filter by remember { mutableStateOf("all") }
    var rows by remember { mutableStateOf(emptyList<LogRow>()) }
    var open by remember { mutableStateOf<Long?>(null) }
    var query by remember { mutableStateOf("") }
    val fb = LocalFeedback.current
    val info by core.sync.info.collectAsState()
    LaunchedEffect(filter, query) { while (true) { rows = withContext(Dispatchers.IO) { core.db.logs(filter, query = query) }; delay(1500) } }
    Field("", query, { query = it }, hint = "Search logs by name or event")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("all" to "All", "ok" to "Granted", "bad" to "Denied", "sys" to "System").forEach { (k, l) -> Chip(l, filter == k) { filter = k } }
    }
    Card {
        if (rows.isEmpty()) Txt(if (query.isBlank()) "Nothing logged yet." else "No entries match \u201c${query.trim()}\u201d.", size = 13, color = T.mute)
        rows.forEachIndexed { i, r ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(T.line))
            val snap = r.snapshot
            Row(Modifier.fillMaxWidth().then(if (snap != null) Modifier.clickable { open = if (open == r.id) null else r.id } else Modifier).padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.width(46.dp)) {
                    Txt(fmt(r.ts, "HH:mm"), size = 12, color = T.mute, mono = true)
                    Txt(fmt(r.ts, "d MMM"), size = 10, color = T.mute, mono = true)
                }
                if (snap != null) StoredPicture(core.photos, { core.photos.snapshotFile(snap) }, snap, 120, Modifier.size(36.dp).clip(RoundedCornerShape(8.dp))) {
                    Box(Modifier.fillMaxSize().background(T.line))
                }
                Column(Modifier.weight(1f)) { Txt(r.title, size = 13, weight = FontWeight.SemiBold, maxLines = 1); Txt(r.detail, size = 11, color = T.mute, maxLines = 1) }
                when (r.kind) { "ok" -> Tag("Granted", T.ok); "bad" -> Tag("Denied", T.bad); else -> Tag("System", T.mute) }
            }
            // tapping an entry with a snapshot shows the picture full width
            if (snap != null && open == r.id) StoredPicture(core.photos, { core.photos.snapshotFile(snap) }, snap, 720,
                Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(12.dp))) {
                Txt("Snapshot no longer available", size = 12, color = T.mute)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Txt("${info.eventsWaiting} events waiting to upload", size = 12, color = T.mute)
        DButton("Upload now", { core.sync.syncNow(); fb.toast("Uploading waiting events") }, small = true)
    }
    val days = core.settings.logRetentionDays
    Note("Entries and snapshots are deleted after ${if (days == 365) "1 year" else "$days days"}, even if not uploaded. Change this under General, Keep logs.")
}

@Composable
private fun DoorTab(core: TerminalCore) {
    val s = core.settings
    var secs by remember { mutableStateOf(s.relaySeconds) }
    var msg by remember { mutableStateOf("The terminal has one relay. It switches the door lock.") }
    var good by remember { mutableStateOf(false) }
    var exit by remember { mutableStateOf(s.exitButton) }
    var tamper by remember { mutableStateOf(s.tamperAlarm) }
    var wieg by remember { mutableStateOf(s.wiegandOut) }
    val scope = rememberCoroutineScope()
    Card("Relay") {
        SliderRow("Keep door open", secs, 1..10, { secs = it; s.relaySeconds = it }, { "$it s" })
        DButton("Test relay", {
            scope.launch(Dispatchers.IO) {
                val ok = core.testRelay()
                withContext(Dispatchers.Main) { good = ok; msg = if (ok) "Relay on. Closing in $secs s." else "The board did not accept the relay command." }
                if (ok) { delay(secs * 1000L); withContext(Dispatchers.Main) { good = false; msg = "Relay closed." } }
            }
        }, primary = true)
        Txt(msg, size = 12, color = if (good) T.ok else T.mute)
    }
    Card("Inputs and outputs") {
        ToggleRow("Exit button", "Opens the door from inside", exit) { exit = it; s.exitButton = it }
        ToggleRow("Tamper alarm", "Report when the case is opened", tamper) { tamper = it; s.tamperAlarm = it }
        ToggleRow("Wiegand output", "26 bit card number to a controller", wieg) { wieg = it; s.wiegandOut = it }
        Txt("These three are saved but not connected yet. They need the pin map from the manufacturer.", size = 12, color = T.warn)
    }
}

@Composable
private fun RecognitionTab(core: TerminalCore) {
    val s = core.settings
    var match by remember { mutableStateOf(s.matchThreshold) }
    var minFace by remember { mutableStateOf(s.minFace) }
    var live by remember { mutableStateOf(s.liveness) }
    var liveTh by remember { mutableStateOf(s.livenessThreshold) }
    var blur by remember { mutableStateOf(s.rejectBlur) }
    var pose by remember { mutableStateOf(s.rejectPose) }
    var repeatSecs by remember { mutableStateOf(s.repeatSeconds) }
    var attempts by remember { mutableStateOf(s.recognitionAttempts) }
    Card("Matching") {
        SliderRow("Match strictness", match, 40..95, { match = it; s.matchThreshold = it })
        SliderRow("Smallest face", minFace, 0..200, { minFace = it; s.minFace = it }, { "$it px" }, step = 2)
        ToggleRow("Live person check", "Blocks photos and screens", live) { live = it; s.liveness = it }
        SliderRow("Live check strictness", liveTh, 40..95, { liveTh = it; s.livenessThreshold = it })
        SliderRow("Attempts before not recognised", attempts, 1..10, { attempts = it; s.recognitionAttempts = it })
        SliderRow("Ignore the same person again for", repeatSecs, 0..300, { repeatSecs = it; s.repeatSeconds = it }, { if (it == 0) "Off" else "$it s" }, step = 5)
        Txt("Fewer attempts answer unknown faces sooner; more give registered people more chances from a poor frame. Strictness applies at once. Attempts, face size and the live check switch apply after the app restarts.", size = 12, color = T.mute)
    }
    Card("Enrolment photo quality") {
        ToggleRow("Reject blurred photos", null, blur) { blur = it; s.rejectBlur = it; core.onRecognitionChanged() }
        ToggleRow("Reject strong head turn", "More than 35 degrees", pose) { pose = it; s.rejectPose = it; core.onRecognitionChanged() }
    }
}

@Composable
private fun DisplayTab(core: TerminalCore) {
    val s = core.settings
    var saver by remember { mutableStateOf(s.saverSeconds) }
    var clock by remember { mutableStateOf(s.showClock) }
    var bright by remember { mutableStateOf(s.brightness) }
    var name by remember { mutableStateOf(s.showName) }
    var door by remember { mutableStateOf(s.doorName) }
    Card("Screensaver") {
        SliderRow("Start after no one is seen for", saver, 10..300, { saver = it; s.saverSeconds = it }, { "$it s" }, step = 10)
        ToggleRow("Show clock and date", null, clock) { clock = it; s.showClock = it }
    }
    Card("Screen & Privacy") {
        SliderRow("Brightness", bright, 10..100, { bright = it; s.brightness = it; core.applyBrightness() }, { "$it%" }, step = 5)
        ToggleRow("Show person's name on screen", "Applies to granted and denied results", name) { name = it; s.showName = it }
        Field("Door name shown on screen", door, { door = it; s.doorName = it })
    }
    LightsCard(core)
    SoundsCard(core)
}

@Composable
private fun SoundsCard(core: TerminalCore) {
    val s = core.settings
    var chimes by remember { mutableStateOf(s.resultChimes) }
    var voice by remember { mutableStateOf(s.voicePrompts) }
    var buttons by remember { mutableStateOf(s.buttonSounds) }
    var startup by remember { mutableStateOf(s.startupSound) }
    var vol by remember { mutableStateOf(s.soundVolume) }
    Card("Sounds") {
        ToggleRow("Result chimes", "Rising for granted, falling for refused", chimes) { chimes = it; s.resultChimes = it }
        ToggleRow("Voice prompts", if (core.sounds.voiceReady) "Says the result, such as \"Welcome, Jane\"" else "No text to speech voice on this terminal", voice) { voice = it; s.voicePrompts = it }
        ToggleRow("Button sounds", "A click for buttons, switches and PIN keys", buttons) { buttons = it; s.buttonSounds = it }
        ToggleRow("Startup sound", "Three rising notes when the app starts", startup) { startup = it; s.startupSound = it; if (it) core.sounds.testStartup() }
        SliderRow("Speaker volume", vol, 0..100, { vol = it; s.soundVolume = it; core.sounds.applyVolume() }, { "$it%" }, step = 5)
        DButton("Test sounds", { core.sounds.test() }, primary = true)
        Txt("Plays the granted, refused, warning and already recognised chimes, then says \"Welcome\". Speaker volume sets the terminal's own media volume, so 100% is as loud as the speaker goes.", size = 12, color = T.mute)
    }
}

@Composable
private fun LightsCard(core: TerminalCore) {
    val s = core.settings
    var status by remember { mutableStateOf(s.statusLights) }
    var white by remember { mutableStateOf(s.whiteLight) }
    var level by remember { mutableStateOf(s.darkLevel) }
    var idle by remember { mutableStateOf(s.whiteIdleSeconds) }
    var msg by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    val room by core.lightLevel.collectAsState()
    val scope = rememberCoroutineScope()
    Card("Lights") {
        ToggleRow("Status light", "Green when access is granted, red otherwise", status) { status = it; s.statusLights = it; core.applyLights() }
        ToggleRow("White light when it is dark", "Lights the face so it can be recognised", white) { white = it; s.whiteLight = it; core.applyLights() }
        SliderRow("Turn white light on below", level, 5..150, { level = it; s.darkLevel = it; core.applyLights() }, step = 5)
        SliderRow("Turn white light off when no one is seen for", idle, 0..300, { idle = it; s.whiteIdleSeconds = it; core.applyLights() }, { if (it == 0) "Never" else "$it s" }, step = 5)
        Txt(if (!white) "Switch on the white light to measure the picture level."
            else if (room < 0) "Measuring the picture level…"
            else "Picture level with the white light off: $room (0 is black, 255 is white).", size = 12, color = T.mute)
        DButton(if (testing) "Testing…" else "Test lights", {
            if (testing) return@DButton
            testing = true; msg = "Green, red, then white, one second each."
            scope.launch {
                val refused = core.testLights()
                testing = false
                msg = if (refused.isEmpty()) "The board accepted all three lights."
                      else "The board refused: " + refused.joinToString { it.name.lowercase() } + "."
            }
        }, primary = true)
        if (msg.isNotEmpty()) Txt(msg, size = 12, color = T.mute)
    }
}

@Composable
private fun GeneralTab(core: TerminalCore) {
    val s = core.settings
    val fb = LocalFeedback.current
    val info = remember { core.device.system(core.engine.licensed, core.engine.version) }
    var boot by remember { mutableStateOf(s.startAtBoot) }
    var lockApp by remember { mutableStateOf(s.lockToApp) }
    var keepDays by remember { mutableStateOf(s.logRetentionDays) }
    val scope = rememberCoroutineScope()
    Card("This terminal") {
        Kv(listOf("Model" to info.model, "Android" to info.android, "App" to info.appVersion, "Face engine" to info.sdkVersion.ifBlank { "?" },
            "Licence" to if (info.licensed) "Authorized" else "Not licensed", "Address" to info.ip, "Uptime" to info.uptime, "Serial" to info.serial),
            mapOf("Licence" to if (info.licensed) T.ok else T.bad))
    }
    Card("Kiosk") {
        ToggleRow("Start at boot", "Open the terminal automatically", boot) { boot = it; s.startAtBoot = it; core.applyBoot() }
        ToggleRow("Lock to this app", "Hide Android navigation", lockApp) { lockApp = it; s.lockToApp = it; core.applyKiosk() }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) { Txt("Settings PIN", size = 14); Txt("4-digit code for admins", size = 12, color = T.mute) }
            DButton("Change PIN", { fb.changePin = true }, small = true)
        }
    }
    Card("Keep logs") {
        Note("Entries and their face snapshots older than this are permanently deleted from the terminal, even if they were not uploaded yet.")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(7, 30, 90, 180, 365).forEach { d ->
                val label = if (d == 365) "1 year" else "$d days"
                Chip(label, keepDays == d) {
                    keepDays = d; s.logRetentionDays = d
                    scope.launch(Dispatchers.IO) { core.sync.purgeLogs(force = true) }
                    fb.toast("Logs are kept for $label")
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DButton("Restart app", {
            fb.ask("Restart the app?", "The terminal closes and opens again in a few seconds. The door stays locked meanwhile.", "Restart app", danger = false) { core.restartApp() }
        }, Modifier.weight(1f))
        DButton("Reboot device", {
            fb.ask("Reboot the RA08?", "The terminal will be offline for about a minute while Android restarts.", "Reboot device") {
                if (!core.device.reboot()) fb.toast("The board did not accept the reboot", good = false)
            }
        }, Modifier.weight(1f), danger = true)
    }
}

@Composable
private fun SystemTab(core: TerminalCore) {
    val s = core.settings
    val ctx = LocalContext.current
    val fb = LocalFeedback.current
    val info by core.sync.info.collectAsState()
    var clock24 by remember { mutableStateOf(s.clock24) }
    var store by remember { mutableStateOf<Storage?>(null) }
    LaunchedEffect(Unit) { store = withContext(Dispatchers.IO) { Storage.read(ctx, core) } }
    val tz = remember { java.util.TimeZone.getDefault() }
    var osMsg by remember { mutableStateOf("") }
    val open: (String) -> Unit = { action -> osMsg = if (core.openSystemSettings(ctx, action)) "" else "That page is not available on this device." }

    Card("Date & Time") {
        Kv(listOf("Time zone" to "${tz.id} (${Storage.offset(tz)})", "Now" to fmt(System.currentTimeMillis(), if (clock24) "d MMM HH:mm" else "d MMM h:mm a")))
        ToggleRow("24-hour clock", "Applies to the screensaver and the scanning screen", clock24) { clock24 = it; s.clock24 = it }
        DButton("Change date, time or time zone", { open(android.provider.Settings.ACTION_DATE_SETTINGS) }, Modifier.fillMaxWidth())
        Txt("Automatic time and the time zone are set in Android. Access hours depend on the clock, so keep automatic time on.", size = 12, color = T.mute)
    }
    Card("Storage") {
        val st = store
        if (st == null) Txt("Measuring\u2026", size = 12, color = T.mute)
        else Kv(listOf("Internal storage" to "${Storage.size(st.used)} / ${Storage.size(st.total)}", "Faces" to "${info.enrolled} (${Storage.size(st.people)})",
            "Log snapshots" to Storage.size(st.snapshots)))
    }
    Card("Android system") {
        DButton("Open Android settings", { open(android.provider.Settings.ACTION_SETTINGS) }, Modifier.fillMaxWidth(), primary = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DButton("Wi-Fi", { open(android.provider.Settings.ACTION_WIFI_SETTINGS) }, Modifier.weight(1f))
            DButton("Network", { open(android.provider.Settings.ACTION_WIRELESS_SETTINGS) }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DButton("Display", { open(android.provider.Settings.ACTION_DISPLAY_SETTINGS) }, Modifier.weight(1f))
            DButton("Sound", { open(android.provider.Settings.ACTION_SOUND_SETTINGS) }, Modifier.weight(1f))
        }
        DButton("Language", { open(android.provider.Settings.ACTION_LOCALE_SETTINGS) }, Modifier.fillMaxWidth())
        Txt(if (osMsg.isNotEmpty()) osMsg else "The navigation bar comes back while you are in Android settings. It hides again when you return to the terminal.", size = 12, color = if (osMsg.isNotEmpty()) T.warn else T.mute)
    }
    Card("Recovery") {
        Txt("Erases every person, face, log, snapshot and setting on this terminal, the gateway connection and the PIN included. Android itself is not reset.", size = 12, color = T.mute)
        DButton("Factory reset terminal", {
            fb.ask("Factory reset the terminal?", "All local users, logs, snapshots, the PIN and the gateway settings are erased. The app then starts as new and must be set up again.", "Factory reset") {
                fb.toast("Resetting the terminal\u2026", good = false); core.factoryReset()
            }
        }, Modifier.fillMaxWidth(), danger = true)
    }
}

/** An amber note, for text that warns of something that cannot be undone. */
@Composable
private fun Note(text: String) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(T.warn.copy(alpha = 0.10f)).border(1.dp, T.warn.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
        .padding(horizontal = 10.dp, vertical = 8.dp)) { Txt(text, size = 12, color = T.warn) }
}

/** Space used on the device and by the terminal's own pictures. */
private class Storage(val used: Long, val total: Long, val people: Long, val snapshots: Long) {
    companion object {
        fun read(ctx: android.content.Context, core: TerminalCore): Storage {
            val fs = android.os.StatFs(ctx.filesDir.path)
            val total = fs.totalBytes
            val (people, snaps) = core.photos.sizes()
            return Storage(total - fs.availableBytes, total, people, snaps)
        }
        fun size(b: Long): String = when {
            b >= 1L shl 30 -> String.format(Locale.ENGLISH, "%.1f GB", b / (1L shl 30).toDouble())
            b >= 1L shl 20 -> String.format(Locale.ENGLISH, "%.0f MB", b / (1L shl 20).toDouble())
            else -> String.format(Locale.ENGLISH, "%.0f KB", b / 1024.0)
        }
        fun offset(tz: java.util.TimeZone): String {
            val m = tz.getOffset(System.currentTimeMillis()) / 60000
            return String.format(Locale.ENGLISH, "UTC%s%02d:%02d", if (m < 0) "-" else "+", Math.abs(m) / 60, Math.abs(m) % 60)
        }
    }
}
