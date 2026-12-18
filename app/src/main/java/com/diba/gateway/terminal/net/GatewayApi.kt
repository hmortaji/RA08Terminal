package com.diba.gateway.terminal.net

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.diba.gateway.terminal.data.Settings
import com.diba.gateway.terminal.device.DeviceInfo
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class HttpFailure(val code: Int, message: String) : Exception(message)

/**
 * HTTP calls described in docs/GATEWAY_ENDPOINTS_SPEC.md. Paths and the auth header are kept in this one class
 * so they can be changed once the real gateway contract is confirmed.
 */
class GatewayApi(private val settings: Settings, private val device: DeviceInfo) {
    private val base = "/api/gateway/edge/terminal"

    private fun q(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun ids() = "gatewayId=${q(settings.gatewayId)}&deviceSerial=${q(device.serial)}"

    private fun call(method: String, url: String, body: JSONObject? = null, auth: Boolean = true): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 10000; c.readTimeout = 25000
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("x-device-serial", device.serial)
            if (auth && settings.secretKey.isNotBlank()) c.setRequestProperty("Authorization", "Bearer ${settings.secretKey}")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw HttpFailure(code, "HTTP $code ${text.take(120)}")
            return text
        } finally { c.disconnect() }
    }

    private fun json(text: String) = if (text.isBlank()) JSONObject() else JSONObject(text)

    /**
     * Calls acu/configuration and stores the secret key and IoT Hub host it returns, then reads the gateway's api_endpoint
     * (GET /api/gateway/edge/configuration) and makes it the server for every later call.
     * Returns the new server when it changed, else null.
     */
    fun fetchConfiguration(): String? {
        val r = json(call("GET", "${settings.serverUrl}/api/gateway/edge/acu/configuration?${ids()}", auth = false))
        r.optString("secretKey").takeIf { it.isNotBlank() }?.let { settings.secretKey = it }
        r.optString("host").trim().takeIf { it.isNotBlank() && '/' !in it }?.let { settings.iotHost = it }

        // best effort: a gateway without this endpoint keeps the server as it is
        val edge = runCatching { json(call("GET", "${settings.serverUrl}/api/gateway/edge/configuration?gatewayId=${q(settings.gatewayId)}", auth = false)) }
            .getOrNull() ?: return null
        val endpoint = Endpoint.normalise(edge.optString("api_endpoint")) ?: return null
        settings.gatewayApiEndpoint = endpoint
        if (endpoint == settings.serverUrl) return null
        settings.serverUrl = endpoint
        return endpoint
    }


    fun heartbeat(extra: JSONObject): JSONObject =
        json(call("POST", "${settings.serverUrl}$base/heartbeat", extra.put("gatewayId", settings.gatewayId).put("deviceSerial", device.serial)))

    fun ackCommand(id: String, ok: Boolean, message: String) {
        call("POST", "${settings.serverUrl}$base/commands/${q(id)}/ack", JSONObject().put("status", if (ok) "done" else "failed").put("message", message))
    }

    /**
     * Full list of users for this gateway, read page by page. A gateway that does not page answers the whole
     * list at once with no totalCount, which ends the loop after the first call.
     */
    fun users(pageSize: Int = 1000): List<GatewayUsers.User> {
        val out = LinkedHashMap<String, GatewayUsers.User>()
        var page = 1
        while (page <= 100) {
            val p = GatewayUsers.parsePage(call("GET",
                "${settings.serverUrl}/api/gateway/edge/users?gatewayId=${q(settings.gatewayId)}&page=$page&pageSize=$pageSize"))
            val before = out.size
            p.users.forEach { out[it.personId] = it }
            val total = p.totalCount ?: break
            if (out.size >= total || p.users.isEmpty() || out.size == before) break
            page++
        }
        return out.values.toList()
    }

    /** The access rules of this gateway (GET /api/gateway/edge/access-rules). */
    fun accessRules(): AccessRulesResponse =
        parseAccessRules(call("GET", "${settings.serverUrl}/api/gateway/edge/access-rules?gatewayId=${q(settings.gatewayId)}"))

    /** [defaultRuleId]: the gateway's own rule, which people without a rule of their own follow; null when it has none. */
    data class AccessRulesResponse(val defaultRuleId: String?, val rules: List<JSONObject>)

    companion object {
        /** Reads { defaultAccessRuleId, accessRules: [...] }, or a bare list from an older gateway (no default then). */
        fun parseAccessRules(text: String): AccessRulesResponse {
            val root = org.json.JSONTokener(text).nextValue()
            val arr = when (root) {
                is org.json.JSONArray -> root
                is JSONObject -> root.optJSONArray("accessRules") ?: root.optJSONArray("rules")
                else -> null
            } ?: throw IllegalStateException("Access rules response has no list")
            val default = (root as? JSONObject)?.let { o ->
                if (o.has("defaultAccessRuleId") && !o.isNull("defaultAccessRuleId")) o.optString("defaultAccessRuleId").takeIf { it.isNotBlank() } else null
            }
            return AccessRulesResponse(default, (0 until arr.length()).mapNotNull { arr.optJSONObject(it) })
        }
    }

    fun postEnrolments(results: List<JSONObject>) {
        call("POST", "${settings.serverUrl}$base/enrolment-results",
            JSONObject().put("gatewayId", settings.gatewayId).put("deviceSerial", device.serial).put("results", JSONArray(results)))
    }

    /** Returns the ids the gateway accepted. */
    fun postEvents(events: List<JSONObject>): Set<String> {
        val r = json(call("POST", "${settings.serverUrl}$base/events",
            JSONObject().put("gatewayId", settings.gatewayId).put("deviceSerial", device.serial).put("events", JSONArray(events))))
        val out = HashSet<String>()
        r.optJSONArray("acceptedEventIds")?.let { for (i in 0 until it.length()) out.add(it.getString(i)) }
        return out
    }

    fun photoLinks(photoIds: List<String>): Map<String, String> {
        val r = json(call("POST", "${settings.serverUrl}$base/photo-links",
            JSONObject().put("gatewayId", settings.gatewayId).put("deviceSerial", device.serial).put("photoIds", JSONArray(photoIds))))
        val m = HashMap<String, String>()
        r.optJSONArray("photos")?.let { for (i in 0 until it.length()) { val o = it.getJSONObject(i); m[o.getString("photoId")] = o.getString("uri") } }
        return m
    }

    /** Downloads a photo from blob storage. The link carries its own access token, so no auth header is sent. */
    fun downloadPhoto(uri: String, maxSide: Int = 1280): Bitmap {
        val c = URL(uri).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000; c.readTimeout = 30000
            val code = c.responseCode
            if (code !in 200..299) throw HttpFailure(code, "HTTP $code")
            val bytes = c.inputStream.use { it.readBytes() }
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            var sample = 1
            while (maxOf(o.outWidth, o.outHeight) / sample > maxSide * 2) sample *= 2
            val d = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, d) ?: throw HttpFailure(0, "Not an image")
        } finally { c.disconnect() }
    }
}
