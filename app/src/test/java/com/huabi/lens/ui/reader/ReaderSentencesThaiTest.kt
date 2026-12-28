package com.huabi.lens.ui.reader

import com.huabi.lens.language.TokenSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Thai reader segmentation: Thai routes through the shared quote/URL-aware
 * boundaries (not the Japanese splitter), splits unspaced sentences with exact
 * offsets, and keeps verbatim ThaiEngine token spans aligned with sentences.
 * Pure JVM.
 */
class ReaderSentencesThaiTest {

    private fun assertSplit(
        source: String,
        code: String,
        vararg expected: String,
    ): List<ReaderTextSentence> {
        val sentences = ReaderSentences.split(source, code)
        assertEquals(expected.toList(), sentences.map { it.text })
        var previousEnd = 0
        for (sentence in sentences) {
            assertTrue("ordered offsets", sentence.start >= previousEnd)
            assertEquals("offset slice", sentence.text, source.substring(sentence.start, sentence.end))
            assertFalse("non-empty", sentence.text.isBlank())
            previousEnd = sentence.end
        }
        return sentences
    }

    @Test
    fun `thai language codes and script sniffing route to thai boundaries`() {
        assertTrue(ReaderSentences.containsThai("สวัสดีครับ"))
        assertFalse(ReaderSentences.containsThai("hello"))
        assertTrue(ReaderSentences.prefersThaiSplitter("th", "hello"))
        assertTrue(ReaderSentences.prefersThaiSplitter("th-TH", "สวัสดี"))
        assertTrue(ReaderSentences.prefersThaiSplitter("TH_th", "hello"))
        assertTrue(ReaderSentences.prefersThaiSplitter("", "สวัสดี"))
        assertFalse(ReaderSentences.prefersThaiSplitter("en", "hello"))
        assertFalse(ReaderSentences.prefersThaiSplitter("ja", "สวัสดี"))
        assertFalse(ReaderSentences.prefersThaiSplitter("ko", "สวัสดี"))

        assertFalse(ReaderSentences.prefersCjkSplitter("th", "สวัสดี"))
        assertFalse(ReaderSentences.prefersCjkSplitter("th-TH", "สวัสดี"))
        assertFalse(ReaderSentences.prefersCjkSplitter("", "สวัสดี"))
        // Thai script wins the no-code sniff even if kana is also present.
        assertFalse(ReaderSentences.prefersCjkSplitter("", "สวัสดี カラオケ"))
        // Explicit CJK/Korean routing is preserved.
        assertTrue(ReaderSentences.prefersCjkSplitter("ja", "彼はカラオケが好き。"))
        assertTrue(ReaderSentences.prefersCjkSplitter("zh-CN", "我買了「カラオケ」的設備。"))
        assertTrue(ReaderSentences.prefersCjkSplitter("", "おはよう。"))
        assertFalse(ReaderSentences.prefersCjkSplitter("ko", "안녕하세요。おはよう。"))
    }

    @Test
    fun `thai unspaced sentences split with exact offsets`() {
        val source = "สวัสดีครับ.ผมชื่อสมชาย.ยินดีที่ได้รู้จักครับ."
        val sentences = assertSplit(
            source,
            "th",
            "สวัสดีครับ.",
            "ผมชื่อสมชาย.",
            "ยินดีที่ได้รู้จักครับ.",
        )
        assertEquals(source.indexOf("ผม"), sentences[1].start)
        assertEquals(source.indexOf("ยินดี"), sentences[2].start)
        assertEquals(source.length, sentences[2].end)

        assertSplit(
            "สวัสดีครับ.Hello world.ผมกลับมาแล้ว.",
            "th",
            "สวัสดีครับ.",
            "Hello world.",
            "ผมกลับมาแล้ว.",
        )
        assertSplit(
            "จริงหรือ?!ไม่จริง!!ผมว่าไม่.",
            "th-TH",
            "จริงหรือ?!",
            "ไม่จริง!!",
            "ผมว่าไม่.",
        )
        // No language code: Thai script itself selects the Thai path.
        assertSplit(
            "สวัสดีครับ.สบายดีไหม?",
            "",
            "สวัสดีครับ.",
            "สบายดีไหม?",
        )
    }

