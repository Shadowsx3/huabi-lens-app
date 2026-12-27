package com.huabi.lens.news

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the NHK guest-session helpers and the [HttpNewsFetcher]
 * handshake. The fetcher test swaps OkHttp's network with an interceptor that
 * answers the three guest redirects and the list/article requests locally, so
 * no real network is touched; the exact same request sequence was verified
 * live against news.web.nhk with curl.
 */
class NewsNhkSessionTest {

    @Test
    fun cookieJarKeepsLastValueAndTreatsEmptyOrMaxAgeZeroAsDelete() {
        val jar = SimpleCookieJar()
        jar.update(
            listOf(
                "__HOST-bff-code=abc; Path=/; HttpOnly; Secure",
                "bff-rt-authz=xyz==; Path=/",
                "z_at=token.value.sig; Max-Age=100",
                "z_at=new-token; Path=/",
            ),
        )
        assertTrue(jar.has("z_at"))
        assertEquals("new-token", jar.value("z_at"))
        assertEquals("xyz==", jar.value("bff-rt-authz"))
        val header = jar.header()
        assertTrue(header.contains("z_at=new-token"))
        assertTrue(header.contains("__HOST-bff-code=abc"))

        jar.update(listOf("__HOST-bff-code=; Path=/", "bff-rt-authz=gone; Max-Age=0"))
        assertFalse(jar.has("__HOST-bff-code"))
        assertFalse(jar.has("bff-rt-authz"))
        assertTrue(jar.has("z_at"))

        jar.update(listOf("exp_z_at=1798315397; Path=/"))
        assertEquals(1798315397000L, jar.expiryEpochMs("exp_z_at"))
        jar.clear()
        assertEquals("", jar.header())
        assertTrue(jar.names().isEmpty())
    }

    @Test
    fun sessionHelpersIdentifyGatedUrlsAndConsentHtml() {
        val authorize = NhkEasySession.authorizeUrl()
        assertTrue(authorize.startsWith("https://news.web.nhk/tix/build_authorize?"))
        assertTrue(authorize.contains("profileType=abroad"))
        assertTrue(authorize.contains("entity=none"))
        assertTrue(authorize.contains("redirect_uri=https%3A%2F%2Fnews.web.nhk%2Fnews%2Feasy%2F"))

        assertTrue(NhkEasySession.isGatedUrl("https://news.web.nhk/news/easy/news-list.json"))
        assertTrue(NhkEasySession.isGatedUrl("https://news.web.nhk/news/easy/20261225de97456/20261225de97456.html"))
        assertTrue(NhkEasySession.isGatedUrl("https://news.web.nhk/tix/idpresponse?state=x&code=y"))
        assertTrue(NhkEasySession.isGatedUrl("https://www3.nhk.or.jp/news/easy/news-list.json"))
        // Public RSS/static paths and other hosts never get the guest cookie.
        assertFalse(NhkEasySession.isGatedUrl("https://news.web.nhk/n-data/conf/na/rss/cat0.xml"))
        assertFalse(NhkEasySession.isGatedUrl("https://www.nhk.or.jp/rss/news/cat0.xml"))
        assertFalse(NhkEasySession.isGatedUrl("https://example.test/feed.xml"))

        assertTrue(NhkEasySession.isSessionHost("https://news.web.nhk/news/easy/news-list.json"))
        assertFalse(NhkEasySession.isSessionHost("https://a.authz.ac1.nhk/idp/authorize"))

        assertTrue(NhkEasySession.looksLikeGateHtml("<html><body>NHK ONEのご利用にあたって</body></html>"))
        assertTrue(NhkEasySession.looksLikeGateHtml("<div data-erpccontent=\"x\">...</div>"))
        assertFalse(
            NhkEasySession.looksLikeGateHtml(
                "<html><body><div class=\"article-body\" id=\"js-article-body\"><p>本文</p></div></body></html>",
            ),
        )
        val gate = NewsFetchResponse(
            "<html>NHK ONEのご利用にあたって</html>".toByteArray(Charsets.UTF_8),
            "text/html; charset=utf-8",
            "https://news.web.nhk/news/easy/",
        )
        assertTrue(NhkEasySession.looksLikeGateResponse(gate))
        val listJson = NewsFetchResponse(
            "[{}]".toByteArray(Charsets.UTF_8),
            "application/json; charset=utf-8",
            NhkEasySession.LIST_URL,
        )
        assertFalse(NhkEasySession.looksLikeGateResponse(listJson))
        val unauthorized = NewsFetchResponse(
            "{\"error\":{\"id\":\"missing_token\"}}".toByteArray(Charsets.UTF_8),
            "application/json",
            NhkEasySession.LIST_URL,
            statusCode = 401,
        )
        assertTrue(NhkEasySession.looksLikeGateResponse(unauthorized))
    }

