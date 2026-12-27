package com.huabi.lens.sluka

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SlukaStoreTest {

    @Test fun `normalizeServerUrl adds scheme and default port`() {
        assertEquals("http://192.168.1.25:8790", SlukaStore.normalizeServerUrl("192.168.1.25"))
        assertEquals("http://192.168.1.25:8790", SlukaStore.normalizeServerUrl("http://192.168.1.25/"))
        assertEquals("https://sluka.example:9443", SlukaStore.normalizeServerUrl("https://sluka.example:9443/"))
    }

    @Test fun `language keys match the Sluka snapshot`() {
        assertEquals("ja", SlukaStore.langFor("ja"))
        assertEquals("zh", SlukaStore.langFor("zh-Hant"))
        assertEquals("en", SlukaStore.langFor("en-US"))
    }

    @Test fun `merge takes the strongest status from another device`() {
        val into = SlukaStore.LangData()
        val body = """{"langs":{"ja":{"words":{"食べる":5,"走る":2,"見る":6},"times":{"食べる":100,"走る":50}}}}"""
        SlukaStore.mergeSnapshot(body, "ja", into, isOwnDevice = false)
        assertEquals(5, into.words["食べる"])
        assertEquals(2, into.words["走る"])
        assertEquals(6, into.words["見る"])
        assertEquals(100L, into.times["食べる"])
        assertTrue(into.own.isEmpty())
    }

    @Test fun `merge keeps a lower status when the local one is stronger`() {
        val into = SlukaStore.LangData()
        into.words["食べる"] = 5
        SlukaStore.mergeSnapshot("""{"langs":{"ja":{"words":{"食べる":1}}}}""", "ja", into, isOwnDevice = true)
        assertEquals(5, into.words["食べる"])
        assertEquals(1, into.own["食べる"])
    }
}
