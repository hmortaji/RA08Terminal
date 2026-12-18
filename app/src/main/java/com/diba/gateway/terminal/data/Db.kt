package com.diba.gateway.terminal.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

/** Local copy of people, photos, rules and the event log. Everything the door needs works offline from here. */
class Db(ctx: Context) : SQLiteOpenHelper(ctx, "terminal.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE person(person_id TEXT PRIMARY KEY, name TEXT, status TEXT, valid_from TEXT, valid_to TEXT, rules TEXT)")
        db.execSQL("CREATE TABLE face(photo_id TEXT PRIMARY KEY, person_id TEXT, version TEXT, uri TEXT, uri_expires TEXT, face_token TEXT, status TEXT, reason TEXT, details TEXT, reported INTEGER DEFAULT 0)")
        db.execSQL("CREATE INDEX face_token_idx ON face(face_token)")
        db.execSQL("CREATE TABLE rule(rule_id TEXT PRIMARY KEY, json TEXT)")
        db.execSQL("CREATE TABLE log(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, kind TEXT, title TEXT, detail TEXT, event_id TEXT, payload TEXT, uploaded INTEGER DEFAULT 0, snapshot TEXT)")
        db.execSQL("CREATE INDEX log_ts_idx ON log(ts)")
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) {
            db.execSQL("ALTER TABLE log ADD COLUMN snapshot TEXT")
            db.execSQL("CREATE INDEX IF NOT EXISTS log_ts_idx ON log(ts)")
        }
        // rules now come from the access-rules endpoint in a new format; the next sync fills them again
        if (o < 3) db.execSQL("DELETE FROM rule")
    }

    // ---- people and rules ----
    @Synchronized fun upsertPerson(a: PersonAccess) {
        val cv = ContentValues().apply {
            put("person_id", a.personId); put("name", a.name); put("status", a.status)
            put("valid_from", a.validFrom); put("valid_to", a.validTo); put("rules", a.ruleIds.joinToString(","))
        }
        writableDatabase.insertWithOnConflict("person", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized fun person(id: String): PersonAccess? =
        readableDatabase.rawQuery("SELECT person_id,name,status,valid_from,valid_to,rules FROM person WHERE person_id=?", arrayOf(id)).use {
            if (!it.moveToFirst()) null else PersonAccess(
                it.getString(0), it.getString(1) ?: "", it.getString(2) ?: "active", it.getString(3), it.getString(4),
                (it.getString(5) ?: "").split(",").filter { s -> s.isNotBlank() })
        }

    /** Replaces every stored rule with [rules] (the full list for this gateway), as raw JSON keyed by rule id. */
    @Synchronized fun replaceRules(rules: List<Pair<String, JSONObject>>) {
        val w = writableDatabase
        w.beginTransaction()
        try {
            w.execSQL("DELETE FROM rule")
            for ((id, json) in rules) w.insertWithOnConflict("rule", null,
                ContentValues().apply { put("rule_id", id); put("json", json.toString()) }, SQLiteDatabase.CONFLICT_REPLACE)
            w.setTransactionSuccessful()
        } finally { w.endTransaction() }
        cachedRules = null
    }
    @Volatile private var cachedRules: Map<String, AccessRule>? = null
    /** Read on every recognition, so kept in memory until the rules change. */
    @Synchronized fun rules(): Map<String, AccessRule> = cachedRules ?: HashMap<String, AccessRule>().also { m ->
        readableDatabase.rawQuery("SELECT json FROM rule", null).use { c ->
            while (c.moveToNext()) runCatching { Rules.parseRule(JSONObject(c.getString(0))) }.getOrNull()?.let { m[it.id] = it }
        }
        cachedRules = m
    }
    @Synchronized fun ruleIdsInUse(): Set<String> = HashSet<String>().also { s ->
        readableDatabase.rawQuery("SELECT DISTINCT rules FROM person WHERE rules IS NOT NULL AND rules<>''", null).use {
            while (it.moveToNext()) it.getString(0).split(',').filter(String::isNotBlank).forEach(s::add)
        }
    }

    @Synchronized fun face(photoId: String): FaceRow? =
        readableDatabase.rawQuery("SELECT photo_id,person_id,version,uri,face_token,status,reason FROM face WHERE photo_id=?", arrayOf(photoId)).use { if (it.moveToFirst()) faceRow(it) else null }

    private fun faceRow(c: android.database.Cursor) = FaceRow(c.getString(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3) ?: "", c.getString(4), c.getString(5) ?: "pending", c.getString(6))

    /** Stores a photo from the gateway. Returns the old face token if the picture changed and must be removed from the face engine. */
    @Synchronized fun putPhoto(photoId: String, personId: String, version: String, uri: String, expires: String?): String? {
        val old = face(photoId)
        val changed = old == null || old.version != version
        // a download that failed gets another try when the gateway sends a fresh link (for example a renewed SAS token)
        val retry = !changed && old?.status == "download_failed" && old.uri != uri
        val cv = ContentValues().apply {
            put("photo_id", photoId); put("person_id", personId); put("version", version); put("uri", uri); put("uri_expires", expires)
            if (changed || retry) { put("status", "pending"); putNull("reason"); putNull("face_token"); put("reported", 0) }
        }
        if (old == null) writableDatabase.insert("face", null, cv)
        else writableDatabase.update("face", cv, "photo_id=?", arrayOf(photoId))
        return if (changed) old?.faceToken else null
    }

    @Synchronized fun pendingFaces(limit: Int): List<FaceRow> = ArrayList<FaceRow>().also { l ->
        readableDatabase.rawQuery("SELECT photo_id,person_id,version,uri,face_token,status,reason FROM face WHERE status='pending' LIMIT ?", arrayOf(limit.toString())).use { while (it.moveToNext()) l.add(faceRow(it)) }
    }
    @Synchronized fun pendingCount(): Int = scalar("SELECT COUNT(*) FROM face WHERE status='pending'")

    @Synchronized fun setFaceResult(photoId: String, status: String, token: String?, reason: String?, details: String?) {
        writableDatabase.update("face", ContentValues().apply { put("status", status); put("face_token", token); put("reason", reason); put("details", details); put("reported", 0) }, "photo_id=?", arrayOf(photoId))
    }
    /** Marks every photo for download and enrolment again (for example after the face model changed). */
    @Synchronized fun resetAllFacesToPending() { writableDatabase.execSQL("UPDATE face SET status='pending', face_token=NULL, reason=NULL, reported=0") }
    @Synchronized fun updateUri(photoId: String, uri: String) { writableDatabase.execSQL("UPDATE face SET uri=? WHERE photo_id=?", arrayOf(uri, photoId)) }

    @Synchronized fun unreportedResults(limit: Int): List<JSONObject> = ArrayList<JSONObject>().also { l ->
        readableDatabase.rawQuery("SELECT photo_id,person_id,version,status,reason,details FROM face WHERE reported=0 AND status<>'pending' LIMIT ?", arrayOf(limit.toString())).use {
            while (it.moveToNext()) l.add(JSONObject().put("photoId", it.getString(0)).put("personId", it.getString(1)).put("version", it.getString(2))
                .put("status", it.getString(3)).apply {
                    it.getString(4)?.let { r -> put("reason", r) }
                    it.getString(5)?.let { d -> runCatching { put("details", JSONObject(d)) } }
                })
        }
    }
    @Synchronized fun markReported(photoIds: List<String>) { photoIds.forEach { writableDatabase.execSQL("UPDATE face SET reported=1 WHERE photo_id=?", arrayOf(it)) } }

    @Synchronized fun tokensForPerson(personId: String): List<Pair<String, String>> = ArrayList<Pair<String, String>>().also { l ->
        readableDatabase.rawQuery("SELECT photo_id,face_token FROM face WHERE person_id=? AND face_token IS NOT NULL", arrayOf(personId)).use { while (it.moveToNext()) l.add(it.getString(0) to it.getString(1)) }
    }
    @Synchronized fun allTokens(): List<String> = ArrayList<String>().also { l ->
        readableDatabase.rawQuery("SELECT face_token FROM face WHERE face_token IS NOT NULL", null).use { while (it.moveToNext()) l.add(it.getString(0)) }
    }
    @Synchronized fun deletePhoto(photoId: String) { writableDatabase.delete("face", "photo_id=?", arrayOf(photoId)) }
    @Synchronized fun photosForPerson(personId: String): List<String> = ArrayList<String>().also { l ->
        readableDatabase.rawQuery("SELECT photo_id FROM face WHERE person_id=?", arrayOf(personId)).use { while (it.moveToNext()) l.add(it.getString(0)) }
    }
    @Synchronized fun personIds(): List<String> = ArrayList<String>().also { l ->
        readableDatabase.rawQuery("SELECT person_id FROM person", null).use { while (it.moveToNext()) l.add(it.getString(0)) }
    }
    @Synchronized fun deletePerson(personId: String) { writableDatabase.delete("person", "person_id=?", arrayOf(personId)) }
    /** Factory reset: every person, face, rule and log row. */
    @Synchronized fun clearEverything() { clearPeople(); writableDatabase.execSQL("DELETE FROM log") }
    @Synchronized fun clearPeople() { writableDatabase.execSQL("DELETE FROM person"); writableDatabase.execSQL("DELETE FROM face"); writableDatabase.execSQL("DELETE FROM rule"); cachedRules = null }

    /** Person for a face token seen by the camera. */
    @Synchronized fun personByToken(token: String): PersonAccess? {
        val pid = readableDatabase.rawQuery("SELECT person_id FROM face WHERE face_token=? LIMIT 1", arrayOf(token)).use { if (it.moveToFirst()) it.getString(0) else null } ?: return null
        return person(pid)
    }

    // ---- counts and lists for the Users tab ----
    @Synchronized fun enrolledCount(): Int = scalar("SELECT COUNT(DISTINCT person_id) FROM face WHERE status='enrolled'")
    @Synchronized fun problemCount(): Int = scalar("SELECT COUNT(DISTINCT person_id) FROM face WHERE status IN ('rejected','download_failed','error')")

    @Synchronized fun people(query: String): List<PersonRow> =
        personRows("p.name LIKE ? ORDER BY p.name COLLATE NOCASE LIMIT 200", "%${query.trim()}%")

    /** One person, as the Users list shows them. */
    @Synchronized fun personRow(id: String): PersonRow? = personRows("p.person_id=?", id).firstOrNull()

    private fun personRows(where: String, arg: String): List<PersonRow> = ArrayList<PersonRow>().also { l ->
        readableDatabase.rawQuery(
            "SELECT p.person_id,p.name,p.status,p.valid_from,p.valid_to,p.rules," +
            " (SELECT CASE WHEN SUM(f.status='enrolled')>0 THEN 'enrolled' WHEN SUM(f.status IN('rejected','error','download_failed'))>0 THEN 'rejected' WHEN COUNT(f.photo_id)=0 THEN 'nophoto' ELSE 'pending' END FROM face f WHERE f.person_id=p.person_id)," +
            " (SELECT f.reason FROM face f WHERE f.person_id=p.person_id AND f.reason IS NOT NULL LIMIT 1)" +
            " FROM person p WHERE " + where, arrayOf(arg)).use {
            while (it.moveToNext()) {
                val st = it.getString(6) ?: "nophoto"; val reason = it.getString(7) ?: ""
                val detail = when (st) { "rejected" -> reasonText(reason); "pending" -> "Downloading photo"; "nophoto" -> "No photo yet"; else -> if (it.getString(2).equals("active", true)) "Active" else "Not active" }
                val access = PersonAccess(it.getString(0), it.getString(1) ?: "", it.getString(2) ?: "active", it.getString(3), it.getString(4),
                    (it.getString(5) ?: "").split(",").filter { s -> s.isNotBlank() })
                l.add(PersonRow(it.getString(0), it.getString(1) ?: "", detail, st, reason, access))
            }
        }
    }

    /** How many people follow each rule id; people with no rule are counted under "". */
    @Synchronized fun peoplePerRule(): Map<String, Int> = HashMap<String, Int>().also { m ->
        readableDatabase.rawQuery("SELECT rules, COUNT(*) FROM person GROUP BY rules", null).use { c ->
            while (c.moveToNext()) {
                val ids = (c.getString(0) ?: "").split(',').filter(String::isNotBlank)
                if (ids.isEmpty()) m[""] = (m[""] ?: 0) + c.getInt(1) else ids.forEach { id -> m[id] = (m[id] ?: 0) + c.getInt(1) }
            }
        }
    }

    private fun reasonText(r: String) = when (r) {
        "no_face" -> "No face in the photo"; "blur" -> "Photo too blurred"; "brightness" -> "Photo too dark or bright"
        "pose" -> "Face turned away"; "small_face" -> "Face too small"; "multiple_faces" -> "More than one face"
        "occlusion" -> "Face covered"; "http_404", "http_403" -> "Photo not available"; else -> "Could not enrol"
    }

    // ---- log ----
    @Synchronized fun addLog(kind: String, title: String, detail: String, eventId: String? = null, payload: String? = null, snapshot: String? = null): Long =
        writableDatabase.insert("log", null, ContentValues().apply {
            put("ts", System.currentTimeMillis()); put("kind", kind); put("title", title); put("detail", detail)
            put("event_id", eventId); put("payload", payload); put("uploaded", if (eventId == null) 1 else 0); put("snapshot", snapshot)
        })

    /** The newest log rows of one kind ("all" for every kind), whose title or detail contains [query] when it is not blank. */
    @Synchronized fun logs(filter: String, limit: Int = 100, query: String = ""): List<LogRow> = ArrayList<LogRow>().also { l ->
        val cond = ArrayList<String>(); val args = ArrayList<String>()
        if (filter != "all") { cond.add("kind=?"); args.add(filter) }
        if (query.isNotBlank()) {
            val like = "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            cond.add("(title LIKE ? ESCAPE '\\' OR detail LIKE ? ESCAPE '\\')"); args.add(like); args.add(like)
        }
        val where = if (cond.isEmpty()) "" else "WHERE " + cond.joinToString(" AND ")
        readableDatabase.rawQuery("SELECT id,ts,kind,title,detail,snapshot FROM log $where ORDER BY id DESC LIMIT $limit", args.toTypedArray().takeIf { it.isNotEmpty() }).use {
            while (it.moveToNext()) l.add(LogRow(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3) ?: "", it.getString(4) ?: "", it.getString(5)))
        }
    }
    @Synchronized fun pendingEvents(limit: Int): List<Pair<String, String>> = ArrayList<Pair<String, String>>().also { l ->
        readableDatabase.rawQuery("SELECT event_id,payload FROM log WHERE uploaded=0 AND payload IS NOT NULL ORDER BY id LIMIT ?", arrayOf(limit.toString())).use { while (it.moveToNext()) l.add(it.getString(0) to it.getString(1)) }
    }
    @Synchronized fun eventsWaiting(): Int = scalar("SELECT COUNT(*) FROM log WHERE uploaded=0 AND payload IS NOT NULL")
    @Synchronized fun markUploadedByEventIds(ids: Set<String>) { ids.forEach { writableDatabase.execSQL("UPDATE log SET uploaded=1 WHERE event_id=?", arrayOf(it)) } }
    /**
     * Deletes log rows older than [cutoff], uploaded or not, and anything past the newest [keepMax] rows.
     * Returns the snapshot names still referenced, so files of deleted rows can be removed.
     */
    @Synchronized fun purgeLogs(cutoff: Long, keepMax: Int = 5000): Set<String> {
        writableDatabase.execSQL("DELETE FROM log WHERE ts < ?", arrayOf<Any>(cutoff))
        writableDatabase.execSQL("DELETE FROM log WHERE id NOT IN (SELECT id FROM log ORDER BY id DESC LIMIT $keepMax)")
        return HashSet<String>().also { s ->
            readableDatabase.rawQuery("SELECT snapshot FROM log WHERE snapshot IS NOT NULL", null).use { while (it.moveToNext()) s.add(it.getString(0)) }
        }
    }

    /** One stored photo link per person whose face is enrolled, for people whose display photo is missing. */
    @Synchronized fun enrolledPhotoLinks(): List<Pair<String, String>> = ArrayList<Pair<String, String>>().also { l ->
        readableDatabase.rawQuery("SELECT person_id, MIN(uri) FROM face WHERE status='enrolled' GROUP BY person_id", null).use { while (it.moveToNext()) l.add(it.getString(0) to it.getString(1)) }
    }

    private fun scalar(sql: String): Int = readableDatabase.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
}
