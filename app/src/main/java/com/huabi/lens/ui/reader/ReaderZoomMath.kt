package com.huabi.lens.ui.reader

/** Symmetric pan limits (pixels) around the centred page. */
data class ReaderPanBounds(val maxX: Float, val maxY: Float)

/**
 * Pure fit, zoom and pan math for image/manga/PDF pages. The viewer renders
 * pages with ContentScale.Fit and applies a graphicsLayer scale equal to
 * baseScale * zoom; these helpers compute the fit-width factor, zoom limits,
 * pan bounds and focal-point zoom offsets from container and page geometry.
 */
object ReaderZoomMath {
    const val MAX_TOTAL_SCALE = 4f
    const val DOUBLE_TAP_ZOOM = 1.8f
    private const val EPS = 0.0001f

    /**
     * Extra scale over a fit-page layout needed to make the page fill the
     * screen width. Always >= 1. For tall pages this is > 1 (vertical pan
     * enabled); short landscape pages already fill width at 1.
     */
    fun fitWidthFactor(
        containerWidth: Float,
        containerHeight: Float,
        pageAspect: Float,
        pageSlots: Int,
    ): Float {
        if (containerWidth <= 0f || containerHeight <= 0f || pageAspect <= 0f) return 1f
        val slots = pageSlots.coerceAtLeast(1)
        val slotWidth = containerWidth / slots
        val factor = (slotWidth / containerHeight) / pageAspect
        return if (factor.isFinite() && factor > 1f) factor else 1f
    }

    /** Base (unzoomed) scale for the chosen fit mode. */
    fun baseScale(
        fit: ReaderImageFit,
        containerWidth: Float,
        containerHeight: Float,
        pageAspect: Float,
        pageSlots: Int,
    ): Float = if (fit == ReaderImageFit.FIT_WIDTH) {
        fitWidthFactor(containerWidth, containerHeight, pageAspect, pageSlots)
    } else {
        1f
    }

    fun totalScale(baseScale: Float, zoom: Float): Float =
        baseScale.coerceAtLeast(1f) * zoom.coerceAtLeast(1f)

    /** Largest user zoom multiplier allowed so total scale stays <= 4x. */
    fun maxZoom(baseScale: Float): Float =
        (MAX_TOTAL_SCALE / baseScale.coerceAtLeast(1f)).coerceAtLeast(1f)

    fun clampZoom(zoom: Float, baseScale: Float): Float =
        zoom.coerceIn(1f, maxZoom(baseScale))

    /**
     * Pan limits for the current total scale. [pageSlots] is 1 for a single
     * page and 2 for a two-page spread; [pageAspect] is width / height.
     */
    fun panBounds(
        containerWidth: Float,
        containerHeight: Float,
        pageAspect: Float,
        pageSlots: Int,
        totalScale: Float,
    ): ReaderPanBounds {
        if (containerWidth <= 0f || containerHeight <= 0f || pageAspect <= 0f || totalScale <= 0f) {
            return ReaderPanBounds(0f, 0f)
        }
        val slots = pageSlots.coerceAtLeast(1)
        val slotWidth = containerWidth / slots
        val fitWidth = minOf(slotWidth, containerHeight * pageAspect)
        val fitHeight = fitWidth / pageAspect
        val scaledWidth = fitWidth * totalScale * slots
        val scaledHeight = fitHeight * totalScale
        return ReaderPanBounds(
            maxX = ((scaledWidth - containerWidth) / 2f).coerceAtLeast(0f),
            maxY = ((scaledHeight - containerHeight) / 2f).coerceAtLeast(0f),
        )
    }

    fun clampOffset(x: Float, y: Float, bounds: ReaderPanBounds): Pair<Float, Float> =
        x.coerceIn(-bounds.maxX, bounds.maxX) to y.coerceIn(-bounds.maxY, bounds.maxY)

    /**
     * Starting vertical translation for a fit mode: fit-width pages start at
     * the top (translation +maxY in graphicsLayer coordinates); fit-page starts
     * centred at 0.
     */
    fun initialOffsetY(
        fit: ReaderImageFit,
        containerWidth: Float,
        containerHeight: Float,
        pageAspect: Float,
        pageSlots: Int,
    ): Float {
        if (fit != ReaderImageFit.FIT_WIDTH) return 0f
        val base = baseScale(fit, containerWidth, containerHeight, pageAspect, pageSlots)
        return panBounds(containerWidth, containerHeight, pageAspect, pageSlots, base).maxY
    }

    /** Zoom multiplier reached by a double tap: 1.8x, or back to 1 when zoomed. */
    fun doubleTapZoom(currentZoom: Float, baseScale: Float): Float {
        if (currentZoom > 1.01f) return 1f
        return clampZoom(DOUBLE_TAP_ZOOM, baseScale)
    }

    /**
     * Translation after a focal zoom step around ([focusX], [focusY]) relative
     * to the container centre, with an added pan delta.
     */
    fun focalZoomOffset(
        oldTotalScale: Float,
        newTotalScale: Float,
        focusX: Float,
        focusY: Float,
        currentOffsetX: Float,
        currentOffsetY: Float,
        panX: Float,
        panY: Float,
    ): Pair<Float, Float> {
        val ratio = if (oldTotalScale > EPS) newTotalScale / oldTotalScale else 1f
        val nx = (currentOffsetX - focusX) * ratio + focusX + panX
        val ny = (currentOffsetY - focusY) * ratio + focusY + panY
        return nx to ny
    }
}
