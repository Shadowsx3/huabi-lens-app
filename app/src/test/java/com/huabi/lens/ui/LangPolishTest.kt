package com.huabi.lens.ui

import com.huabi.lens.R
import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Language-polish pins: the Grammar Guide cell copy (including Thai), the
 * Thai start-here hide rule, Thai/multilingual sentence splitting in the word
 * popup logic and no-space joining in sentence-edit suggestions. Pure JVM.
 */
class LangPolishTest {

    // ── Grammar Guide cell copy ─────────────────────────────────────────

    @Test
    fun `grammar guide cell copy follows the source language including thai`() {
        assertEquals(
            GrammarGuideCellCopy(R.string.grammar_guide_title_thai, R.string.grammar_guide_summary_thai),
            grammarGuideCellCopy(SourceLangId.TH),
        )
        assertEquals(
            GrammarGuideCellCopy(R.string.grammar_guide_title_korean, R.string.grammar_guide_summary_korean),
            grammarGuideCellCopy(SourceLangId.KO),
        )
        assertEquals(
            GrammarGuideCellCopy(R.string.grammar_guide_title_chinese, R.string.grammar_guide_summary_chinese),
            grammarGuideCellCopy(SourceLangId.ZH),
        )
        assertEquals(
            GrammarGuideCellCopy(R.string.grammar_guide_title_chinese, R.string.grammar_guide_summary_chinese),
            grammarGuideCellCopy(SourceLangId.ZH_HANT),
        )
        // Japanese and the other source languages keep the Japanese guide copy.
        for (lang in listOf(SourceLangId.JA, SourceLangId.EN, SourceLangId.ES, SourceLangId.VI)) {
            assertEquals(
                GrammarGuideCellCopy(R.string.grammar_guide_title, R.string.grammar_guide_summary),
                grammarGuideCellCopy(lang),
            )
        }
    }

    @Test
    fun `thai has no kana start-here card while japanese keeps it`() {
        assertFalse(homeShowsStartHere(SourceLangId.TH))
        assertTrue(homeShowsStartHere(SourceLangId.JA))
        assertTrue(homeShowsStartHere(SourceLangId.KO))
        assertTrue(homeShowsStartHere(SourceLangId.ZH))
    }

    // ── Thai grammar resource files ─────────────────────────────────────

