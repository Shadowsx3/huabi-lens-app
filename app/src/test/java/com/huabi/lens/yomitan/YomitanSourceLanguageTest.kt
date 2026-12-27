package com.huabi.lens.yomitan

import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YomitanSourceLanguageTest {

    private fun dict(sourceLanguage: String?, override: String? = null) = YomitanDictionary(
        id = "x",
        title = "t",
        revision = null,
        description = null,
        author = null,
        format = 3,
        categories = listOf(YomitanCategory.TERMS),
        sizeBytes = 0,
        importedAtMs = 0,
        sourceLanguage = sourceLanguage,
        sourceLanguageOverride = override,
    )

    @Test
    fun `undeclared source language does not match any language until assigned`() {
        // Dictionaries are separated per language. An undeclared dictionary
        // stays out of every lookup until its detail page assigns a language.
        assertFalse(dict(null).matchesSourceLanguage("ja"))
        assertFalse(dict(null).matchesSourceLanguage("ru"))
        assertFalse(dict(null).matchesSourceLanguage("zh"))
        assertFalse(dict(null).matchesSourceLanguage("en"))
    }

    @Test
    fun `primary subtag matches across region variants and case`() {
        assertTrue(dict("ja").matchesSourceLanguage("ja"))
        assertTrue(dict("ja-JP").matchesSourceLanguage("ja"))
        assertTrue(dict("ja_JP").matchesSourceLanguage("ja"))
        assertTrue(dict("JA").matchesSourceLanguage("ja"))
    }

    @Test
    fun `other languages do not match`() {
        assertFalse(dict("zh-Hans").matchesSourceLanguage("ja"))
        assertFalse(dict("ko").matchesSourceLanguage("ja"))
        assertFalse(dict("en").matchesSourceLanguage("ja"))
    }

    @Test
    fun `non-Chinese languages reduce to the primary subtag`() {
        assertTrue(dict("ja").matchesSourceLanguage("ja-JP"))
        assertTrue(dict("en").matchesSourceLanguage("EN"))
        assertFalse(dict("ko").matchesSourceLanguage("zh-Hant"))
    }

    @Test
    fun `Chinese dictionaries and frequency lists stay separated by script`() {
        // Simplified dictionaries/frequency lists feed Simplified lookups only;
        // Traditional feed Traditional only. A generic zh declaration stays a
        // wildcard for both, and bare zh means Simplified.
        assertTrue(dict("zh-Hans").matchesSourceLanguage("zh-Hans"))
        assertTrue(dict("zh-Hans").matchesSourceLanguage("zh"))
        assertFalse(dict("zh-Hans").matchesSourceLanguage("zh-Hant"))
        assertFalse(dict("zh-Hant").matchesSourceLanguage("zh-Hans"))
        assertFalse(dict("zh-Hant").matchesSourceLanguage("zh"))
        assertTrue(dict("zh-Hant").matchesSourceLanguage("zh-Hant"))
        assertTrue(dict("zh-Hant").matchesSourceLanguage("zh-TW"))
        assertTrue(dict("zh").matchesSourceLanguage("zh-Hant"))
        assertTrue(dict("zh").matchesSourceLanguage("zh-Hans"))
    }

    @Test
    fun `capability cache keys keep Chinese scripts apart`() {
        assertEquals("ja", YomitanDataStore.yomitanCacheKey("ja-JP"))
        assertEquals("zh-hans", YomitanDataStore.yomitanCacheKey("zh"))
        assertEquals("zh-hans", YomitanDataStore.yomitanCacheKey("zh-Hans"))
        assertEquals("zh-hant", YomitanDataStore.yomitanCacheKey("zh-Hant"))
        assertEquals("zh-hant", YomitanDataStore.yomitanCacheKey("zh-HK"))
    }

    @Test
    fun `user override gives an undeclared dictionary one language`() {
        // The detail page's Source Language row: the tag matches exactly like
        // a declared language would, ending the wildcard behavior.
        assertTrue(dict(null, override = "ru").matchesSourceLanguage("ru"))
        assertFalse(dict(null, override = "ru").matchesSourceLanguage("ja"))
        assertFalse(dict(null, override = "ru").matchesSourceLanguage("en"))
        // Override codes are SourceLangId.codes, so region/script variants
        // reduce to the primary subtag like declared languages do; Chinese
        // keeps its script so a Traditional override never feeds Simplified.
        assertTrue(dict(null, override = "zh-Hant").matchesSourceLanguage("zh-Hant"))
        assertFalse(dict(null, override = "zh-Hant").matchesSourceLanguage("zh"))
        assertFalse(dict(null, override = "zh-Hant").matchesSourceLanguage("zh-Hans"))
        assertTrue(dict(null, override = "zh-Hans").matchesSourceLanguage("zh"))
        assertFalse(dict(null, override = "zh-Hans").matchesSourceLanguage("zh-Hant"))
        assertFalse(dict(null, override = "zh-Hant").matchesSourceLanguage("ja"))
    }

    @Test
    fun `declared source language wins over a user override`() {
        // The row is only offered while the dictionary declares nothing, but a
        // later revision may add a declaration — the dictionary's own metadata
        // then takes precedence over the stale user tag.
        assertTrue(dict("ja", override = "ru").matchesSourceLanguage("ja"))
        assertFalse(dict("ja", override = "ru").matchesSourceLanguage("ru"))
    }

    @Test
    fun `yomitanConsumingLang is the lowercase primary subtag, with Chinese script kept`() {
        // Chinese keeps its script so dictionaries and frequency lists are
        // never mixed between Simplified and Traditional; every other
        // language uses its lowercase primary subtag.
        assertEquals("zh-Hans", SourceLangId.ZH.yomitanConsumingLang())
        assertEquals("zh-Hant", SourceLangId.ZH_HANT.yomitanConsumingLang())
        assertEquals("ja", SourceLangId.JA.yomitanConsumingLang())
        assertEquals("ar", SourceLangId.AR.yomitanConsumingLang())
        assertEquals("ru", SourceLangId.RU.yomitanConsumingLang())
    }
}
