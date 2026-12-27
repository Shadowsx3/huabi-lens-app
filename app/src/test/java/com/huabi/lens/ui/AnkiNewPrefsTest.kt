package com.huabi.lens.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.anki.AnkiDictionarySelection
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric tests for the new persisted dictionary-selection preference
 * and the new user-facing strings, plus default/backward-compatibility
 * checks for existing card mappings.
 */
@RunWith(RobolectricTestRunner::class)
class AnkiNewPrefsTest {

    private val app: Context = ApplicationProvider.getApplicationContext()
    private fun sp() = app.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE)
    private fun prefs() = Prefs(app)

    @Before fun setUp() {
        sp().edit().clear().commit()
    }

    @After fun tearDown() {
        sp().edit().clear().commit()
    }

    @Test fun `dictionary selection defaults to empty meaning all dictionaries included`() {
        assertEquals("", prefs().ankiDictExcluded)
        val excluded = AnkiDictionarySelection.parse(prefs().ankiDictExcluded)
        assertTrue(excluded.isEmpty())
        assertTrue(AnkiDictionarySelection.allows(excluded, false, null))
        assertTrue(AnkiDictionarySelection.allows(excluded, true, "any"))
    }

    @Test fun `dictionary selection persists and round-trips`() {
        val excluded = setOf(AnkiDictionarySelection.BUILT_IN_KEY, "dict:d2")
        prefs().ankiDictExcluded = AnkiDictionarySelection.encode(excluded)
        assertTrue(prefs().ankiDictExcluded.isNotBlank())
        assertEquals(excluded, AnkiDictionarySelection.parse(prefs().ankiDictExcluded))
        assertTrue(AnkiDictionarySelection.allows(
            AnkiDictionarySelection.parse(prefs().ankiDictExcluded), true, "d1",
        ))
        assertFalse(AnkiDictionarySelection.allows(
            AnkiDictionarySelection.parse(prefs().ankiDictExcluded), true, "d2",
        ))

        prefs().ankiDictExcluded = ""
        assertEquals("", prefs().ankiDictExcluded)
        assertTrue(AnkiDictionarySelection.parse(prefs().ankiDictExcluded).isEmpty())
    }

    @Test fun `stored preference is under the anki dict excluded key`() {
        prefs().ankiDictExcluded = AnkiDictionarySelection.encode(setOf("dict:d1"))
        val stored = sp().all.entries.firstOrNull {
            it.key == "anki_dict_excluded" || it.key.startsWith("anki_dict_excluded.")
        }
        assertTrue("key stored", stored != null)
        assertEquals(prefs().ankiDictExcluded, stored!!.value)
    }

    @Test fun `existing saved default basic and cloze mappings are not disturbed by the new pref`() {
        val root = JSONObject().apply {
            put("11", JSONObject().apply { put("Front", "EXPRESSION"); put("Back", "SENTENCE_TRANSLATION") })
            put("22", JSONObject().apply { put("Text", "CLOZE"); put("Back Extra", "CLOZE_BACK_EXTRA") })
            put("33", JSONObject().apply { put("Expression", "EXPRESSION"); put("MiscInfo", "NOTES") })
        }
        sp().edit().putString("anki_field_mappings", root.toString()).commit()

        val p = prefs()
        assertEquals(
            mapOf("Front" to ContentSource.EXPRESSION, "Back" to ContentSource.SENTENCE_TRANSLATION),
            p.getAnkiFieldMapping(11L),
        )
        assertEquals(
            mapOf("Text" to ContentSource.CLOZE, "Back Extra" to ContentSource.CLOZE_BACK_EXTRA),
            p.getAnkiFieldMapping(22L),
        )
        assertEquals(
            mapOf("Expression" to ContentSource.EXPRESSION, "MiscInfo" to ContentSource.NOTES),
            p.getAnkiFieldMapping(33L),
        )
        assertEquals("", p.ankiDictExcluded)
    }

    @Test fun `new listening and dictionary strings resolve and have no em dash`() {
        for (res in listOf(
            R.string.anki_preset_listening_title,
            R.string.anki_preset_listening_subtitle,
            R.string.anki_dictionaries_section_title,
            R.string.anki_dictionaries_hint,
            R.string.anki_dictionaries_builtin_label,
        )) {
            val text = app.getString(res)
            assertTrue(text.isNotBlank())
            assertFalse(text.contains('\u2014'))
        }
        assertTrue(app.getString(R.string.anki_preset_listening_title).contains("Listening"))
    }

    @Test fun `listening preset id is readable and writable through card type prefs`() {
        prefs().ankiModelId = AnkiListeningCard.MODEL_ID
        prefs().ankiModelName = "Listening (audio on front)"
        assertEquals(AnkiListeningCard.MODEL_ID, prefs().ankiModelId)
        assertEquals("Listening (audio on front)", prefs().ankiModelName)
        // Default sentinel still works beside the listening preset.
        prefs().ankiModelId = -1L
        prefs().ankiModelName = ""
        assertEquals(-1L, prefs().ankiModelId)
        assertEquals("", prefs().ankiModelName)
    }
}