    @Test
    fun `thai with kana is not misrouted to the japanese splitter`() {
        // The Japanese splitter never cuts ASCII periods; Thai must still split.
        val source = "สวัสดีครับ.ผมชอบカラオケ.แล้วก็ร้องเพลง."
        assertSplit(
            source,
            "th",
            "สวัสดีครับ.",
            "ผมชอบカラオケ.",
            "แล้วก็ร้องเพลง.",
        )
        assertSplit(
            source,
            "",
            "สวัสดีครับ.",
            "ผมชอบカラオケ.",
            "แล้วก็ร้องเพลง.",
        )
    }

    @Test
    fun `thai quotes ellipses and abbreviations split across the reader`() {
        assertSplit(
            "เขาพูดว่า “สวัสดีครับ.”ผมไปโรงเรียน.แล้วก็กลับบ้าน",
            "th",
            "เขาพูดว่า “สวัสดีครับ.”",
            "ผมไปโรงเรียน.",
            "แล้วก็กลับบ้าน",
        )
        assertSplit(
            "เขาพูดว่า “สวัสดีครับ.”แล้วก็ไป.",
            "th",
            "เขาพูดว่า “สวัสดีครับ.”",
            "แล้วก็ไป.",
        )
        assertSplit(
            "ดร.สมชายมาถึงแล้ว.เราไปกันเถอะ",
            "th",
            "ดร.สมชายมาถึงแล้ว.",
            "เราไปกันเถอะ",
        )
        assertSplit(
            "ราคา 3.14 บาท.ดูที่ https://example.com/a?b=1 แล้วไป.",
            "th",
            "ราคา 3.14 บาท.",
            "ดูที่ https://example.com/a?b=1 แล้วไป.",
        )
        assertSplit(
            "ผมคิดว่า...ไม่รู้สิ.จริงๆ",
            "th",
            "ผมคิดว่า...ไม่รู้สิ.",
            "จริงๆ",
        )
    }

    @Test
    fun `thai splitPage keeps paragraph indices and rebased offsets`() {
        val paragraphs = listOf(
            "สวัสดีครับ.ผมชื่อสมชาย.",
            "ยินดีที่ได้รู้จัก!",
        )
        val units = ReaderSentences.splitPage(paragraphs, "th")
        assertEquals(
            listOf("สวัสดีครับ.", "ผมชื่อสมชาย.", "ยินดีที่ได้รู้จัก!"),
            units.map { it.text },
        )
        assertEquals(listOf(0, 1, 2), units.map { it.index })
        assertEquals(listOf(0, 0, 1), units.map { it.paragraphIndex })
        for (unit in units) {
            assertEquals(unit.text, paragraphs[unit.paragraphIndex].substring(unit.start, unit.end))
        }
        assertEquals(2, ReaderSentences.sentencesForParagraph(units, 0).size)
        assertEquals(1, ReaderSentences.sentencesForParagraph(units, 1).size)
    }

    @Test
    fun `verbatim thai token spans slice cleanly into sentence units`() {
        val paragraph = "สวัสดีครับ.ผมชื่อสมชาย."
        val tokens = listOf(
            TokenSpan("สวัสดีครับ", "สวัสดีครับ", null),
            TokenSpan("ผมชื่อ", "ผมชื่อ", null),
            TokenSpan("สมชาย", "สมชาย", null),
        )
        val spans = ReaderTokenizer.spansFor(paragraph, tokens)
        assertEquals(listOf("สวัสดีครับ", "ผมชื่อ", "สมชาย"), spans.map { it.surface })
        for (span in spans) {
            assertEquals(span.surface, paragraph.substring(span.start, span.endExclusive))
        }

        val units = ReaderSentences.splitPage(listOf(paragraph), "th")
        assertEquals(listOf("สวัสดีครับ.", "ผมชื่อสมชาย."), units.map { it.text })

        val first = ReaderSentences.tokensForSentence(units[0], spans)
        assertEquals(listOf("สวัสดีครับ"), first.map { it.surface })
        assertEquals(0, first.first().start)
        assertEquals("สวัสดีครับ", units[0].text.substring(first.first().start, first.first().endExclusive))

        val second = ReaderSentences.tokensForSentence(units[1], spans)
        assertEquals(listOf("ผมชื่อ", "สมชาย"), second.map { it.surface })
        assertEquals(0, second.first().start)
        assertEquals("ผมชื่อ", units[1].text.substring(second[0].start, second[0].endExclusive))
        assertEquals("สมชาย", units[1].text.substring(second[1].start, second[1].endExclusive))

        // A span crossing the sentence boundary is dropped, never clipped.
        val crossing = ReaderWordSpan(
            start = paragraph.indexOf('.'),
            endExclusive = paragraph.indexOf('.') + 4,
            surface = ".ผม",
            lookupForm = ".ผม",
            reading = "",
            token = TokenSpan(".ผม", ".ผม", null),
        )
        assertEquals(
            listOf("สวัสดีครับ"),
            ReaderSentences.tokensForSentence(units[0], spans + crossing).map { it.surface },
        )
        assertEquals(
            listOf("ผมชื่อ", "สมชาย"),
            ReaderSentences.tokensForSentence(units[1], spans + crossing).map { it.surface },
        )
    }

