package com.huabi.lens.language

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Thai prompt overrides and same-language / missing-pack early exits in `tryTranslate`. */
@RunWith(RobolectricTestRunner::class)
class ThaiShortLineTranslationPromptTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun `thai name prompts get verified english with source punctuation`() = runBlocking {
        assertEquals(
            "Your name",
            ShortLineTranslation.tryTranslate(ctx, "ชื่อของคุณ", SourceLangId.TH, "en"),
        )
        assertEquals(
            "Your name!",
            ShortLineTranslation.tryTranslate(ctx, "ชื่อของคุณ!", SourceLangId.TH, "en-US"),
        )
        assertEquals(
            "Please enter your name?",
            ShortLineTranslation.tryTranslate(ctx, "กรุณาใส่ชื่อ?", SourceLangId.TH, "en"),
        )
        assertEquals(
            "Enter your name",
            ShortLineTranslation.tryTranslate(ctx, "ใส่ชื่อ", SourceLangId.TH, "en"),
        )
    }

    @Test fun `thai blank same language and missing pack lines bypass translation`() = runBlocking {
        assertNull(ShortLineTranslation.tryTranslate(ctx, "   ", SourceLangId.TH, "en"))
        assertNull(ShortLineTranslation.tryTranslate(ctx, "……", SourceLangId.TH, "en"))
        assertNull(ShortLineTranslation.tryTranslate(ctx, "สวัสดี", SourceLangId.TH, "th"))
        assertNull(ShortLineTranslation.tryTranslate(ctx, "สวัสดี", SourceLangId.TH, "th-TH"))
        assertNull(ShortLineTranslation.tryTranslate(ctx, "ชื่อของคุณ", SourceLangId.TH, "th_TH"))
        assertNull(ShortLineTranslation.tryTranslate(ctx, "สวัสดี", SourceLangId.TH, " "))
        // No Thai pack installed in the test runtime: dictionary path declines,
        // leaving the line to NMT instead of returning a bogus gloss.
        assertNull(ShortLineTranslation.tryTranslate(ctx, "สวัสดี", SourceLangId.TH, "en"))
        assertNull(ShortLineTranslation.tryTranslate(ctx, "สวัสดี ครับ", SourceLangId.TH, "en"))
    }

    @Test fun `existing japanese prompt overrides still work`() = runBlocking {
        assertEquals(
            "Please enter your name!",
            ShortLineTranslation.tryTranslate(ctx, "おなまえをどうぞ！", SourceLangId.JA, "en"),
        )
        assertNull(ShortLineTranslation.tryTranslate(ctx, "おんなのこ！", SourceLangId.JA, "ja-JP"))
    }
}
