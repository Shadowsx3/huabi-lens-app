package com.huabi.lens.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.Prefs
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
 * Robolectric tests for cloze defaults and persistence across the
 * [AnkiFieldMappingView] / [Prefs] seam: a cloze card type's starter mapping
 * is saved with the new source names, an existing saved mapping stays
 * authoritative, and the model type reaches the defaults through the view.
 */
@RunWith(RobolectricTestRunner::class)
class AnkiClozeMappingPrefsTest {

    private val app: Context = ApplicationProvider.getApplicationContext()

    private fun sp() = app.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE)
    private fun prefs() = Prefs(app)

    @Before fun setUp() {
        sp().edit().clear().commit()
    }

    @After fun tearDown() {
        sp().edit().clear().commit()
    }

    private fun mappingView(
        modelId: Long,
        modelName: String,
        fields: List<String>,
        modelType: Int = 0,
        onSaved: (Long, String) -> Unit = { _, _ -> },
    ) = AnkiFieldMappingView(
        ctx = app,
        modelId = modelId,
        modelName = modelName,
        fieldNames = fields,
        mode = CardMode.SENTENCE,
        openSourcePicker = { _, _, _ -> },
        onSaved = onSaved,
        modelType = modelType,
    )

    @Test fun `saving a built-in cloze mapping persists CLOZE and CLOZE_BACK_EXTRA defaults`() {
        var saved: Pair<Long, String>? = null
        val view = mappingView(
            modelId = 4100L,
            modelName = "Cloze",
            fields = listOf("Text", "Back Extra"),
            modelType = 1,
            onSaved = { id, name -> saved = id to name },
        )
        view.save()

        val mapping = prefs().getAnkiFieldMapping(4100L)
        assertEquals(ContentSource.CLOZE, mapping["Text"])
        assertEquals(ContentSource.CLOZE_BACK_EXTRA, mapping["Back Extra"])
        assertEquals(4100L, prefs().ankiModelId)
        assertEquals("Cloze", prefs().ankiModelName)
        assertEquals(4100L to "Cloze", saved)
    }

    @Test fun `model type reaches defaults for a renamed cloze model`() {
        val view = mappingView(
            modelId = 4101L,
            modelName = "Kana Gaps",
            fields = listOf("Prompt", "Answer"),
            modelType = 1,
        )
        view.save()

        val mapping = prefs().getAnkiFieldMapping(4101L)
        assertEquals(ContentSource.CLOZE, mapping["Prompt"])
        assertEquals(ContentSource.CLOZE_BACK_EXTRA, mapping["Answer"])
    }

    @Test fun `a cloze model with a dropped type still gets defaults from its name and fields`() {
        val view = mappingView(
            modelId = 4102L,
            modelName = "Cloze",
            fields = listOf("Text", "Back Extra"),
            modelType = 0,
        )
        view.save()

        val mapping = prefs().getAnkiFieldMapping(4102L)
        assertEquals(ContentSource.CLOZE, mapping["Text"])
        assertEquals(ContentSource.CLOZE_BACK_EXTRA, mapping["Back Extra"])
    }

    @Test fun `a saved cloze mapping stays authoritative when reopened`() {
        prefs().setAnkiFieldMapping(
            4103L,
            mapOf(
                "Text" to ContentSource.SENTENCE,
                "Back Extra" to ContentSource.NOTES,
            ),
        )
        val view = mappingView(
            modelId = 4103L,
            modelName = "Cloze",
            fields = listOf("Text", "Back Extra"),
            modelType = 1,
        )
        view.save()

        val mapping = prefs().getAnkiFieldMapping(4103L)
        assertEquals(ContentSource.SENTENCE, mapping["Text"])
        assertEquals(ContentSource.NOTES, mapping["Back Extra"])
    }

    @Test fun `the new source names persist and round-trip through raw JSON`() {
        prefs().setAnkiFieldMapping(
            4200L,
            mapOf(
                "Text" to ContentSource.CLOZE,
                "Back Extra" to ContentSource.CLOZE_BACK_EXTRA,
                "Audio" to ContentSource.CARD_AUDIO,
            ),
        )
        val raw = sp().getString("anki_field_mappings", null)
        assertTrue(raw != null)
        val obj = JSONObject(raw!!).getJSONObject("4200")
        assertEquals("CLOZE", obj.getString("Text"))
        assertEquals("CLOZE_BACK_EXTRA", obj.getString("Back Extra"))
        assertEquals("CARD_AUDIO", obj.getString("Audio"))

        val mapping = prefs().getAnkiFieldMapping(4200L)
        assertEquals(ContentSource.CLOZE, mapping["Text"])
        assertEquals(ContentSource.CLOZE_BACK_EXTRA, mapping["Back Extra"])
        assertEquals(ContentSource.CARD_AUDIO, mapping["Audio"])
    }

    @Test fun `raw seeded cloze mapping resolves after a legacy prefs migration`() {
        val root = JSONObject().apply {
            put(
                "4201",
                JSONObject().apply {
                    put("Text", "CLOZE")
                    put("Back Extra", "CLOZE_BACK_EXTRA")
                },
            )
        }
        sp().edit().putString("anki_field_mappings", root.toString()).commit()

        val mapping = prefs().getAnkiFieldMapping(4201L)
        assertEquals(ContentSource.CLOZE, mapping["Text"])
        assertEquals(ContentSource.CLOZE_BACK_EXTRA, mapping["Back Extra"])
    }

    @Test fun `cloze mapping and another model mapping stay isolated`() {
        prefs().setAnkiFieldMapping(4300L, mapOf("Text" to ContentSource.CLOZE))
        prefs().setAnkiFieldMapping(4301L, mapOf("Front" to ContentSource.EXPRESSION))
        assertEquals(mapOf("Text" to ContentSource.CLOZE), prefs().getAnkiFieldMapping(4300L))
        assertEquals(mapOf("Front" to ContentSource.EXPRESSION), prefs().getAnkiFieldMapping(4301L))
    }

    @Test fun `clearing a cloze mapping removes only that model`() {
        prefs().setAnkiFieldMapping(4400L, mapOf("Text" to ContentSource.CLOZE))
        prefs().setAnkiFieldMapping(4401L, mapOf("Text" to ContentSource.CLOZE))
        prefs().setAnkiFieldMapping(4400L, emptyMap())
        assertTrue(prefs().getAnkiFieldMapping(4400L).isEmpty())
        assertEquals(mapOf("Text" to ContentSource.CLOZE), prefs().getAnkiFieldMapping(4401L))
    }

    @Test fun `new cloze sources have readable labels and descriptions from context`() {
        for (source in listOf(ContentSource.CLOZE, ContentSource.CLOZE_BACK_EXTRA, ContentSource.CARD_AUDIO)) {
            val label = source.label(app)
            val description = source.description(app)
            assertTrue(label.isNotBlank())
            assertTrue(description.isNotBlank())
            assertFalse(label.contains('\u2014'))
            assertFalse(description.contains('\u2014'))
        }
        // Existing resource-backed sources still resolve through strings.xml.
        assertEquals("Empty", ContentSource.NONE.label(app))
        assertTrue(ContentSource.EXPRESSION.description(app).isNotBlank())
    }

    @Test fun `cloze model selection round-trips through the saved card type prefs`() {
        prefs().ankiModelId = 4500L
        prefs().ankiModelName = "Cloze"
        assertEquals(4500L, prefs().ankiModelId)
        assertEquals("Cloze", prefs().ankiModelName)
        // The default sentinel stays untouched for a fresh install.
        prefs().ankiModelId = -1L
        prefs().ankiModelName = ""
        assertEquals(-1L, prefs().ankiModelId)
        assertEquals("", prefs().ankiModelName)
    }

    @Test fun `ContentSource enum names are stable for persisted mappings`() {
        val names = ContentSource.values().map { it.name }.toSet()
        for (legacy in listOf("NONE", "EXPRESSION", "SENTENCE", "DEFINITION", "NOTES", "PICTURE")) {
            assertTrue("missing $legacy", legacy in names)
        }
        assertTrue("CLOZE" in names)
        assertTrue("CLOZE_BACK_EXTRA" in names)
        assertTrue("CARD_AUDIO" in names)
    }
}
