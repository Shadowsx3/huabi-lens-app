package com.huabi.lens.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.View

/**
 * Upright vertical-column (tategaki) sibling of [TranslationStyleView] for
 * [TranslationOverlayStyleMode.EMBEDDED] on [RenderMode.STACK_UPRIGHT] boxes.
 *
 * Draws the matched background patch and the stacked grapheme cells in the
 * resolved sampled ink with no outline. Unlike [VerticalTextView], which
 * recomputes [VerticalTextLayout.compute] on every frame, this view caches
 * the packing and invalidates it only when the text, box size or size bounds
 * change; [onDraw] is a single loop of `drawText` calls on one reused paint.
 * [TranslationStyleFit.fitVertical] guarantees every grapheme is placed
 * inside the patch (no dropped tail) by lowering the minimum cell size when
 * the floor would overflow.
 */
internal class TranslationStyleVerticalView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density
    /** Inset between the patch edge and the glyph cells, matching
     *  [VerticalTextView]'s pad. */
    private val padPx = 3f * density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = HuabiFonts.typeface(context, bold = true) ?: Typeface.DEFAULT_BOLD
        color = TranslationStyleResolver.WHITE
    }
    private val backgroundDrawable = ColorDrawable(TranslationStyleResolver.BLACK)
    private var ink: Int = TranslationStyleResolver.WHITE

    private var cells: List<String> = emptyList()
    private var minPx: Float = 1f
    private var maxPx: Float = 1f

    private var cached: VerticalTextLayout.Layout? = null
    private var cachedW: Int = -1
    private var cachedH: Int = -1
    private var cachedMin: Float = Float.NaN
    private var cachedMax: Float = Float.NaN

    init {
        background = backgroundDrawable
    }

    /**
     * Set the text, style and cell-size bounds. Safe to call before the view
     * has a size; the packing is computed lazily in [onDraw] / layout.
     */
    fun setContent(text: String, style: TranslationStyle, minPx: Float, maxPx: Float) {
        cells = VerticalTextLayout.splitGraphemes(text)
        this.minPx = minPx
        this.maxPx = maxPx
        cached = null
        applyStyle(style)
        contentDescription = text
        invalidate()
    }

    /** Restyle in place: patch colour and ink only; packing stays cached. */
    fun applyStyle(style: TranslationStyle) {
        var changed = false
        if (backgroundDrawable.color != style.background) {
            backgroundDrawable.color = style.background
            changed = true
        }
        if (ink != style.ink) {
            ink = style.ink
            paint.color = ink
            changed = true
        }
        if (changed) invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cached = null
    }

    private fun packing(): VerticalTextLayout.Layout? {
        if (cells.isEmpty() || width <= 0 || height <= 0) return null
        val w = width
        val h = height
        cached?.let {
            if (cachedW == w && cachedH == h && cachedMin == minPx && cachedMax == maxPx) return it
        }
        val computed = TranslationStyleFit.fitVertical(
            graphemeCount = cells.size,
            width = w.toFloat(),
            height = h.toFloat(),
            pad = padPx,
            minPx = minPx,
            maxPx = maxPx,
        )
        cached = computed
        cachedW = w
        cachedH = h
        cachedMin = minPx
        cachedMax = maxPx
        return computed
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val l = packing() ?: return
        if (l.cols <= 0) return

        paint.color = ink
        paint.textSize = l.cellSize
        val fm = paint.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) / 2f
        val rightEdge = width - padPx
        val topEdge = padPx
        val rows = l.rows
        // fitVertical guarantees rows * cols covers every cell unless the patch
        // is too small for even one visible cell; never draw outside the patch.
        val drawCount = minOf(cells.size, rows * l.cols)
        for (i in 0 until drawCount) {
            val cx = rightEdge - (i / rows + 0.5f) * l.colStep
            val cy = topEdge + (i % rows + 0.5f) * l.rowStep + baselineOffset
            canvas.drawText(cells[i], cx, cy, paint)
        }
    }
}
