package com.huabi.lens.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** First-run reading tips selection per book kind and settings. Pure JVM. */
class ReaderTipsTest {

    @Test
    fun `text books with reading hints teach word tap long press controls and display`() {
        val tips = ReaderTips.tipsFor(
            kind = ReaderContentKind.TEXT,
            readingHintsSupported = true,
            ocrTextLayerEnabled = false,
        )
        assertEquals(
            listOf(
                ReaderTip.TAP_WORD,
                ReaderTip.LONG_PRESS_SENTENCE,
                ReaderTip.TAP_GAP_FOR_CONTROLS,
                ReaderTip.DISPLAY_SETTINGS_READINGS,
            ),
            tips,
        )
    }

    @Test
    fun `non cjk text books do not mention furigana or pinyin`() {
        val tips = ReaderTips.tipsFor(
            kind = ReaderContentKind.TEXT,
            readingHintsSupported = false,
            ocrTextLayerEnabled = false,
        )
        assertTrue(ReaderTip.TAP_WORD in tips)
        assertTrue(ReaderTip.LONG_PRESS_SENTENCE in tips)
        assertTrue(ReaderTip.DISPLAY_SETTINGS in tips)
        assertFalse(ReaderTip.DISPLAY_SETTINGS_READINGS in tips)
    }

    @Test
    fun `image books with ocr off point to look up on page and enabling ocr`() {
        val tips = ReaderTips.tipsFor(
            kind = ReaderContentKind.IMAGE,
            readingHintsSupported = false,
            ocrTextLayerEnabled = false,
        )
        assertEquals(
            listOf(
                ReaderTip.LOOK_UP_ON_PAGE,
                ReaderTip.TAP_PAGE_FOR_CONTROLS,
                ReaderTip.DISPLAY_SETTINGS_OCR,
            ),
            tips,
        )
    }

    @Test
    fun `image books with ocr on teach tapping recognized words instead of the manual chip`() {
        val tips = ReaderTips.tipsFor(
            kind = ReaderContentKind.IMAGE,
            readingHintsSupported = false,
            ocrTextLayerEnabled = true,
        )
        assertEquals(
            listOf(
                ReaderTip.TAP_RECOGNIZED_WORD,
                ReaderTip.TAP_PAGE_FOR_CONTROLS,
                ReaderTip.DISPLAY_SETTINGS,
            ),
            tips,
        )
        assertFalse(ReaderTip.LOOK_UP_ON_PAGE in tips)
    }
}
