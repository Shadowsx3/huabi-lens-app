package com.huabi.lens.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Custom News feeds: https for the public internet, http only on this phone/LAN. */
class NewsFeedUrlRulesTest {

    @Test fun publicHttpsFeedsAreAccepted() {
        assertNull(NewsFeedUrlRules.urlProblem("https://example.test/feed.xml"))
        assertNull(NewsFeedUrlRules.urlProblem("  HTTPS://news.example.jp/rss?a=1  "))
    }

    @Test fun malformedAndNonHttpUrlsAreInvalid() {
        listOf(
            "",
            "ftp://example.test/feed.xml",
            "example.test/feed.xml",
            "https://",
            "https:///feed.xml",
            "http://exa mple.test/feed.xml",
        ).forEach { url ->
            assertEquals("for $url", NewsFeedUrlRules.UrlProblem.INVALID, NewsFeedUrlRules.urlProblem(url))
        }
    }

    @Test fun publicPlainHttpIsRejectedWithTheClearRule() {
        assertEquals(
            NewsFeedUrlRules.UrlProblem.INSECURE_PUBLIC,
            NewsFeedUrlRules.urlProblem("http://example.test/feed.xml"),
        )
        assertEquals(
            NewsFeedUrlRules.UrlProblem.INSECURE_PUBLIC,
            NewsFeedUrlRules.urlProblem("http://8.8.8.8/feed.xml"),
        )
    }

    @Test fun localAndLanPlainHttpIsAllowed() {
        listOf(
            "http://localhost:8080/feed.xml",
            "http://127.0.0.1/feed.xml",
            "http://[::1]:8080/feed.xml",
            "http://192.168.1.25:8000/feed.xml",
            "http://10.0.2.2:8080/feed.xml",
            "http://172.16.4.2/feed.xml",
            "http://172.31.255.1/feed.xml",
            "http://my-pi.local/feed.xml",
        ).forEach { url ->
            assertNull("for $url", NewsFeedUrlRules.urlProblem(url))
        }
    }

    @Test fun otherPrivateLookingRangesAreNotLan() {
        assertTrue(!NewsFeedUrlRules.isLocalHost("172.32.0.1"))
        assertTrue(!NewsFeedUrlRules.isLocalHost("172.15.0.1"))
        assertTrue(!NewsFeedUrlRules.isLocalHost("192.169.0.1"))
        assertEquals(
            NewsFeedUrlRules.UrlProblem.INSECURE_PUBLIC,
            NewsFeedUrlRules.urlProblem("http://172.32.0.1/feed.xml"),
        )
    }
}
