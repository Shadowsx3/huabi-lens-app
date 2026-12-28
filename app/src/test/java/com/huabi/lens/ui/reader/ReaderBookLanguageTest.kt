package com.huabi.lens.ui.reader

import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderBookLanguageTest {

    @Test
    fun autoUsesBookMetadataWhenKnownElseAppFallback() {
        // Known book metadata wins over the app-wide source language.
        assertEquals(SourceLangId.ZH, ReaderBookLanguage.resolve(null, "zh-CN", SourceLangId.JA))
        assertEquals(SourceLangId.ZH_HANT, ReaderBookLanguage.resolve(null, "zh-Hant", SourceLangId.JA))
        assertEquals(SourceLangId.KO, ReaderBookLanguage.resolve(null, "ko", SourceLangId.JA))
        assertEquals(SourceLangId.EN, ReaderBookLanguage.resolve(null, "en-US", SourceLangId.ZH))
        assertEquals(SourceLangId.JA, ReaderBookLanguage.resolve(null, "ja", SourceLangId.EN))
        // Missing or unknown metadata falls back to the app-wide source.
        assertEquals(SourceLangId.JA, ReaderBookLanguage.resolve(null, null, SourceLangId.JA))
        assertEquals(SourceLangId.EN, ReaderBookLanguage.resolve(null, "", SourceLangId.EN))
        assertEquals(SourceLangId.KO, ReaderBookLanguage.resolve(null, "unknown", SourceLangId.KO))
    }

    @Test
    fun explicitOverrideWinsOverMetadataAndFallback() {
        assertEquals(SourceLangId.EN, ReaderBookLanguage.resolve(SourceLangId.EN, "zh-CN", SourceLangId.JA))
        assertEquals(SourceLangId.JA, ReaderBookLanguage.resolve(SourceLangId.JA, "zh-Hant", SourceLangId.EN))
        assertEquals(SourceLangId.KO, ReaderBookLanguage.resolve(SourceLangId.KO, null, SourceLangId.JA))
        assertEquals(SourceLangId.ZH_HANT, ReaderBookLanguage.resolve(SourceLangId.ZH_HANT, "zh-CN", SourceLangId.JA))
        // Explicit language also wins for text/PDF/CBZ/IMAGES books with no metadata.
        assertEquals(SourceLangId.ZH, ReaderBookLanguage.resolve(SourceLangId.ZH, null, SourceLangId.JA))
    }

    @Test
    fun explicitChoicesIncludeThaiForPerBookLanguageControl() {
        assertEquals(
            listOf(
                SourceLangId.JA,
                SourceLangId.ZH,
                SourceLangId.ZH_HANT,
                SourceLangId.KO,
                SourceLangId.EN,
                SourceLangId.TH,
            ),
            ReaderBookLanguage.EXPLICIT_CHOICES,
        )
        // A Thai book with metadata or an explicit per-book override resolves to TH.
        assertEquals(SourceLangId.TH, ReaderBookLanguage.resolve(null, "th", SourceLangId.JA))
        assertEquals(SourceLangId.TH, ReaderBookLanguage.resolve(null, "th-TH", SourceLangId.JA))
        assertEquals(SourceLangId.TH, ReaderBookLanguage.resolve(SourceLangId.TH, null, SourceLangId.JA))
        assertEquals("TH", ReaderBookLanguage.indicatorLabel(SourceLangId.TH))
        assertFalse(ReaderBookLanguage.supportsReadingHints(SourceLangId.TH))
        assertFalse(ReaderBookLanguage.usesPinyin(SourceLangId.TH))
    }

    @Test
    fun thaiScriptInsideAnotherBookRoutesToThai() {
        assertEquals(
            SourceLangId.TH,
            ReaderBookLanguage.lookupLanguageFor("สวัสดีครับ", SourceLangId.EN, SourceLangId.JA),
        )
        assertEquals(
            SourceLangId.TH,
            ReaderBookLanguage.lookupLanguageFor("ภาษาไทย", SourceLangId.JA, SourceLangId.EN),
        )
        // Plain Latin text still follows the book language.
        assertEquals(
            SourceLangId.EN,
            ReaderBookLanguage.lookupLanguageFor("hello", SourceLangId.EN, SourceLangId.JA),
        )
    }

    @Test
    fun singlePictureIsNotMangaLikeForOcrDefaults() {
        // CBZ/ZIP and multi-page image folders start with OCR on; one picture does not.
        assertTrue(ReaderSettingsDefaults.isMangaLike(com.huabi.lens.reader.BookFormat.ARCHIVE, 1))
        assertTrue(ReaderSettingsDefaults.isMangaLike(com.huabi.lens.reader.BookFormat.IMAGES, 12))
        assertFalse(ReaderSettingsDefaults.isMangaLike(com.huabi.lens.reader.BookFormat.IMAGES, 1))
        assertFalse(ReaderSettingsDefaults.isMangaLike(com.huabi.lens.reader.BookFormat.PDF, 200))
        assertFalse(ReaderSettingsDefaults.isMangaLike(com.huabi.lens.reader.BookFormat.EPUB, 10))
        assertFalse(ReaderSettingsDefaults.isMangaLike(com.huabi.lens.reader.BookFormat.TEXT, 1))
    }

    @Test
    fun indicatorLabelsAndReadingHintSupport() {
        assertEquals("JA", ReaderBookLanguage.indicatorLabel(SourceLangId.JA))
        assertEquals("ZH", ReaderBookLanguage.indicatorLabel(SourceLangId.ZH))
        assertEquals("ZH-T", ReaderBookLanguage.indicatorLabel(SourceLangId.ZH_HANT))
        assertEquals("KO", ReaderBookLanguage.indicatorLabel(SourceLangId.KO))
        assertEquals("EN", ReaderBookLanguage.indicatorLabel(SourceLangId.EN))

        assertTrue(ReaderBookLanguage.supportsReadingHints(SourceLangId.JA))
        assertTrue(ReaderBookLanguage.supportsReadingHints(SourceLangId.ZH))
        assertTrue(ReaderBookLanguage.supportsReadingHints(SourceLangId.ZH_HANT))
        assertFalse(ReaderBookLanguage.supportsReadingHints(SourceLangId.EN))
        assertFalse(ReaderBookLanguage.supportsReadingHints(SourceLangId.KO))
        assertTrue(ReaderBookLanguage.supportsReadingHints("zh-Hant"))
        assertFalse(ReaderBookLanguage.supportsReadingHints("en"))

        assertTrue(ReaderBookLanguage.usesPinyin(SourceLangId.ZH))
        assertTrue(ReaderBookLanguage.usesPinyin(SourceLangId.ZH_HANT))
        assertFalse(ReaderBookLanguage.usesPinyin(SourceLangId.JA))
        assertFalse(ReaderBookLanguage.usesPinyin(SourceLangId.EN))
    }

    @Test
    fun settingsCodecPersistsBookLanguageAndMigratesLegacyPrefs() {
        assertNull(ReaderSettings().bookLanguage)
        assertNull(ReaderSettingsCodec.decode(null).bookLanguage)

        for (id in ReaderBookLanguage.EXPLICIT_CHOICES) {
            val encoded = ReaderSettingsCodec.encode(ReaderSettings(bookLanguage = id))
            assertTrue(encoded.contains("lang=${id.name}"))
            assertEquals(id, ReaderSettingsCodec.decode(encoded).bookLanguage)
        }
        val explicitAuto = ReaderSettingsCodec.encode(ReaderSettings(bookLanguage = null))
        assertTrue(explicitAuto.contains("lang=AUTO"))
        assertNull(ReaderSettingsCodec.decode(explicitAuto).bookLanguage)

        // Old persisted JSON without a lang key stays Auto.
        assertNull(ReaderSettingsCodec.decode("v=1;font=1.05;furi=1;paper=SEPIA").bookLanguage)
        // Unknown values degrade to Auto instead of failing the whole snapshot.
        assertNull(ReaderSettingsCodec.decode("v=1;lang=Klingon").bookLanguage)
        // Codes are accepted as a tolerant fallback for the name form.
        assertEquals(SourceLangId.ZH_HANT, ReaderSettingsCodec.decode("v=1;lang=zh-Hant").bookLanguage)
    }

    @Test
    fun perBookDefaultsKeepOnlyStoredLanguageAndIgnoreGlobalSnapshot() {
        val globalWithLanguage = ReaderSettings(bookLanguage = SourceLangId.EN)
        val autoBook = ReaderSettingsDefaults.forBook(
            stored = null,
            global = globalWithLanguage,
            isMangaBook = false,
        )
        assertNull(autoBook.bookLanguage)

        val stored = ReaderSettings(bookLanguage = SourceLangId.KO, ocrTextLayerEnabled = false, ocrPreferenceSet = true)
        val resolved = ReaderSettingsDefaults.forBook(
            stored = stored,
            global = globalWithLanguage,
            isMangaBook = true,
        )
        assertEquals(SourceLangId.KO, resolved.bookLanguage)
        assertFalse(resolved.ocrTextLayerEnabled)
    }

    @Test
    fun embeddedJapaneseKoreanChineseWordsRouteToTheirOwnDictionary() {
        // Language textbooks often carry English EPUB metadata while their
        // examples are Hangul, kana or Han characters.
        assertEquals(
            SourceLangId.KO,
            ReaderBookLanguage.lookupLanguageFor("아르바이트를", SourceLangId.EN, SourceLangId.JA),
        )
        assertEquals(
            SourceLangId.JA,
            ReaderBookLanguage.lookupLanguageFor("たべます", SourceLangId.EN, SourceLangId.KO),
        )
        assertEquals(
            SourceLangId.JA,
            ReaderBookLanguage.lookupLanguageFor("日本語", SourceLangId.EN, SourceLangId.JA),
        )
        assertEquals(
            SourceLangId.ZH_HANT,
            ReaderBookLanguage.lookupLanguageFor("中文", SourceLangId.EN, SourceLangId.ZH_HANT),
        )
        // A Han-only word in a Chinese/Traditional or Japanese book keeps that book's engine.
        assertEquals(
            SourceLangId.ZH_HANT,
            ReaderBookLanguage.lookupLanguageFor("中文", SourceLangId.ZH_HANT, SourceLangId.JA),
        )
        assertEquals(
            SourceLangId.JA,
            ReaderBookLanguage.lookupLanguageFor("日本語", SourceLangId.JA, SourceLangId.ZH),
        )
        // Pure Latin words keep the book language.
        assertEquals(
            SourceLangId.KO,
            ReaderBookLanguage.lookupLanguageFor("house", SourceLangId.KO, SourceLangId.JA),
        )
        // A Korean sentence with English spacing still routes to Korean.
        assertEquals(
            SourceLangId.KO,
            ReaderBookLanguage.lookupLanguageFor("저는 game을 합니다", SourceLangId.EN, SourceLangId.JA),
        )
    }
}
