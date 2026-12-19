package com.diba.gateway.terminal.core

import android.app.Application
import android.hardware.Camera
import android.util.Log
import com.diba.gateway.terminal.data.BootStep
import com.diba.gateway.terminal.data.Db
import com.diba.gateway.terminal.data.LinkState
import com.diba.gateway.terminal.data.PhotoStore
import com.diba.gateway.terminal.data.RepeatGuard
import com.diba.gateway.terminal.data.Rules
import com.diba.gateway.terminal.data.ScanUi
import com.diba.gateway.terminal.data.Screen
import com.diba.gateway.terminal.data.Settings
import com.diba.gateway.terminal.data.StepState
import com.diba.gateway.terminal.data.VoiceEvent
import com.diba.gateway.terminal.device.DarkDetector
import com.diba.gateway.terminal.device.DeviceInfo
import com.diba.gateway.terminal.device.Door
import com.diba.gateway.terminal.device.Leds
import com.diba.gateway.terminal.device.NetworkMonitor
import com.diba.gateway.terminal.device.Sounds
import com.diba.gateway.terminal.device.Voice
import com.diba.gateway.terminal.face.CameraSource
import com.diba.gateway.terminal.face.FaceEngine
import com.diba.gateway.terminal.face.OvalGate
import com.diba.gateway.terminal.face.Recognizer
import com.diba.gateway.terminal.net.GatewayApi
import com.diba.gateway.terminal.net.IotHub
import com.diba.gateway.terminal.net.IotLink
import com.diba.gateway.terminal.net.SyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/** Owns everything the terminal does. The screens only read its state and call its functions. */
class TerminalCore(val app: Application) {
    val settings = Settings(app)
    val db = Db(app)
    val device = DeviceInfo(app, settings)
    val door = Door(app)
    val leds = Leds(app)
    val network = NetworkMonitor(app)
    val sounds = Sounds(app, settings)
    val voice = Voice(app, settings)
    val saverBackground = SaverBackground(app, settings)
    val engine = FaceEngine(app, settings)
    val api = GatewayApi(settings, device)
    val photos = PhotoStore(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val sync: SyncManager = SyncManager(settings, db, engine, api, device, photos, { type, args -> command(type, args) }, { iot.restart() })

    /** Azure IoT Hub link: admin commands from the web app arrive here. */
    val iot: IotLink = IotLink(settings, { c -> scope.launch(Dispatchers.IO) { cloudCommand(c) } }, { sync.reloadConfiguration() },
        { title, detail -> db.addLog("sys", title, detail) })

    private val _screen = MutableStateFlow(Screen.LOADING)
    val screen: StateFlow<Screen> = _screen
    private val _steps = MutableStateFlow(listOf(
        BootStep("Face engine licence"), BootStep("Camera"), BootStep("Door relay"), BootStep("Gateway connection"), BootStep("Syncing people")))
    val steps: StateFlow<List<BootStep>> = _steps
    private val _bootTitle = MutableStateFlow("Starting terminal")
    val bootTitle: StateFlow<String> = _bootTitle
    private val _bootSub = MutableStateFlow("Please wait")
    val bootSub: StateFlow<String> = _bootSub
    private val _bootProgress = MutableStateFlow(0f)
    val bootProgress: StateFlow<Float> = _bootProgress
    private val _scan = MutableStateFlow<ScanUi>(ScanUi.Idle)
    val scan: StateFlow<ScanUi> = _scan
    private val _faceInView = MutableStateFlow(false)
    val faceInView: StateFlow<Boolean> = _faceInView
    private val _holding = MutableStateFlow(false)
    /** A face is in the oval but has not been held there long enough to be matched: the card says "Hold still". */
    val holding: StateFlow<Boolean> = _holding
    private val _crowded = MutableStateFlow(false)
    /** A face is in the oval but someone else is closer to the camera: nobody is matched and the card asks for one person at a time. */
    val crowded: StateFlow<Boolean> = _crowded
    private val _engineProblem = MutableStateFlow<String?>(null)
    val engineProblem: StateFlow<String?> = _engineProblem
    private val _brightness = MutableStateFlow(settings.brightness)
    val brightness: StateFlow<Int> = _brightness
    /** Camera picture level (0 to 255) last measured with the white light off; -1 before the first. */
    private val _lightLevel = MutableStateFlow(-1)
    val lightLevel: StateFlow<Int> = _lightLevel
    private val dark = DarkDetector(settings.darkLevel)
    @Volatile private var lastLevelAt = 0L
    @Volatile private var lightTest = false
    /**
     * True while the PIN pad should be up by itself: at start while the terminal is not set up. It stays set until the
     * pad is closed (right PIN or Cancel), so the pad comes back if Android rebuilds the screen in between.
     */
    private val _pinRequest = MutableStateFlow(false)
    val pinRequest: StateFlow<Boolean> = _pinRequest
    fun pinRequestHandled() { _pinRequest.value = false }
    /** True while the PIN pad is open: no faces are checked behind it and the screensaver waits. */
    @Volatile private var pinOpen = false
    fun setPinOpen(open: Boolean) {
        pinOpen = open
        recognizer.enabled = !open && (_screen.value == Screen.SCAN || _screen.value == Screen.SAVER)
        if (!open) touch()
    }
    private val _lock = MutableStateFlow(settings.lockToApp)
    val lock: StateFlow<Boolean> = _lock

    /** Online while the cloud link is connected, otherwise as the last call to the gateway went. */
    val link: StateFlow<LinkState> = combine(sync.link, iot.state) { l, c ->
        if (c == IotLink.State.CONNECTED && l != LinkState.NOT_SET_UP) LinkState.ONLINE else l
    }.stateIn(scope, SharingStarted.Eagerly, sync.link.value)
    val latency: StateFlow<Int> get() = sync.latency

    @Volatile private var lastActivity = System.currentTimeMillis()
    @Volatile private var faceSince = 0L
    /** When the current face first stood in the oval, before its hold-still wait; 0 when none is there. For the timing in the log. */
    @Volatile private var settleSince = 0L
    @Volatile private var decided = false
    /** Faces in the engine when the current face appeared. With none, there is nothing to match, so the answer is given at once. */
    @Volatile private var enrolledAtFace = -1
    @Volatile private var lastGrantAt = 0L
    @Volatile private var lastDeniedAt = 0L
    private var started = false
    private val repeat = RepeatGuard()
    /** Last time the same person was seen again while their repeat card was up; the card stays while they keep being seen. */
    @Volatile private var repeatCardAt = 0L

    private val recognizer = Recognizer(engine, settings, { camera.rotation }, { camera.uprightRotation }, object : Recognizer.Listener {
        override fun onFaces(count: Int, presence: Recognizer.Presence) = faces(count, presence)
        override fun onMatch(tokenHex: String, score: Float, trackId: Long, attempts: Int, engineMs: Long) {
            val t = Timing(settleSince, faceSince, System.currentTimeMillis(), attempts, engineMs)
            scope.launch(Dispatchers.IO) { matched(tokenHex, score, t) }
        }
        override fun onReject(liveness: Boolean, trackId: Long, attempts: Int, engineMs: Long) {
            val t = Timing(settleSince, faceSince, System.currentTimeMillis(), attempts, engineMs)
            scope.launch(Dispatchers.IO) { rejected(liveness, t) }
        }
    })
    val camera: CameraSource = CameraSource({ displayDegrees() }) { data, w, h -> recognizer.offerFrame(data, w, h); measureLight(data, w, h) }

    @Suppress("DEPRECATION")
    private fun displayDegrees(): Int {
        val wm = app.getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager
        return when (wm.defaultDisplay.rotation) { android.view.Surface.ROTATION_90 -> 90; android.view.Surface.ROTATION_180 -> 180; android.view.Surface.ROTATION_270 -> 270; else -> 0 }
    }

    // ---------------------------------------------------------------- boot
    @Synchronized fun boot() {
        if (started) return
        started = true
        sounds.startup()
        saverBackground.start(scope)
        scope.launch(Dispatchers.IO) { runBoot() }
        scope.launch { ticker() }
        scope.launch { _scan.collect { showStatusLight(it); announce(it) } }
    }

    private fun step(i: Int, state: StepState, value: String = "") {
        _steps.value = _steps.value.mapIndexed { k, s -> if (k == i) s.copy(state = state, value = value) else s }
        _bootProgress.value = (_steps.value.count { it.state != StepState.WAITING && it.state != StepState.RUNNING } + 0.5f * _steps.value.count { it.state == StepState.RUNNING }) / _steps.value.size
    }

    private suspend fun runBoot() {
        try {
            device.applyKiosk(settings.lockToApp)
            step(0, StepState.RUNNING)
            val start = engine.start()
            if (start.started) {
                val old = settings.featureVersion
                if (old.isNotBlank() && old != engine.featureVersion) {
                    // the face model changed, so every stored face must be made again from its photo
                    engine.clearAll(); db.resetAllFacesToPending(); db.addLog("sys", "Face model changed", "All photos will be enrolled again")
                }
                settings.featureVersion = engine.featureVersion
                step(0, StepState.DONE, "Valid")
            } else {
                _engineProblem.value = start.message
                step(0, StepState.FAILED, if (start.licensed) "Not ready" else "Not licensed")
            }
            delay(300)

            step(1, StepState.RUNNING); delay(300)
            @Suppress("DEPRECATION") val cams = runCatching { Camera.getNumberOfCameras() }.getOrDefault(0)
            if (cams > 0) step(1, StepState.DONE, "Found") else step(1, StepState.FAILED, "Not found")

            step(2, StepState.RUNNING); delay(300)
            if (door.available) step(2, StepState.DONE, "Ready") else step(2, StepState.SKIPPED, "Not available")

            sync.start(scope)
            iot.start(scope)
            step(3, StepState.RUNNING)
            if (!settings.isConfigured) { delay(300); step(3, StepState.SKIPPED, "Not set up") }
            else {
                var waited = 0
                while (sync.link.value == LinkState.RECONNECTING && waited < 7000) { delay(250); waited += 250 }
                if (sync.link.value == LinkState.ONLINE) step(3, StepState.DONE, "${sync.latency.value} ms") else step(3, StepState.SKIPPED, "Unreachable")
            }

            step(4, StepState.RUNNING)
            if (sync.link.value == LinkState.ONLINE) {
                var waited = 0
                do {
                    sync.refreshCounters(); val c = sync.info.value
                    step(4, StepState.RUNNING, "${c.enrolled} / ${c.people}")
                    delay(400); waited += 400
                } while (sync.info.value.pending > 0 && engine.handler != null && waited < 12000)
                val c = sync.info.value; step(4, StepState.DONE, "${c.enrolled} / ${c.people}")
            } else {
                sync.refreshCounters(); val c = sync.info.value
                step(4, StepState.SKIPPED, if (c.people > 0) "${c.enrolled} saved" else "Nothing yet")
            }
            if (settings.isConfigured && sync.link.value != LinkState.ONLINE) {
                // the gateway did not answer: the door still works with the faces stored on the terminal
                _bootTitle.value = "Ready (Offline)"; _bootSub.value = "Using ${sync.info.value.enrolled} saved faces, opening the camera"
            } else { _bootTitle.value = "Ready"; _bootSub.value = "Opening the camera" }
            delay(900)
        } catch (t: Throwable) {
            Log.e("Core", "boot failed", t)
            _bootTitle.value = "Started with problems"; _bootSub.value = t.message ?: ""
            delay(1500)
        }
        recognizer.start()
        lastActivity = System.currentTimeMillis()
        setScreen(Screen.SCAN)
        // a terminal without a gateway cannot let anyone in, so it asks for the PIN at once and then opens on Connection
        if (!settings.isConfigured) _pinRequest.value = true
    }

    // ---------------------------------------------------------------- screens
    fun setScreen(s: Screen) {
        _screen.value = s
        recognizer.enabled = !pinOpen && (s == Screen.SCAN || s == Screen.SAVER)
        if (s == Screen.SCAN) touch()
    }

    /** Any touch or a face wakes the terminal. */
    fun touch() {
        lastActivity = System.currentTimeMillis()
        if (_screen.value == Screen.SAVER) setScreen(Screen.SCAN)
    }

    private suspend fun ticker() {
        while (true) {
            delay(250)
            val now = System.currentTimeMillis()
            if (!lightTest) synchronized(dark) { dark.tick(now); leds.set(Leds.Color.WHITE, whiteOutput(now)) }
            when (val s = _scan.value) {
                is ScanUi.Granted -> if (now - s.at > (s.seconds * 1000L + 1500)) _scan.value = ScanUi.Idle
                is ScanUi.Denied -> if (now - s.at > 3500) _scan.value = ScanUi.Idle
                is ScanUi.Repeat -> if (now - repeatCardAt > 2500 || now >= s.until) _scan.value = ScanUi.Idle
                else -> {}
            }
            if (_screen.value == Screen.SCAN && !pinOpen && !_faceInView.value && _scan.value == ScanUi.Idle &&
                now - lastActivity > settings.saverSeconds * 1000L) setScreen(Screen.SAVER)
            // a face stayed in front of the camera without any decision
            val giveUpMs = if (enrolledAtFace == 0) NO_FACES_REJECT_MS else settings.undecidedTimeoutMs
            if (_faceInView.value && !decided && faceSince > 0 && now - faceSince > giveUpMs && _screen.value == Screen.SCAN) {
                // no answer from the engine: the time runs to now, with the attempts it was sent
                val t = Timing(settleSince, faceSince, now, recognizer.attemptsSoFar(), 0)
                decided = true; scope.launch(Dispatchers.IO) { rejected(false, t, gaveUp = true) }
            }
        }
    }

    // ---------------------------------------------------------------- sounds
    /** A chime for each new result card, then the line set for it under Settings, Voice. */
    private fun announce(s: ScanUi) {
        when (s) {
            is ScanUi.Granted -> voice.say(VoiceEvent.GRANTED, s.name, sounds.result(Sounds.Chime.GRANTED))
            is ScanUi.Denied -> voice.say(s.event, s.name, sounds.result(if (s.warning) Sounds.Chime.WARNING else Sounds.Chime.DENIED))
            is ScanUi.Repeat -> voice.say(VoiceEvent.ALREADY, s.name, sounds.result(Sounds.Chime.REPEAT))
            ScanUi.Idle -> {}
        }
    }

    /** Test sounds: every result chime in turn, then the granted line in the chosen voice. */
    fun testSounds() {
        val after = sounds.test()
        voice.speak(voice.fillLine(settings.voiceLine(VoiceEvent.GRANTED, settings.voiceLang), "Jane Doe"), delayMs = after)
    }

    // ---------------------------------------------------------------- lights
    /**
     * Green or red for a result. The white light is put out while either shows, since green or red next to it is
     * hard to see, and comes back when the result card goes: white off before the colour, colour off before white.
     */
    private fun showStatusLight(s: ScanUi) {
        if (lightTest) return
        val status = statusFor(s)
        if (status != null) leds.set(Leds.Color.WHITE, false)
        leds.status(status)
        if (status == null) leds.set(Leds.Color.WHITE, synchronized(dark) { whiteOutput(System.currentTimeMillis()) })
    }

    private fun statusFor(s: ScanUi): Boolean? =
        if (!settings.statusLights) null else when (s) { is ScanUi.Granted -> true; is ScanUi.Denied -> false; else -> null }

    /** What the white light should show now: on when wanted, but off while green or red is showing. */
    private fun whiteOutput(now: Long): Boolean = whiteWanted(now) && statusFor(_scan.value) == null

    /** Measures the camera picture about four times a second and switches the white light when the room is dark. */
    private fun measureLight(data: ByteArray, w: Int, h: Int) {
        val now = System.currentTimeMillis()
        if (now - lastLevelAt < 250) return
        lastLevelAt = now
        if (!settings.whiteLight || lightTest) return
        val level = DarkDetector.levelOf(data, w, h)
        val busy = _faceInView.value || _scan.value != ScanUi.Idle
        val on = synchronized(dark) {
            dark.darkLevel = settings.darkLevel
            dark.sample(level, now, busy)
            _lightLevel.value = dark.roomLevel
            whiteOutput(now)
        }
        leds.set(Leds.Color.WHITE, on)
    }

    /**
     * The white light is on when the room is dark and someone is around: a face in view, a result on screen, or a
     * face or touch within the last [Settings.whiteIdleSeconds]. 0 seconds keeps it on for as long as it is dark.
     */
    private fun whiteWanted(now: Long): Boolean {
        if (!settings.whiteLight || !dark.lightOn) return false
        val idle = settings.whiteIdleSeconds
        return idle == 0 || _faceInView.value || _scan.value != ScanUi.Idle || now - lastActivity < idle * 1000L
    }

    /** Switching the white light on or off in settings starts measuring the room again. */
    fun applyLights() {
        val now = System.currentTimeMillis()
        synchronized(dark) { dark.darkLevel = settings.darkLevel; if (!settings.whiteLight) dark.reset(now) }
        leds.set(Leds.Color.WHITE, synchronized(dark) { whiteOutput(now) })
        showStatusLight(_scan.value)
    }

    /** Lights green, red and white one after another for a second each. Returns the colours the board refused. */
    suspend fun testLights(): List<Leds.Color> {
        lightTest = true
        val refused = mutableListOf<Leds.Color>()
        try {
            leds.allOff()
            for (c in Leds.Color.values()) {
                if (!leds.set(c, true, force = true)) refused += c
                delay(1000)
                leds.set(c, false, force = true)
            }
        } finally {
            lightTest = false
            synchronized(dark) { if (whiteOutput(System.currentTimeMillis())) leds.set(Leds.Color.WHITE, true, force = true) }
            showStatusLight(_scan.value)
        }
        return refused
    }

    /** The app went to the background: the camera stops, so no light should stay on. */
    fun lightsOff() { synchronized(dark) { dark.reset(System.currentTimeMillis()) }; leds.allOff() }

    // ---------------------------------------------------------------- face decisions
    /**
     * Any face wakes the screen. Only a face held in the oval counts as someone at the door: it starts "Verifying",
     * keeps the screensaver away and can end in "Not recognised". People walking past do none of that.
     */
    private fun faces(count: Int, presence: Recognizer.Presence) {
        val now = System.currentTimeMillis()
        val inOval = presence == Recognizer.Presence.READY
        _holding.value = presence == Recognizer.Presence.SETTLING
        _crowded.value = presence == Recognizer.Presence.CROWDED
        val inPlace = presence == Recognizer.Presence.SETTLING || presence == Recognizer.Presence.READY
        if (!inPlace) settleSince = 0L else if (settleSince == 0L) settleSince = now
        if (count > 0) {
            lastActivity = now
            if (_screen.value == Screen.SAVER) setScreen(Screen.SCAN)
        }
        if (inOval) {
            if (!_faceInView.value) { faceSince = now; decided = false; enrolledAtFace = engine.faceCount() }
            _faceInView.value = true
        } else if (_faceInView.value) {
            _faceInView.value = false; faceSince = 0; decided = false
        }
    }

    /** The scan screen reports where it draws the face guide, so only faces inside it are matched. */
    fun setOval(o: OvalGate.Oval) { recognizer.oval = o }

    /**
     * How long a match took, from the face standing in the oval to the door. Times are clock readings, 0 when unknown.
     * [settledAt]: first in the oval; [readyAt]: hold-still wait over, matching starts; [matchedAt]: the engine answered,
     * a match or a refusal (or the terminal gave up). [attempts]: 0 when none were sent.
     */
    class Timing(val settledAt: Long, val readyAt: Long, val matchedAt: Long, val attempts: Int, val engineMs: Long) {
        /** For the log, e.g. "1.4 s: hold 0.6 s, match 0.8 s (engine 0.3 s), 2 tries". */
        fun text(doneAt: Long): String {
            fun s(ms: Long) = String.format(java.util.Locale.ENGLISH, "%.1f s", ms / 1000.0)
            val start = if (settledAt > 0) settledAt else readyAt
            if (start <= 0) return ""
            val parts = listOfNotNull(
                if (settledAt > 0 && readyAt >= settledAt) "hold ${s(readyAt - settledAt)}" else null,
                // the engine's own time on the last try; the rest of the match time is waiting for a frame good enough to send
                when {
                    readyAt <= 0 || matchedAt < readyAt -> null
                    // the engine answered while the face was still holding still: given the moment the hold ended
                    matchedAt - readyAt < 100 -> "answered during the hold" + (if (engineMs > 0) " (engine ${s(engineMs)})" else "")
                    else -> "match ${s(matchedAt - readyAt)}" + (if (engineMs > 0) " (engine ${s(engineMs)})" else "")
                },
                if (attempts > 0) "$attempts ${if (attempts == 1) "try" else "tries"}" else null
            )
            return "${s(doneAt - start)}: ${parts.joinToString(", ")}"
        }
    }

    private fun matched(token: String, score: Float, timing: Timing? = null) {
        val now = System.currentTimeMillis()
        if (now - lastGrantAt < settings.relaySeconds * 1000L + 1000) return
        decided = true
        val person = db.personByToken(token)
        if (person == null) { rejected(false, timing); return }
        // the same person again within the repeat time: no door, no light and no log entry, only a card saying when to try again
        if (repeat.shouldIgnore(person.personId, now, settings.repeatSeconds)) {
            repeatCardAt = now
            val shown = _scan.value
            if (!(shown is ScanUi.Repeat && shown.personId == person.personId))
                _scan.value = ScanUi.Repeat(person.personId, person.name, settings.showName, repeat.until(person.personId, settings.repeatSeconds), now)
            return
        }
        repeat.record(person.personId, now)
        // before the terminal has ever fetched the rules it cannot tell a missing rule from one not sent yet
        val access = if (settings.rulesLoadedAt > 0) person else person.copy(ruleIds = emptyList())
        when (val v = Rules.check(access, db.rules(), now)) {
            Rules.Verdict.ALLOWED -> {
                val opened = door.open(settings.relaySeconds)
                lastGrantAt = now
                _scan.value = ScanUi.Granted(person.name, score.toInt(), settings.relaySeconds, now, settings.showName, person.personId)
                val took = timing?.text(System.currentTimeMillis())
                if (!took.isNullOrEmpty()) Log.i("Timing", "granted ${person.personId} in $took, engine ${timing.engineMs} ms on the last try")
                logEvent("face_granted", person.personId, person.name, score, null, opened, took)
            }
            else -> {
                // with names hidden, the detail line says what happened without saying who
                val named = settings.showName
                val (title, detail, reason) = when (v) {
                    Rules.Verdict.OUTSIDE_HOURS -> Triple("Outside your hours", if (named) "${person.name} \u00b7 outside your allowed hours" else "Access outside scheduled hours", "outside_schedule")
                    Rules.Verdict.EXPIRED -> Triple("Access has ended", if (named) "${person.name} \u00b7 please see reception" else "Please see reception", "expired")
                    Rules.Verdict.NOT_YET_VALID -> Triple("Access has not started", if (named) "${person.name} \u00b7 please see reception" else "Please see reception", "not_yet_valid")
                    Rules.Verdict.NO_RULE -> Triple("Access not allowed", if (named) "${person.name} \u00b7 no access rule for this door" else "No access rule for this door", "no_rule")
                    else -> Triple("Access revoked", if (named) "${person.name} \u00b7 contact security" else "Access is disabled or revoked \u00b7 contact security", "inactive")
                }
                deny(title, detail, v != Rules.Verdict.INACTIVE, "face_denied", person.personId, person.name, score, reason, VoiceEvent.forVerdict(v), person.name, timing)
            }
        }
    }

    /** [gaveUp]: the engine gave no answer in time, so the terminal called it; the log says so. */
    private fun rejected(liveness: Boolean, timing: Timing? = null, gaveUp: Boolean = false) {
        val now = System.currentTimeMillis()
        if (now - lastDeniedAt < 3000 || now - lastGrantAt < settings.relaySeconds * 1000L + 1000) return
        decided = true
        if (liveness) deny("Look straight at the camera", "Remove sunglasses or step out of glare", true, "face_denied", null, "Live check failed", 0f, "liveness_failed", VoiceEvent.LIVENESS, timing = timing)
        else deny("Not recognised", "Ask reception to add or update your photo", false, "face_denied", null, "Unknown face", 0f, "unknown_face", VoiceEvent.UNKNOWN,
            timing = timing, gaveUp = gaveUp)
    }

    private fun deny(title: String, detail: String, warning: Boolean, type: String, personId: String?, who: String, score: Float, reason: String,
                     event: VoiceEvent, name: String = "", timing: Timing? = null, gaveUp: Boolean = false) {
        lastDeniedAt = System.currentTimeMillis()
        _scan.value = ScanUi.Denied(title, detail, warning, lastDeniedAt, event, name)
        val took = timing?.text(lastDeniedAt)?.takeIf { it.isNotEmpty() }?.let { if (gaveUp) "no answer after $it" else it }
        if (took != null) Log.i("Timing", "denied ($reason) in $took, engine ${timing.engineMs} ms on the last try")
        logEvent(type, personId, who, score, reason, false, took)
    }

    private fun logEvent(type: String, personId: String?, who: String, score: Float, reason: String?, opened: Boolean, took: String? = null) {
        val id = UUID.randomUUID().toString()
        val payload = JSONObject().put("eventId", id).put("occurredAt", Instant.now().toString()).put("type", type)
            .put("personId", personId ?: JSONObject.NULL).put("score", score.toDouble()).put("reason", reason ?: JSONObject.NULL)
            .put("doorOpened", opened).put("snapshot", JSONObject.NULL)
        val granted = type == "face_granted"
        val detail = (if (granted) "Door ${if (opened) "opened" else "did not open"} · score ${score.toInt()}" else (reason ?: "").replace('_', ' ').replaceFirstChar { it.uppercase() }) +
            (if (took.isNullOrEmpty()) "" else " · $took")
        // the camera picture of the person at the door, kept with the log entry
        val snapshot = recognizer.snapshotJpeg()?.let { runCatching { photos.saveSnapshot(id, it) }.getOrNull() }
        db.addLog(if (granted) "ok" else "bad", who, detail, id, payload.toString(), snapshot)
        sync.syncNow()
    }

    // ---------------------------------------------------------------- cloud commands (IoT Hub)
    private var personPushSync: Job? = null

    private fun cloudCommand(c: IotHub.Command) {
        when (c.name) {
            "open_door", "relay" -> {
                val (ok, _) = command("open_door", c.data)
                Log.i("Core", "${c.name}: door ${if (ok) "opened" else "did not open"}")
            }
            "sync_users" -> { db.addLog("sys", "Remote command", "Sync users"); sync.syncUsers() }
            // a rule was edited: only the rules are fetched again, the users keep pointing at them by id
            "access_rules_changed" -> { db.addLog("sys", "Remote command", "Access rules changed"); sync.syncRules() }
            "delete_person" -> {
                val ids = IotHub.sns(c.data).mapNotNull(IotHub::userIdFromSn).toSet()
                val n = if (ids.isEmpty()) 0 else sync.removePeople(ids)
                db.addLog("sys", "Remote command", "Delete person: $n of ${ids.size} removed")
            }
            "empty_persons" -> {
                val n = sync.removeAllPeople()
                db.addLog("sys", "Remote command", "Remove all people: $n removed")
            }
            "restart" -> {
                db.addLog("sys", "Remote command", "Restart")
                scope.launch { delay(1500); if (!device.reboot()) restartApp() }
            }
            // The web app's "Sync users" runs on the gateway service, which then sends one of these per person
            // instead of a sync_users message. They are taken as a sync request, once the burst has ended.
            in PERSON_PUSH -> {
                personPushSync?.cancel()
                personPushSync = scope.launch { delay(PERSON_PUSH_QUIET_MS); db.addLog("sys", "Remote command", "Users changed on the gateway"); sync.syncUsers() }
            }
            else -> Log.i("Core", "cloud command not handled: ${c.name}")
        }
    }

    // ---------------------------------------------------------------- remote commands and settings actions
    private fun command(type: String, args: JSONObject): Pair<Boolean, String> = when (type) {
        "open_door" -> {
            val ok = door.open(args.optInt("durationSeconds", settings.relaySeconds))
            if (ok) voice.say(VoiceEvent.REMOTE_OPEN, delayMs = sounds.result(Sounds.Chime.GRANTED))
            val id = UUID.randomUUID().toString()
            db.addLog("sys", "Remote command", "Open door by admin")
            db.addLog("ok", "Admin", "Door opened from the gateway", id,
                JSONObject().put("eventId", id).put("occurredAt", Instant.now().toString()).put("type", "door_opened_remote").put("doorOpened", ok).toString())
            ok to (if (ok) "Door opened" else "Relay refused the command")
        }
        "resync" -> { settings.syncCursor = ""; if (settings.featureVersion.isNotBlank()) db.resetAllFacesToPending(); sync.syncUsers(); true to "Resync started" }
        "reboot" -> { scope.launch { delay(1500); device.reboot() }; true to "Rebooting" }
        "update_config" -> runCatching { api.fetchConfiguration(); true to "Configuration updated" }.getOrElse { false to (it.message ?: "failed") }
        else -> false to "Unknown command"
    }

    /** Starts the app again a second from now. Also used when the board does not let the app reboot it. */
    fun restartApp() {
        val launch = app.packageManager.getLaunchIntentForPackage(app.packageName) ?: return
        launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val pi = android.app.PendingIntent.getActivity(app, 0, launch, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_CANCEL_CURRENT)
        (app.getSystemService(android.content.Context.ALARM_SERVICE) as android.app.AlarmManager)
            .set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 1000, pi)
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    /** Shows a result card without touching the door. Used by the debug build to check how each card looks. */
    fun previewScan(ui: ScanUi) { if (ui is ScanUi.Repeat) repeatCardAt = ui.at + 3_000; _scan.value = ui }

    /**
     * Opens a page of the Android settings app. The kiosk lock hides the navigation bar, so it is brought back first,
     * otherwise there would be no way back. MainActivity locks it again when the terminal returns to the front.
     */
    fun openSystemSettings(ctx: android.content.Context, action: String): Boolean {
        device.applyKiosk(false)
        val intent = android.content.Intent(action)
        if (ctx !is android.app.Activity) intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { ctx.startActivity(intent); true } catch (e: Exception) { device.applyKiosk(settings.lockToApp); false }
    }

    fun testRelay(): Boolean = door.open(settings.relaySeconds)

    /**
     * Factory reset of the terminal app (not of Android): forgets every person, face, log, snapshot and setting,
     * the gateway connection and the PIN included, then starts the app again as on its first day.
     */
    fun factoryReset() {
        scope.launch(Dispatchers.IO) {
            sync.stop()
            runCatching { engine.clearAll() }
            db.clearEverything(); photos.clearPeople(); photos.clearSnapshots(); settings.clearAll()
            delay(300)
            restartApp()
        }
    }
    fun applyBrightness() { _brightness.value = settings.brightness }
    fun applyKiosk() { _lock.value = settings.lockToApp; device.applyKiosk(settings.lockToApp) }
    fun applyBoot() { device.setStartAtBoot(settings.startAtBoot) }
    fun onRecognitionChanged() { engine.applyAddFaceConfig() }
    fun reenrolAll() { db.resetAllFacesToPending(); engine.clearAll(); sync.syncNow() }
    fun saveConnection(gatewayId: String, server: String, serial: String) {
        val changed = gatewayId.trim() != settings.gatewayId || server.trim().trimEnd('/') != settings.serverUrl || serial.trim() != settings.deviceSerial
        settings.gatewayId = gatewayId; settings.serverUrl = server; settings.deviceSerial = serial
        if (!changed) return
        // a different gateway has its own key and hub, so both are fetched again before the users and the cloud link
        settings.secretKey = ""; settings.iotHost = ""; settings.syncCursor = ""
        iot.restart(); sync.reloadConfiguration(); sync.syncUsers()
    }

    companion object {
        /** Per-person messages the gateway service sends when users change; each burst leads to one users sync. */
        val PERSON_PUSH = setOf("create_person", "merge_face", "delete_face", "assign_user")
        const val PERSON_PUSH_QUIET_MS = 8_000L
        /** No faces are enrolled: say "Not recognised" after this long, once the person has settled in front of the camera. */
        const val NO_FACES_REJECT_MS = 800L
    }
}
