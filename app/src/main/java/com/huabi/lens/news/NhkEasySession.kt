package com.huabi.lens.news

import java.net.URI

/**
 * NHK's current news site (`news.web.nhk`) fronts both the Easy list JSON and
 * the Easy article pages with an anonymous guest gate: a plain GET of
 * `news.web.nhk/news/easy/news-list.json` answers 401 `missing_token`, and a
 * plain GET of an article page answers the "NHK ONEのご利用にあたって" consent
 * HTML instead of the article.
 *
 * The site's own abroad guest flow needs no account and no credentials: three
 * plain redirects (`build_authorize` -> idp authorize -> `idpresponse`) end
 * with a short-lived `z_at` cookie for an anonymous `profileType=abroad`
 * visitor. [HttpNewsFetcher] performs that handshake once, keeps the cookie in
 * memory and sends it to `news.web.nhk` for Easy list and article requests.
 * These helpers and [SimpleCookieJar] stay pure so they can be unit-tested.
 */
object NhkEasySession {

    const val NEWS_ORIGIN = "https://news.web.nhk"
    const val EASY_HOME_URL = "$NEWS_ORIGIN/news/easy/"
    const val LIST_URL = "$NEWS_ORIGIN/news/easy/news-list.json"
    const val AUTHORIZE_URL = "$NEWS_ORIGIN/tix/build_authorize"

    /** Anonymous guest profile ("abroad", no entity) used by the public site. */
    const val AUTHORIZE_QUERY =
        "idp=a-alaz&profileType=abroad&redirect_uri=https%3A%2F%2Fnews.web.nhk%2Fnews%2Feasy%2F" +
            "&entity=none&area=130&pref=13&jisx0402=13101&postal=1000001"

    /** Cookie that carries the guest access token; enough on its own for the list and article pages. */
    const val SESSION_COOKIE = "z_at"

    /** Seconds-since-epoch cookie holding the session expiry. */
    const val EXPIRY_COOKIE = "exp_z_at"

    fun authorizeUrl(): String = "$AUTHORIZE_URL?$AUTHORIZE_QUERY"

    /**
     * True for URLs on the gated news host (Easy list, Easy article pages,
     * guest handshake). RSS/static paths under `/n-data/` and `/rss/` are
     * public and are fetched without the handshake.
     */
    fun isGatedUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        val path = uri.path.orEmpty()
        if (host == "news.web.nhk") {
            if (path.startsWith("/n-data/") || path.startsWith("/rss/")) return false
            return path.startsWith("/news/") || path.startsWith("/tix/")
        }
        return (host == "www3.nhk.or.jp" || host == "www.nhk.or.jp") && path.startsWith("/news/easy")
    }

    /** True when [url] is on the host that owns the guest session cookie. */
    fun isSessionHost(url: String): Boolean {
        val host = runCatching { URI(url).host }.getOrNull()?.lowercase() ?: return false
        return host == "news.web.nhk" || host.endsWith(".news.web.nhk")
    }

    /** The Next.js consent page shown instead of content when the guest cookie is missing or stale. */
    fun looksLikeGateHtml(html: String): Boolean {
        if (html.isEmpty()) return false
        return html.contains("NHK ONEのご利用にあたって") || html.contains("data-erpccontent")
    }

    /** True when a response is the guest gate rather than the requested content. */
    fun looksLikeGateResponse(response: NewsFetchResponse): Boolean {
        if (response.statusCode == 401) return true
        val mime = response.contentType.orEmpty().lowercase()
        if (!mime.contains("html")) return false
        val text = NewsCharset.decode(response.bytes, response.contentType)
        return looksLikeGateHtml(text)
    }
}

/**
 * Minimal cookie jar for the NHK guest handshake: first `name=value` of each
 * Set-Cookie header, later headers overwrite earlier ones, empty values or
 * `Max-Age=0` delete. Keeps every cookie in memory only.
 */
class SimpleCookieJar {

    private val values = LinkedHashMap<String, String>()

    fun update(setCookieHeaders: List<String>) {
        for (raw in setCookieHeaders) {
            val pair = raw.substringBefore(';').trim()
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val name = pair.substring(0, eq).trim()
            val value = pair.substring(eq + 1).trim().trim('"')
            val attrs = raw.substringAfter(';', "").lowercase()
            val expired = value.isEmpty() || attrs.contains("max-age=0") || attrs.contains("max-age=-")
            if (expired) values.remove(name) else values[name] = value
        }
    }

    fun header(): String = values.entries.joinToString("; ") { "${it.key}=${it.value}" }

    fun has(name: String): Boolean = !values[name].isNullOrEmpty()

    fun value(name: String): String? = values[name]

    /** Epoch millis encoded in a seconds cookie such as `exp_z_at`, or null. */
    fun expiryEpochMs(name: String): Long? = value(name)?.toLongOrNull()?.takeIf { it > 0L }?.times(1000L)

    fun clear() = values.clear()

    fun names(): Set<String> = values.keys.toSet()
}
