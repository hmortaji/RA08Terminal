package com.diba.gateway.terminal.net

import android.os.Process
import android.util.Log
import com.diba.gateway.terminal.data.Db
import com.diba.gateway.terminal.data.LinkState
import com.diba.gateway.terminal.data.PersonAccess
import com.diba.gateway.terminal.data.PhotoStore
import com.diba.gateway.terminal.data.Rules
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
 * Keeps the terminal in step with the gateway: people and photos, enrolling faces on the device, and uploading access
 * events. The door never waits for any of this.
 *
 * Users are fetched once when the app starts, and again only when asked: by a sync command from the cloud, by the
 * "Sync now" button, or when the connection settings change. The regular cycle only enrols photos and uploads events.
 */
class SyncManager(
    private val settings: Settings,
    private val db: Db,
    private val engine: FaceEngine,
    private val api: GatewayApi,
    private val device: DeviceInfo,
    private val photos: PhotoStore,
    private val runCommand: (type: String, args: JSONObject) -> Pair<Boolean, String>,
    /** Called when the configuration brought a new IoT Hub host or key, so the cloud link reconnects with them. */
    private val onConfigurationChanged: () -> Unit = {}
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

    /** Runs a cycle now (uploads events, enrols waiting photos). Does not fetch the users. */
    fun syncNow() { trigger.trySend(Unit) }

    /** Fetches the users on the next cycle, which starts now. Until it succeeds, every cycle tries again. */
    fun syncUsers() { usersWanted = true; trigger.trySend(Unit) }

    /** Fetches the access rules on the next cycle, which starts now (access_rules_changed from the cloud). */
    fun syncRules() { rulesWanted = true; trigger.trySend(Unit) }

    /** Fetches the configuration (and with it the secret key) again on the next cycle, which starts now. */
    fun reloadConfiguration() { configLoaded = false; trigger.trySend(Unit) }
    fun stop() { job?.cancel() }

    fun refreshCounters() {
        _info.value = Counters(
            people = db.people("").size, enrolled = db.enrolledCount(), problems = db.problemCount(),
            pending = db.pendingCount(), eventsWaiting = db.eventsWaiting(), lastSync = settings.lastSyncAt
        )
    }

    /** Used by the "Test connection" button. Gets the configuration, then the users. Returns a short message for the screen. */
    fun test(): String {
        if (!settings.isConfigured) return "Enter the Gateway ID first"
        return try {
            api.fetchConfiguration()?.let { db.addLog("sys", "Server set by gateway", it) }
            val t0 = System.currentTimeMillis()
            val users = api.users()
            _latency.value = (System.currentTimeMillis() - t0).toInt(); _link.value = LinkState.ONLINE; failures = 0
            "Connected in ${_latency.value} ms, ${users.size} users"
        } catch (e: HttpFailure) { "Gateway answered: ${e.message}" } catch (e: Exception) { "No answer: ${e.message ?: e.javaClass.simpleName}" }
    }

    private fun heartbeatBody() = JSONObject()
        .put("appVersion", "0.2").put("sdkVersion", engine.version).put("featureVersion", engine.featureVersion)
        .put("licenceAuthorized", engine.licensed).put("enrolledFaces", engine.faceCount())
        .put("pendingEnrolments", db.pendingCount()).put("lastSyncCursor", settings.syncCursor)
        .put("uptimeSeconds", (System.currentTimeMillis() - startedAt) / 1000)

    private var lastPurge = 0L
    @Volatile private var configLoaded = false
    @Volatile private var usersWanted = true   // true at start, so the users are fetched once when the app starts
    @Volatile private var rulesWanted = true   // likewise for the access rules; also after every users fetch
    private var rulesFetchedAt = 0L
    private var rulesFailedAt = 0L
    private var usersForRulesAt = 0L
    private val peopleLock = Any()

    /** Deletes log rows past the retention setting, with their snapshots. At most once an hour. */
    @Synchronized fun purgeLogs(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastPurge < 3_600_000L) return
        lastPurge = now
        val keep = db.purgeLogs(now - settings.logRetentionDays * 86_400_000L)
        photos.sweepSnapshots(keep)
    }

    private suspend fun cycle() {
        runCatching { purgeLogs() }.onFailure { Log.w("Sync", "purge: $it") }
        if (engine.handler != null && db.pendingCount() > 0) enrollPending()
        if (!settings.isConfigured) { _link.value = LinkState.NOT_SET_UP; return }

        try {
            // configuration first (gives the secret key and the IoT Hub host): on every start of the app,
            // whenever the key is missing, and when the hub refused the key
            if (!configLoaded || settings.secretKey.isBlank()) {
                val hostBefore = settings.iotHost; val keyBefore = settings.secretKey
                api.fetchConfiguration()?.let { db.addLog("sys", "Server set by gateway", it) }
                configLoaded = true
                if (settings.iotHost != hostBefore || settings.secretKey != keyBefore) onConfigurationChanged()
            }
            // then the users, only when asked; cleared first so a request made during the fetch is not lost
            if (usersWanted) {
                usersWanted = false
                val t0 = System.currentTimeMillis()
                val users = try { api.users() } catch (e: Exception) { usersWanted = true; throw e }
                _latency.value = (System.currentTimeMillis() - t0).toInt()
                failures = 0; _link.value = LinkState.ONLINE; _message.value = ""
                applyUsers(users)
                rulesWanted = true
            }
        } catch (e: HttpFailure) {
            failures++; _message.value = e.message ?: ""
            _link.value = if (e.code in 400..499 && e.code != 408) LinkState.OFFLINE else if (failures >= 3) LinkState.OFFLINE else LinkState.RECONNECTING
            return
        } catch (e: Exception) {
            failures++; _message.value = e.message ?: e.javaClass.simpleName
            _link.value = if (failures >= 3) LinkState.OFFLINE else LinkState.RECONNECTING
            return
        }

        runCatching { syncRulesIfDue() }.onFailure { Log.i("Sync", "access rules: $it") }

        // These endpoints are still proposals (docs/GATEWAY_ENDPOINTS_SPEC.md). Until the gateway has them,
        // their failures are only logged and do not mark the terminal offline.
        runCatching {
            api.heartbeat(heartbeatBody()).optJSONArray("commands")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.getJSONObject(i)
                    val (ok, msg) = runCatching { runCommand(c.getString("type"), c) }.getOrElse { false to (it.message ?: "failed") }
                    runCatching { api.ackCommand(c.getString("commandId"), ok, msg) }
                }
            }
        }.onFailure { Log.i("Sync", "heartbeat: $it") }
        runCatching { reportEnrolments() }.onFailure { Log.i("Sync", "enrolment results: $it") }
        runCatching { uploadEvents() }.onFailure { Log.i("Sync", "events: $it") }
        runCatching { fetchMissingPortraits() }.onFailure { Log.i("Sync", "portraits: $it") }
    }

    /**
     * Fetches the access rules when asked, once a day, and 5 minutes after a failure. A failure leaves the stored
     * rules in place and does not mark the terminal offline. Users name rules by id, so a rule edit needs only this.
     */
    private fun syncRulesIfDue() {
        val now = System.currentTimeMillis()
        val due = rulesWanted || now - rulesFetchedAt > 86_400_000L
        if (!due || now - rulesFailedAt < 300_000L) return
        rulesWanted = false
        val response = try { api.accessRules() } catch (e: Exception) {
            if (rulesFailedAt == 0L) db.addLog("sys", "Access rules not fetched", e.message ?: e.javaClass.simpleName)
            rulesWanted = true; rulesFailedAt = now
            throw e
        }
        val parsed = response.rules.mapNotNull { o -> runCatching { Rules.parseRule(o) }.getOrNull()?.let { it.id to o } }
        db.replaceRules(parsed)
        settings.defaultRuleId = response.defaultRuleId ?: ""
        rulesFetchedAt = now; rulesFailedAt = 0L; settings.rulesLoadedAt = now
        db.addLog("sys", "Access rules fetched", "${parsed.size} rules")
        // a person names a rule this gateway did not send: the users list is older than the rules, so fetch it again
        val ids = parsed.map { it.first }.toSet()
        if (db.ruleIdsInUse().any { it !in ids } && now - usersForRulesAt > 300_000L) { usersForRulesAt = now; usersWanted = true; trigger.trySend(Unit) }
    }

    /** People enrolled before photos were kept for display get their photo downloaded once, a few per cycle. */
    private fun fetchMissingPortraits() {
        var n = 0
        for ((pid, uri) in db.enrolledPhotoLinks()) {
            if (n >= 4) return
            if (photos.hasPerson(pid)) continue
            n++
            val bmp = runCatching { api.downloadPhoto(uri) }.getOrNull() ?: continue
            try { photos.savePerson(pid, bmp) } finally { bmp.recycle() }
        }
    }

    /** The users call returns the full list, so anyone no longer in it is removed from the terminal. */
    private fun applyUsers(users: List<GatewayUsers.User>) = synchronized(peopleLock) {
        val keep = HashSet<String>()
        for (u in users) {
            keep.add(u.personId)
            // the person follows one rule on this gateway, named by id; the rule itself comes from the access-rules call
            val rules = listOfNotNull(u.accessRuleId)
            db.upsertPerson(PersonAccess(u.personId, u.name, u.status, u.validFrom, u.validTo, rules))
            val photoIds = u.photos.map { it.photoId }.toSet()
            for (ph in u.photos) db.putPhoto(ph.photoId, u.personId, ph.version, ph.uri, null)?.let(engine::remove)
            for (old in db.photosForPerson(u.personId)) if (old !in photoIds) { db.face(old)?.faceToken?.let(engine::remove); db.deletePhoto(old) }
            if (u.photos.isEmpty()) photos.deletePerson(u.personId)
        }
        var removed = 0
        for (pid in db.personIds()) if (pid !in keep) { removePerson(pid); removed++ }
        settings.lastSyncAt = System.currentTimeMillis()
        db.addLog("sys", "Users fetched", "${users.size} users" + if (removed > 0) ", $removed removed" else "")
        refreshCounters()
    }

    /** Takes a person off the terminal: their faces in the engine, their photos and their record. */
    private fun removePerson(pid: String) {
        db.tokensForPerson(pid).forEach { engine.remove(it.second) }
        db.photosForPerson(pid).forEach(db::deletePhoto); db.deletePerson(pid); photos.deletePerson(pid)
    }

    /**
     * Removes the people a delete_person command names. [userIds] are compared as [IotHub.normaliseId] gives them.
     * Returns how many were removed.
     */
    fun removePeople(userIds: Set<String>): Int = synchronized(peopleLock) {
        var n = 0
        for (pid in db.personIds()) if (IotHub.normaliseId(pid) in userIds) { removePerson(pid); n++ }
        refreshCounters()
        n
    }

    /** Removes everyone from the terminal (empty_persons). Returns how many were removed. */
    fun removeAllPeople(): Int = synchronized(peopleLock) {
        val ids = db.personIds()
        ids.forEach(::removePerson)
        refreshCounters()
        ids.size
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
                    // keep a small copy to show on the Users screen and the result card
                    runCatching { photos.savePerson(f.personId, bmp) }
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
    }
}
