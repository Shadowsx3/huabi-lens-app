package com.huabi.lens.chinese

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Simplified (zh-rCN) and Traditional (zh-rHK) Chinese must cover every
 * translatable string and plural in `res/values/strings*.xml`, keep every
 * printf/brace placeholder intact, and not drift into untranslated English.
 */
class ChineseLocalizationParityTest {

    private data class Entry(
        val kind: String,
        val values: Map<String, String>,
        val translatable: Boolean,
        val sourceFile: String,
    )

    private val baseDir = File("src/main/res/values")
    private val locales = listOf(
        "zh-rCN" to File("src/main/res/values-zh-rCN"),
        "zh-rHK" to File("src/main/res/values-zh-rHK"),
    )

    private val percentPlaceholder = Regex("%(?:\\d+\\$)?[A-Za-z%]")
    private val bracePlaceholder = Regex("\\{[A-Za-z0-9_]+\\}")
    private fun parseXml(file: File): Map<String, Entry> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val out = LinkedHashMap<String, Entry>()
        val nodes = doc.documentElement.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as? Element ?: continue
            val name = node.getAttribute("name")
            when (node.tagName) {
                "string" -> out[name] = Entry(
                    kind = "string",
                    values = mapOf("" to node.textContent),
                    translatable = node.getAttribute("translatable") != "false",
                    sourceFile = file.name,
                )
                "plurals" -> {
                    val items = LinkedHashMap<String, String>()
                    val children = node.childNodes
                    for (j in 0 until children.length) {
                        val item = children.item(j) as? Element ?: continue
                        if (item.tagName == "item") {
                            items[item.getAttribute("quantity")] = item.textContent
                        }
                    }
                    out[name] = Entry("plurals", items, true, file.name)
                }
            }
        }
        return out
    }

    private fun stringFiles(dir: File): List<File> {
        check(dir.isDirectory) { "Expected locale directory ${dir.absolutePath}" }
        return dir.listFiles { f: File ->
            f.isFile && f.name.startsWith("strings") && f.name.endsWith(".xml")
        }?.sortedBy { it.name } ?: emptyList()
    }

    private fun localeEntries(dir: File): Map<String, Entry> {
        val out = LinkedHashMap<String, Entry>()
        val files = stringFiles(dir)
        check(files.isNotEmpty()) { "No strings*.xml files in ${dir.absolutePath}" }
        for (file in files) {
            out.putAll(parseXml(file))
        }
        return out
    }

    private fun duplicateNames(dir: File): List<String> {
        val seen = HashSet<String>()
        val dups = ArrayList<String>()
        for (file in stringFiles(dir)) {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = doc.documentElement.childNodes
            for (i in 0 until nodes.length) {
                val node = nodes.item(i) as? Element ?: continue
                if (node.tagName != "string" && node.tagName != "plurals") continue
                val name = node.getAttribute("name")
                if (!seen.add(name)) dups.add(name)
            }
        }
        return dups
    }

    private fun baseEntries(): Map<String, Entry> {
        val files = baseDir.listFiles { f: File ->
            f.isFile && f.name.startsWith("strings") && f.name.endsWith(".xml")
        }?.sortedBy { it.name } ?: emptyList()
        check(files.size > 10) { "Expected the values/strings*.xml files under ${baseDir.absolutePath}" }
        val out = LinkedHashMap<String, Entry>()
        for (file in files) {
            for ((name, entry) in parseXml(file)) {
                check(name !in out) { "Duplicate base key $name in ${entry.sourceFile}" }
                out[name] = entry
            }
        }
        return out
    }

    private fun formatSignature(text: String): List<String> {
        val percent = percentPlaceholder.findAll(text)
            .map { it.value }
            .filter { it != "%%" }
            .sorted()
            .toList()
        val literalPercents = Regex("%%").findAll(text).count()
        val braces = bracePlaceholder.findAll(text).map { it.value }.sorted().toList()
        return percent + braces + listOf("%%x$literalPercents")
    }

    @Test fun bothChineseLocalesCoverEveryTranslatableKeyAndPlural() {
        val base = baseEntries()
        val expectedStrings = base.filterValues { it.kind == "string" && it.translatable }.keys
        val expectedPlurals = base.filterValues { it.kind == "plurals" }.keys
        assertTrue(expectedStrings.size > 2000)
        assertTrue(expectedPlurals.isNotEmpty())

        for ((tag, dir) in locales) {
            assertTrue("$tag directory missing: ${dir.absolutePath}", dir.isDirectory)
            val locale = localeEntries(dir)
            assertEquals("$tag has duplicate keys", emptyList<String>(), duplicateNames(dir))

            val missingStrings = (expectedStrings - locale.keys).sorted()
            assertEquals("$tag is missing base strings", emptyList<String>(), missingStrings)
            val missingPlurals = (expectedPlurals - locale.keys).sorted()
            assertEquals("$tag is missing base plurals", emptyList<String>(), missingPlurals)
            assertEquals(
                "$tag has keys that do not exist in values/",
                emptyList<String>(),
                (locale.keys - base.keys).sorted(),
            )

            for (key in expectedPlurals) {
                val items = locale.getValue(key).values
                assertTrue("$tag plural $key has no 'other' item", !items["other"].isNullOrBlank())
                assertEquals("$tag plural $key should only need 'other'", setOf("other"), items.keys)
            }
        }
    }

    @Test fun placeholdersMatchEnglishForEveryStringAndPlural() {
        val base = baseEntries()
        for ((tag, dir) in locales) {
            val locale = localeEntries(dir)
            val mismatches = ArrayList<String>()
            for ((key, baseEntry) in base) {
                if (!baseEntry.translatable) continue
                val local = locale[key] ?: continue
                val baseText: String
                val localText: String
                if (baseEntry.kind == "plurals") {
                    baseText = baseEntry.values["other"] ?: continue
                    localText = local.values["other"] ?: continue
                } else {
                    baseText = baseEntry.values.getValue("")
                    localText = local.values.getValue("")
                }
                if (formatSignature(baseText) != formatSignature(localText)) {
                    mismatches += "$key base=${formatSignature(baseText)} $tag=${formatSignature(localText)}"
                }
                val baseNewlines = Regex("\\\\n").findAll(baseText).count()
                val localNewlines = Regex("\\\\n").findAll(localText).count()
                if (baseNewlines != localNewlines) {
                    mismatches += "$key newline escape count base=$baseNewlines $tag=$localNewlines"
                }
            }
            assertEquals("$tag placeholder mismatches", emptyList<String>(), mismatches)
        }
    }

    @Test fun chineseValuesAreTranslatedNotBlankAndNotLeftInEnglish() {
        val base = baseEntries()
        // Strings that legitimately stay identical to English: formats, units,
        // brand/product names, endonyms and the Japanese tour demo word.
        val identicalAllowed = setOf(
            "word_detail_numbered_definition", "service_llm_badge", "yomitan_downloading_message",
            "image_import_page_chip", "tts_voice_region_numbered", "backend_cooldown_status_fmt",
            "dictionary_lang_pair", "audio_source_commons_name", "home_tour_step_of",
            "home_tour_5_demo_word", "translation_log_pending", "sluka_grade_l1", "sluka_grade_l2",
            "sluka_grade_l3", "sluka_grade_l4", "companion_send_address_hint",
            "reader_format_epub", "reader_format_pdf", "reader_format_text", "reader_format_archive",
            "reader_font_smaller", "reader_font_larger", "reader_font_percent", "reader_minus",
            "reader_plus", "reader_spacing_value", "reader_jump_minus_50", "reader_jump_minus_10",
            "reader_jump_plus_10", "reader_jump_plus_50", "reader_word_count",
            "reader_insights_estimate", "reader_lookup_form_line", "reader_lookup_jlpt",
            "reader_language_ja", "reader_language_zh", "reader_language_zh_hant",
            "reader_language_ko", "reader_language_en", "reader_subtitle_language",
            "news_vocab_count", "library_tag_chip", "word_popup_char_jlpt",
            "onboarding_install_percent",
            // Endonyms, format-only summaries and single-letter console buttons.
            "emulator_language_en", "emulator_language_ja", "emulator_language_zh_cn",
            "emulator_language_zh_tw", "emulator_library_file_meta", "emulator_settings_summary",
            "gba_pad_btn_a", "gba_pad_btn_b", "gba_pad_btn_l", "gba_pad_btn_r",
            "gba_pad_btn_x", "gba_pad_btn_y",
            "console_analog_circle_pad", "console_pad_btn_circle", "console_pad_btn_cross",
            "console_pad_btn_l1", "console_pad_btn_l2", "console_pad_btn_r1", "console_pad_btn_r2",
            "console_pad_btn_square", "console_pad_btn_triangle", "console_pad_btn_zl", "console_pad_btn_zr",
            "console_system_3ds", "console_system_gb", "console_system_gba", "console_system_nds",
            "console_system_nes", "console_system_ps1", "console_system_psp", "console_system_snes",
            "console_system_name_3ds", "console_system_name_gba", "console_system_name_nds",
            "console_system_name_ps1", "console_system_name_psp", "emulator_language_ko",
            "reader_anki_button",
            "ocr_catalog_profile_summary",
            "settings_font_language_en", "settings_font_language_es", "settings_font_language_ja",
            "settings_font_language_ko", "settings_font_language_th",
            "settings_font_language_zh_hans", "settings_font_language_zh_hant",
            "deck_studio_deck_chip", "reader_language_th", "recap_word_lookups",
            "review_fsrs_retention_value", "ui_polish_tts_speed_slow", "word_context_gloss_jlpt",
        )
        for ((tag, dir) in locales) {
            val locale = localeEntries(dir)
            val blank = locale.filterValues { entry ->
                entry.values.values.any { it.isBlank() }
            }.keys.sorted()
            assertEquals("$tag has blank values", emptyList<String>(), blank)

            val untranslated = locale.filter { (key, entry) ->
                val baseEntry = base[key] ?: return@filter false
                if (!baseEntry.translatable || baseEntry.kind != "string") return@filter false
                val baseText = baseEntry.values.getValue("")
                val localText = entry.values.getValue("")
                key !in identicalAllowed && localText == baseText
            }.keys.sorted()
            assertEquals("$tag strings left untranslated (identical to English)", emptyList<String>(), untranslated)
        }
    }

    @Test fun appNameFallsBackToBrandAndIsNeverTranslated() {
        val base = baseEntries()
        assertEquals("Huabi Lens", base.getValue("app_name").values.getValue(""))
        assertFalse(base.getValue("app_name").translatable)
        for ((tag, dir) in locales) {
            val locale = localeEntries(dir)
            val value = locale["app_name"]?.values?.get("")
            if (value != null) assertEquals("$tag app_name must stay Huabi Lens", "Huabi Lens", value)
        }
    }
}