    private fun parseStrings(path: String): Map<String, String> {
        val file = File(path)
        assertTrue("${file.path} should exist", file.isFile)
        val regex = Regex("<string name=\"([^\"]+)\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
        return regex.findAll(file.readText()).associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test
    fun `thai grammar guide title summary and attribution ship in every locale once`() {
        val locales = listOf("values", "values-es", "values-th", "values-zh-rCN", "values-zh-rHK")
        val keys = listOf(
            "grammar_guide_title_thai",
            "grammar_guide_summary_thai",
            "grammar_guide_attribution_thai",
            "grammar_guide_empty_thai",
        )
        for (locale in locales) {
            val map = parseStrings("src/main/res/$locale/strings_thai_grammar.xml")
            for (key in keys) {
                val value = map[key].orEmpty()
                assertTrue("$locale missing $key", value.isNotBlank())
                assertFalse("$locale/$key contains an em dash", value.contains('\u2014'))
            }
            // Each key is defined exactly once in its locale directory (a
            // second copy in strings.xml would shadow it / fail resource merge).
            val dir = File("src/main/res/$locale")
            for (key in keys) {
                var count = 0
                dir.listFiles { f -> f.isFile && f.name.endsWith(".xml") }?.forEach { f ->
                    count += Regex("name=\"$key\"").findAll(f.readText()).count()
                }
                assertEquals("$locale duplicates $key", 1, count)
            }
        }
        val en = parseStrings("src/main/res/values/strings_thai_grammar.xml")
        assertEquals("Thai grammar guide", en.getValue("grammar_guide_title_thai"))
        assertTrue(en.getValue("grammar_guide_summary_thai").contains("Thai grammar"))
        val es = parseStrings("src/main/res/values-es/strings_thai_grammar.xml")
        assertEquals("Guía de gramática tailandesa", es.getValue("grammar_guide_title_thai"))
        val th = parseStrings("src/main/res/values-th/strings_thai_grammar.xml")
        assertEquals("คู่มือไวยากรณ์ไทย", th.getValue("grammar_guide_title_thai"))
    }

    // ── Word popup sentence splitting (Thai) ────────────────────────────

    @Test
    fun `thai sentences split on unspaced punctuation and abbreviations stay whole`() {
        val text = "สวัสดีครับ.ผมชื่อสมชาย!สบายดีไหม?"
        assertEquals(
            listOf("สวัสดีครับ.", "ผมชื่อสมชาย!", "สบายดีไหม?"),
            WordPopupLogic.splitSentences(text),
        )
        assertTrue(WordPopupLogic.isMultiSentence(text))
        assertEquals(R.string.word_popup_grammar_selection, WordPopupLogic.grammarLabelRes(text))
        assertFalse(WordPopupLogic.isMultiSentence("สวัสดีครับ."))
        assertEquals(R.string.word_popup_grammar_sentence, WordPopupLogic.grammarLabelRes("สวัสดีครับ."))

        assertEquals(
            listOf("ไปหาดร.สมชาย.", "แล้วกลับบ้าน"),
            WordPopupLogic.splitSentences("ไปหาดร.สมชาย.แล้วกลับบ้าน"),
        )
        // Unspaced Thai: no punctuation means a single sentence, not many words.
        assertEquals(
            listOf("วันนี้ฝนตกหนักเราไม่ได้ออกไปไหน"),
            WordPopupLogic.splitSentences("วันนี้ฝนตกหนักเราไม่ได้ออกไปไหน"),
        )
    }

    @Test
    fun `thai composition chips follow sentence boundaries without spaces`() {
        assertEquals(
            listOf("สวัสดีครับ", "ผมชื่อสมชาย"),
            WordPopupLogic.compositionSegments("สวัสดีครับ.ผมชื่อสมชาย"),
        )
        val pieces = WordPopupLogic.compositionPieces("สวัสดีครับ.ผมชื่อสมชาย")
        assertEquals(listOf("สวัสดีครับ", "ผมชื่อสมชาย"), pieces.map { it.text })
        assertEquals(0, pieces[0].start)
        assertEquals("ผมชื่อสมชาย", "สวัสดีครับ.ผมชื่อสมชาย".substring(pieces[1].start, pieces[1].end))
    }

    @Test
    fun `existing japanese and latin splitting still holds`() {
        assertEquals(
            listOf("今日は雨です。", "明日は晴れです。"),
            WordPopupLogic.splitSentences("今日は雨です。明日は晴れです。"),
        )
        assertEquals(listOf("Hello.", "World."), WordPopupLogic.splitSentences("Hello. World."))
        assertFalse(WordPopupLogic.isMultiSentence("Version 3.14 is out."))
        assertEquals(
            listOf("3.14", "is", "pi"),
            WordPopupLogic.compositionSegments("3.14 is pi."),
        )
    }

    // ── Sentence edit suggestions (Thai join + suggestions) ─────────────

    @Test
    fun `thai joins without spaces by code or script and keeps other languages spaced`() {
        assertEquals("สวัสดีครับผมชื่อสมชาย", SentenceEditSuggestions.join("สวัสดีครับ", "ผมชื่อสมชาย", "th"))
        assertEquals("สวัสดีครับผมชื่อสมชาย", SentenceEditSuggestions.join("สวัสดีครับ", "ผมชื่อสมชาย", "th-TH"))
        // Readers/capture pass an empty code: Thai script alone must join tight.
        assertEquals("สวัสดีครับผมชื่อสมชาย", SentenceEditSuggestions.join("สวัสดีครับ", "ผมชื่อสมชาย", ""))
        assertEquals("สวัสดีครับผมชื่อสมชาย", SentenceEditSuggestions.join("สวัสดีครับ", "ผมชื่อสมชาย", "en"))

        // Korean and Latin still join with a space.
        assertEquals("안녕하세요 반갑습니다", SentenceEditSuggestions.join("안녕하세요", "반갑습니다", "ko"))
        assertEquals("Hello world", SentenceEditSuggestions.join("Hello", "world", "en"))
    }

    @Test
    fun `thai suggestions split adjacent sentences and apply without a space`() {
        val context = "สวัสดีครับ.ผมชื่อสมชาย.ยินดีที่ได้รู้จักครับ."
        val s = SentenceEditSuggestions.fromContext("ผมชื่อสมชาย.", context, "th")
        assertEquals(listOf("ยินดีที่ได้รู้จักครับ.", "สวัสดีครับ."), s.map { it.text })
        assertEquals(
            listOf(SentenceSuggestionPlacement.AFTER, SentenceSuggestionPlacement.BEFORE),
            s.map { it.placement },
        )
        assertFalse(s.any { it.likelyContinuation })
        assertEquals(
            "ผมชื่อสมชาย.ยินดีที่ได้รู้จักครับ.",
            SentenceEditSuggestions.applyDraft("ผมชื่อสมชาย.", s.first(), "th"),
        )
    }

    @Test
    fun `thai wrapped clause is a likely continuation and draft duplicates are skipped`() {
        val wrapped = SentenceEditSuggestions.fromContext(
            "วันนี้ฝนตกหนัก",
            "วันนี้ฝนตกหนัก\nเราไม่ได้ออกไปไหน",
            "th",
        )
        val single = wrapped.single()
        assertEquals("เราไม่ได้ออกไปไหน", single.text)
        assertEquals(SentenceSuggestionPlacement.AFTER, single.placement)
        assertTrue(single.likelyContinuation)
        assertEquals(
            "วันนี้ฝนตกหนักเราไม่ได้ออกไปไหน",
            SentenceEditSuggestions.applyDraft("วันนี้ฝนตกหนัก", single, "th"),
        )

        val applied = SentenceEditSuggestions.fromContext(
            "สวัสดีครับ",
            "สวัสดีครับ\nผมชื่อสมชาย\nลาก่อน",
            "th",
            draft = "สวัสดีครับผมชื่อสมชาย",
        )
        assertEquals(listOf("ลาก่อน"), applied.map { it.text })
    }
}
