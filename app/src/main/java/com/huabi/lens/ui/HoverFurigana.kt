package com.huabi.lens.ui

import com.huabi.lens.OcrManager
import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.HintTextKind
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.TextOrientation
import java.util.LinkedHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * One line of hover-magnifier readings as the lens receives it: the OCR line's
 * index (for a stable identity across duplicate texts), the readings placed
 * over that line in source-screen coordinates, the palette sampled for it,
 * and when it arrived (so the lens can reveal it with a short settle).
 */
data class HoverReadingLine(
    val lineIndex: Int,
    val readings: List<HoverFurigana.HoverReading>,
    val palette: HoverFurigana.ReadingPalette = HoverFurigana.DEFAULT_PALETTE,
    val bornAtMs: Long = 0L,
)

/**
 * Pure placement, filtering, projection and palette logic for readings printed
 * inside the hover magnifier ("furigana as if it was always there").
 *
 * The magnified card is a zoomed window over the frozen screenshot. Readings
 * are placed in SOURCE-SCREEN coordinates over each OCR line's glyphs (the
 * same geometry the live furigana overlay uses: above horizontal text, right
 * of vertical columns, rotated for slanted lines), then projected into the
 * lens card the way `MagnifierLens.LensView.drawZoom` maps pixels. Everything
 * here is free of Android framework calls so it is JVM-testable; the only
 * Android-aware piece is [placeLineForOcr], an adapter over an OCR line.
 */
object HoverFurigana {

    /** Mirrors `FuriganaMetrics.TEXT_SIZE_RATIO` (inlined here so the pure
     *  helper does not touch an Android class in JVM tests). */
    const val TEXT_SIZE_RATIO = 0.7f
    const val MIN_TEXT_PX = 4f
    /** Mirrors the overlay's vertical furigana line spacing estimate. */
    const val VERTICAL_LINE_SPACING = 1.2f
    /** Furigana band height relative to its base glyph height. */
    const val BAND_RATIO = 0.75f
    /** Default palette: white reading with a black outline, matching the
     *  live furigana overlay on dark scenes. */
    val DEFAULT_PALETTE = ReadingPalette(fill = 0xFFFFFFFF.toInt(), outline = 0xFF000000.toInt())

    /** Fill + outline colors for a reading (ARGB). */
    data class ReadingPalette(val fill: Int, val outline: Int)

    /** Axis-aligned float rect; [left]..[right] x [top]..[bottom]. */
    data class FloatRect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val centerX: Float get() = (left + right) / 2f
        val centerY: Float get() = (top + bottom) / 2f
        val isEmpty: Boolean get() = width <= 0f || height <= 0f

        fun intersects(other: FloatRect): Boolean {
            if (isEmpty || other.isEmpty) return false
            return left < other.right && right > other.left &&
                top < other.bottom && bottom > other.top
        }

