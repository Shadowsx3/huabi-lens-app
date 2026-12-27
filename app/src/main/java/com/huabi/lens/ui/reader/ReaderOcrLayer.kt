package com.huabi.lens.ui.reader

import com.huabi.lens.language.TokenSpan

/** Rectangle in image pixel coordinates. */
data class ReaderOcrRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val area: Float get() = width * height
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun contains(x: Float, y: Float): Boolean =
        x >= left && x <= right && y >= top && y <= bottom
}

/** One tappable recognized word positioned on the page image. */
data class ReaderOcrWordBox(
    val text: String,
    val lookupForm: String,
    val reading: String,
    val token: TokenSpan,
    val rect: ReaderOcrRect,
)

/** One recognized OCR line with positioned word boxes. */
data class ReaderOcrLineBox(
    val text: String,
    val rect: ReaderOcrRect,
    val vertical: Boolean,
    val words: List<ReaderOcrWordBox>,
    /** OCR group (paragraph/bubble) this line belongs to; -1 when unknown. */
    val groupIndex: Int = -1,
)

/** OCR result for one page, in the coordinate space of the OCR input bitmap. */
data class ReaderOcrPage(
    val pageIndex: Int,
    val imageWidth: Int,
    val imageHeight: Int,
    val lines: List<ReaderOcrLineBox>,
    val engineLabel: String = "",
) {
    val isEmpty: Boolean get() = lines.isEmpty()

    val wordCount: Int get() = lines.sumOf { it.words.size }
}

/** Raw OCR line before tokenization and word-box splitting (image pixels). */
data class RawOcrLine(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val vertical: Boolean = false,
    val groupIndex: Int = -1,
)

/**
 * Builds positioned word boxes from OCR lines. Tokenization reuses the
 * on-device language engine; each word gets a proportional sub-rectangle of
 * its line box (horizontal lines split along x, vertical lines along y). When
 * no tokens are returned the whole line becomes one fallback tappable box.
 */
object ReaderOcrLayer {

    fun buildPage(
        pageIndex: Int,
        imageWidth: Int,
        imageHeight: Int,
        rawLines: List<RawOcrLine>,
        tokensByLine: List<List<TokenSpan>> = emptyList(),
        engineLabel: String = "",
    ): ReaderOcrPage {
        if (imageWidth <= 0 || imageHeight <= 0 || rawLines.isEmpty()) {
            return ReaderOcrPage(
                pageIndex = pageIndex,
                imageWidth = imageWidth.coerceAtLeast(0),
                imageHeight = imageHeight.coerceAtLeast(0),
                lines = emptyList(),
                engineLabel = engineLabel,
            )
        }
        val width = imageWidth.toFloat()
        val height = imageHeight.toFloat()
        val lines = ArrayList<ReaderOcrLineBox>(rawLines.size)
        rawLines.forEachIndexed { lineIndex, raw ->
            val text = raw.text.trim()
            if (text.isEmpty()) return@forEachIndexed
            val x1 = raw.left.coerceIn(0f, width)
            val x2 = raw.right.coerceIn(0f, width)
            val y1 = raw.top.coerceIn(0f, height)
            val y2 = raw.bottom.coerceIn(0f, height)
            val left = minOf(x1, x2)
            val right = maxOf(x1, x2)
            val top = minOf(y1, y2)
            val bottom = maxOf(y1, y2)
            if (right - left <= 0f || bottom - top <= 0f) return@forEachIndexed
            val lineRect = ReaderOcrRect(left, top, right, bottom)
            val tokens = tokensByLine.getOrNull(lineIndex).orEmpty()
            val spans = ReaderTokenizer.spansFor(text, tokens)
            val words = ArrayList<ReaderOcrWordBox>(maxOf(1, spans.size))
            if (spans.isNotEmpty()) {
                for (span in spans) {
                    words.add(
                        ReaderOcrWordBox(
                            text = span.surface,
                            lookupForm = span.lookupForm,
                            reading = span.reading,
                            token = span.token,
                            rect = subRect(lineRect, text.length, span.start, span.endExclusive, raw.vertical),
                        ),
                    )
                }
            } else {
                val fallback = TokenSpan(surface = text, lookupForm = text, reading = null)
                words.add(
                    ReaderOcrWordBox(
                        text = text,
                        lookupForm = text,
                        reading = "",
                        token = fallback,
                        rect = lineRect,
                    ),
                )
            }
            lines.add(
                ReaderOcrLineBox(
                    text = text,
                    rect = lineRect,
                    vertical = raw.vertical,
                    words = words,
                    groupIndex = raw.groupIndex,
                ),
            )
        }
        return ReaderOcrPage(
            pageIndex = pageIndex,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            lines = lines,
            engineLabel = engineLabel,
        )
    }

