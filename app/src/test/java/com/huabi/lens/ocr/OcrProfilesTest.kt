package com.huabi.lens.ocr

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.OcrQualityProfile
import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OcrProfilesTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun `codec cleans names tokens clarity and round-trips profiles`() {
        val raw = OcrProfile(
            id = "p1",
            name = "  JRPG   menus  ",
            languageCode = "ja",
            standardToken = " meiki ",
            contextTokens = mapOf(
                OcrUsageContext.GAME_SCAN.storageKey to "paddle-fast",
                OcrUsageContext.READING.storageKey to "bad token with space",
                "unknown_context" to "mlkit",
            ),
            clarityKey = "not-a-profile",
            createdAtMs = 1234L,
            updatedAtMs = 0L,
        )
        val clean = OcrProfileCodec.cleanProfile(raw)!!
        assertEquals("JRPG menus", clean.name)
        assertEquals("ja", clean.languageCode)
        assertEquals("meiki", clean.standardToken)
        assertEquals(mapOf(OcrUsageContext.GAME_SCAN.storageKey to "paddle-fast"), clean.contextTokens)
        assertEquals(OcrQualityProfile.STANDARD.key, clean.clarityKey)

        val rawJson = OcrProfileCodec.encode(listOf(clean, clean.copy(id = "p2", name = "Manga", clarityKey = "gentle")))
        val decoded = OcrProfileCodec.decode(rawJson)
        assertEquals(2, decoded.size)
        assertEquals(clean.name, decoded[0].name)
        assertEquals("Manga", decoded[1].name)
        assertEquals("gentle", decoded[1].clarityKey)
        assertTrue(OcrProfileCodec.decode(null).isEmpty())
        assertTrue(OcrProfileCodec.decode("not json").isEmpty())
    }

    @Test fun `profile with blank name or unknown language is rejected`() {
        assertNull(OcrProfileCodec.cleanProfile(OcrProfile("x", "   ", "ja")))
        assertNull(OcrProfileCodec.cleanProfile(OcrProfile("x", "Name", "xx-unknown")))
        val autoId = OcrProfileCodec.cleanProfile(OcrProfile("", "My setup", "zh-Hant"))!!
        assertTrue(autoId.id.isNotBlank())
        assertEquals("zh-Hant", autoId.languageCode)
    }

    @Test fun `store saves edits deletes and remembers active profile per language`() {
        val sp = ctx.getSharedPreferences("ocr_profiles_test", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val store = OcrProfileStore.over(sp)
        assertEquals(0, store.profiles().size)

        val saved = store.save(
            OcrProfile(
                id = "",
                name = "Night manga",
                languageCode = "ja",
                standardToken = "meiki",
                contextTokens = mapOf(OcrUsageContext.READING.storageKey to "meiki"),
                clarityKey = "standard",
            ),
        )!!
        assertTrue(saved.id.isNotBlank())
        assertEquals(1, store.profilesFor(SourceLangId.JA).size)
        assertTrue(store.profilesFor(SourceLangId.ZH).isEmpty())
        assertEquals(saved.id, store.profiles().first().id)

        store.setActiveId(SourceLangId.JA, saved.id)
        assertEquals(saved.id, store.activeId(SourceLangId.JA))
        assertNull(store.activeId(SourceLangId.ZH))

        val edited = store.save(saved.copy(name = "Night manga v2", clarityKey = "gentle"))!!
        assertEquals("Night manga v2", edited.name)
        assertEquals(saved.id, edited.id)
        assertEquals(1, store.profiles().size)
        assertEquals("gentle", store.profile(saved.id)!!.clarityKey)

        val zh = store.save(OcrProfile("", "中文菜单", "zh", standardToken = "paddle", clarityKey = "strong"))!!
        assertEquals(1, store.profilesFor(SourceLangId.ZH).size)
        assertTrue(store.setActiveId(SourceLangId.ZH, zh.id) == Unit)
        assertEquals(zh.id, store.activeId(SourceLangId.ZH))

        assertTrue(store.delete(saved.id))
        assertNull(store.profile(saved.id))
        assertNull(store.activeId(SourceLangId.JA))
        assertEquals(zh.id, store.activeId(SourceLangId.ZH))
        assertFalse(store.delete(saved.id))

        // Reload through a fresh store instance over the same preferences.
        val reloaded = OcrProfileStore.over(sp)
        assertEquals(1, reloaded.profiles().size)
        assertEquals(zh.id, reloaded.activeId(SourceLangId.ZH))
        assertNotNull(reloaded.profile(zh.id))
    }
}
