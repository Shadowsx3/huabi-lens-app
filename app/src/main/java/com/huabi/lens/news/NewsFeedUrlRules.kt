package com.huabi.lens.news

import java.net.URI
import java.util.Locale

/**
 * Validation for custom News feed addresses. Public feeds must use https;
 * plain http is allowed only for a local or LAN address (a self-hosted feed
 * on the same phone or home network). Kept in one place so the Add feed
 * dialog can explain the exact problem and the repository refuses the same
 * URLs if another caller tries.
 */
object NewsFeedUrlRules {
    enum class UrlProblem { INVALID, INSECURE_PUBLIC }

    /** Null when [raw] is an acceptable http(s) feed URL, otherwise why not. */
    fun urlProblem(raw: String): UrlProblem? {
        val url = raw.trim()
        val lower = url.lowercase(Locale.ROOT)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return UrlProblem.INVALID
        }
        val host = runCatching { URI(url).host }.getOrNull()
            ?.lowercase(Locale.ROOT)
            ?.removeSurrounding("[", "]")
            ?.takeIf { it.isNotBlank() }
            ?: return UrlProblem.INVALID
        if (host.any { it.isWhitespace() }) return UrlProblem.INVALID
        if (lower.startsWith("http://") && !isLocalHost(host)) {
            return UrlProblem.INSECURE_PUBLIC
        }
        return null
    }

    /** True for localhost, loopback, private LAN IPv4 ranges and .local names. */
    fun isLocalHost(host: String): Boolean {
        val h = host.lowercase(Locale.ROOT).removeSurrounding("[", "]")
        if (h == "localhost" || h == "::1" || h == "0.0.0.0" || h.endsWith(".local") ||
            h.endsWith(".localhost")
        ) return true
        val parts = h.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return false
        return parts[0] == 127 ||
            parts[0] == 10 ||
            (parts[0] == 192 && parts[1] == 168) ||
            (parts[0] == 172 && parts[1] in 16..31) ||
            (parts[0] == 169 && parts[1] == 254)
    }
}
