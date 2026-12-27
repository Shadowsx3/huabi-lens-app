package com.huabi.lens.language

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Checked prompt overrides and same-language early exits in `tryTranslate`. */
@RunWith(RobolectricTestRunner::class)
class ShortLineTranslationPromptTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun `common name prompts are translated with source punctuation`() = runBlocking {
        assertEquals(
            "Please enter your name!",
            ShortLineTranslation.tryTranslate(ctx, "おなまえをどうぞ！", SourceLangId.JA, "en"),
        )
        assertEquals(
            "Please enter your name!",
            ShortLineTranslation.tryTranslate(ctx, "「おなまえをどうぞ！」", SourceLangId.JA, "en"),
        )
        assertEquals(
            "Please enter your name",
            ShortLineTranslation.tryTranslate(ctx, "おなまえをどうぞ", SourceLangId.JA, "en-US"),
        )
        assertEquals(
            "Please enter your name?",
            ShortLineTranslation.tryTranslate(ctx, "おなまえをどうぞ？", SourceLangId.JA, "en"),
        )
    }

    @Test fun `blank same-language and unsupported-source lines bypass translation`() = runBlocking {
        assertNull(ShortLineTranslation.tryTranslate(ctx, "   ", SourceLangId.JA, "en"))
        assertNull(ShortLineTranslation.tryTranslate(ctx, "……", SourceLangId.JA, "en"))
        assertNull(ShortLineTranslation.tryTranslate(ctx, "おんなのこ！", SourceLangId.JA, "ja"))
        assertNull(ShortLineTranslation.tryTranslate(ctx, "おんなのこ！", SourceLangId.JA, "ja-JP"))
        assertNull(ShortLineTranslation.tryTranslate(ctx, "女孩", SourceLangId.ZH, "zh-Hant"))
        assertNull(ShortLineTranslation.tryTranslate(ctx, "여자", SourceLangId.KO, "ko"))
        assertNull(ShortLineTranslation.tryTranslate(ctx, "girl", SourceLangId.EN, "en"))
        assertNull(ShortLineTranslation.tryTranslate(ctx, "おんなのこ", SourceLangId.JA, " "))
    }
}
