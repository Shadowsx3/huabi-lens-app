package com.huabi.lens.ui.emulator

import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GbaSentenceSplitterTest {

    private fun piece(text: String, tokenId: Int? = null, reading: String? = null) =
        GbaTextAnalyzer.SourcePiece(text, reading, tokenId)

    private fun tok(id: Int, surface: String, item: Int, start: Int, end: Int) =
        GbaTextAnalyzer.Token(id, surface, surface, "", item, start, end)

    @Test
    fun `cuts rows into sentences on terminal punctuation with closers and ellipses`() {
        val ranges = GbaSentenceSplitter.splitRanges(
            "元気ですか。ありがとう！「行こう。」ちょっと待って…本当？",
        )
        val texts = ranges.map { "元気ですか。ありがとう！「行こう。」ちょっと待って…本当？".substring(it.first, it.last + 1) }
        assertEquals(
            listOf("元気ですか。", "ありがとう！", "「行こう。」", "ちょっと待って…本当？"),
            texts,
        )
        assertEquals(listOf("はじめから"), GbaSentenceSplitter.splitRanges("  はじめから  ").map {
            "  はじめから  ".substring(it.first, it.last + 1)
        })
        assertEquals(emptyList<IntRange>(), GbaSentenceSplitter.splitRanges("   "))
    }

    @Test
    fun `quoted exclamation inside a longer sentence stays one unit`() {
        val line = "それをみたまおうのおうじょは、「カーニバルのようせいがきた！」といって" +
            "ちいさなひかりがとまったいえにむかってはしりだしたのでした。"
        val wrapped = "それをみたまおうのおうじょは、\n「カーニバルのようせいがきた！」といって\n" +
            "ちいさなひかりがとまったいえにむかって\nはしりだしたのでした。"
        val units = GbaSentenceSplitter.build(listOf(wrapped), wrapped)
        assertEquals(1, units.size)
        assertEquals(wrapped, units[0].text)
        assertEquals(
            listOf(line),
            GbaSentenceSplitter.splitRanges(line).map { line.substring(it.first, it.last + 1) },
        )
    }

    @Test
    fun `adjacent quoted sentences split but quoted speech with attribution stays whole`() {
        val adjacent = "「おはよう！」「元気？」"
        assertEquals(
            listOf("「おはよう！」", "「元気？」"),
            GbaSentenceSplitter.splitRanges(adjacent).map { adjacent.substring(it.first, it.last + 1) },
        )
        val attributed = "「行こう！」と彼は言った。次へ行く。"
        assertEquals(
            listOf("「行こう！」と彼は言った。", "次へ行く。"),
            GbaSentenceSplitter.splitRanges(attributed).map { attributed.substring(it.first, it.last + 1) },
        )
        val en = "\"Wait!\" she said. Next."
        assertEquals(
            listOf("\"Wait!\" she said.", "Next."),
            GbaSentenceSplitter.splitRanges(en).map { en.substring(it.first, it.last + 1) },
        )
    }

    @Test
    fun `keeps Latin decimals and domains whole and splits real sentence periods`() {
        val text = "HP is 3.5 now. Visit example.com! Ready? Yes."
        val sentences = GbaSentenceSplitter.splitRanges(text)
            .map { text.substring(it.first, it.last + 1) }
        assertEquals(
            listOf("HP is 3.5 now.", "Visit example.com!", "Ready?", "Yes."),
            sentences,
        )
    }

    @Test
    fun `builds one unit per item and splits multi-sentence rows with tokens and pieces`() {
        val items = listOf("はじめから", "元気ですか。ありがとう。")
        val full = items.joinToString("\n")
        // Full-text offsets: item 0 = [0, 5), newline 5, item 1 = [6, 19)
        val tokens = listOf(
            tok(1, "はじめ", 0, 0, 3),
            tok(2, "元気", 1, 0, 2),
            tok(3, "ありがとう", 1, 7, 12),
        )
        val pieces = listOf(
            piece("はじめ", 1, "はじめ"),
            piece("から"),
            piece("\n"),
            piece("元気", 2, "げんき"),
            piece("ですか。"),
            piece("ありがとう", 3, "ありがとう"),
            piece("。"),
        )
        val units = GbaSentenceSplitter.build(items, full, tokens, pieces)
        assertEquals(listOf("はじめから", "元気ですか。", "ありがとう。"), units.map { it.text })
        assertEquals(listOf(0, 1, 2), units.map { it.id })
        assertEquals(setOf(1), units[0].tokenIds)
        assertEquals(setOf(2), units[1].tokenIds)
        assertEquals(setOf(3), units[2].tokenIds)
        assertEquals("はじめ", units[0].pieces.first().reading)
        assertEquals("げんき", units[1].pieces.first().reading)
        assertEquals("元気ですか。", units[1].pieces.joinToString("") { it.text })

        val panel = GbaLookupPanelState(visible = true, sentences = units, selectedWordId = 3)
        assertEquals(2, GbaSentenceSplitter.activeSentence(panel)?.id)
        val focused = panel.copy(selectedWordId = null, focusedSentenceId = 0)
        assertEquals(0, GbaSentenceSplitter.activeSentence(focused)?.id)
        assertEquals(0, GbaSentenceSplitter.activeSentence(panel.copy(selectedWordId = null))?.id)
    }

    @Test
    fun `sentence pieces survive wrapped newlines and furniture items are skipped`() {
        val items = listOf(
            "はじめから",
            "これは長い文章の\n終わりです。",
            "CAPCOM CO., LTD.",
        )
        val full = items.joinToString("\n")
        val units = GbaSentenceSplitter.build(
            items = items,
            fullText = full,
            furnitureItems = setOf(2),
        )
        assertEquals(listOf("はじめから", "これは長い文章の\n終わりです。"), units.map { it.text })
        assertEquals("これは長い文章の\n終わりです。", units[1].text)
        assertEquals("はじめから", full.substring(0, 5))
    }

    @Test
    fun `state transfer keeps completed translation for matching sentence text`() {
        val previous = listOf(
            GbaSentenceUnit(
                0, "はじめから", translation = "From the beginning",
                grammarNotes = listOf(GbaGrammarNote(id = "g", pattern = "から", meaning = "from")),
                grammarChecked = true,
            ),
            GbaSentenceUnit(1, "つづきから", translationLoading = true),
        )
        val fresh = listOf(
            GbaSentenceUnit(0, "はじめから", tokenIds = setOf(1)),
            GbaSentenceUnit(1, "つづきから", tokenIds = setOf(2)),
        )
        val merged = GbaSentenceSplitter.withStateFrom(fresh, previous)
        assertEquals("From the beginning", merged[0].translation)
        assertEquals(listOf("から"), merged[0].grammarNotes.map { it.pattern })
        assertTrue(merged[0].grammarChecked)
        assertTrue(merged[1].translationLoading)
        assertEquals(setOf(1), merged[0].tokenIds)
    }

    @Test
    fun `aggregate translation joins only translated sentences and request flattens newlines`() {
        val units = listOf(
            GbaSentenceUnit(0, "a", translation = "A"),
            GbaSentenceUnit(1, "b", translationLoading = true),
            GbaSentenceUnit(2, "c", translation = "C"),
        )
        assertEquals("A\nC", GbaSentenceSplitter.aggregateTranslation(units))
        assertNull(GbaSentenceSplitter.aggregateTranslation(units.take(2).drop(1)))
        assertEquals("line one line two", GbaSentenceSplitter.translationRequest("line one\nline two", SourceLangId.EN))
        assertEquals("行一 行二".replace(" ", ""), GbaSentenceSplitter.translationRequest("行一\n行二", SourceLangId.JA))
        // Spaced Korean keeps a space across wrapped OCR lines; Thai joins directly.
        assertEquals("첫 줄 둘째 줄", GbaSentenceSplitter.translationRequest("첫 줄\n둘째 줄", SourceLangId.KO))
        assertEquals("สวัสดีครับ", GbaSentenceSplitter.translationRequest("สวัสดี\nครับ", SourceLangId.TH))
    }

    @Test
    fun `thai rows split at sentence punctuation and keep rows intact without punctuation`() {
        val line = "สวัสดีครับ! ยินดีต้อนรับ"
        val sentences = GbaSentenceSplitter.splitRanges(line)
            .map { line.substring(it.first, it.last + 1) }
        assertEquals(listOf("สวัสดีครับ!", "ยินดีต้อนรับ"), sentences)
        // Thai dialogue often has no terminal punctuation: keep the row whole.
        val plain = "ฉันกินข้าวกับเพื่อนที่ร้าน"
        val units = GbaSentenceSplitter.build(listOf(plain), plain)
        assertEquals(listOf(plain), units.map { it.text })
    }

    @Test
    fun `legacy log entries restore sentences and keep a single-line translation`() {
        val entry = GbaDialogLogEntry(
            id = 1,
            sourceText = "元気ですか。ありがとう。",
            studyText = "元気ですか。ありがとう。",
            translation = "How are you?\nThanks.",
            languageCode = "ja",
            sourcePieces = listOf(
                piece("元気"),
                piece("ですか。"),
                piece("ありがとう"),
                piece("。"),
            ),
        )
        val restored = GbaSentenceSplitter.restoreLegacy(entry)
        assertEquals(listOf("元気ですか。", "ありがとう。"), restored.map { it.text })
        assertEquals("How are you?", restored[0].translation)
        assertEquals("Thanks.", restored[1].translation)
    }
}