    @Test
    fun `sentenceAt finds thai sentences including quotes marks and newlines`() {
        val source = "สวัสดีครับ.ผมชื่อสมชาย.ยินดีที่ได้รู้จักครับ."
        assertEquals("สวัสดีครับ.", ReaderSentence.sentenceAt(source, 0))
        assertEquals("สวัสดีครับ.", ReaderSentence.sentenceAt(source, source.indexOf('ี')))
        assertEquals("ผมชื่อสมชาย.", ReaderSentence.sentenceAt(source, source.indexOf("สมชาย")))
        assertEquals("ยินดีที่ได้รู้จักครับ.", ReaderSentence.sentenceAt(source, source.length - 1))
        assertEquals("สวัสดีครับ.", ReaderSentence.sentenceAt(source, 0, "th"))
        assertEquals("ผมชื่อสมชาย.", ReaderSentence.sentenceAt(source, source.indexOf("สมชาย"), "th-TH"))

        val quoted = "เขาพูดว่า “สวัสดีครับ.”ผมไปโรงเรียน."
        assertEquals(
            "เขาพูดว่า “สวัสดีครับ.”",
            ReaderSentence.sentenceAt(quoted, quoted.indexOf("สวัสดี")),
        )
        assertEquals(
            "ผมไปโรงเรียน.",
            ReaderSentence.sentenceAt(quoted, quoted.indexOf("โรงเรียน")),
        )

        // A Thai sentence with fullwidth brackets must not be sent to the
        // Japanese splitter (which ignores ASCII periods).
        val bracketed = "สวัสดีครับ（สวัสดี）.ผมชื่อสมชาย."
        assertEquals("สวัสดีครับ（สวัสดี）.", ReaderSentence.sentenceAt(bracketed, 0))
        assertEquals(
            "ผมชื่อสมชาย.",
            ReaderSentence.sentenceAt(bracketed, bracketed.indexOf("สมชาย")),
        )

        val lines = "สวัสดีครับ\nผมชื่อสมชาย"
        assertEquals("สวัสดีครับ", ReaderSentence.sentenceAt(lines, 2))
        assertEquals("ผมชื่อสมชาย", ReaderSentence.sentenceAt(lines, lines.indexOf("สมชาย")))
        assertEquals("", ReaderSentence.sentenceAt("   ", 0, "th"))
        assertEquals("The end.", ReaderSentence.sentenceAt("The end.", 999))
    }

    @Test
    fun `existing ja zh ko and en reader splitting is preserved`() {
        assertSplit(
            "今日は晴れです。明日は雨です。",
            "ja",
            "今日は晴れです。",
            "明日は雨です。",
        )
        assertSplit(
            "今天天气很好。我们去公园，好吗？「真的吗？」他问。",
            "zh-CN",
            "今天天气很好。",
            "我们去公园，好吗？",
            "「真的吗？」他问。",
        )
        assertSplit(
            "안녕하세요. 오늘 날씨가 좋네요! 정말요?",
            "ko-KR",
            "안녕하세요.",
            "오늘 날씨가 좋네요!",
            "정말요?",
        )
        assertSplit(
            "Mr. Smith paid 3.14 dollars. \"Wait!\" she said. Next.",
            "en",
            "Mr. Smith paid 3.14 dollars.",
            "\"Wait!\" she said.",
            "Next.",
        )
    }
}
