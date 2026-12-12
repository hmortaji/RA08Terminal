package com.diba.gateway.terminal.net

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Reads the response of GET /api/gateway/edge/users. The exact shape is not confirmed yet, so this accepts the
 * common variants: a bare array, or an object holding the array under users, people, data, items or result,
 * and several names for each field. Each response is the full list of users for the gateway.
 */
object GatewayUsers {
    data class Photo(val photoId: String, val uri: String, val version: String)
    /** [accessRuleId]: the rule this person follows on this gateway (effectiveAccessRuleId); null = any time. */
    data class User(val personId: String, val name: String, val status: String, val validFrom: String?, val validTo: String?, val photos: List<Photo>, val accessRuleId: String? = null)
    /** One page of the users call. [totalCount] is null when the gateway does not send it (then the list is complete). */
    data class Page(val users: List<User>, val totalCount: Int?)

    fun parse(text: String): List<User> = parsePage(text).users

    fun parsePage(text: String): Page {
        if (text.isBlank()) throw IllegalStateException("Users response is empty")
        val root = JSONTokener(text).nextValue()
        val arr = when (root) {
            is JSONArray -> root
            is JSONObject -> listOf("users", "people", "data", "items", "result", "value").firstNotNullOfOrNull { root.optJSONArray(it) }
                ?: listOf("data", "result").firstNotNullOfOrNull { root.optJSONObject(it) }?.let { inner ->
                    listOf("users", "people", "items").firstNotNullOfOrNull { inner.optJSONArray(it) }
                }
                // never read an unknown shape as "no users": that would remove everyone from the terminal
                ?: throw IllegalStateException("Users response has no list (keys: ${root.keys().asSequence().joinToString()})")
            else -> throw IllegalStateException("Users response is not JSON list or object")
        }
        val total = (root as? JSONObject)?.let { if (it.has("totalCount") && !it.isNull("totalCount")) it.optInt("totalCount") else null }
        return Page((0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::user) }, total)
    }

    private fun JSONObject.str(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { k -> if (has(k) && !isNull(k)) optString(k).trim().takeIf { it.isNotEmpty() } else null }

    private fun user(o: JSONObject): User? {
        // a deleted user is left out, so the sync removes them from the terminal
        if (o.optBoolean("deleted", false) || o.optBoolean("isDeleted", false)) return null
        val id = o.str("personId", "userId", "id", "uid", "employeeId", "code") ?: return null
        val name = o.str("name", "fullName", "displayName")
            ?: listOfNotNull(o.str("firstName"), o.str("lastName")).joinToString(" ").ifBlank { id }
        val status = when {
            o.has("isActive") && !o.isNull("isActive") -> if (o.optBoolean("isActive", true)) "active" else "suspended"
            o.has("active") && !o.isNull("active") -> if (o.optBoolean("active", true)) "active" else "suspended"
            o.has("enabled") && !o.isNull("enabled") -> if (o.optBoolean("enabled", true)) "active" else "suspended"
            else -> o.str("status")?.lowercase() ?: "active"
        }
        return User(id, name, status, o.str("validFrom", "startDate"), o.str("validTo", "endDate", "expiryDate"), photos(o, id),
            o.str("effectiveAccessRuleId", "accessRuleId"))
    }

    private fun photos(o: JSONObject, personId: String): List<Photo> {
        val out = ArrayList<Photo>()
        // the diba gateway sends userPhotos: [{ blobId, blobUri (with SAS token), isDeleted, ... }]
        (o.optJSONArray("userPhotos") ?: o.optJSONArray("photos") ?: o.optJSONArray("images") ?: o.optJSONArray("faces"))?.let { a ->
            for (i in 0 until a.length()) {
                val p = a.opt(i)
                when (p) {
                    is String -> if (p.isNotBlank()) out.add(photo(personId, p, null, null, out.size))
                    is JSONObject -> if (!p.optBoolean("isDeleted", false)) p.str("blobUri", "uri", "url", "photoUrl", "imageUrl")?.let { u ->
                        out.add(photo(personId, u, p.str("blobId", "photoId", "id"), p.str("version", "etag", "hash"), out.size))
                    }
                }
            }
        }
        if (out.isEmpty()) o.str("photoUrl", "photoUri", "photo", "imageUrl", "image", "faceImageUrl", "avatarUrl")?.let {
            out.add(photo(personId, it, o.str("photoId"), o.str("photoVersion"), 0))
        }
        return out
    }

    /** Without a version from the gateway the link minus its query (SAS token) is used, so a renewed link does not re-enrol. */
    private fun photo(personId: String, uri: String, id: String?, version: String?, index: Int) =
        Photo(id ?: "$personId-$index", uri, version ?: uri.substringBefore('?'))
}
