package com.diba.gateway.terminal.net

import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The parts of the IoT Hub MQTT protocol the terminal needs, kept free of Android and MQTT classes so they can be tested.
 *
 * The gateway service registers one IoT Hub device per gateway: the device id is the gateway id and the device's
 * secondary key is the gateway's secret key, both of which acu/configuration returns together with the hub's host.
 */
object IotHub {
    const val API_VERSION = "2021-04-12"

    /** A message from the cloud: `{"command": "...", "data": {...}}`, as the gateway service sends it. */
    data class Command(val name: String, val data: JSONObject)

    fun username(host: String, deviceId: String) = "$host/$deviceId/?api-version=$API_VERSION"

    fun c2dTopic(deviceId: String) = "devices/$deviceId/messages/devicebound/#"

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /**
     * A device SAS token: HMAC-SHA256 of "<url-encoded resource>\n<expiry>" with the base64-decoded device key.
     * [expiresAt] is in seconds since 1970.
     */
    fun sasToken(host: String, deviceId: String, keyBase64: String, expiresAt: Long): String {
        val resource = enc("$host/devices/$deviceId")
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(Base64.getDecoder().decode(keyBase64.trim()), "HmacSHA256"))
        val sig = Base64.getEncoder().encodeToString(mac.doFinal("$resource\n$expiresAt".toByteArray(Charsets.UTF_8)))
        return "SharedAccessSignature sr=$resource&sig=${enc(sig)}&se=$expiresAt"
    }

    /** The key must be base64, as the gateway's secret is; anything else cannot sign a token. */
    fun isUsableKey(key: String): Boolean = key.isNotBlank() && runCatching { Base64.getDecoder().decode(key.trim()).isNotEmpty() }.getOrDefault(false)

    /**
     * The properties IoT Hub appends to the topic of a cloud-to-device message, for example
     * `devices/100010/messages/devicebound/%24.mid=abc&%24.to=%2Fdevices%2F100010%2Fmessages%2Fdevicebound&%24.ct=application%2Fjson`.
     */
    fun topicProperties(topic: String): Map<String, String> {
        val marker = "/messages/devicebound/"
        val i = topic.indexOf(marker)
        if (i < 0) return emptyMap()
        val bag = topic.substring(i + marker.length)
        if (bag.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in bag.split('&')) {
            if (part.isEmpty()) continue
            val eq = part.indexOf('=')
            val k = URLDecoder.decode(if (eq < 0) part else part.substring(0, eq), "UTF-8")
            val v = if (eq < 0) "" else URLDecoder.decode(part.substring(eq + 1), "UTF-8")
            out[k] = v
        }
        return out
    }

    /** Reads a command message. Returns null for anything that is not one. */
    fun parseCommand(payload: ByteArray): Command? = runCatching {
        val o = JSONObject(String(payload, Charsets.UTF_8).trim().removePrefix("﻿"))
        val name = (o.optString("command").ifBlank { o.optString("Command") }).trim()
        if (name.isEmpty()) return null
        val data = o.optJSONObject("data") ?: o.optJSONObject("Data") ?: JSONObject()
        Command(name.lowercase(), data)
    }.getOrNull()

    /**
     * The gateway names a person on a device by "<clientId>i<gatewayId>i<userId>", the user id written as 32 hex digits.
     * Returns that user id in the same form as [normaliseId], or null when [sn] is not in that form.
     */
    fun userIdFromSn(sn: String): String? {
        val last = sn.trim().substringAfterLast('i')
        return normaliseId(last).takeIf { it.length == 32 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    /** User ids are compared without dashes and braces and in lower case, so "AB-…" and "ab…" match. */
    fun normaliseId(id: String) = id.trim().trim('{', '}').replace("-", "").lowercase()

    /** The "sn" list of a delete_person command. */
    fun sns(data: JSONObject): List<String> {
        val arr = data.optJSONArray("sn") ?: data.optJSONArray("Sn") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
    }
}
