package com.huabi.lens.reader.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderStudyTextTest {

    private fun token(text: String, word: String, reading: String = ""): ReaderToken {
        val start = text.indexOf(word)
        require(start >= 0) { "word $word not in text" }
        return ReaderToken(word, reading, start, start + word.length)
    }

    private fun nthToken(text: String, word: String, occurrence: Int, reading: String = ""): ReaderToken {
        var index = -1
        var from = 0
        repeat(occurrence + 1) {
            index = text.indexOf(word, from)
            from = index + word.length
        }
        require(index >= 0) { "occurrence $occurrence of $word not in text" }
        return ReaderToken(word, reading, index, index + word.length)
    }

    @Test
    fun highlightKindMapsEveryState() {
        assertEquals(ReaderStudyText.HighlightKind.KNOWN, ReaderStudyText.highlightKind(KnowledgeStatus.KNOWN))
        assertEquals(ReaderStudyText.HighlightKind.LEARNING, ReaderStudyText.highlightKind(KnowledgeStatus.LEARNING))
        assertEquals(ReaderStudyText.HighlightKind.LEARNING, ReaderStudyText.highlightKind(KnowledgeStatus.REVIEWING))
        assertEquals(ReaderStudyText.HighlightKind.IGNORED, ReaderStudyText.highlightKind(KnowledgeStatus.IGNORED))
        assertNull(ReaderStudyText.highlightKind(KnowledgeStatus.NEW))
    }

    @Test
    fun sanitizeTokensDropsInvalidPunctuationAndOverlappingTokens() {
        val text = "私は食べる。"
        val tokens = listOf(
            ReaderToken("私", "", 0, 1, true),
            ReaderToken("は", "は", 1, 2, true),
            ReaderToken("。", "", 5, 6, false),
            ReaderToken("食べる", "  たべる  ", 2, 5, true),
            ReaderToken("食べ", "たべ", 2, 4, true),
            ReaderToken("る", "", 4, 5, true),
            ReaderToken("bad-start", "", -1, 2, true),
            ReaderToken("past-end", "", 6, 8, true),
            ReaderToken("zero-len", "", 3, 3, true),
            ReaderToken("   ", "", 3, 5, true),
        )
        val clean = ReaderStudyText.sanitizeTokens(text, tokens)
        assertEquals(listOf("私", "は", "食べる"), clean.map { it.text })
        assertEquals(listOf(0, 1, 2), clean.map { it.start })
        assertEquals(listOf(1, 2, 5), clean.map { it.end })
        assertEquals(listOf("", "は", "たべる"), clean.map { it.reading })
        assertTrue(clean.all { it.isWord })

        assertTrue(ReaderStudyText.sanitizeTokens("", tokens).isEmpty())
        assertTrue(ReaderStudyText.sanitizeTokens(text, emptyList()).isEmpty())

        // Tokens are clamped to the text length and whitespace in words is normalized.
        val clamped = ReaderStudyText.sanitizeTokens("abc", listOf(ReaderToken("abcd", "", 0, 10, true)))
        assertEquals(1, clamped.size)
        assertEquals(0, clamped.single().start)
        assertEquals(3, clamped.single().end)
        assertEquals("abcd", clamped.single().text)

        val spacedText = "  食べる  "
        val spaced = ReaderStudyText.sanitizeTokens(
            spacedText,
            listOf(ReaderToken("  食べる  ", " たべる ", 0, spacedText.length, true)),
        )
        assertEquals("食べる", spaced.single().text)
        assertEquals("たべる", spaced.single().reading)
        assertEquals(spacedText.length, spaced.single().end)
    }

    @Test
    fun highlightSpansCoverKnownLearningReviewingAndIgnoredTokens() {
        val text = "私は毎日学校で日本語を勉強します。"
        val tokens = listOf(
            token(text, "私"),
            token(text, "は"),
            token(text, "毎日"),
            token(text, "学校"),
            token(text, "で"),
            token(text, "日本語"),
            token(text, "を"),
            token(text, "勉強"),
        )
        val states = mapOf(
            "私" to KnowledgeStatus.KNOWN,
            "は" to KnowledgeStatus.NEW,
            "毎日" to KnowledgeStatus.LEARNING,
            "学校" to KnowledgeStatus.REVIEWING,
            "日本語" to KnowledgeStatus.IGNORED,
            "を" to KnowledgeStatus.NEW,
        )

        val spans = ReaderStudyText.highlightSpans(text, tokens, states)
        assertEquals(4, spans.size)
        assertEquals(listOf("私", "毎日", "学校", "日本語"), spans.map { it.word })
        assertEquals(
            listOf(
                ReaderStudyText.HighlightKind.KNOWN,
                ReaderStudyText.HighlightKind.LEARNING,
                ReaderStudyText.HighlightKind.LEARNING,
                ReaderStudyText.HighlightKind.IGNORED,
            ),
            spans.map { it.kind },
        )
        assertEquals(
            listOf(
                KnowledgeStatus.KNOWN,
                KnowledgeStatus.LEARNING,
                KnowledgeStatus.REVIEWING,
                KnowledgeStatus.IGNORED,
            ),
            spans.map { it.status },
        )
        for (span in spans) {
            assertEquals(text.indexOf(span.word), span.start)
            assertEquals(span.start + span.word.length, span.end)
            assertEquals(span.word, text.substring(span.start, span.end))
        }
        // Unknown words, NEW words and words missing from the map stay plain.
        assertEquals(0, spans[0].start)
        assertEquals(1, spans[0].end)
        assertEquals(2, spans[1].start)
        assertEquals(4, spans[1].end)

        val direct = ReaderStudyText.highlightSpans(tokens, states, text.length)
        assertEquals(spans, direct)

        // No states at all -> no highlight spans.
        assertTrue(ReaderStudyText.highlightSpans(text, tokens, emptyMap()).isEmpty())
        // Only NEW states -> no highlight spans.
        val allNew = tokens.associate { it.text to KnowledgeStatus.NEW }
        assertTrue(ReaderStudyText.highlightSpans(text, tokens, allNew).isEmpty())
    }

    @Test
    fun highlightSpansRespectMaxEndOverlapsAndRawStateKeys() {
        val text = "私は毎日学校で日本語を勉強します。"
        val tokens = listOf(
            token(text, "私"),
            token(text, "は"),
            token(text, "毎日"),
            token(text, "日本語"),
            token(text, "日本"),
        )
        val states = mapOf(
            "私" to KnowledgeStatus.KNOWN,
            "は" to KnowledgeStatus.LEARNING,
            "毎日" to KnowledgeStatus.KNOWN,
            "日本語" to KnowledgeStatus.KNOWN,
            "日本" to KnowledgeStatus.LEARNING,
        )

        // maxEnd = 2 drops 毎日/日本語/日本; 私 (0..1) and は (1..2) remain.
        val clipped = ReaderStudyText.highlightSpans(tokens, states, maxEnd = 2)
        assertEquals(listOf("私", "は"), clipped.map { it.word })
        val clippedTight = ReaderStudyText.highlightSpans(tokens, states, maxEnd = 1)
        assertEquals(listOf("私"), clippedTight.map { it.word })

        // 日本語 (5..8) and 日本 (5..7) share a start: the longer token wins.
        val whole = ReaderStudyText.highlightSpans(tokens, states, text.length)
        assertEquals(listOf("私", "は", "毎日", "日本語"), whole.map { it.word })
        assertEquals(ReaderStudyText.HighlightKind.KNOWN, whole.last().kind)
        assertEquals(text.indexOf("日本語"), whole.last().start)
        assertEquals(text.indexOf("日本語") + 3, whole.last().end)

        // Direct overload matches a raw (unnormalized) map key when the token text is raw too.
        val rawToken = ReaderToken(" 食べる ", "", 0, 5, true)
        val rawStates = mapOf(" 食べる " to KnowledgeStatus.REVIEWING)
        val rawSpan = ReaderStudyText.highlightSpans(listOf(rawToken), rawStates, 5).single()
        assertEquals(0, rawSpan.start)
        assertEquals(5, rawSpan.end)
        assertEquals("食べる", rawSpan.word)
        assertEquals(ReaderStudyText.HighlightKind.LEARNING, rawSpan.kind)
        assertEquals(KnowledgeStatus.REVIEWING, rawSpan.status)
    }

    @Test
    fun pageVocabularyCountsOccurrencesReadingsAndStates() {
        val text = "食べる と 食べる。走る、走る、走る。"
        val tokens = listOf(
            nthToken(text, "食べる", 0, "たべる"),
            token(text, "と"),
            nthToken(text, "食べる", 1),
            nthToken(text, "走る", 0),
            ReaderToken("、", "", text.indexOf("、"), text.indexOf("、") + 1, false),
            nthToken(text, "走る", 1, "はしる"),
            nthToken(text, "走る", 2),
        )
        val states = mapOf(
            "食べる" to KnowledgeStatus.KNOWN,
            "走る" to KnowledgeStatus.LEARNING,
        )

        val vocab = ReaderStudyText.pageVocabulary(text, tokens, states)
        assertEquals(listOf("食べる", "と", "走る"), vocab.map { it.word })
        assertEquals(listOf("たべる", "", "はしる"), vocab.map { it.reading })
        assertEquals(listOf(KnowledgeStatus.KNOWN, KnowledgeStatus.NEW, KnowledgeStatus.LEARNING), vocab.map { it.status })
        assertEquals(listOf(2, 1, 3), vocab.map { it.count })
        assertEquals(text.indexOf("食べる"), vocab[0].firstStart)
        assertEquals(text.indexOf("と"), vocab[1].firstStart)
        assertEquals(text.indexOf("走る"), vocab[2].firstStart)

        val direct = ReaderStudyText.pageVocabulary(tokens, states, 200)
        assertEquals(vocab, direct)

        assertEquals(listOf("食べる", "と"), ReaderStudyText.pageVocabulary(text, tokens, states, limit = 2).map { it.word })
        assertEquals(listOf("食べる"), ReaderStudyText.pageVocabulary(text, tokens, states, limit = 1).map { it.word })
        assertTrue(ReaderStudyText.pageVocabulary(text, tokens, states, limit = 0).isEmpty())
        assertTrue(ReaderStudyText.pageVocabulary(text, tokens, states, limit = -5).isEmpty())
        assertTrue(ReaderStudyText.pageVocabulary(tokens, states, limit = 0).isEmpty())

        // Punctuation flagged isWord = false never appears in the vocabulary list.
        val withPunctuation = tokens + ReaderToken("。", "", text.indexOf("。"), text.indexOf("。") + 1, false)
        assertTrue(ReaderStudyText.pageVocabulary(text, withPunctuation, states).none { it.word == "。" })
        // An empty state map reports every word as NEW.
        assertTrue(ReaderStudyText.pageVocabulary(text, tokens, emptyMap()).all { it.status == KnowledgeStatus.NEW })
    }

    @Test
    fun pageVocabularyNormalizesSpacedTokensAndHandlesEmptyInput() {
        val text = "  食べる  食べる "
        val tokens = listOf(
            ReaderToken(" 食べる ", " たべる ", 0, 6, true),
            ReaderToken("食べる", "たべる", 7, 10, true),
        )
        val states = mapOf("食べる" to KnowledgeStatus.REVIEWING)
        val vocab = ReaderStudyText.pageVocabulary(text, tokens, states)
        assertEquals(1, vocab.size)
        assertEquals("食べる", vocab.single().word)
        assertEquals("たべる", vocab.single().reading)
        assertEquals(KnowledgeStatus.REVIEWING, vocab.single().status)
        assertEquals(2, vocab.single().count)

        assertTrue(ReaderStudyText.pageVocabulary("", tokens, states).isEmpty())
        assertTrue(ReaderStudyText.pageVocabulary(text, emptyList(), states).isEmpty())
        val highlight = ReaderStudyText.highlightSpans(text, tokens, states)
        assertEquals(2, highlight.size)
        assertEquals(ReaderStudyText.HighlightKind.LEARNING, highlight.first().kind)
        assertEquals(KnowledgeStatus.REVIEWING, highlight.first().status)
    }

    @Test
    fun splitSentencesHandlesJapaneseTerminatorsClosersAndNewlines() {
        val text = "今日は晴れです。明日は雨ですか？「行きましょう！」はい。\n\n次の段落。"
        val spans = ReaderStudyText.splitSentences(text)
        assertEquals(
            listOf("今日は晴れです。", "明日は雨ですか？", "「行きましょう！」はい。", "次の段落。"),
            spans.map { it.text },
        )
        for (span in spans) {
            assertEquals(span.start, text.indexOf(span.text))
            assertEquals(span.start + span.text.length, span.end)
            assertEquals(span.text, text.substring(span.start, span.end))
        }

        val doubled = ReaderStudyText.splitSentences("本当ですか？！「ええ。」")
        assertEquals(listOf("本当ですか？！", "「ええ。」"), doubled.map { it.text })
        assertEquals(0, doubled.first().start)

        val noTerminator = ReaderStudyText.splitSentences("途中で終わる")
        assertEquals(listOf("途中で終わる"), noTerminator.map { it.text })
        assertEquals(0, noTerminator.single().start)
        assertEquals(6, noTerminator.single().end)

        val paddedText = "   \n\n 一行目。 \n 二行目 "
        val padded = ReaderStudyText.splitSentences(paddedText)
        assertEquals(listOf("一行目。", "二行目"), padded.map { it.text })
        assertEquals(listOf(6, 13), padded.map { it.start })
        assertEquals(listOf(10, 16), padded.map { it.end })
        assertEquals("一行目。", paddedText.substring(padded[0].start, padded[0].end))
        assertEquals("二行目", paddedText.substring(padded[1].start, padded[1].end))

        val newlineSplit = ReaderStudyText.splitSentences("一行目\n二行目")
        assertEquals(listOf("一行目", "二行目"), newlineSplit.map { it.text })
        assertEquals(listOf(0, 4), newlineSplit.map { it.start })
        assertEquals(listOf(3, 7), newlineSplit.map { it.end })

        val quoted = ReaderStudyText.splitSentences("彼は言った。「行くよ」")
        assertEquals(listOf("彼は言った。", "「行くよ」"), quoted.map { it.text })

        val ascii = ReaderStudyText.splitSentences("Hello! World?")
        assertEquals(listOf("Hello!", "World?"), ascii.map { it.text })
        // Dots are not sentence terminators here (Latin support is intentionally out of scope).
        assertEquals(listOf("A.B. C"), ReaderStudyText.splitSentences("A.B. C").map { it.text })
    }

    @Test
    fun splitSentencesHandlesEmptyAndWhitespaceOnlyInput() {
        assertTrue(ReaderStudyText.splitSentences("").isEmpty())
        assertTrue(ReaderStudyText.splitSentences("   \n\t \n").isEmpty())
        val single = ReaderStudyText.splitSentences("。")
        assertEquals(1, single.size)
        assertEquals("。", single.single().text)
        assertEquals(0, single.single().start)
        assertEquals(1, single.single().end)
    }
}
