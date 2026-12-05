package com.diba.gateway.terminal.core

import android.app.Application
import android.hardware.Camera
import android.util.Log
import com.diba.gateway.terminal.data.BootStep
import com.diba.gateway.terminal.data.Db
import com.diba.gateway.terminal.data.LinkState
import com.diba.gateway.terminal.data.PhotoStore
import com.diba.gateway.terminal.data.Rules
import com.diba.gateway.terminal.data.ScanUi
import com.diba.gateway.terminal.data.Screen
import com.diba.gateway.terminal.data.Settings
import com.diba.gateway.terminal.data.StepState
import com.diba.gateway.terminal.device.DeviceInfo
import com.diba.gateway.terminal.device.Door
import com.diba.gateway.terminal.face.CameraSource
import com.diba.gateway.terminal.face.FaceEngine
import com.diba.gateway.terminal.face.Recognizer
import com.diba.gateway.terminal.net.GatewayApi
import com.diba.gateway.terminal.net.SyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
    val engine = FaceEngine(app, settings)
    val api = GatewayApi(settings, device)
    val photos = PhotoStore(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val sync = SyncManager(settings, db, engine, api, device, photos) { type, args -> command(type, args) }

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
    private val _engineProblem = MutableStateFlow<String?>(null)
    val engineProblem: StateFlow<String?> = _engineProblem
    private val _brightness = MutableStateFlow(settings.brightness)
    val brightness: StateFlow<Int> = _brightness
    private val _lock = MutableStateFlow(settings.lockToApp)
    val lock: StateFlow<Boolean> = _lock

    val link: StateFlow<LinkState> get() = sync.link
    val latency: StateFlow<Int> get() = sync.latency

    @Volatile private var lastActivity = System.currentTimeMillis()
    @Volatile private var faceSince = 0L
    @Volatile private var decided = false
    @Volatile private var lastGrantAt = 0L
    @Volatile private var lastDeniedAt = 0L
    private var started = false

    private val recognizer = Recognizer(engine, settings, { camera.rotation }, object : Recognizer.Listener {
        override fun onFaces(count: Int) = faces(count)
        override fun onMatch(tokenHex: String, score: Float, trackId: Long) { scope.launch(Dispatchers.IO) { matched(tokenHex, score) } }
        override fun onReject(liveness: Boolean, trackId: Long) { scope.launch(Dispatchers.IO) { rejected(liveness) } }
    })
    val camera: CameraSource = CameraSource({ displayDegrees() }) { data, w, h -> recognizer.offerFrame(data, w, h) }

    @Suppress("DEPRECATION")
    private fun displayDegrees(): Int {
        val wm = app.getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager
        return when (wm.defaultDisplay.rotation) { android.view.Surface.ROTATION_90 -> 90; android.view.Surface.ROTATION_180 -> 180; android.view.Surface.ROTATION_270 -> 270; else -> 0 }
    }

    // ---------------------------------------------------------------- boot
    @Synchronized fun boot() {
        if (started) return
        started = true
        scope.launch(Dispatchers.IO) { runBoot() }
        scope.launch { ticker() }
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
            step(3, StepState.RUNNING)
            if (!settings.isConfigured) { delay(300); step(3, StepState.SKIPPED, "Not set up") }
            else {
                var waited = 0
                while (sync.link.value == LinkState.RECONNECTING && waited < 7000) { delay(250); waited += 250 }
                if (sync.link.value == LinkState.ONLINE) step(3, StepState.DONE, "${sync.latency.value} ms") else step(3, StepState.SKIPPED, "Offline, continuing")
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
            _bootTitle.value = "Ready"; _bootSub.value = "Opening the camera"
            delay(900)
        } catch (t: Throwable) {
            Log.e("Core", "boot failed", t)
            _bootTitle.value = "Started with problems"; _bootSub.value = t.message ?: ""
            delay(1500)
        }
        recognizer.start()
        lastActivity = System.currentTimeMillis()
        setScreen(Screen.SCAN)
    }

    // ---------------------------------------------------------------- screens
    fun setScreen(s: Screen) {
        _screen.value = s
        recognizer.enabled = s == Screen.SCAN || s == Screen.SAVER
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
            when (val s = _scan.value) {
                is ScanUi.Granted -> if (now - s.at > (s.seconds * 1000L + 1500)) _scan.value = ScanUi.Idle
                is ScanUi.Denied -> if (now - s.at > 3500) _scan.value = ScanUi.Idle
                else -> {}
            }
            if (_screen.value == Screen.SCAN && !_faceInView.value && _scan.value == ScanUi.Idle &&
                now - lastActivity > settings.saverSeconds * 1000L) setScreen(Screen.SAVER)
            // a face stayed in front of the camera without any decision
            if (_faceInView.value && !decided && faceSince > 0 && now - faceSince > 5000 && _screen.value == Screen.SCAN) {
                decided = true; scope.launch(Dispatchers.IO) { rejected(false) }
            }
        }
    }

    // ---------------------------------------------------------------- face decisions
    private fun faces(count: Int) {
        val now = System.currentTimeMillis()
        if (count > 0) {
            lastActivity = now
            if (!_faceInView.value) { faceSince = now; decided = false }
            _faceInView.value = true
            if (_screen.value == Screen.SAVER) setScreen(Screen.SCAN)
        } else if (_faceInView.value) {
            _faceInView.value = false; faceSince = 0; decided = false
        }
    }

    private fun matched(token: String, score: Float) {
        val now = System.currentTimeMillis()
        if (now - lastGrantAt < settings.relaySeconds * 1000L + 1000) return
        decided = true
        val person = db.personByToken(token)
        if (person == null) { rejected(false); return }
        when (val v = Rules.check(person, db.rules(), now)) {
            Rules.Verdict.ALLOWED -> {
                val opened = door.open(settings.relaySeconds)
                lastGrantAt = now
                _scan.value = ScanUi.Granted(person.name, score.toInt(), settings.relaySeconds, now, settings.showName, person.personId)
                logEvent("face_granted", person.personId, person.name, score, null, opened)
            }
            else -> {
                val (title, reason) = when (v) {
                    Rules.Verdict.OUTSIDE_HOURS -> "Outside your hours" to "outside_schedule"
                    Rules.Verdict.EXPIRED -> "Access has ended" to "expired"
                    Rules.Verdict.NOT_YET_VALID -> "Access has not started" to "not_yet_valid"
                    else -> "Access not allowed" to "inactive"
                }
                deny(title, if (settings.showName) person.name else "Please see reception", true, "face_denied", person.personId, person.name, score, reason)
            }
        }
    }

    private fun rejected(liveness: Boolean) {
        val now = System.currentTimeMillis()
        if (now - lastDeniedAt < 3000 || now - lastGrantAt < settings.relaySeconds * 1000L + 1000) return
        decided = true
        if (liveness) deny("Look at the camera", "Face the screen directly, without a photo or phone", true, "face_denied", null, "Live check failed", 0f, "liveness_failed")
        else deny("Not recognised", "Ask reception to add or update your photo", false, "face_denied", null, "Unknown face", 0f, "unknown_face")
    }

    private fun deny(title: String, detail: String, warning: Boolean, type: String, personId: String?, who: String, score: Float, reason: String) {
        lastDeniedAt = System.currentTimeMillis()
        _scan.value = ScanUi.Denied(title, detail, warning, lastDeniedAt)
        logEvent(type, personId, who, score, reason, false)
    }

    private fun logEvent(type: String, personId: String?, who: String, score: Float, reason: String?, opened: Boolean) {
        val id = UUID.randomUUID().toString()
        val payload = JSONObject().put("eventId", id).put("occurredAt", Instant.now().toString()).put("type", type)
            .put("personId", personId ?: JSONObject.NULL).put("score", score.toDouble()).put("reason", reason ?: JSONObject.NULL)
            .put("doorOpened", opened).put("snapshot", JSONObject.NULL)
        val granted = type == "face_granted"
        val detail = if (granted) "Door ${if (opened) "opened" else "did not open"} · score ${score.toInt()}" else (reason ?: "").replace('_', ' ').replaceFirstChar { it.uppercase() }
        // the camera picture of the person at the door, kept with the log entry
        val snapshot = recognizer.snapshotJpeg()?.let { runCatching { photos.saveSnapshot(id, it) }.getOrNull() }
        db.addLog(if (granted) "ok" else "bad", who, detail, id, payload.toString(), snapshot)
        sync.syncNow()
    }

    // ---------------------------------------------------------------- remote commands and settings actions
    private fun command(type: String, args: JSONObject): Pair<Boolean, String> = when (type) {
        "open_door" -> {
            val ok = door.open(args.optInt("durationSeconds", settings.relaySeconds))
            val id = UUID.randomUUID().toString()
            db.addLog("sys", "Remote command", "Open door by admin")
            db.addLog("ok", "Admin", "Door opened from the gateway", id,
                JSONObject().put("eventId", id).put("occurredAt", Instant.now().toString()).put("type", "door_opened_remote").put("doorOpened", ok).toString())
            ok to (if (ok) "Door opened" else "Relay refused the command")
        }
        "resync" -> { settings.syncCursor = ""; if (settings.featureVersion.isNotBlank()) db.resetAllFacesToPending(); true to "Resync started" }
        "reboot" -> { scope.launch { delay(1500); device.reboot() }; true to "Rebooting" }
        "update_config" -> runCatching { api.fetchConfiguration(); true to "Configuration updated" }.getOrElse { false to (it.message ?: "failed") }
        else -> false to "Unknown command"
    }

    /** Shows a result card without touching the door. Used by the debug build to check how each card looks. */
    fun previewScan(ui: ScanUi) { _scan.value = ui }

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
    fun applyBrightness() { _brightness.value = settings.brightness }
    fun applyKiosk() { _lock.value = settings.lockToApp; device.applyKiosk(settings.lockToApp) }
    fun applyBoot() { device.setStartAtBoot(settings.startAtBoot) }
    fun onRecognitionChanged() { engine.applyAddFaceConfig() }
    fun reenrolAll() { db.resetAllFacesToPending(); engine.clearAll(); sync.syncNow() }
    fun saveConnection(gatewayId: String, server: String, serial: String) {
        settings.gatewayId = gatewayId; settings.serverUrl = server; settings.deviceSerial = serial; settings.secretKey = ""
        settings.syncCursor = ""; sync.syncNow()
    }
}
