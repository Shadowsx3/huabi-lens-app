package com.huabi.lens.ui.emulator

import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM checks for emulator media text/language selection and naming. */
class GbaMediaTest {

    @Test
    fun audioTargetPrefersActiveSentenceTextAndLanguage() {
        val panel = GbaLookupPanelState(
            visible = true,
            sourceText = "Full screen line",
            studyText = "Study line",
            languageCode = "th",
            sentences = listOf(
                GbaSentenceUnit(id = 1, text = "ประโยคแรก"),
                GbaSentenceUnit(id = 2, text = "ประโยคที่สอง"),
            ),
            focusedSentenceId = 2,
            selectedWordId = null,
        )
        val target = GbaMedia.audioTarget(panel, emptyList())
        assertEquals("ประโยคที่สอง", target?.text)
        assertEquals("th", target?.languageCode)
        assertEquals(SourceLangId.TH, GbaMedia.languageFor(target, SourceLangId.JA))
    }

    @Test
    fun audioTargetUsesStudyTextThenSourceAndFallsBackToNewestLog() {
        val studyPanel = GbaLookupPanelState(sourceText = "raw", studyText = "clean", languageCode = "ja")
        assertEquals("clean", GbaMedia.audioTarget(studyPanel, emptyList())?.text)

        val sourcePanel = GbaLookupPanelState(sourceText = " raw ", studyText = "", languageCode = "")
        assertEquals("raw", GbaMedia.audioTarget(sourcePanel, emptyList())?.text)

        val emptyPanel = GbaLookupPanelState()
        assertNull(GbaMedia.audioTarget(emptyPanel, emptyList()))

        val log = listOf(
            GbaDialogLogEntry(id = 5, sourceText = " newest line ", languageCode = "th"),
            GbaDialogLogEntry(id = 4, sourceText = "older line", languageCode = "ja"),
        )
        val logTarget = GbaMedia.audioTarget(emptyPanel, log)
        assertEquals("newest line", logTarget?.text)
        assertEquals("th", logTarget?.languageCode)
        assertEquals(SourceLangId.TH, GbaMedia.languageFor(logTarget, SourceLangId.JA))

        val logWithStudy = listOf(
            GbaDialogLogEntry(id = 6, sourceText = "raw", studyText = "clean text", languageCode = "ko"),
        )
        assertEquals("clean text", GbaMedia.audioTarget(emptyPanel, logWithStudy)?.text)
        // A visible panel still loading has nothing captured yet; never fall
        // back to an older log line.
        assertNull(GbaMedia.audioTarget(GbaLookupPanelState(visible = true, loading = true), log))
    }

    @Test
    fun languageForFallsBackSafely() {
        assertEquals(SourceLangId.JA, GbaMedia.languageFor(null, SourceLangId.JA))
        assertEquals(SourceLangId.JA, GbaMedia.languageFor(GbaMedia.AudioTarget("x", ""), SourceLangId.JA))
        assertEquals(
            SourceLangId.TH,
            GbaMedia.languageFor(GbaMedia.AudioTarget("x", "not-a-language"), SourceLangId.TH),
        )
        assertNotNull(GbaMedia.AudioTarget("x", "en"))
        assertEquals(
            SourceLangId.EN,
            GbaMedia.languageFor(GbaMedia.AudioTarget("x", "en"), SourceLangId.JA),
        )
    }

    @Test
    fun displayPrefixesAreFileSafe() {
        val prefix = GbaMedia.screenshotDisplayPrefix("Pokémon / Emerald: 日本!")
        assertTrue(prefix.startsWith("huabi-"))
        assertTrue(' ' !in prefix)
        assertTrue('/' !in prefix)
        assertTrue(':' !in prefix)
        assertEquals(prefix, GbaMedia.audioDisplayPrefix("Pokémon / Emerald: 日本!"))
        assertTrue(GbaMedia.screenshotDisplayPrefix("").startsWith("huabi-game"))
    }
}
