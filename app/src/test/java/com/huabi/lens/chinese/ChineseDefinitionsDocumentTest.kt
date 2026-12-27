package com.huabi.lens.chinese

import com.huabi.lens.model.ImportedSense
import com.huabi.lens.model.ImportedSenseGroup
import com.huabi.lens.ui.DefinitionsDocument
import com.huabi.lens.ui.SenseDisplay
import com.huabi.lens.ui.WordDefinitionData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [DefinitionsDocument]'s Chinese-facing markup: the tab bar stylesheet that
 * shows the Hanzi tab, merged senses sharing a word-class heading, and the
 * names imported dictionaries stand under. Pure JVM.
 */
class ChineseDefinitionsDocumentTest {

    private fun data(
        senses: List<SenseDisplay>,
        importedGroups: List<ImportedSenseGroup> = emptyList(),
    ) = WordDefinitionData(
        word = "银行",
        reading = "yín háng",
        senses = senses,
        freqScore = 5,
        isCommon = true,
        importedGroups = importedGroups,
    )

    // Mutation: the visible-tab rule was scoped to `html.tabs html.tabs`,
    // which matches no document, so the Hanzi/Sentence tabs never showed.
    // Also: retro styling showed the bar on a non-tabbed document.
    @Test fun `the tab bar is visible only on a tabbed document, retro included`() {
        val shell = DefinitionsDocument.documentShellHtml()
        assertTrue(shell, shell.contains(".pt-tabs { display: none; }"))
        assertTrue(shell, shell.contains("html.tabs .pt-tabs {\n  display: flex;"))
        assertFalse(shell, shell.contains("html.tabs html.tabs"))
        assertTrue(shell, shell.contains("html.retro.tabs .pt-tabs {"))
        assertFalse(
            "retro chrome must not reveal the tab bar without tabs",
            Regex("""html\.retro\s+\.pt-tabs\s*\{""").containsMatchIn(shell),
        )
    }

    @Test fun `Chinese senses sharing a word class share one heading and keep their numbering`() {
        val d = data(
            listOf(
                SenseDisplay(listOf("noun"), "bank", emptyList()),
                SenseDisplay(listOf("noun"), "a bank; a financial institution", emptyList()),
                SenseDisplay(listOf("verb"), "to bank", emptyList()),
            ),
        )
        val labels = mapOf("noun" to "NOUN", "verb" to "VERB")
        val html = DefinitionsDocument.contentHtml(
            d,
            emptyMap(),
            localizePos = { tokens -> tokens.joinToString(" \u00b7 ") { labels[it] ?: it } },
        )
        assertEquals(1, Regex("<div class=\"pos-h\">NOUN</div>").findAll(html).count())
        assertEquals(1, Regex("<div class=\"pos-h\">VERB</div>").findAll(html).count())
        assertTrue(html, html.contains("<div class=\"def-row\"><div class=\"def-num\">1.</div><div class=\"def-text\">bank</div></div>"))
        assertTrue(
            html,
            html.contains(
                "<div class=\"def-row\"><div class=\"def-num\">2.</div>" +
                    "<div class=\"def-text\">a bank; a financial institution</div></div>",
            ),
        )
        assertTrue(html, html.contains("<div class=\"def-row\"><div class=\"def-num\">3.</div><div class=\"def-text\">to bank</div></div>"))
        assertTrue("senses stay in order", html.indexOf("bank</div>") < html.indexOf("a bank;") &&
            html.indexOf("a bank;") < html.indexOf("to bank"))
    }

    @Test fun `imported dictionary names title their blocks and flat rows carry the dictionary for tap gating`() {
        val imported = listOf(
            ImportedSenseGroup(
                "CC-CEDICT",
                listOf(
                    ImportedSense("bank", pos = "noun"),
                    ImportedSense("a bank", pos = "noun"),
                    ImportedSense("to bank", pos = "verb"),
                ),
                dictId = "cc",
            ),
        )
        val d = data(
            listOf(SenseDisplay(listOf("noun"), "bank (built-in)", emptyList())),
            importedGroups = imported,
        )
        val collapse = DefinitionsDocument.ImportedCollapse(
            shut = emptySet(),
            arrow = "<svg class=\"dict-a\"></svg>",
            ownTitle = "Built-in",
        )
        val html = DefinitionsDocument.contentHtml(
            d,
            emptyMap(),
            localizePos = { tokens -> tokens.joinToString(" \u00b7 ") { it.uppercase() } },
            collapse = collapse,
            wordTaps = true,
        )
        assertTrue(
            html,
            html.contains("<div class=\"dict-t\" data-act=\"dict:0\" role=\"button\" aria-expanded=\"true\">"),
        )
        assertTrue(html, html.contains("CC-CEDICT"))
        assertTrue(
            html,
            html.contains("<div class=\"dict-t\" data-act=\"dict:own\" role=\"button\" aria-expanded=\"true\">"),
        )
        assertTrue(html, html.contains("Built-in"))
        // One heading per run of senses in the same dictionary block.
        assertEquals(1, Regex("<div class=\"pos-h\">noun</div>").findAll(html).count())
        assertEquals(1, Regex("<div class=\"pos-h\">verb</div>").findAll(html).count())
        assertTrue(html, html.contains("<div class=\"pos-h\">NOUN</div>"))
        assertTrue(
            html,
            html.contains("<div class=\"def-row\" data-dict=\"cc\"><div class=\"def-text\">bank</div></div>"),
        )
        assertTrue(html, html.contains("bank (built-in)"))

        val untapped = DefinitionsDocument.contentHtml(
            d,
            emptyMap(),
            localizePos = { tokens -> tokens.joinToString(" \u00b7 ") { it.uppercase() } },
            collapse = collapse,
        )
        assertFalse(untapped, untapped.contains("data-dict=\"cc\""))
        assertTrue("definitions remain drawn without tap identity", untapped.contains(">bank</div>"))
    }
}
