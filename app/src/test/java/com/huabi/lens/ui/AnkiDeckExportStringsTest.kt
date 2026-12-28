package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The dedicated `strings_anki_export.xml` files: each locale that ships a
 * translation covers every key exactly, keeps printf placeholders intact,
 * and none of them contains an em dash (forbidden in published copy).
 */
class AnkiDeckExportStringsTest {

    private val locales = listOf("values", "values-es", "values-zh-rCN", "values-zh-rHK", "values-th")

    private fun fileFor(locale: String) = File("src/main/res/$locale/strings_anki_export.xml")

    private fun parse(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val out = LinkedHashMap<String, String>()
        val nodes = doc.documentElement.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as? Element ?: continue
            if (node.tagName != "string") continue
            val name = node.getAttribute("name")
            check(name !in out) { "duplicate string $name in ${file.path}" }
            out[name] = node.textContent
        }
        return out
    }

    private fun placeholders(text: String): List<String> =
        Regex("%(?:\\d+\\$)?[sd]").findAll(text).map { it.value }.sorted().toList()

    private fun baseStrings(): Map<String, String> {
        val base = parse(fileFor("values"))
        assertTrue("expected a substantial string set", base.size >= 50)
        return base
    }

    @Test
    fun `every requested locale has the dedicated strings file`() {
        for (locale in locales) {
            assertTrue("${fileFor(locale).path} exists", fileFor(locale).isFile)
        }
    }

    @Test
    fun `locales cover the same keys and keep placeholders intact`() {
        val base = baseStrings()
        for (locale in locales.drop(1)) {
            val translated = parse(fileFor(locale))
            assertEquals("$locale key set", base.keys, translated.keys)
            for ((key, baseText) in base) {
                val text = translated.getValue(key)
                assertTrue("$locale/$key is not blank", text.isNotBlank())
                assertEquals(
                    "$locale/$key placeholders",
                    placeholders(baseText),
                    placeholders(text),
                )
            }
        }
    }

    @Test
    fun `no string value contains an em dash or a raw markup artefact`() {
        for (locale in locales) {
            val strings = parse(fileFor(locale))
            for ((key, text) in strings) {
                assertFalse("em dash in $locale/$key", text.contains('\u2014'))
                assertFalse("double space in $locale/$key", text.contains("  "))
                assertFalse("markdown bold in $locale/$key", text.contains("**"))
                assertFalse("unescaped XML entity leftover in $locale/$key", text.contains("&amp;amp;"))
            }
        }
    }

    @Test
    fun `settings entry copy mentions the apkg extension and the local build`() {
        val base = baseStrings()
        assertTrue(base.getValue("anki_export_row_label").contains(".apkg"))
        assertTrue(base.getValue("anki_export_intro").contains(".apkg"))
        assertTrue(base.getValue("anki_export_result_hint").contains(".apkg"))
        assertTrue(base.getValue("anki_export_file_pattern_hint").contains("%1\$s"))
    }

    @Test
    fun `deck and cloze strings exist in every locale`() {
        val base = baseStrings()
        val keys = listOf(
            "anki_export_keep_decks_title",
            "anki_export_keep_decks_subtitle",
            "anki_export_summary_decks",
            "anki_export_preview_cloze",
        )
        for (key in keys) {
            assertTrue("base has $key", key in base)
            for (locale in locales.drop(1)) {
                assertTrue("$locale has $key", key in parse(fileFor(locale)))
            }
        }
        assertTrue(placeholders(base.getValue("anki_export_summary_decks")) == listOf("%1\$d"))
    }

    @Test
    fun `every export string referenced by the activity and screen exists in all locales`() {
        val sources = listOf(
            File("src/main/java/com/huabi/lens/ui/AnkiDeckExportActivity.kt"),
            File("src/main/java/com/huabi/lens/ui/AnkiDeckExportScreen.kt"),
            File("src/main/java/com/huabi/lens/ui/AnkiSettingsContent.kt"),
        )
        val refs = LinkedHashSet<String>()
        val regex = Regex("R\\.string\\.(anki_export_[A-Za-z0-9_]+)")
        for (source in sources) {
            assertTrue("${source.path} exists", source.isFile)
            regex.findAll(source.readText()).forEach { refs += it.groupValues[1] }
        }
        assertTrue("expected export string references", refs.size >= 40)
        assertTrue("anki_export_keep_decks_title" in refs)
        assertTrue("anki_export_summary_decks" in refs)
        assertTrue("anki_export_preview_cloze" in refs)
        for (locale in locales) {
            val strings = parse(fileFor(locale))
            for (ref in refs) {
                assertTrue("$locale is missing $ref", ref in strings)
            }
        }
    }
}