    /** Proportional sub-rectangle of [lineRect] for chars [start, endExclusive). */
    fun subRect(
        lineRect: ReaderOcrRect,
        textLength: Int,
        start: Int,
        endExclusive: Int,
        vertical: Boolean,
    ): ReaderOcrRect {
        if (textLength <= 0) return lineRect
        val startFraction = start.coerceIn(0, textLength).toFloat() / textLength.toFloat()
        val endFraction = endExclusive.coerceIn(0, textLength).toFloat() / textLength.toFloat()
        return if (vertical) {
            val y1 = lineRect.top + lineRect.height * startFraction
            val y2 = lineRect.top + lineRect.height * endFraction
            ReaderOcrRect(lineRect.left, minOf(y1, y2), lineRect.right, maxOf(y1, y2))
        } else {
            val x1 = lineRect.left + lineRect.width * startFraction
            val x2 = lineRect.left + lineRect.width * endFraction
            ReaderOcrRect(minOf(x1, x2), lineRect.top, maxOf(x1, x2), lineRect.bottom)
        }
    }
}

/** Converts an OCR word box into the reader lookup pipeline's span shape. */
fun ReaderOcrWordBox.asReaderWordSpan(): ReaderWordSpan = ReaderWordSpan(
    start = 0,
    endExclusive = text.length,
    surface = text,
    lookupForm = lookupForm,
    reading = reading,
    token = token,
)

/** Explicit cache key so OCR results are scoped per book and page. */
data class ReaderOcrCacheKey(val bookId: String, val pageIndex: Int)

/**
 * Bounded LRU of OCR page results keyed by (bookId, pageIndex). Results are
 * immutable per page; [invalidateBook] drops a book's entries safely.
 */
class ReaderOcrCache(capacity: Int = 8) {
    private val lru = ReaderLruCache<ReaderOcrCacheKey, ReaderOcrPage>(capacity)

    fun get(bookId: String, pageIndex: Int): ReaderOcrPage? =
        lru.get(ReaderOcrCacheKey(bookId, pageIndex))

    fun put(bookId: String, pageIndex: Int, page: ReaderOcrPage) {
        lru.put(ReaderOcrCacheKey(bookId, pageIndex), page)
    }

    fun invalidateBook(bookId: String) {
        for (key in lru.keysLruOrder()) {
            if (key.bookId == bookId) lru.remove(key)
        }
    }

    fun clear() = lru.clear()

    fun size(): Int = lru.size()

    fun cachedPageIndices(bookId: String): List<Int> =
        lru.keysLruOrder().filter { it.bookId == bookId }.map { it.pageIndex }
}

/** Gating rules for the optional OCR text layer (default off). */
object ReaderOcrPolicy {
    /** Run OCR only when enabled, the page image is ready, and no cached result exists. */
    fun shouldRun(enabled: Boolean, pageReady: Boolean, cached: Boolean): Boolean =
        enabled && pageReady && !cached

    /** Draw the overlay only while enabled and when words were recognized. */
    fun shouldShowOverlay(enabled: Boolean, page: ReaderOcrPage?): Boolean =
        enabled && page != null && page.lines.isNotEmpty()
}
