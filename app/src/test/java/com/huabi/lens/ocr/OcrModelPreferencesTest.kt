package com.huabi.lens.ocr

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.language.SourceLangId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OcrModelPreferencesTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @After
    fun tearDown() {
        ctx.getSharedPreferences(OcrModelPreferences.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun codec_keysAndTokens_areNormalizedAndValidated() {
        assertEquals(
            "ocr_context_model_reading_zh_hant",
            OcrModelPreferenceCodec.storageKey(OcrUsageContext.READING, " zh-Hant "),
        )
        assertEquals(
            "ocr_context_model_game_scan_ja",
            OcrModelPreferenceCodec.storageKey(OcrUsageContext.GAME_SCAN, "JA"),
        )
        assertNull(OcrModelPreferenceCodec.parseToken(null))
        assertNull(OcrModelPreferenceCodec.parseToken(""))
        assertNull(OcrModelPreferenceCodec.parseToken("   "))
        assertNull(OcrModelPreferenceCodec.parseToken("paddle fast"))
        assertNull(OcrModelPreferenceCodec.parseToken("x".repeat(40)))
        assertEquals("paddle-fast", OcrModelPreferenceCodec.parseToken(" paddle-fast "))
        assertNull(OcrModelPreferenceCodec.encodeToken(null))
        assertEquals("mlkit", OcrModelPreferenceCodec.encodeToken("mlkit"))
    }

    @Test
    fun resolveToken_precedencePerContext() {
        // Explicit context choice wins everywhere, even ML Kit.
        for (context in OcrUsageContext.entries) {
            assertEquals(
                "mlkit",
                OcrModelPreferenceCodec.resolveToken(
                    context = context,
                    explicitContextToken = "mlkit",
                    legacyToolToken = "paddle-fast",
                    globalToken = "paddle",
                    preferredContextDefaultToken = "meiki",
                ),
            )
        }
        // Reading: sensible default (Meiki) before global.
        assertEquals(
            "meiki",
            OcrModelPreferenceCodec.resolveToken(
                context = OcrUsageContext.READING,
                explicitContextToken = null,
                legacyToolToken = null,
                globalToken = "paddle",
                preferredContextDefaultToken = "meiki",
            ),
        )
        // Reading without its default follows the global selection.
        assertEquals(
            "paddle",
            OcrModelPreferenceCodec.resolveToken(
                context = OcrUsageContext.READING,
                explicitContextToken = null,
                legacyToolToken = null,
                globalToken = "paddle",
                preferredContextDefaultToken = null,
            ),
        )
        // Camera/import: legacy tool token before global; explicit before both.
        assertEquals(
            "paddle-fast",
            OcrModelPreferenceCodec.resolveToken(
                OcrUsageContext.CAMERA, null, "paddle-fast", "paddle",
            ),
        )
        assertEquals(
            "paddle-fast",
            OcrModelPreferenceCodec.resolveToken(
                OcrUsageContext.IMAGE_IMPORT, null, "paddle-fast", "paddle",
            ),
        )
        assertEquals(
            "paddle",
            OcrModelPreferenceCodec.resolveToken(
                OcrUsageContext.CAMERA, null, null, "paddle",
            ),
        )
        // Game scan and news/audio ignore legacy tool tokens.
        assertEquals(
            "paddle",
            OcrModelPreferenceCodec.resolveToken(
                OcrUsageContext.GAME_SCAN, null, "paddle-fast", "paddle", "meiki",
            ),
        )
        assertEquals(
            "paddle",
            OcrModelPreferenceCodec.resolveToken(
                OcrUsageContext.NEWS_AUDIO, null, "paddle-fast", "paddle", "meiki",
            ),
        )
    }

    @Test
    fun standardToken_ignoresExplicitAndReadingDefaults() {
        assertEquals(
            "paddle",
            OcrModelPreferenceCodec.standardToken(
                OcrUsageContext.READING, legacyToolToken = "mlkit", globalToken = "paddle",
            ),
        )
        assertEquals(
            "paddle-fast",
            OcrModelPreferenceCodec.standardToken(
                OcrUsageContext.CAMERA, legacyToolToken = "paddle-fast", globalToken = "paddle",
            ),
        )
    }

    @Test
    fun store_persistsPerContextAndLanguage_andClears() {
        val store = OcrModelPreferences.from(ctx)
        assertNull(store.token(OcrUsageContext.READING, SourceLangId.JA))
        store.setToken(OcrUsageContext.READING, SourceLangId.JA, "meiki")
        store.setToken(OcrUsageContext.CAMERA, SourceLangId.JA, " mlkit ")
        store.setToken(OcrUsageContext.GAME_SCAN, SourceLangId.ZH, "paddle-fast")

        val reopened = OcrModelPreferences.from(ctx)
        assertEquals("meiki", reopened.token(OcrUsageContext.READING, SourceLangId.JA))
        assertEquals("mlkit", reopened.token(OcrUsageContext.CAMERA, SourceLangId.JA))
        assertEquals("paddle-fast", reopened.token(OcrUsageContext.GAME_SCAN, SourceLangId.ZH))
        assertNull(reopened.token(OcrUsageContext.GAME_SCAN, SourceLangId.JA))
        assertNull(reopened.token(OcrUsageContext.READING, SourceLangId.ZH))

        reopened.setToken(OcrUsageContext.READING, SourceLangId.JA, null)
        assertNull(OcrModelPreferences.from(ctx).token(OcrUsageContext.READING, SourceLangId.JA))
        assertEquals("mlkit", OcrModelPreferences.from(ctx).token(OcrUsageContext.CAMERA, SourceLangId.JA))

        reopened.clearAll()
        assertNull(OcrModelPreferences.from(ctx).token(OcrUsageContext.CAMERA, SourceLangId.JA))
    }
}
