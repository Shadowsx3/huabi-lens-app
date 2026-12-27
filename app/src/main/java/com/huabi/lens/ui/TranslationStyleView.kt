package com.huabi.lens.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import com.huabi.lens.language.TextAlignment

/**
 * In-place embedded-style translation box ([TranslationOverlayStyleMode.EMBEDDED]):
 * draws the matched background patch (opaque, exactly the child footprint)
 * and the translation in the resolved sampled ink, with no outline and no
 * TextView/autosize machinery.
 *
 * Why this is cheap:
 * - One [TextPaint] and one [ColorDrawable], both allocated once with the view.
 * - The [StaticLayout] is built only when the text, box size, alignment or
 *   size bounds actually change. Painting a frame is a background draw plus
 *   `StaticLayout.draw` on the cached layout; nothing is allocated in
 *   [onDraw], and style-only updates ([applyStyle]) touch two colour fields
 *   and invalidate, without re-measuring or re-laying out.
 * - Fitting is a binary search over integer text sizes using the pure
 *   [TranslationStyleFit.plan]; [StaticLayout.BREAK_STRATEGY_SIMPLE] with
 *   hyphenation off keeps line breaking cheap and avoids inserted hyphens or
 *   reflow gaps. Explicit newlines and spaces in the translation are kept by
 *   [TranslationStyleFit.displayText].
 * - If even the floor size cannot fit the box, the whole block is drawn
 *   uniformly scaled to stay inside the patch; glyph runs are never clipped
 *   or painted outside the child footprint (pinhole detection and OCR masking
 *   rely on that footprint being exact).
 *
 * The view draws only text in [onDraw]; the patch is the view's background
 * drawable, so [View.draw] / `drawChild` (used by
 * [TranslationOverlayView.renderToOffscreen] and the camera rasterizer)
 * composites the fill under the glyphs exactly like the panel path.
 */
internal class TranslationStyleView(context: Context) : View(context) {

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = HuabiFonts.typeface(context, bold = true) ?: Typeface.DEFAULT_BOLD
        color = TranslationStyleResolver.WHITE
    }
    private val backgroundDrawable = ColorDrawable(TranslationStyleResolver.BLACK)
    private var ink: Int = TranslationStyleResolver.WHITE

    private var text: String = ""
    private var alignment: TextAlignment = TextAlignment.LEFT
    private var minPx: Int = 1
    private var maxPx: Int = 1
    private var padPx: Float = 0f

    private var layout: StaticLayout? = null
    private var layoutScale: Float = 1f
    private var layoutW: Int = -1
    private var layoutH: Int = -1
    private var layoutText: String? = null
    private var layoutAlign: TextAlignment? = null
    private var layoutMinPx: Int = -1
    private var layoutMaxPx: Int = -1
    private var layoutPadPx: Float = -1f

    init {
        background = backgroundDrawable
    }

    /**
     * Set the text, style, alignment and autosize bounds. Safe to call before
     * the view has a size: the layout is built when [onSizeChanged] arrives.
     */
    fun setContent(
        text: String,
        style: TranslationStyle,
        alignment: TextAlignment,
        minPx: Int,
        maxPx: Int,
        padPx: Float,
    ) {
        val textChanged = this.text != text
        this.text = text
        this.alignment = alignment
        this.minPx = minPx
        this.maxPx = maxPx
        this.padPx = padPx
        applyStyle(style)
        if (textChanged) contentDescription = text
        if (width > 0 && height > 0) rebuildLayoutIfNeeded()
    }

    /**
     * Restyle in place: background patch and ink only. Never re-measures or
     * re-lays out and never allocates (the [ColorDrawable] is mutated in
     * place). No-ops when the colour did not change.
     */
    fun applyStyle(style: TranslationStyle) {
        var changed = false
        if (backgroundDrawable.color != style.background) {
            backgroundDrawable.color = style.background
            changed = true
        }
        if (ink != style.ink) {
            ink = style.ink
            textPaint.color = ink
            changed = true
        }
        if (changed) invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildLayoutIfNeeded()
    }

    private fun rebuildLayoutIfNeeded() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        if (layout != null && layoutW == w && layoutH == h && layoutText == text &&
            layoutAlign == alignment && layoutMinPx == minPx && layoutMaxPx == maxPx &&
            layoutPadPx == padPx
        ) return
        layoutW = w
        layoutH = h
        layoutText = text
        layoutAlign = alignment
        layoutMinPx = minPx
        layoutMaxPx = maxPx
        layoutPadPx = padPx

        val display = TranslationStyleFit.displayText(text)
        val innerW = (w - 2f * padPx).toInt().coerceAtLeast(1)
        val innerH = (h - 2f * padPx).toInt().coerceAtLeast(1)
        if (display.isEmpty()) {
            layout = null
            layoutScale = 1f
            invalidate()
            return
        }
        val align = if (alignment == TextAlignment.CENTER) {
            Layout.Alignment.ALIGN_CENTER
        } else {
            Layout.Alignment.ALIGN_NORMAL
        }
        // Keep every layout built during the search so the winning size is
        // reused instead of built a second time.
        val built = HashMap<Int, StaticLayout>(8)
        fun layoutAt(px: Int): StaticLayout = built.getOrPut(px) { build(display, px, innerW, align) }
        val plan = TranslationStyleFit.plan(minPx, maxPx, innerW, innerH) { px ->
            val l = layoutAt(px)
            var maxW = 0f
            for (i in 0 until l.lineCount) {
                val lw = l.getLineMax(i)
                if (lw > maxW) maxW = lw
            }
            TranslationStyleFit.Extent(maxW, l.height.toFloat(), l.lineCount)
        }
        textPaint.textSize = plan.textPx.toFloat()
        layout = built[plan.textPx] ?: build(display, plan.textPx, innerW, align)
        layoutScale = plan.scale
        invalidate()
    }

    private fun build(display: String, px: Int, widthPx: Int, align: Layout.Alignment): StaticLayout {
        textPaint.textSize = px.toFloat()
        return StaticLayout.Builder.obtain(display, 0, display.length, textPaint, widthPx)
            .setAlignment(align)
            .setIncludePad(false)
            // A touch of leading between wrapped lines keeps multi-line
            // translations readable without wasting the patch's height.
            .setLineSpacing(0f, 1.08f)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val l = layout ?: return
        if (l.lineCount == 0) return
        val scale = layoutScale
        val blockW = l.width.toFloat()
        val blockH = l.height.toFloat()
        // Centre the laid-out block in the patch. At scale 1 the block is
        // innerW x blockH, so left == padPx and the block is centred
        // vertically, matching the panel path's CENTER_VERTICAL gravity.
        val left = (width - blockW * scale) * 0.5f
        val top = (height - blockH * scale) * 0.5f
        val save = canvas.save()
        canvas.translate(left, top)
        if (scale != 1f) canvas.scale(scale, scale)
        textPaint.color = ink
        l.draw(canvas)
        canvas.restoreToCount(save)
    }
}