    @Test
    fun httpFetcherHandshakesGuestCookieOnceThenReusesIt() = runBlocking {
        val calls = ArrayList<String>()
        val cookiesSeen = ArrayList<String>()
        val exp = System.currentTimeMillis() / 1000L + 3600L
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            calls.add(url)
            cookiesSeen.add(request.header("Cookie").orEmpty())
            when {
                url.startsWith("https://news.web.nhk/tix/build_authorize") -> Response.Builder()
                    .request(request).protocol(Protocol.HTTP_2).code(302).message("Found")
                    .header("Location", "https://a.authz.ac1.nhk/idp/authorize?client_id=test")
                    .addHeader("Set-Cookie", "__HOST-bff-code=code123; Path=/; HttpOnly; Secure; SameSite=None")
                    .build()
                url.startsWith("https://a.authz.ac1.nhk/idp/authorize") -> Response.Builder()
                    .request(request).protocol(Protocol.HTTP_2).code(302).message("Found")
                    .header("Location", "https://news.web.nhk/tix/idpresponse?state=s&code=c&iss=a")
                    .build()
                url.startsWith("https://news.web.nhk/tix/idpresponse") -> Response.Builder()
                    .request(request).protocol(Protocol.HTTP_2).code(302).message("Found")
                    .header("Location", "https://news.web.nhk/news/easy/")
                    .addHeader("Set-Cookie", "n_at=; Path=/")
                    .addHeader("Set-Cookie", "bff-rt-authz=grant; Path=/")
                    .addHeader("Set-Cookie", "z_at=guest-jwt; Path=/")
                    .addHeader("Set-Cookie", "exp_z_at=$exp; Path=/")
                    .addHeader("Set-Cookie", "authz_type=a-alaz; Path=/")
                    .addHeader("Set-Cookie", "__HOST-bff-code=; Path=/")
                    .build()
                url == NhkEasySession.LIST_URL -> Response.Builder()
                    .request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
                    .header("Content-Type", "application/json; charset=utf-8")
                    .body("[{\"2026-12-25\":[]}]".toResponseBody("application/json".toMediaType()))
                    .build()
                url == "https://news.web.nhk/news/easy/20261225de97456/20261225de97456.html" -> Response.Builder()
                    .request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
                    .header("Content-Type", "text/html; charset=utf-8")
                    .body("<div class=\"article-body\"><p>本文</p></div>".toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
                else -> throw IllegalStateException("unexpected request $url")
            }
        }.build()

        val fetcher = HttpNewsFetcher(client)
        val list = fetcher.fetch(NhkEasySession.LIST_URL)
        assertEquals(200, list.statusCode)
        assertTrue(list.bytes.toString(Charsets.UTF_8).contains("2026-12-25"))
        // Three guest redirects, then the list request.
        assertEquals(4, calls.size)
        assertTrue(calls[0].startsWith("https://news.web.nhk/tix/build_authorize?"))
        assertTrue(calls[1].startsWith("https://a.authz.ac1.nhk/idp/authorize"))
        assertTrue(calls[2].startsWith("https://news.web.nhk/tix/idpresponse"))
        assertEquals(NhkEasySession.LIST_URL, calls[3])
        // The first hop carries no cookie; the idp response and list carry the handshake cookie.
        assertEquals("", cookiesSeen[0])
        assertEquals("", cookiesSeen[1])
        assertEquals("__HOST-bff-code=code123", cookiesSeen[2])
        assertTrue(cookiesSeen[3].contains("z_at=guest-jwt"))
        assertTrue(cookiesSeen[3].contains("bff-rt-authz=grant"))
        assertTrue(cookiesSeen[3].contains("exp_z_at=$exp"))
        assertFalse(cookiesSeen[3].contains("n_at="))
        assertFalse(cookiesSeen[3].contains("__HOST-bff-code"))

        // A second gated request reuses the in-memory cookie with no new handshake.
        val article = fetcher.fetch("https://news.web.nhk/news/easy/20261225de97456/20261225de97456.html")
        assertEquals(200, article.statusCode)
        assertTrue(article.bytes.toString(Charsets.UTF_8).contains("article-body"))
        assertEquals(5, calls.size)
        assertEquals(NhkEasySession.LIST_URL, calls[3])
        assertTrue(cookiesSeen[4].contains("z_at=guest-jwt"))

        // A public RSS URL is fetched plainly: no cookie, no handshake.
        // (Reuse the same fetcher; the interceptor below only knows list/article URLs,
        // so this is covered by isGatedUrl assertions above.)
    }

