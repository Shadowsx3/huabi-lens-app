package com.huabi.lens.ui.reader

import com.huabi.lens.reader.Chapter
import kotlin.math.roundToInt

/**
 * Pure navigation helpers for very large page counts (thousands of pages):
 * jump-to-page input clamping, slider conversion, chapter jumps and fast
 * page-step buttons. Kept free of Compose/Android for unit tests.
 */
object ReaderJump {

    /** Parse a 1-based page number typed by the user into a clamped 0-based index. */
    fun parsePageInput(input: String, totalPages: Int): Int? {
        if (totalPages <= 0) return null
        val value = input.trim().toIntOrNull() ?: return null
        if (value <= 0) return null
        return (value - 1).coerceIn(0, totalPages - 1)
    }

    /** Clamped step (used by quick -50/-10/+10/+50 buttons). */
    fun stepPage(current: Int, delta: Int, totalPages: Int): Int {
        if (totalPages <= 0) return 0
        return (current + delta).coerceIn(0, totalPages - 1)
    }

    /** Slider value range; a single-page book still gets a valid non-empty range. */
    fun sliderRange(totalPages: Int): ClosedFloatingPointRange<Float> {
        val last = (totalPages - 1).coerceAtLeast(0).toFloat()
        return 0f..(if (last <= 0f) 1f else last)
    }

    /** 0-based page index for a slider value. */
    fun pageFromSlider(value: Float, totalPages: Int): Int {
        if (totalPages <= 0) return 0
        return value.roundToInt().coerceIn(0, totalPages - 1)
    }

    /** Slider position for an existing page index. */
    fun sliderForPage(page: Int, totalPages: Int): Float {
        if (totalPages <= 0) return 0f
        return page.coerceIn(0, totalPages - 1).toFloat()
    }

    /** Clamped chapter start page for jumping from the chapter list. */
    fun chapterStartPage(chapter: Chapter, totalPages: Int): Int {
        if (totalPages <= 0) return 0
        return chapter.startPage.coerceIn(0, totalPages - 1)
    }

    /** Filter chapters for a quick-jump list; blank titles are skipped. */
    fun jumpChapters(chapters: List<Chapter>, totalPages: Int): List<Chapter> {
        if (totalPages <= 0) return emptyList()
        return chapters.filter { it.title.isNotBlank() && it.startPage in 0 until totalPages }
    }
}

/** Pure layout decisions for phones, tablets, foldables and landscape. */
object ReaderLayout {
    /**
     * Height reserved above text when the top chrome is visible, so the large
     * title/audio toolbar never covers the first paragraph on open. Matches
     * the collapsed chrome height on phones and tablets.
     */
    const val textChromeInsetDp: Int = 196

    /**
     * Compact top chrome height for image/manga/PDF pages: one slim title row
     * and a hairline progress bar. Removing the audio controls for image
     * pages gives the artwork most of the screen.
     */
    const val imageChromeInsetDp: Int = 74

    /**
     * Bottom clearance for transient cards/chips while the bottom chrome is
     * visible, so hoisted overlays sit above the chrome controls instead of
     * covering them. Includes the chrome panel plus its outer inset.
     */
    const val overlayBottomClearanceDp: Int = 156

    /** Bottom clearance for the single-row image/manga page bar. */
    const val imageOverlayBottomClearanceDp: Int = 80

    /** Minimum usable height a transient card keeps when chrome clearance is
     *  tightened on short (landscape) screens. */
    const val overlayMinCardDp: Int = 200

    data class OverlayClearance(val topDp: Int, val bottomDp: Int)

    /**
     * Chrome clearance for the hoisted overlay layer. Normally returns the
     * preferred top/bottom insets unchanged (cards sit clear of both chrome
     * panels). On a short viewport where those insets would leave the card
     * less than [overlayMinCardDp], top clearance is trimmed first, then
     * bottom, never below 8dp, so the card stays usable; it still paints
     * ABOVE the chrome layer, so a trimmed edge overlaps chrome rather than
     * being buried by it.
     */
    fun overlayClearance(
        preferredTopDp: Int,
        preferredBottomDp: Int,
        availableHeightDp: Int,
    ): OverlayClearance {
        var top = preferredTopDp.coerceAtLeast(8)
        var bottom = preferredBottomDp.coerceAtLeast(8)
        val maxClearance = (availableHeightDp - overlayMinCardDp).coerceAtLeast(16)
        var excess = (top + bottom) - maxClearance
        if (excess > 0) {
            val cutTop = minOf(excess, (top - 8).coerceAtLeast(0))
            top -= cutTop
            excess -= cutTop
        }
        if (excess > 0) {
            val cutBottom = minOf(excess, (bottom - 8).coerceAtLeast(0))
            bottom -= cutBottom
        }
        return OverlayClearance(top, bottom)
    }

    fun readingColumnMaxDp(isWide: Boolean): Int = if (isWide) 820 else 680

    fun horizontalPaddingDp(isWide: Boolean): Int = if (isWide) 36 else 22

    /** Settings side panel width cap used on wide screens. */
    fun sidePanelMaxWidthDp(isWide: Boolean): Int = if (isWide) 380 else 0

    /** Max height for the inline settings panel on short screens. */
    fun inlineSettingsMaxHeightDp(screenHeightDp: Int): Int =
        (screenHeightDp * 0.55f).toInt().coerceIn(220, 360)

    fun sidePanelMaxHeightDp(screenHeightDp: Int): Int =
        (screenHeightDp * 0.72f).toInt().coerceIn(280, 560)
}