        /** Intersection, or null when the two rects do not overlap. */
        fun intersect(other: FloatRect): FloatRect? {
            if (!intersects(other)) return null
            return FloatRect(
                left = max(left, other.left),
                top = max(top, other.top),
                right = min(right, other.right),
                bottom = min(bottom, other.bottom),
            )
        }
    }

    /** A per-character OCR symbol box in pure primitive form. */
    data class SourceSymbol(
        val charOffset: Int,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
    }

    /**
     * One reading band in source-screen coordinates. [left]/[top]/[right]/
     * [bottom] are its axis-aligned bounds (the exact screen AABB for a
     * slanted band); upright horizontal readings sit above their base glyphs,
     * vertical readings sit to the right of their column.
     */
    data class HoverReading(
        val text: String,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val vertical: Boolean = false,
        val angleDeg: Float = 0f,
        val orientedWidth: Float = 0f,
        val orientedHeight: Float = 0f,
        val lineIndex: Int = 0,
    ) {
        val rect: FloatRect get() = FloatRect(left, top, right, bottom)
    }

    /**
     * The magnifier's zoom window, mirroring `LensView.drawZoom`'s integer
     * truncation exactly: the card shows the source slice
     * `[srcLeft, srcLeft + srcW) x [srcTop, srcTop + srcH)` clamped to the
     * bitmap/screen bounds, scaled to fill the card.
     */
    data class LensProjection(
        val cardW: Float,
        val cardH: Float,
        val srcLeft: Int,
        val srcTop: Int,
        val srcW: Int,
        val srcH: Int,
        /** The portion of the source slice that lies inside the bitmap. */
        val visible: FloatRect,
    ) {
        val cardRect: FloatRect get() = FloatRect(0f, 0f, cardW, cardH)
        val scaleX: Float get() = cardW / srcW
        val scaleY: Float get() = cardH / srcH

        fun projectX(sx: Float): Float = cardW * (sx - srcLeft) / srcW
        fun projectY(sy: Float): Float = cardH * (sy - srcTop) / srcH

        fun project(r: FloatRect): FloatRect = FloatRect(
            left = projectX(r.left),
            top = projectY(r.top),
            right = projectX(r.right),
            bottom = projectY(r.bottom),
        )
    }

    /** A [HoverReading] projected into lens-card local coordinates. */
    data class ProjectedReading(
        val reading: HoverReading,
        /** The band mapped into the card; may extend past the card edges. */
        val dst: FloatRect,
        /** [dst] clipped to the card, where the reading is actually visible. */
        val visible: FloatRect,
        val textSizePx: Float,
    )

    /**
     * Builds the zoom window for a card [cardW] x [cardH] zoomed by [zoom]
     * around source point ([sourceX], [sourceY]) over a [boundsW] x
     * [boundsH] source. Identical truncation and clamping order to
     * `drawZoom` so readings land on the exact glyph pixels.
     */
    fun lensProjection(
        cardW: Int,
        cardH: Int,
        zoom: Float,
        sourceX: Float,
        sourceY: Float,
        boundsW: Int,
        boundsH: Int,
    ): LensProjection {
        val srcW = (cardW / zoom).toInt().coerceAtLeast(1)
        val srcH = (cardH / zoom).toInt().coerceAtLeast(1)
        val cx = sourceX.toInt()
        val cy = sourceY.toInt()
        val srcLeft = cx - srcW / 2
        val srcTop = cy - srcH / 2
        val cLeft = srcLeft.coerceAtLeast(0)
        val cTop = srcTop.coerceAtLeast(0)
        val cRight = (srcLeft + srcW).coerceAtMost(boundsW)
        val cBottom = (srcTop + srcH).coerceAtMost(boundsH)
        val visible = if (cLeft < cRight && cTop < cBottom) {
            FloatRect(cLeft.toFloat(), cTop.toFloat(), cRight.toFloat(), cBottom.toFloat())
        } else {
            FloatRect(0f, 0f, 0f, 0f)
        }
        return LensProjection(
            cardW = cardW.toFloat(),
            cardH = cardH.toFloat(),
            srcLeft = srcLeft,
            srcTop = srcTop,
            srcW = srcW,
            srcH = srcH,
            visible = visible,
        )
    }

    /** Furigana/pinyin text size for a band whose cross extent is
     *  [bandExtentPx], matching [FuriganaMetrics.textSizePx]. */
    fun textSizePx(bandExtentPx: Float): Float =
        (bandExtentPx * TEXT_SIZE_RATIO).coerceAtLeast(MIN_TEXT_PX)

    /**
     * Projects [readings] into the lens card, keeping only those whose band
     * overlaps the visible source slice and whose projected band overlaps the
     * card. Readings wholly outside the zoom window are culled cheaply.
     */
    fun projectReadings(
        readings: List<HoverReading>,
        projection: LensProjection,
    ): List<ProjectedReading> {
        if (readings.isEmpty() || projection.visible.isEmpty) return emptyList()
        val card = projection.cardRect
        val out = ArrayList<ProjectedReading>(readings.size)
        for (r in readings) {
            val srcBand = r.rect
            if (!srcBand.intersects(projection.visible)) continue
            val dst = projection.project(srcBand)
            val visible = dst.intersect(card) ?: continue
            val extent = when {
                r.angleDeg != 0f && r.orientedHeight > 0f -> r.orientedHeight * projection.scaleY
                r.vertical -> dst.width
                else -> dst.height
            }
            if (extent <= 0f) continue
            out += ProjectedReading(r, dst, visible, textSizePx(extent))
        }
        return out
    }

    /**
     * Whether the hover pipeline should annotate [text]: the user has the
     * magnifier-readings preference on, the language has a reading hint, and
     * the line holds a kanji (JA) or hanzi (ZH) to attach a reading to.
     * Pure-kana, katakana, Latin and blank lines skip the annotator cheaply.
     */
    fun wantsHoverReadings(
        enabled: Boolean,
        sourceLangId: SourceLangId,
        text: String,
    ): Boolean = enabled && AutoFurigana.isAnnotatableText(sourceLangId, text)

    /**
     * Keeps only annotations that belong over kanji (Japanese furigana) or
     * hanzi (Chinese pinyin), normalizes the reading (katakana -> hiragana on
     * Japanese), clips ranges to [text], and drops blank readings, readings
     * equal to their base, and kana/katakana/Latin bases. [HintTextKind.NONE]
     * yields nothing.
     */
    fun normalizeHints(
        text: String,
        annotations: List<HintTextAnnotation>,
        hintKind: HintTextKind,
    ): List<HintTextAnnotation> {
        if (text.isEmpty() || annotations.isEmpty() || hintKind == HintTextKind.NONE) return emptyList()
        val out = ArrayList<HintTextAnnotation>(annotations.size)
        for (ann in annotations) {
            if (ann.baseStart < 0 || ann.baseEnd <= ann.baseStart || ann.baseStart >= text.length) continue
            val end = min(ann.baseEnd, text.length)
            val base = text.substring(ann.baseStart, end)
            val hint = when (hintKind) {
                HintTextKind.FURIGANA -> AutoFurigana.readingFor(base, ann.hintText)
                HintTextKind.PINYIN -> pinyinHintFor(base, ann.hintText)
                else -> null
            } ?: continue
            out += ann.copy(baseEnd = end, hintText = hint)
        }
        return out
    }

    private fun pinyinHintFor(base: String, hint: String?): String? {
        if (base.isEmpty() || hint.isNullOrBlank()) return null
        if (!base.any { AutoFurigana.isHanzi(it) }) return null
        val trimmed = hint.trim()
        if (trimmed.isEmpty() || trimmed == base) return null
        return trimmed
    }

    /**
     * Places [annotations] over one OCR line. Coordinates are source-screen
     * px. Filtering ([normalizeHints]) runs first; placements mirror the live
     * overlay's furigana boxes:
     *  - horizontal: band above the base glyphs (`0.75 x` base height);
     *  - vertical: band to the right of the base cells (`0.75 x` cell width);
     *  - slanted ([angleDeg] != 0 with oriented dims): band in the line's
     *    deskewed frame, returned as its exact screen AABB plus the oriented
     *    width/height and angle for the renderer to rotate;
     *  - adjacent bands whose estimated rendered text would overlap merge
     *    into one reading (concatenated), the same collision policy as
     *    `OverlayToolkit.mergeOverlappingFurigana`.
     */
    fun placeLine(
        lineText: String,
        bounds: FloatRect,
        symbols: List<SourceSymbol>,
        annotations: List<HintTextAnnotation>,
        hintKind: HintTextKind,
        vertical: Boolean = false,
        angleDeg: Float = 0f,
        orientedWidth: Float = 0f,
        orientedHeight: Float = 0f,
        lineIndex: Int = 0,
    ): List<HoverReading> {
        if (lineText.isEmpty() || bounds.isEmpty) return emptyList()
        val clean = normalizeHints(lineText, annotations, hintKind)
        if (clean.isEmpty()) return emptyList()
        if (angleDeg != 0f && orientedWidth > 0f && orientedHeight > 0f) {
            return placeSlanted(
                lineText, bounds, symbols, clean, vertical, angleDeg, orientedWidth, orientedHeight, lineIndex,
            )
        }
        return if (vertical) {
            placeVertical(lineText, bounds, symbols, clean, lineIndex)
        } else {
            placeHorizontal(lineText, bounds, symbols, clean, lineIndex)
        }
    }

    /** Adapter over an OCR line: lifts its bounds, symbols, orientation and
     *  slant into [placeLine]'s primitive inputs. */
    fun placeLineForOcr(
        line: OcrManager.OcrLine,
        annotations: List<HintTextAnnotation>,
        hintKind: HintTextKind,
        lineIndex: Int = 0,
    ): List<HoverReading> {
        if (line.text.isEmpty()) return emptyList()
        val b = line.bounds
        val symbols = line.symbols.map { s ->
            SourceSymbol(
                charOffset = s.charOffset,
                left = s.bounds.left.toFloat(),
                top = s.bounds.top.toFloat(),
                right = s.bounds.right.toFloat(),
                bottom = s.bounds.bottom.toFloat(),
            )
        }
        return placeLine(
            lineText = line.text,
            bounds = FloatRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat()),
            symbols = symbols,
            annotations = annotations,
            hintKind = hintKind,
            vertical = line.orientation == TextOrientation.VERTICAL,
            angleDeg = line.angleDeg,
            orientedWidth = line.orientedWidth,
            orientedHeight = line.orientedHeight,
            lineIndex = lineIndex,
        )
    }

    // ── Horizontal ───────────────────────────────────────────────────────

    private fun placeHorizontal(
        lineText: String,
        bounds: FloatRect,
        symbols: List<SourceSymbol>,
        clean: List<HintTextAnnotation>,
        lineIndex: Int,
    ): List<HoverReading> {
        val raw = ArrayList<HoverReading>(clean.size)
        if (symbols.isNotEmpty()) {
            for (ann in clean) {
                val matching = symbols.filter { it.charOffset in ann.baseStart until ann.baseEnd }
                if (matching.isEmpty()) continue
                val first = matching.minByOrNull { it.charOffset } ?: continue
                val last = matching.maxByOrNull { it.charOffset } ?: continue
                val bandH = max(first.height * BAND_RATIO, 1f)
                val left = first.left
                val right = last.right
                if (right <= left) continue
                raw += HoverReading(
                    text = ann.hintText,
                    left = left,
                    top = first.top - bandH,
                    right = right,
                    bottom = first.top,
                    lineIndex = lineIndex,
                )
            }
        } else {
            val weights = FloatArray(lineText.length) { charWeight(lineText[it]) }
            var total = 0f
            for (w in weights) total += w
            if (total <= 0f) return emptyList()
            val bandH = max(bounds.height * BAND_RATIO, 1f)
            val bandTop = bounds.top - bandH
            val bandBottom = bounds.top
            for (ann in clean) {
                val left = fallbackX(weights, total, bounds.left, bounds.width, ann.baseStart)
                val right = fallbackX(weights, total, bounds.left, bounds.width, ann.baseEnd)
                if (right <= left) continue
                raw += HoverReading(
                    text = ann.hintText,
                    left = left,
                    top = bandTop,
                    right = right,
                    bottom = bandBottom,
                    lineIndex = lineIndex,
                )
            }
        }
        return mergeHorizontal(raw)
    }

    private fun mergeHorizontal(items: List<HoverReading>): List<HoverReading> {
        if (items.size <= 1) return items
        val sorted = items.sortedBy { it.left }
        val merged = ArrayList<HoverReading>(sorted.size)
        var current = sorted[0]
        var currentEnd = max(current.right, current.left + estimateTextWidthPx(current.text, current.bottom - current.top))
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            if (next.left < currentEnd) {
                current = current.copy(
                    text = current.text + next.text,
                    top = min(current.top, next.top),
                    right = max(current.right, next.right),
                    bottom = max(current.bottom, next.bottom),
                )
                currentEnd = max(
                    current.right,
                    current.left + estimateTextWidthPx(current.text, current.bottom - current.top),
                )
            } else {
                merged += current
                current = next
                currentEnd = max(current.right, current.left + estimateTextWidthPx(current.text, current.bottom - current.top))
            }
        }
        merged += current
        return merged
    }

    // ── Vertical ─────────────────────────────────────────────────────────

    private fun placeVertical(
        lineText: String,
        bounds: FloatRect,
        symbols: List<SourceSymbol>,
        clean: List<HintTextAnnotation>,
        lineIndex: Int,
    ): List<HoverReading> {
        val raw = ArrayList<HoverReading>(clean.size)
        if (symbols.isNotEmpty()) {
            for (ann in clean) {
                val matching = symbols.filter { it.charOffset in ann.baseStart until ann.baseEnd }
                if (matching.isEmpty()) continue
                val first = matching.minByOrNull { it.charOffset } ?: continue
                val last = matching.maxByOrNull { it.charOffset } ?: continue
                val bandW = max(first.width * BAND_RATIO, 1f)
                val top = first.top
                val bottom = last.bottom
                if (bottom <= top) continue
                raw += HoverReading(
                    text = ann.hintText,
                    left = last.right,
                    top = top,
                    right = last.right + bandW,
                    bottom = bottom,
                    vertical = true,
                    lineIndex = lineIndex,
                )
            }
        } else {
            val n = lineText.length
            val cellH = bounds.height / n
            val bandW = max(bounds.width * BAND_RATIO, 1f)
            for (ann in clean) {
                val top = bounds.top + ann.baseStart.coerceIn(0, n) * cellH
                val bottom = bounds.top + ann.baseEnd.coerceIn(0, n) * cellH
                if (bottom <= top) continue
                raw += HoverReading(
                    text = ann.hintText,
                    left = bounds.right,
                    top = top,
                    right = bounds.right + bandW,
                    bottom = bottom,
                    vertical = true,
                    lineIndex = lineIndex,
                )
            }
        }
        return mergeVertical(raw)
    }

    private fun mergeVertical(items: List<HoverReading>): List<HoverReading> {
        if (items.size <= 1) return items
        val sorted = items.sortedBy { it.top }
        val merged = ArrayList<HoverReading>(sorted.size)
        var current = sorted[0]
        var currentBottom = max(
            current.bottom,
            current.top + estimateVerticalHeightPx(current.text, current.right - current.left),
        )
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            if (next.top < currentBottom) {
                current = current.copy(
                    text = current.text + next.text,
                    top = min(current.top, next.top),
                    right = max(current.right, next.right),
                    bottom = max(current.bottom, next.bottom),
                )
                currentBottom = max(
                    current.bottom,
                    current.top + estimateVerticalHeightPx(current.text, current.right - current.left),
                )
            } else {
                merged += current
                current = next
                currentBottom = max(
                    current.bottom,
                    current.top + estimateVerticalHeightPx(current.text, current.right - current.left),
                )
            }
        }
        merged += current
        return merged
    }

    // ── Slanted ──────────────────────────────────────────────────────────

    private fun placeSlanted(
        lineText: String,
        bounds: FloatRect,
        symbols: List<SourceSymbol>,
        clean: List<HintTextAnnotation>,
        vertical: Boolean,
        angleDeg: Float,
        orientedWidth: Float,
        orientedHeight: Float,
        lineIndex: Int,
    ): List<HoverReading> {
        val rad = Math.toRadians(angleDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val cx = bounds.centerX
        val cy = bounds.centerY

        data class Span(val text: String, val u1: Float, val u2: Float)

        val spans = ArrayList<Span>(clean.size)
        if (symbols.isNotEmpty()) {
            for (ann in clean) {
                val matching = symbols.filter { it.charOffset in ann.baseStart until ann.baseEnd }
                if (matching.isEmpty()) continue
                var u1 = Float.MAX_VALUE
                var u2 = -Float.MAX_VALUE
                for (sym in matching) {
                    val mx = (sym.left + sym.right) / 2f
                    val my = (sym.top + sym.bottom) / 2f
                    val u = (mx - cx) * c + (my - cy) * s
                    val half = sym.width / 2f
                    u1 = min(u1, u - half)
                    u2 = max(u2, u + half)
                }
                if (u2 > u1) spans += Span(ann.hintText, u1, u2)
            }
        } else {
            val weights = FloatArray(lineText.length) { charWeight(lineText[it]) }
            var total = 0f
            for (w in weights) total += w
            if (total > 0f) {
                val half = orientedWidth / 2f
                for (ann in clean) {
                    var lW = 0f
                    for (i in 0 until ann.baseStart.coerceIn(0, weights.size)) lW += weights[i]
                    var rW = 0f
                    for (i in 0 until ann.baseEnd.coerceIn(0, weights.size)) rW += weights[i]
                    val u1 = -half + lW / total * orientedWidth
                    val u2 = -half + rW / total * orientedWidth
                    if (u2 > u1) spans += Span(ann.hintText, u1, u2)
                }
            }
        }
        if (spans.isEmpty()) return emptyList()

        val fh = max(orientedHeight * BAND_RATIO, 1f)

        // Merge along u on rendered extents, the upright merge policy on one axis.
        val sorted = spans.sortedBy { it.u1 }
        val merged = ArrayList<Span>(sorted.size)
        var cur = sorted[0]
        var curEnd = max(cur.u2, cur.u1 + estimateTextWidthPx(cur.text, fh))
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            if (next.u1 < curEnd) {
                cur = Span(cur.text + next.text, cur.u1, max(cur.u2, next.u2))
                curEnd = max(cur.u2, cur.u1 + estimateTextWidthPx(cur.text, fh))
            } else {
                merged += cur
                cur = next
                curEnd = max(cur.u2, cur.u1 + estimateTextWidthPx(cur.text, fh))
            }
        }
        merged += cur

        val vTop = -orientedHeight / 2f - fh
        val vBottom = -orientedHeight / 2f
        val absC = abs(c)
        val absS = abs(s)
        val out = ArrayList<HoverReading>(merged.size)
        for (sp in merged) {
            val bandU = sp.u2 - sp.u1
            val uc = (sp.u1 + sp.u2) / 2f
            val vc = (vTop + vBottom) / 2f
            // Frame -> screen (clockwise-positive, y-down), as DeskewGeometry.rotateX/Y.
            val sx = cx + uc * c - vc * s
            val sy = cy + uc * s + vc * c
            val aabbW = bandU * absC + fh * absS
            val aabbH = bandU * absS + fh * absC
            out += HoverReading(
                text = sp.text,
                left = sx - aabbW / 2f,
                top = sy - aabbH / 2f,
                right = sx + aabbW / 2f,
                bottom = sy + aabbH / 2f,
                vertical = vertical,
                angleDeg = angleDeg,
                orientedWidth = bandU,
                orientedHeight = fh,
                lineIndex = lineIndex,
            )
        }
        return out
    }

    // ── Estimates & palette ──────────────────────────────────────────────

    /** Relative advance width of one character for fallback positioning. */
    private fun charWeight(c: Char): Float = when {
        c.code <= 0x7F -> 0.55f
        c == '\u3000' -> 1f
        else -> 1f
    }

    private fun fallbackX(
        weights: FloatArray,
        total: Float,
        left: Float,
        width: Float,
        offset: Int,
    ): Float {
        var sum = 0f
        for (i in 0 until offset.coerceIn(0, weights.size)) sum += weights[i]
        return left + width * (sum / total)
    }

    /**
     * Estimated pixel width of [text] drawn at the reading size over a band
     * [bandExtentPx] across: full-width kana/kanji at 1em, ASCII at 0.55em,
     * times the 0.7 text-size ratio. Used only for collision merging.
     */
    fun estimateTextWidthPx(text: String, bandExtentPx: Float): Float {
        var units = 0f
        for (ch in text) {
            units += if (ch.code <= 0x7F) 0.55f else 1f
        }
        return units * TEXT_SIZE_RATIO * max(bandExtentPx, 1f)
    }

    /** Estimated stacked height of a vertical reading of [text] in a band
     *  [bandWidthPx] wide (mirrors the overlay's merge estimate). */
    fun estimateVerticalHeightPx(text: String, bandWidthPx: Float): Float {
        if (text.isEmpty()) return 0f
        return text.length * textSizePx(bandWidthPx) * VERTICAL_LINE_SPACING
    }

    /** Perceived luminance (0 dark .. 1 light) of an ARGB color. */
    fun luminanceOf(argb: Int): Float {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
    }

    /**
     * Picks a readable reading palette for the background behind it: on dark
     * scenes white fill with a black outline (the live overlay's furigana
     * look); on light scenes near-black fill with a white outline so the
     * reading stays legible over white pages.
     */
    fun chooseReadingPalette(backgroundLuminance: Float): ReadingPalette =
        if (backgroundLuminance < 0.55f) {
            ReadingPalette(fill = 0xFFFFFFFF.toInt(), outline = 0xFF000000.toInt())
        } else {
            ReadingPalette(fill = 0xFF111418.toInt(), outline = 0xFFFFFFFF.toInt())
        }
}

/**
 * Bounded LRU of hint annotations by (language, line text), so duplicate OCR
 * lines in one hover and repeated drags over an unchanged screen reuse the
 * engine's analysis without re-projecting or re-querying. Thread-safe: filled
 * from the annotation coroutine and read on the main thread.
 */
class HoverReadingCache(private val maxEntries: Int = 128) {
    private data class Key(val lang: SourceLangId, val text: String)

    private val map = object : LinkedHashMap<Key, List<HintTextAnnotation>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, List<HintTextAnnotation>>): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun get(lang: SourceLangId, text: String): List<HintTextAnnotation>? = map[Key(lang, text)]

    @Synchronized
    fun put(lang: SourceLangId, text: String, hints: List<HintTextAnnotation>) {
        map[Key(lang, text)] = hints
    }

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun size(): Int = map.size

    val maxSize: Int get() = maxEntries
}
