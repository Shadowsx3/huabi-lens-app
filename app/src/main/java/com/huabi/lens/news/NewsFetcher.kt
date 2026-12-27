package com.huabi.lens.news

import com.huabi.lens.net.PtHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Raw response of one public news request. Bytes stay undecoded here so the
 *  repository can apply [NewsCharset] with the server's content type. */
class NewsFetchResponse(
    val bytes: ByteArray,
    val contentType: String? = null,
    val requestUrl: String,
    val finalUrl: String = requestUrl,
    val statusCode: Int = 200,
)

/** A feed or article fetch failure with a short, user-safe reason. */
class NewsFetchException(
    message: String,
    val statusCode: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Network seam for the News module. Production uses [HttpNewsFetcher];
 * tests substitute a fake returning fixture strings and controlled failures.
 * Nothing in this module calls it in the background except the explicit
 * feed refreshes triggered by opening News, pressing Refresh, or the
 * once-per-stale-window app-start hook.
 */
fun interface NewsFetcher {
    suspend fun fetch(url: String): NewsFetchResponse
}

/**
 * Plain GET fetcher for public feeds and article pages. No accounts, no
 * credentials, no POST, redirects followed, strict timeouts. The User-Agent
 * names the app honestly so feed operators can identify the traffic.
 *
 * NHK's current site (`news.web.nhk`) puts an anonymous guest gate in front
 * of the Easy list and article pages. For those URLs only, this fetcher first
 * performs the site's own public guest handshake (see [NhkEasySession]),
 * keeps the resulting short-lived cookie in memory and retries once if the
 * gate answers 401 or serves the consent HTML. Everything else (RSS feeds,
 * custom feeds, other hosts) is fetched plainly with no cookies.
 */
class HttpNewsFetcher(
    private val client: OkHttpClient = defaultClient(),
) : NewsFetcher {

    private val noRedirectClient: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val sessionLock = Any()
    private var guestCookie: String = ""
    private var guestCookieExpiresAt: Long = 0L

    override suspend fun fetch(url: String): NewsFetchResponse = withContext(Dispatchers.IO) {
        if (NhkEasySession.isGatedUrl(url)) {
            fetchWithNhkSession(url)
        } else {
            fetchOnce(client, url, cookie = null)
        }
    }

    /**
     * GET one NHK gated URL with the in-memory guest cookie. A 401 or the
     * consent HTML triggers one forced re-handshake and a single retry.
     */
    private fun fetchWithNhkSession(url: String): NewsFetchResponse {
        val firstCookie = guestSessionCookie(force = false)
        val first = try {
            fetchOnce(client, url, firstCookie)
        } catch (e: NewsFetchException) {
            if (e.statusCode != 401) throw e
            null
        }
        val response = if (first == null || NhkEasySession.looksLikeGateResponse(first)) {
            val refreshedCookie = guestSessionCookie(force = true)
            fetchOnce(client, url, refreshedCookie)
        } else {
            first
        }
        if (NhkEasySession.looksLikeGateResponse(response)) {
            throw NewsFetchException("NHK Easy session was rejected", response.statusCode)
        }
        return response
    }

    private fun guestSessionCookie(force: Boolean): String {
        synchronized(sessionLock) {
            val now = System.currentTimeMillis()
            if (!force && guestCookie.isNotBlank() && now < guestCookieExpiresAt) return guestCookie
            val jar = followGuestRedirects(NhkEasySession.authorizeUrl())
            if (!jar.has(NhkEasySession.SESSION_COOKIE)) {
                throw NewsFetchException("NHK Easy session unavailable")
            }
            val header = jar.header()
            val expires = jar.expiryEpochMs(NhkEasySession.EXPIRY_COOKIE)?.minus(SESSION_EXPIRY_MARGIN_MS)
                ?: (now + DEFAULT_SESSION_TTL_MS)
            guestCookie = header
            guestCookieExpiresAt = if (expires > now) expires else now + MIN_SESSION_TTL_MS
            return header
        }
    }

    /**
     * Follow the public abroad guest handshake (`build_authorize` -> idp
     * authorize -> `idpresponse`) manually so every Set-Cookie on the way is
     * captured. The jar is done as soon as it carries the `z_at` token.
     */
    private fun followGuestRedirects(startUrl: String): SimpleCookieJar {
        val jar = SimpleCookieJar()
        var current = startUrl
        var hops = 0
        while (hops < MAX_GUEST_HOPS) {
            hops++
            val builder = try {
                Request.Builder()
                    .url(current)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "ja,en;q=0.7")
                    .get()
            } catch (e: IllegalArgumentException) {
                throw NewsFetchException("Invalid URL", cause = e)
            }
            if (NhkEasySession.isSessionHost(current) && jar.header().isNotEmpty()) {
                builder.header("Cookie", jar.header())
            }
            execute(noRedirectClient, builder.build()).use { response ->
                jar.update(response.headers.values("Set-Cookie"))
                if (jar.has(NhkEasySession.SESSION_COOKIE)) return jar
                val code = response.code
                when {
                    code in 300..399 -> {
                        val location = response.header("Location") ?: return jar
                        current = response.request.url.resolve(location)?.toString() ?: return jar
                    }
                    code >= 400 -> throw NewsFetchException("HTTP $code", code)
                    else -> return jar
                }
            }
        }
        return jar
    }

    private fun execute(target: OkHttpClient, request: Request): okhttp3.Response = try {
        target.newCall(request).execute()
    } catch (e: IOException) {
        throw NewsFetchException(e.message?.take(120) ?: "Network error", cause = e)
    }

    private fun fetchOnce(target: OkHttpClient, url: String, cookie: String?): NewsFetchResponse {
        val builder = try {
            Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header(
                    "Accept",
                    "application/json, application/rss+xml, application/atom+xml, application/xml, text/xml, text/html;q=0.9, */*;q=0.5",
                )
                .header("Accept-Language", "ja,en;q=0.7")
                .get()
        } catch (e: IllegalArgumentException) {
            throw NewsFetchException("Invalid URL", cause = e)
        }
        if (!cookie.isNullOrBlank()) builder.header("Cookie", cookie)
        try {
            execute(target, builder.build()).use { response ->
                if (!response.isSuccessful) {
                    throw NewsFetchException("HTTP ${response.code}", response.code)
                }
                val bytes = response.body.bytes()
                return NewsFetchResponse(
                    bytes = bytes,
                    contentType = response.header("Content-Type"),
                    requestUrl = url,
                    finalUrl = response.request.url.toString(),
                    statusCode = response.code,
                )
            }
        } catch (e: NewsFetchException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw NewsFetchException(e.message?.take(120) ?: "Network error", cause = e)
        }
    }

    companion object {
        const val USER_AGENT = "HuabiLens/1.0 (Android; personal news reader; public feeds only)"

        private const val MAX_GUEST_HOPS = 8
        private const val SESSION_EXPIRY_MARGIN_MS = 60_000L
        private const val DEFAULT_SESSION_TTL_MS = 30L * 60L * 1000L
        private const val MIN_SESSION_TTL_MS = 60_000L

        fun defaultClient(): OkHttpClient = PtHttp.customEndpointBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .followRedirects(true)
            // Custom feeds are user-entered URLs: https anywhere, or http
            // only on loopback/LAN, matching every other user-typed endpoint.
            .followSslRedirects(false)
            .retryOnConnectionFailure(true)
            .build()
    }
}
