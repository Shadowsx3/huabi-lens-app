package com.huabi.lens.chinese

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Chinese-specific copy checks: language-picker labels, pinyin/reading labels,
 * Simplified vs Traditional wording, and Hong Kong regional terminology.
 */
class ChineseLocalizationCopyTest {

    private val cnFile = File("src/main/res/values-zh-rCN/strings.xml")
    private val hkFile = File("src/main/res/values-zh-rHK/strings.xml")
    private val baseDir = File("src/main/res/values")
    private val cjk = Regex("[\\u3400-\\u9fff]")

    private fun parseXml(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val out = LinkedHashMap<String, String>()
        val nodes = doc.documentElement.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as? Element ?: continue
            if (node.tagName == "string") out[node.getAttribute("name")] = node.textContent
        }
        return out
    }

    private fun baseStrings(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        baseDir.listFiles { f: File -> f.isFile && f.name.startsWith("strings") && f.name.endsWith(".xml") }
            ?.sortedBy { it.name }
            ?.forEach { out.putAll(parseXml(it)) }
        check(out.isNotEmpty()) { "Base strings not found under ${baseDir.absolutePath}" }
        return out
    }

    @Test fun languagePickerLabelsAreLocalizedInBothLocales() {
        val base = baseStrings()
        val pickerKeys = base.keys.filter { it.startsWith("lang_picker_") }.sorted()
        assertTrue(pickerKeys.size >= 15)
        for ((tag, file) in listOf("zh-rCN" to cnFile, "zh-rHK" to hkFile)) {
            val values = parseXml(file)
            for (key in pickerKeys) {
                val translated = values[key]
                assertTrue("$tag is missing $key", translated != null)
                assertTrue("$tag $key is blank", !translated.isNullOrBlank())
                assertTrue("$tag $key looks like untranslated English", cjk.containsMatchIn(translated!!))
                assertNotEquals("$tag $key matches English", base.getValue(key), translated)
            }
            assertTrue(values.getValue("lang_picker_delete_chinese_msg").contains("%1\$s"))
            assertEquals(1L, Regex("%1\\\$s").findAll(values.getValue("lang_picker_delete_shared_source_msg")).count().toLong())
            assertTrue(values.getValue("lang_picker_delete_shared_source_msg").contains("%2\$s"))
        }
        val cn = parseXml(cnFile)
        val hk = parseXml(hkFile)
        assertEquals("选择游戏语言", cn.getValue("lang_picker_title_source"))
        assertEquals("選擇遊戲語言", hk.getValue("lang_picker_title_source"))
        assertEquals("选择你的语言", cn.getValue("lang_picker_title_target"))
        assertEquals("選擇你的語言", hk.getValue("lang_picker_title_target"))
    }

    @Test fun pinyinAndReadingLabelsUseChineseWording() {
        val cn = parseXml(cnFile)
        val hk = parseXml(hkFile)
        val pinyinKeys = listOf(
            "reader_pinyin",
            "icon_action_swap_pinyin",
            "icon_action_swap_pinyin_desc",
            "overlay_mode_option_pinyin",
            "cd_toggle_inline_pinyin",
            "header_action_pinyin",
            "settings_hotkeys_pinyin",
            "hint_label_pinyin_lower",
        )
        for (key in pinyinKeys) {
            assertTrue("zh-rCN missing $key", cn.containsKey(key))
            assertTrue("zh-rHK missing $key", hk.containsKey(key))
            assertTrue("zh-rCN $key should mention 拼音: ${cn[key]}", cn.getValue(key).contains("拼音"))
            assertTrue("zh-rHK $key should mention 拼音: ${hk[key]}", hk.getValue(key).contains("拼音"))
        }
        assertTrue(cn.getValue("icon_action_swap_pinyin_desc").contains("译文"))
        assertTrue(hk.getValue("icon_action_swap_pinyin_desc").contains("譯文"))
        // Japanese furigana and Chinese pinyin keep distinct regional names.
        assertEquals("假名注音", cn.getValue("reader_furigana"))
        assertEquals("振假名", hk.getValue("reader_furigana"))
        assertTrue(cn.getValue("home_tour_2_body").contains("假名注音"))
        assertTrue(hk.getValue("home_tour_2_body").contains("振假名"))
        assertTrue(cn.getValue("home_tour_2_body").contains("拼音"))
        assertTrue(hk.getValue("home_tour_2_body").contains("拼音"))
    }

    @Test fun simplifiedAndTraditionalUseTheirOwnRegionalTerms() {
        val cn = parseXml(cnFile)
        val hk = parseXml(hkFile)
        assertEquals("阅读书库", cn.getValue("reader_library_title"))
        assertEquals("閱讀書庫", hk.getValue("reader_library_title"))
        assertTrue(cn.getValue("reader_keep_screen_on").contains("屏幕"))
        assertTrue(hk.getValue("reader_keep_screen_on").contains("螢幕"))
        assertEquals("保存", cn.getValue("library_save"))
        assertEquals("儲存", hk.getValue("library_save"))
        assertTrue(cn.getValue("reader_import_folder").contains("文件夹"))
        assertTrue(hk.getValue("reader_import_folder").contains("資料夾"))
        assertTrue(cn.getValue("reader_import_none").contains("文件"))
        assertTrue(hk.getValue("reader_import_none").contains("檔案"))
        assertTrue(cn.getValue("reader_import_book").contains("导入"))
        assertTrue(hk.getValue("reader_import_book").contains("匯入"))
        assertTrue(cn.getValue("settings_header_capture_display").contains("截取"))
        assertTrue(hk.getValue("settings_header_capture_display").contains("擷取"))
        assertTrue(cn.getValue("word_log_title").contains("单词"))
        assertTrue(hk.getValue("word_log_title").contains("詞語"))
        assertTrue(cn.getValue("news_title").contains("新闻"))
        assertTrue(hk.getValue("news_title").contains("新聞"))
        // Hong Kong copy uses 檔案, not Mainland 文件, for files.
        assertEquals("翻譯已儲存的圖片或檔案", hk.getValue("settings_cell_image_import_summary"))
        assertEquals("翻譯圖片或檔案中的文字", hk.getValue("image_import_landing_title"))
        assertFalse(hk.getValue("settings_cell_image_import_summary").contains("文件"))
        assertFalse(hk.getValue("image_import_landing_title").contains("文件"))
    }

    @Test fun backfilledSurfaceCopyAvoidsEmDash() {
        val base = baseStrings()
        val newSurfacePrefixes = listOf(
            "reader_", "news_", "library_", "word_popup_", "icon_gestures_", "icon_action_",
            "lang_picker_", "word_state_", "word_log_", "home_help_", "home_gesture_",
            "home_tour_", "home_reading_", "home_reader_", "home_news_", "numeric_pos_",
            "retro_support_", "retro_keep_running_", "retro_appearance_", "retro_word_log_",
            "retro_dictionary_results_", "grammar_guide_", "grammar_note_", "floating_menu_hint_",
            "floating_menu_state_", "settings_ocr_", "settings_auto_touch_", "settings_translation_log_",
            "settings_sluka_", "settings_cell_companion", "settings_cell_word_log",
            "settings_hover_readings_", "translation_log_", "region_overlay_translation_log_",
            "region_overlay_auto_touch_", "auto_touch_region_edit_unavailable", "companion_",
            "sluka_", "thanks_", "word_grammar_", "word_tab_", "word_defs_", "word_open_full_entry",
            "word_action_", "word_share_", "def_grammar_", "compact_scan_",
            "compact_lookup_first_hint", "dictionary_paste_clipboard", "dictionary_clipboard_empty",
            "dictionary_status_idle", "history_search_hint", "history_no_match",
            "yomitan_category_unassigned", "hymt3_", "anki_deck_profile", "anki_preset_listening",
            "anki_dictionaries_", "settings_ocr_clarity_", "image_import_pick_folder",
            "cd_copy_translation", "onboarding_gesture_hint", "onboarding_welcome_learn_body_plain",
            "onboarding_install_", "onboarding_notif_skip", "onboarding_capture_skip",
            "floating_menu_panel_match_game_style",
        )
        val keys = base.keys.filter { key -> newSurfacePrefixes.any { key.startsWith(it) } }
        assertTrue("Expected new surface keys", keys.size > 800)
        for ((tag, file) in listOf("zh-rCN" to cnFile, "zh-rHK" to hkFile)) {
            val values = parseXml(file)
            val withEmDash = keys.filter { values[it]?.contains('\u2014') == true }
            assertEquals("$tag new surface copy contains em dash", emptyList<String>(), withEmDash)
        }
    }
}
