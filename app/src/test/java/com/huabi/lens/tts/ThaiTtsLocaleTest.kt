package com.huabi.lens.tts

import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.THAI_RANGE
import com.huabi.lens.news.NewsTtsPlayer
import com.huabi.lens.ui.reader.ReaderNewsTtsSpeaker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Thai TTS locale mapping and sample text. */
class ThaiTtsLocaleTest {

    @Test fun `thai maps to the region-tagged th-TH locale`() {
        val locale = ttsLocaleFor(SourceLangId.TH)
        assertEquals("th", locale.language)
        assertEquals("TH", locale.country)
        assertEquals("th-TH", locale.toLanguageTag())
    }

    @Test fun `reader and news speakers use the same thai locale`() {
        assertEquals("th-TH", ReaderNewsTtsSpeaker.localeFor(SourceLangId.TH).toLanguageTag())
        assertEquals("th-TH", NewsTtsPlayer.localeFor(SourceLangId.TH).toLanguageTag())
    }

    @Test fun `other language tts locales are unchanged`() {
        assertEquals("ja", ttsLocaleFor(SourceLangId.JA).language)
        assertEquals("ja", ttsLocaleFor(SourceLangId.JA).toLanguageTag())
        assertEquals("ko", ttsLocaleFor(SourceLangId.KO).language)
        assertEquals("en", ttsLocaleFor(SourceLangId.EN).language)
        assertEquals("ja", ReaderNewsTtsSpeaker.localeFor(SourceLangId.JA).toLanguageTag())
        assertEquals("zh-CN", ReaderNewsTtsSpeaker.localeFor(SourceLangId.ZH).toLanguageTag())
        assertEquals("ko", NewsTtsPlayer.localeFor(SourceLangId.KO).toLanguageTag())
    }

    @Test fun `thai voice sample is thai script and a full sentence`() {
        val sample = voiceSampleText(SourceLangId.TH)
        assertTrue(sample.length >= 12)
        assertTrue(sample.any { it in '\u0E01'..'\u0E2E' })
        assertTrue(sample.all { it in THAI_RANGE || it == ' ' })
        assertEquals(sample, voiceSampleText(SourceLangId.TH))
        assertTrue(sample != voiceSampleText(SourceLangId.EN))
    }
}
