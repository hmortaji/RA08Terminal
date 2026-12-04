package com.diba.gateway.terminal.net

import android.os.Process
import android.util.Log
import com.diba.gateway.terminal.data.Db
import com.diba.gateway.terminal.data.LinkState
import com.diba.gateway.terminal.data.PersonAccess
import com.diba.gateway.terminal.data.Settings
import com.diba.gateway.terminal.device.DeviceInfo
import com.diba.gateway.terminal.face.Enrol
import com.diba.gateway.terminal.face.FaceEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Keeps the terminal in step with the gateway: heartbeat and commands, people and photos, enrolling faces on the device,
 * and uploading access events. The door never waits for any of this.
 */
class SyncManager(
    private val settings: Settings,
    private val db: Db,
    private val engine: FaceEngine,
    private val api: GatewayApi,
    private val device: DeviceInfo,
    private val runCommand: (type: String, args: JSONObject) -> Pair<Boolean, String>
) {
    private val _link = MutableStateFlow(if (settings.isConfigured) LinkState.RECONNECTING else LinkState.NOT_SET_UP)
    val link: StateFlow<LinkState> = _link
    private val _latency = MutableStateFlow(0)
    val latency: StateFlow<Int> = _latency
    private val _info = MutableStateFlow(Counters())
    val info: StateFlow<Counters> = _info
    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message

    data class Counters(val people: Int = 0, val enrolled: Int = 0, val problems: Int = 0, val pending: Int = 0, val eventsWaiting: Int = 0, val lastSync: Long = 0)

    private val trigger = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null
    private var failures = 0
    private val startedAt = System.currentTimeMillis()

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            while (isActive) {
                try { cycle() } catch (t: Throwable) { Log.w("Sync", "cycle: $t") }
                refreshCounters()
                // wake early when asked, or when photos are still waiting to be enrolled
                val wait = if (db.pendingCount() > 0 && engine.handler != null) 1500L else 45000L
                withTimeoutOrNull(wait) { trigger.receive() }
            }
        }
    }

    fun syncNow() { trigger.trySend(Unit) }
    fun stop() { job?.cancel() }

    fun refreshCounters() {
        _info.value = Counters(
            people = db.people("").size, enrolled = db.enrolledCount(), problems = db.problemCount(),
            pending = db.pendingCount(), eventsWaiting = db.eventsWaiting(), lastSync = settings.lastSyncAt
        )
    }

    /** Used by the "Test connection" button. Returns a short message for the screen. */
    fun test(): String {
        if (!settings.isConfigured) return "Enter the Gateway ID first"
        return try {
            api.fetchConfiguration()
            val t0 = System.currentTimeMillis()
            api.heartbeat(heartbeatBody())
            _latency.value = (System.currentTimeMillis() - t0).toInt(); _link.value = LinkState.ONLINE; failures = 0
            "Connected in ${_latency.value} ms"
        } catch (e: HttpFailure) { "Gateway answered: ${e.message}" } catch (e: Exception) { "No answer: ${e.message ?: e.javaClass.simpleName}" }
    }

    private fun heartbeatBody() = JSONObject()
        .put("appVersion", "0.2").put("sdkVersion", engine.version).put("featureVersion", engine.featureVersion)
        .put("licenceAuthorized", engine.licensed).put("enrolledFaces", engine.faceCount())
        .put("pendingEnrolments", db.pendingCount()).put("lastSyncCursor", settings.syncCursor)
        .put("uptimeSeconds", (System.currentTimeMillis() - startedAt) / 1000)

    private suspend fun cycle() {
        if (engine.handler != null && db.pendingCount() > 0) enrollPending()
        if (!settings.isConfigured) { _link.value = LinkState.NOT_SET_UP; return }

        try {
            if (settings.secretKey.isBlank()) runCatching { api.fetchConfiguration() }
            val t0 = System.currentTimeMillis()
            val hb = api.heartbeat(heartbeatBody())
            _latency.value = (System.currentTimeMillis() - t0).toInt()
            failures = 0; _link.value = LinkState.ONLINE; _message.value = ""
            hb.optJSONArray("commands")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.getJSONObject(i)
                    val (ok, msg) = runCatching { runCommand(c.getString("type"), c) }.getOrElse { false to (it.message ?: "failed") }
                    runCatching { api.ackCommand(c.getString("commandId"), ok, msg) }
                }
            }
            syncPeople()
            reportEnrolments()
            uploadEvents()
        } catch (e: HttpFailure) {
            failures++; _message.value = e.message ?: ""
            _link.value = if (e.code in 400..499 && e.code != 408) LinkState.OFFLINE else if (failures >= 3) LinkState.OFFLINE else LinkState.RECONNECTING
        } catch (e: Exception) {
            failures++; _message.value = e.message ?: e.javaClass.simpleName
            _link.value = if (failures >= 3) LinkState.OFFLINE else LinkState.RECONNECTING
        }
    }

    private fun syncPeople() {
        var guard = 0
        do {
            val r = api.sync(settings.syncCursor)
            if (r.optBoolean("fullResync")) { engine.clearAll(); db.clearPeople() }
            r.optJSONArray("rules")?.let { for (i in 0 until it.length()) db.upsertRule(it.getJSONObject(i)) }
            r.optJSONArray("removedRuleIds")?.let { for (i in 0 until it.length()) db.deleteRule(it.getString(i)) }
            r.optJSONArray("people")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val p = arr.getJSONObject(i)
                    val pid = p.getString("personId")
                    val rules = ArrayList<String>().also { l -> p.optJSONArray("rules")?.let { a -> for (k in 0 until a.length()) l.add(a.getString(k)) } }
                    db.upsertPerson(PersonAccess(pid, p.optString("name"), p.optString("status", "active"),
                        p.optString("validFrom").takeIf { it.isNotBlank() && it != "null" }, p.optString("validTo").takeIf { it.isNotBlank() && it != "null" }, rules))
                    p.optJSONArray("photos")?.let { ph ->
                        for (k in 0 until ph.length()) {
                            val o = ph.getJSONObject(k)
                            val stale = db.putPhoto(o.getString("photoId"), pid, o.optString("version"), o.getString("uri"), o.optString("uriExpiresAt").takeIf { it.isNotBlank() })
                            if (stale != null) engine.remove(stale)
                        }
                    }
                }
            }
            r.optJSONArray("removedPhotoIds")?.let { arr ->
                for (i in 0 until arr.length()) { val id = arr.getString(i); db.face(id)?.faceToken?.let(engine::remove); db.deletePhoto(id) }
            }
            r.optJSONArray("removedPersonIds")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val pid = arr.getString(i)
                    db.tokensForPerson(pid).forEach { engine.remove(it.second) }
                    db.photosForPerson(pid).forEach(db::deletePhoto); db.deletePerson(pid)
                }
            }
            r.optString("cursor").takeIf { it.isNotBlank() }?.let { settings.syncCursor = it }
            settings.lastSyncAt = System.currentTimeMillis()
            db.addLog("sys", "Sync finished", "${r.optJSONArray("people")?.length() ?: 0} people changed")
        } while (r.optBoolean("hasMore") && ++guard < 20)
    }

    /** Downloads and enrols waiting photos one at a time. Runs at background priority and never blocks recognition. */
    private suspend fun enrollPending() {
        var n = 0
        for (f in db.pendingFaces(6)) {
            if (!currentCoroutineContext().isActive) return
            var uri = f.uri
            var retried = false
            while (true) {
                try {
                    val bmp = api.downloadPhoto(uri)
                    try {
                        when (val e = engine.enroll(bmp)) {
                            is Enrol.Ok -> db.setFaceResult(f.photoId, "enrolled", e.token, null, null)
                            is Enrol.Rejected -> db.setFaceResult(f.photoId, "rejected", null, e.reason, e.details.toString())
                            is Enrol.Failed -> db.setFaceResult(f.photoId, "error", null, "error", JSONObject().put("message", e.message).toString())
                        }
                    } finally { bmp.recycle() }
                    break
                } catch (e: HttpFailure) {
                    if ((e.code == 401 || e.code == 403) && !retried && settings.isConfigured) {
                        retried = true
                        val fresh = runCatching { api.photoLinks(listOf(f.photoId))[f.photoId] }.getOrNull()
                        if (fresh != null) { db.updateUri(f.photoId, fresh); uri = fresh; continue }
                    }
                    db.setFaceResult(f.photoId, "download_failed", null, "http_${e.code}", null); break
                } catch (e: Exception) {
                    db.setFaceResult(f.photoId, "download_failed", null, "network", null); break
                }
            }
            n++; delay(150)
        }
        if (n > 0) db.addLog("sys", "Enrolled photos", "$n photos processed")
    }

    private fun reportEnrolments() {
        val rows = db.unreportedResults(50)
        if (rows.isEmpty()) return
        api.postEnrolments(rows)
        db.markReported(rows.map { it.getString("photoId") })
    }

    private fun uploadEvents() {
        val pending = db.pendingEvents(50)
        if (pending.isEmpty()) return
        val accepted = api.postEvents(pending.map { JSONObject(it.second) })
        db.markUploadedByEventIds(accepted)
        db.trimLogs()
    }
}
