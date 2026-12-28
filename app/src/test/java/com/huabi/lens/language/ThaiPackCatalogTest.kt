package com.huabi.lens.language

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric guard that the packaged catalog actually carries everything the
 * Thai profile names: the source TH pack, the target-th gloss pack, and the
 * paddle-rec-thai OCR recognizer pack required by every TH OCR backend.
 */
@RunWith(RobolectricTestRunner::class)
class ThaiPackCatalogTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun thaiSourceTargetAndOcrPacksExistInCatalog() {
        val source = LanguagePackCatalogLoader.entryFor(ctx, SourceLangId.TH)
        assertNotNull("Thai source pack missing from catalog", source)
        assertEquals("THAI", source!!.script)
        assertEquals("Thai", source.display)
        assertFalse(source.bundled)
        assertTrue(source.url!!.startsWith("https://"))
        assertTrue(source.url!!.contains("/th-"))
        assertNotNull("Thai source pack needs a checksum", source.sha256)

        val target = LanguagePackCatalogLoader.entryForKey(ctx, "target-th")
        assertNotNull("target-th gloss pack missing from catalog", target)
        assertEquals("target", target!!.type)
        assertEquals("THAI", target.script)
        assertFalse(target.bundled)
        assertTrue(target.url!!.contains("target-th"))
        assertNotNull("Thai target pack needs a checksum", target.sha256)

        for (backend in SourceLanguageProfiles[SourceLangId.TH].ocrBackends) {
            for (key in backend.packKeys) {
                val entry = LanguagePackCatalogLoader.entryForKey(ctx, key)
                assertNotNull("OCR pack $key missing from catalog", entry)
                assertEquals("ocr", entry!!.type)
                assertFalse(entry.bundled)
                val urls = listOfNotNull(entry.url) + entry.files.orEmpty().map { it.url }
                assertTrue("OCR pack $key needs https downloads", urls.isNotEmpty() && urls.all { it.startsWith("https://") })
            }
        }
        assertTrue(
            "TH OCR must reference paddle-rec-thai",
            SourceLanguageProfiles[SourceLangId.TH].ocrBackends.any { "paddle-rec-thai" in it.packKeys },
        )
    }
}
