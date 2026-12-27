package com.huabi.lens.chinese

import android.app.Activity
import android.content.Context
import android.os.Bundle
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.model.HanziDetail
import com.huabi.lens.model.HanziEntry
import com.huabi.lens.model.ImportedSense
import com.huabi.lens.model.ImportedSenseGroup
import com.huabi.lens.model.ReadingRow
import com.huabi.lens.ui.DefAction
import com.huabi.lens.ui.DefRow
import com.huabi.lens.ui.DefRowHtml
import com.huabi.lens.ui.SenseDisplay
import com.huabi.lens.ui.WordDefinitionData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * Chinese word cards as [DefRowHtml] draws them: pinyin ruby over the
 * headword (opt-in), the Hanzi tab with per-reading pinyin, flat imported
 * dictionary rows carrying their dictionary for tap gating, and the
 * Sentence tab marked in the source language instead of Japanese.
 */
@RunWith(RobolectricTestRunner::class)
class ChineseWordCardHtmlTest {

    class Host : Activity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_Huabi)
            super.onCreate(savedInstanceState)
        }
    }

    private lateinit var ctx: Activity

    @Before fun setUp() {
        ctx = Robolectric.buildActivity(Host::class.java).setup().get()
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun tearDown() {
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun data(
        word: String,
        reading: String?,
        senses: List<SenseDisplay> = listOf(SenseDisplay(emptyList(), "bank", emptyList())),
        freqScore: Int = 0,
        isCommon: Boolean = true,
        readingRows: List<ReadingRow> = emptyList(),
        importedGroups: List<ImportedSenseGroup> = emptyList(),
        characters: List<com.huabi.lens.model.CharacterDetail> = emptyList(),
    ) = WordDefinitionData(
        word = word,
        reading = reading,
        senses = senses,
        freqScore = freqScore,
        isCommon = isCommon,
        readingRows = readingRows,
        importedGroups = importedGroups,
        characters = characters,
    )

    private fun html(
        d: WordDefinitionData,
        sourceLang: String = "zh",
        tabs: Boolean = false,
        ownsTabs: Boolean = false,
        showCharsTab: Boolean = false,
        showConjTab: Boolean = false,
        showSentenceTab: Boolean = false,
        sentence: String? = null,
        full: Boolean = false,
        words: Boolean = false,
    ): String = DefRowHtml.html(
        ctx,
        DefRow.Word(
            id = "k1",
            data = d,
            opens = true,
            speak = DefRow.Speak.IDLE,
            trailing = DefRow.Trailing.HIDE,
            full = full,
            tabs = tabs,
            sentence = sentence,
            words = words,
            ownsTabs = ownsTabs,
            showCharsTab = showCharsTab,
            showConjTab = showConjTab,
            showSentenceTab = showSentenceTab,
        ),
        "r1",
        emptyMap(),
        sourceLang,
    )

    private fun row(word: String, reading: String, entryReading: String = reading) =
        ReadingRow(written = word, reading = entryReading, pitch = emptyList(), bolded = false)

    // Mutation: the reading drawn with the headword replaced the reading the
    // row carries, so rubyHtml received the headword as its pinyin and drew
    // no ruby at all.
    @Test fun `simplified headword takes per-hanzi pinyin ruby only when the toggle is on`() {
        val d = data("银行", "yín háng", readingRows = listOf(row("银行", "yín háng")))
        val plain = html(d, "zh")
        assertTrue(plain, plain.contains("<span class=\"w\" data-hold=\"copy:w\">银行</span>"))
        assertTrue(plain, plain.contains("<span class=\"rd\" data-hold=\"copy:r:0\">yín háng</span>"))
        assertFalse("off by default", plain.contains("<ruby"))

        Prefs(ctx).showPinyinInDefinitions = true
        val ruby = html(d, "zh")
        assertTrue(
            ruby,
            ruby.contains(
                "<span class=\"w\" data-hold=\"copy:w\">" +
                    "<ruby class=\"zh-py\">银<rt class=\"zh-rt\">yín</rt></ruby>" +
                    "<ruby class=\"zh-py\">行<rt class=\"zh-rt\">háng</rt></ruby></span>",
            ),
        )
        assertTrue("the reading line stays readable", ruby.contains("<span class=\"rd\" data-hold=\"copy:r:0\">yín háng</span>"))
    }

    // Mutation: Traditional glyphs dropped out of the ruby or fell back to
    // the Simplified form; a word without reading rows lost its pinyin.
    @Test fun `traditional headword keeps its glyphs in ruby and its title language`() {
        Prefs(ctx).showPinyinInDefinitions = true
        val withRows = html(
            data("銀行", "yín háng", readingRows = listOf(row("銀行", "yín háng"))),
            "zh-Hant",
        )
        assertTrue(withRows, withRows.contains("<div class=\"title\" lang=\"zh-Hant\">"))
        assertTrue(
            withRows,
            withRows.contains(
                "<ruby class=\"zh-py\">銀<rt class=\"zh-rt\">yín</rt></ruby>" +
                    "<ruby class=\"zh-py\">行<rt class=\"zh-rt\">háng</rt></ruby>",
            ),
        )
        // A row built with only WordDefinitionData.reading (no readingRows).
        val fallback = html(data("銀行", "yín háng"), "zh")
        assertTrue(
            fallback,
            fallback.contains(
                "<ruby class=\"zh-py\">銀<rt class=\"zh-rt\">yín</rt></ruby>" +
                    "<ruby class=\"zh-py\">行<rt class=\"zh-rt\">háng</rt></ruby>",
            ),
        )
    }

    @Test fun `pinyin ruby aligns neutral tones and erhua over each hanzi`() {
        Prefs(ctx).showPinyinInDefinitions = true
        val dongxi = html(
            data("东西", "dōng xi", readingRows = listOf(row("东西", "dōng xi"))),
            "zh",
        )
        assertTrue(
            dongxi,
            dongxi.contains(
                "<ruby class=\"zh-py\">东<rt class=\"zh-rt\">dōng</rt></ruby>" +
                    "<ruby class=\"zh-py\">西<rt class=\"zh-rt\">xi</rt></ruby>",
            ),
        )
        val huar = html(
            data("花儿", "huār", readingRows = listOf(row("花儿", "huār"))),
            "zh",
        )
        assertTrue(
            huar,
            huar.contains(
                "<ruby class=\"zh-py\">花<rt class=\"zh-rt\">huā</rt></ruby>" +
                    "<ruby class=\"zh-py\">儿<rt class=\"zh-rt\">r</rt></ruby>",
            ),
        )
    }

    // Mutations: the Hanzi tab was advertised for a Chinese card as a
    // Japanese-only Conjugation pair; each entry lost its own pinyin line or
    // its character tile stopped reporting a reference target.
    @Test fun `a Chinese lens row advertises its Hanzi tab and lists each hanzi entry over its own pinyin`() {
        val chars = listOf(
            HanziDetail(
                literal = '银',
                entries = listOf(
                    HanziEntry(listOf("yín"), listOf("silver", "money")),
                    HanziEntry(listOf("yín"), listOf("bank")),
                ),
                isCommon = true, freqScore = 3,
            ),
            HanziDetail(
                literal = '行',
                entries = listOf(
                    HanziEntry(listOf("háng"), listOf("row", "profession")),
                    HanziEntry(listOf("xíng"), listOf("to walk", "to go")),
                    HanziEntry(listOf("Xíng"), listOf("surname Xing")),
                ),
                isCommon = false, freqScore = 4,
            ),
        )
        val h = html(
            data("银行", "yín háng", characters = chars),
            "zh",
            tabs = true,
            ownsTabs = true,
            showCharsTab = true,
            full = true,
        )
        assertTrue(h, h.contains("data-tabs-owner data-tabs=\"defs chars\""))
        assertFalse("no Japanese conjugation tab on a Chinese card", h.contains("class=\"gram-part\""))
        assertTrue(h, h.contains("<div class=\"chars-part\">"))
        assertTrue(h, h.contains("<div class=\"chars-h\">${ctx.getString(R.string.word_detail_group_hanzi)}</div>"))
        assertTrue(
            h,
            h.contains(
                "<button type=\"button\" class=\"ch tap\" data-act=\"${DefAction.reference(900, "银", null)}\" aria-label=\"银\">",
            ),
        )
        assertTrue(h, h.contains("<span class=\"ch-lit\" lang=\"zh\">银</span>"))
        assertTrue(h, h.contains("<span class=\"ch-m\">silver, money</span>"))
        assertTrue(h, h.contains("<span class=\"ch-r\"><b>PINYIN:</b> yín</span>"))
        assertTrue(h, h.contains("<span class=\"ch-m ch-m-2\">bank</span>"))
        assertTrue(h, h.contains("data-act=\"${DefAction.reference(901, "行", null)}\""))
        assertTrue(h, h.contains("<span class=\"ch-r\"><b>PINYIN:</b> háng</span>"))
        assertTrue(h, h.contains("<span class=\"ch-r\"><b>PINYIN:</b> xíng</span>"))
        assertTrue(h, h.contains("<span class=\"ch-r\"><b>PINYIN:</b> Xíng</span>"))
        assertTrue(
            h,
            h.contains("<span class=\"ch-meta\">${ctx.getString(R.string.word_popup_char_common)} \u00b7 \u2605\u2605\u2605</span>"),
        )
    }

    // Mutation: flat imported rows in a word row omitted data-dict, so a tap
    // could not be gated by the dictionary's declared target language.
    @Test fun `flat imported definitions in a Chinese word row name their dictionary for tap gating`() {
        val imported = listOf(
            ImportedSenseGroup(
                "CC-CEDICT",
                listOf(ImportedSense("bank", pos = "noun")),
                dictId = "cc",
            ),
        )
        val d = data(
            "银行", "yín háng",
            senses = listOf(SenseDisplay(listOf("noun"), "bank; financial institution", emptyList())),
            importedGroups = imported,
        )
        val tappable = html(d, "zh", tabs = true, ownsTabs = true, words = true, full = true)
        assertTrue(tappable, tappable.contains("data-words"))
        assertTrue(
            tappable,
            tappable.contains("<div class=\"dict-t\" data-act=\"dict:0\" role=\"button\" aria-expanded=\"true\">"),
        )
        assertTrue(tappable, tappable.contains("CC-CEDICT"))
        assertTrue(
            tappable,
            tappable.contains("<div class=\"def-row\" data-dict=\"cc\"><div class=\"def-text\">bank</div></div>"),
        )
        // Pack senses keep their own dictionary block under the built-in title.
        assertTrue(tappable, tappable.contains("data-act=\"dict:own\""))

        val listRow = html(d, "zh", tabs = true, ownsTabs = true, words = false, full = false)
        assertFalse(listRow, listRow.contains("data-dict=\"cc\""))
    }

    // Mutation: the Chinese sentence pane was stamped lang="ja", so pinyin
    // ruby/font selection and lookup language saw Japanese text.
    @Test fun `a Chinese word card's sentence tab marks the sentence and pieces in Chinese`() {
        val h = html(
            data("银行", "yín háng"),
            "zh",
            tabs = true,
            ownsTabs = true,
            showSentenceTab = true,
            sentence = "我昨天去了银行。",
        )
        val sent = h.substringAfter("<div class=\"sent-part\">")
        assertTrue(sent, sent.contains("<div class=\"sent-text\" lang=\"zh\">我昨天去了银行。</div>"))
        assertTrue(sent, sent.contains("<span class=\"gram-token on\" lang=\"zh\">银行<span class=\"gram-token-read\">yín háng</span></span>"))
        assertTrue(sent, sent.contains("lang=\"zh\">我昨天去了银行</summary>"))
        assertFalse(sent, sent.contains("lang=\"ja\""))
        assertFalse(h, h.contains("class=\"gram-part\""))
    }

    @Test fun `a Chinese sentence translation is marked with the learner's target language`() {
        Prefs(ctx).setTarget("es")
        val h = html(
            data("银行", "yín háng").copy(sentenceTranslation = "Ayer fui al banco."),
            "zh",
            tabs = true,
            ownsTabs = true,
            showSentenceTab = true,
            sentence = "我昨天去了银行。",
        )
        assertTrue(h, h.contains("<div class=\"sent-tr\" lang=\"es\">Ayer fui al banco.</div>"))
        assertFalse(h, h.contains("class=\"sent-tr\" lang=\"en\""))
    }

    @Test fun `a Chinese number word renders its reading, numeral class and definition`() {
        val h = html(
            data(
                "三", "sān",
                senses = listOf(SenseDisplay(listOf("num"), "three; 3", emptyList())),
            ),
            "zh",
        )
        assertTrue(h, h.contains("<span class=\"w\" data-hold=\"copy:w\">三</span>"))
        assertTrue(h, h.contains("<span class=\"rd\" data-hold=\"copy:r:0\">sān</span>"))
        assertTrue(h, h.contains("<div class=\"pos-h\">${ctx.getString(R.string.pos_numeral)}</div>"))
        assertTrue(
            h,
            h.contains("<div class=\"def-row\"><div class=\"def-num\">1.</div><div class=\"def-text\">three; 3</div></div>"),
        )
        assertEquals("one sense, numbered from 1", 1, Regex("<div class=\"def-num\">").findAll(h).count())
    }
}
