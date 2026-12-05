package com.diba.gateway.terminal.net

import java.net.URI

object Endpoint {
    /** An http(s) base URL without a trailing slash, or null when the value is missing or not a URL. */
    fun normalise(raw: String?): String? {
        val v = raw?.trim()?.trimEnd('/') ?: return null
        if (v.isEmpty() || v == "null") return null
        val u = runCatching { URI(v) }.getOrNull() ?: return null
        if (u.scheme?.lowercase() !in setOf("https", "http") || u.host.isNullOrBlank()) return null
        return v
    }
}