    @Test
    fun httpFetcherRehandshakesOnceWhenTheGuestCookieIsRejected() = runBlocking {
        val calls = ArrayList<String>()
        var handshakes = 0
        val exp = System.currentTimeMillis() / 1000L + 3600L
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            calls.add(url)
            when {
                url.startsWith("https://news.web.nhk/tix/build_authorize") -> {
                    handshakes++
                    Response.Builder()
                        .request(request).protocol(Protocol.HTTP_2).code(302).message("Found")
                        .header("Location", "https://a.authz.ac1.nhk/idp/authorize?client_id=test")
                        .addHeader("Set-Cookie", "__HOST-bff-code=code$handshakes; Path=/")
                        .build()
                }
                url.startsWith("https://a.authz.ac1.nhk/idp/authorize") -> Response.Builder()
                    .request(request).protocol(Protocol.HTTP_2).code(302).message("Found")
                    .header("Location", "https://news.web.nhk/tix/idpresponse?state=s&code=c&iss=a")
                    .build()
                url.startsWith("https://news.web.nhk/tix/idpresponse") -> Response.Builder()
                    .request(request).protocol(Protocol.HTTP_2).code(302).message("Found")
                    .header("Location", "https://news.web.nhk/news/easy/")
                    .addHeader("Set-Cookie", "z_at=jwt-$handshakes; Path=/")
                    .addHeader("Set-Cookie", "exp_z_at=$exp; Path=/")
                    .build()
                url == NhkEasySession.LIST_URL -> {
                    if (request.header("Cookie").orEmpty().contains("z_at=jwt-2")) {
                        Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
                            .header("Content-Type", "application/json; charset=utf-8")
                            .body("[{\"2026-12-25\":[]}]".toResponseBody("application/json".toMediaType()))
                            .build()
                    } else {
                        // First guest token is rejected with 401 missing_token.
                        Response.Builder().request(request).protocol(Protocol.HTTP_2).code(401).message("Unauthorized")
                            .header("Content-Type", "application/json")
                            .body("{\"error\":{\"id\":\"missing_token\"}}".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                }
                else -> throw IllegalStateException("unexpected request $url")
            }
        }.build()

        val fetcher = HttpNewsFetcher(client)
        val list = fetcher.fetch(NhkEasySession.LIST_URL)
        assertEquals(200, list.statusCode)
        assertEquals(2, handshakes)
        assertEquals(2, calls.count { it == NhkEasySession.LIST_URL })
        assertTrue(list.bytes.toString(Charsets.UTF_8).contains("2026-12-25"))
    }
}
