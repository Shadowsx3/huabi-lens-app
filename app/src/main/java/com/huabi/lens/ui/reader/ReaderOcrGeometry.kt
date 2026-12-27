package com.huabi.lens.ui.reader

/** A rectangle in slot-local or container view pixel coordinates. */
data class ReaderViewRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

/** Result of mapping a gesture-container point into a page slot. */
data class ReaderViewSlotPoint(
    val slotIndex: Int,
    val localX: Float,
    val localY: Float,
)

/**
 * Pure coordinate mapping between the viewer's gesture container (after
 * graphicsLayer zoom/pan), per-page layout slots and OCR image pixels. The
 * viewer draws pages ContentScale.Fit inside equal slots of a Row scaled by
 * totalScale around the container centre and translated by offset.
 */
object ReaderOcrGeometry {

    /** Fitted image rectangle inside a slot, centred, preserving aspect ratio. */
    fun fittedImageRect(
        slotWidth: Float,
        slotHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
    ): ReaderViewRect {
        if (slotWidth <= 0f || slotHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) {
            return ReaderViewRect(0f, 0f, 0f, 0f)
        }
        val scale = minOf(slotWidth / imageWidth, slotHeight / imageHeight)
        val width = imageWidth * scale
        val height = imageHeight * scale
        val left = (slotWidth - width) / 2f
        val top = (slotHeight - height) / 2f
        return ReaderViewRect(left, top, left + width, top + height)
    }

    /** Map an OCR image rect into slot-local view coordinates. */
    fun imageRectToSlot(
        imageRect: ReaderOcrRect,
        fitted: ReaderViewRect,
        imageWidth: Float,
        imageHeight: Float,
    ): ReaderViewRect {
        if (imageWidth <= 0f || imageHeight <= 0f || fitted.width <= 0f || fitted.height <= 0f) {
            return ReaderViewRect(0f, 0f, 0f, 0f)
        }
        return ReaderViewRect(
            left = fitted.left + imageRect.left / imageWidth * fitted.width,
            top = fitted.top + imageRect.top / imageHeight * fitted.height,
            right = fitted.left + imageRect.right / imageWidth * fitted.width,
            bottom = fitted.top + imageRect.bottom / imageHeight * fitted.height,
        )
    }

    /**
     * Inverse of the viewer's zoom/pan transform: maps a point in the gesture
     * container back to the unzoomed Row coordinate and its slot index.
     * Returns null when the point lies outside the page row.
     */
    fun viewPointToSlot(
        viewX: Float,
        viewY: Float,
        containerWidth: Float,
        containerHeight: Float,
        slots: Int,
        totalScale: Float,
        offsetX: Float,
        offsetY: Float,
    ): ReaderViewSlotPoint? {
        if (containerWidth <= 0f || containerHeight <= 0f || slots <= 0 || totalScale <= 0f) {
            return null
        }
        val centerX = containerWidth / 2f
        val centerY = containerHeight / 2f
        val preX = (viewX - centerX - offsetX) / totalScale + centerX
        val preY = (viewY - centerY - offsetY) / totalScale + centerY
        if (preX < 0f || preX > containerWidth || preY < 0f || preY > containerHeight) {
            return null
        }
        val slotWidth = containerWidth / slots
        val slotIndex = (preX / slotWidth).toInt().coerceIn(0, slots - 1)
        return ReaderViewSlotPoint(
            slotIndex = slotIndex,
            localX = preX - slotIndex * slotWidth,
            localY = preY,
        )
    }

    /** Map a slot-local point to image pixels; null outside the fitted image. */
    fun slotPointToImage(
        localX: Float,
        localY: Float,
        fitted: ReaderViewRect,
        imageWidth: Float,
        imageHeight: Float,
    ): Pair<Float, Float>? {
        if (imageWidth <= 0f || imageHeight <= 0f || fitted.width <= 0f || fitted.height <= 0f) {
            return null
        }
        val imageX = (localX - fitted.left) / fitted.width * imageWidth
        val imageY = (localY - fitted.top) / fitted.height * imageHeight
        if (imageX < 0f || imageX > imageWidth || imageY < 0f || imageY > imageHeight) {
            return null
        }
        return imageX to imageY
    }

    /** Smallest OCR word box containing the image point, or null. */
    fun hitTestWord(page: ReaderOcrPage, imageX: Float, imageY: Float): ReaderOcrWordBox? {
        var best: ReaderOcrWordBox? = null
        var bestArea = Float.MAX_VALUE
        for (line in page.lines) {
            for (word in line.words) {
                if (!word.rect.contains(imageX, imageY)) continue
                val area = word.rect.area
                if (area < bestArea) {
                    bestArea = area
                    best = word
                }
            }
        }
        return best
    }

    /**
     * Full hit test from a tap in container view pixels to the OCR word in
     * [page] displayed at [slotIndex]. Accounts for zoom, pan, fit-centring
     * and spread slots.
     */
    fun hitTestPageAtView(
        page: ReaderOcrPage,
        viewX: Float,
        viewY: Float,
        containerWidth: Float,
        containerHeight: Float,
        slots: Int,
        slotIndex: Int,
        totalScale: Float,
        offsetX: Float,
        offsetY: Float,
    ): ReaderOcrWordBox? {
        if (slots <= 0 || slotIndex !in 0 until slots) return null
        val hit = viewPointToSlot(
            viewX = viewX,
            viewY = viewY,
            containerWidth = containerWidth,
            containerHeight = containerHeight,
            slots = slots,
            totalScale = totalScale,
            offsetX = offsetX,
            offsetY = offsetY,
        ) ?: return null
        if (hit.slotIndex != slotIndex) return null
        val slotWidth = containerWidth / slots
        val fitted = fittedImageRect(
            slotWidth = slotWidth,
            slotHeight = containerHeight,
            imageWidth = page.imageWidth.toFloat(),
            imageHeight = page.imageHeight.toFloat(),
        )
        val (imageX, imageY) = slotPointToImage(
            localX = hit.localX,
            localY = hit.localY,
            fitted = fitted,
            imageWidth = page.imageWidth.toFloat(),
            imageHeight = page.imageHeight.toFloat(),
        ) ?: return null
        return hitTestWord(page, imageX, imageY)
    }
}
