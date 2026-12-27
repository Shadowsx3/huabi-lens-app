package com.huabi.lens.ui

import android.app.Activity
import android.os.Bundle
import com.huabi.lens.R
import com.huabi.lens.grammar.GrammarExample
import com.huabi.lens.language.InflectedForm
import com.huabi.lens.grammar.GrammarPoint
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The lens word card's two-tab presentation: Definitions (with an explicit
 * Open full entry button instead of a row tap) and Grammar (vertical
 * agglutination steps, tappable rule details, sentence kept in the card).
 */
@RunWith(RobolectricTestRunner::class)
class WordCardTabsTest {

    class Host : Activity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_Huabi)
            super.onCreate(savedInstanceState)
        }
    }

    private lateinit var ctx: Activity

    @Before fun setUp() {
        ctx = Robolectric.buildActivity(Host::class.java).setup().get()
    }

    private fun data(
        word: String = "面白い",
        reading: String = "おもしろい",
        pos: List<String> = listOf("adj-i"),
        points: List<GrammarPoint> = emptyList(),
        surface: String? = "面白くなさすぎた",
    ) = WordDefinitionData(
        word = word,
        reading = reading,
        senses = listOf(SenseDisplay(pos, "interesting; amusing", emptyList())),
        freqScore = 500,
        isCommon = true,
        lookupForm = word,
        inflectedForms = surface?.let { listOf(InflectedForm(it, emptyList())) }.orEmpty(),
        sentenceGrammar = points,
    )

    private fun html(
        d: WordDefinitionData = data(),
        tabs: Boolean = true,
        sentence: String? = "その冗談は面白くなさすぎた。",
        explain: DefRow.Explain? = null,
    ): String = DefRowHtml.html(
        ctx,
        DefRow.Word(
            id = "w1",
            data = d,
            opens = true,
            speak = DefRow.Speak.IDLE,
            full = true,
            tabs = tabs,
            ownsTabs = tabs,
            showCharsTab = tabs,
            showConjTab = tabs,
            showSentenceTab = tabs,
            sentence = sentence,
            explain = explain,
        ),
        "r1",
        emptyMap(),
        "ja",
    )

    @Test fun lensCardHasDefinitionsAndGrammarPartsAndExplicitOpenButton() {
        val h = html()
        assertTrue(h, h.contains("class=\"defs-part\""))
        assertTrue(h, h.contains("class=\"gram-part\""))
        assertTrue(
            "row itself is not a tap target when tabbed",
            h.contains("<div class=\"row cell\" id=\"r1\" data-row") &&
                h.contains("data-tabs-owner data-tabs=\"defs") &&
                h.contains("><div class=\"head\"><div class=\"title\""),
        )
        assertTrue("explicit exit stays", h.contains("class=\"open-full\" data-act=\"open\""))
        assertFalse("no chevron acting as an exit", h.contains("class=\"act chev\""))
    }

    @Test fun nonTabbedSurfacesKeepRowOpenTap() {
        val h = html(tabs = false)
        assertTrue(h, h.contains("data-act=\"open\""))
        assertFalse(h, h.contains("class=\"open-full\""))
    }

    @Test fun grammarTabHasVerticalStepsWithKanaAndRuleDetails() {
        val h = html()
        val idx = h.indexOf("class=\"gram-part\"")
        val sentIdx = h.indexOf("class=\"sent-part\"")
        val gram = h.substring(idx, if (sentIdx > idx) sentIdx else h.length)
        val sent = if (sentIdx > idx) h.substring(sentIdx) else ""
        assertTrue(gram, gram.contains("Form progression"))
        assertTrue(gram, gram.contains("面白くない"))
        assertTrue(gram, gram.contains("面白くなさすぎた"))
        assertTrue("observed form label", gram.contains("What this form is"))
        assertTrue("tappable derivation details", gram.contains("<details class=\"deriv-row\""))
        assertTrue("sentence lives in the Sentence tab, not the conjugation tab", sent.contains("その冗談は面白くなさすぎた。"))
        assertFalse("conjugation tab stays word-only", gram.contains("その冗談は面白くなさすぎた。"))
    }

    @Test fun sentenceGrammarPointsAreExpandableDisclosures() {
        val point = GrammarPoint(
            id = "p1", pattern = "〜すぎる", reading = "すぎる", romaji = "sugiru", level = "N4",
            meaning = "too much", formation = "stem + すぎる",
            notes = "Conjugates like an ichidan verb.",
            examples = listOf(GrammarExample(ja = "食べすぎた。", furigana = "{食|た}べすぎた。", en = "I ate too much.")),
            tags = listOf("grammar"),
        )
        val h = html(data(points = listOf(point)))
        val sent = h.substring(h.indexOf("class=\"sent-part\""))
        assertTrue(sent, sent.contains("<details class=\"grule gp-card\""))
        assertTrue(sent, sent.contains("Formation:"))
        assertTrue(sent, sent.contains("<ruby>食<rt>た</rt></ruby>"))
        val gramStart = h.indexOf("class=\"gram-part\"")
        val gram = if (gramStart >= 0) h.substring(gramStart, h.indexOf("class=\"sent-part\"")) else ""
        assertFalse("sentence grammar is not duplicated in the conjugation tab", gram.contains("class=\"grule gp-card\""))
        assertTrue("no duplicate point card if also matched by a step", h.split("class=\"grule gp-card\"").size <= 2)
    }

    @Test fun sentenceArrowButtonIsPresentInTabsModeAndPageOwned() {
        val h = html()
        val head = h.substring(0, h.indexOf("class=\"defs-part\""))
        assertTrue("sentence arrow sits in the row head actions", head.contains("data-act=\"sentence\""))
        assertTrue(head.contains("aria-expanded=\"false\""))
        assertTrue(head.contains("class=\"act sentence\""))
        // No sentence, no arrow.
        val none = html(sentence = null)
        assertFalse(none.contains("data-act=\"sentence\""))
    }

    @Test fun explainAnswerSitsAboveBothTabsSoItSurvivesTabSwitch() {
        val answer = DefRow.Explain(
            answer = DefRow.Answer(title = "In this sentence", text = "It means 'too funny'."),
        )
        val h = html(explain = answer)
        val shared = h.indexOf("class=\"shared-part\"")
        val defs = h.indexOf("class=\"defs-part\"")
        val xp = h.indexOf("class=\"xp-a\"")
        assertTrue("answer is shared above the tab panes", shared >= 0 && xp > shared && xp < defs)
        assertTrue("one explain answer only", h.split("class=\"xp-a\"").size == 2)
        // Non-tabbed surfaces keep the old order (after the inflection line, inside definitions).
        val plain = html(tabs = false, explain = answer)
        assertFalse(plain.contains("class=\"shared-part\""))
        assertTrue(plain.indexOf("class=\"xp-a\"") < plain.indexOf("class=\"body\""))
    }

    @Test fun nonInflectingWordStillShowsSentenceAndPointsWithoutInventedSteps() {
        val d = data(word = "その", reading = "その", pos = listOf("prt"))
        val h = html(d, sentence = "その ままで いい。")
        val idx = h.indexOf("class=\"gram-part\"")
        val sentIdx = h.indexOf("class=\"sent-part\"")
        val gram = if (idx >= 0) h.substring(idx, if (sentIdx > idx) sentIdx else h.length) else ""
        val sent = if (sentIdx >= 0) h.substring(sentIdx) else ""
        assertFalse("no invented conjugation steps", h.contains("Polite dictionary form"))
        assertTrue("sentence still present", sent.contains("その ままで いい。"))
        assertTrue("no invented conjugation steps in the conjugation tab", !gram.contains("Form progression") || !gram.contains("Polite dictionary form"))
    }
}
