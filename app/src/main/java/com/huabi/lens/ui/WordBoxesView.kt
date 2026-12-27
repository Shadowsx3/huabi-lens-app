package com.huabi.lens.ui

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.huabi.lens.R
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.themeColor
import com.huabi.lens.vocab.states.LocalWordStates
import kotlin.math.ceil

/**
 * The word boxes of a capture's Definitions presentation, drawn as settled on
 * device (2026-11-01): every box stroked in the accent; the game dimmed
 * around the highlighted box with a hole its shape (the spotlight), and an
 * accent glow outside that box over the scrim, a tight bright core and a
 * wider haze; no fill. While a word's card is up the other words' outlines
 * are hidden ([setOutlined]). [WordLookupSession] decides what is in the
 * boxes, which is highlighted and which are outlined. Three plain children,
 * hosted by the capture layer;
 * coordinates are the host's, which sits at the display origin. The scrim
 * ([spotlight]) is the lowest child; a host with a panel of its own moves it
 * into a parent beneath that panel ([CaptureOverlayLayer.scrimHolder]), and
 * it draws from this view's state wherever it lives.
 */
internal class WordBoxesView(context: Context) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val accent = context.themeColor(R.attr.ptAccent)
    private val boxRadius = dp(BOX_RADIUS_DP)

    private var boxes: List<TapLookupGeometry.WordBox> = emptyList()

    /** Sluka status per box, parallel to [boxes]; empty or 0 = no record.
     *  Used as a fallback when the local store has no tracked state. */
    private var statuses: List<Int> = emptyList()

    /** Local on-device word knowledge per box, parallel to [boxes]. A state
     *  other than NEW wins over the Sluka [statuses]: known green, learning
     *  amber, reviewing blue and ignored dim grey; new stays the accent. */
    private var localStatuses: List<KnowledgeStatus> = emptyList()

    private val statusPaints = HashMap<Int, Paint>()

    /** The box the spotlight leaves undimmed and the glow is around, or
     *  none (no dimming, no glow). */
    private var highlighted: Int? = null

    /** The boxes whose outlines are drawn, by index; null draws every
     *  box's. */
    private var outlined: Set<Int>? = null

    /** While a card is up (or the cursor is on a word), the other boxes keep
     *  their outlines at a soft alpha so they still read as tappable. */
    private var emphasis: Int? = null

    /** Compact tap-to-lookup's "Continue playing" exit: a retro pill that
     *  ends the overlay capture and returns the game to normal play. */
    private val continueButton = TextView(context).apply {
        text = context.getString(R.string.word_popup_continue_playing)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = (HuabiFonts.typeface(context, bold=true) ?: android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD))
        gravity = Gravity.CENTER
        setTextColor(RetroPopupUi.titleInk(context))
        background = RetroPopupUi.outlined(
            context,
            RetroPopupUi.argb(RetroPopupUi.style(context).titleTeal),
            RetroPopupUi.argb(RetroPopupUi.style(context).ink),
            radiusDp = 12f, strokeDp = 2f,
        )
        minHeight = dp(44f).toInt()
        setPadding(dp(16f).toInt(), dp(8f).toInt(), dp(16f).toInt(), dp(8f).toInt())
        visibility = GONE
    }

    private var continueAllowed = false
    private var continueLabelRes = R.string.word_popup_continue_playing

    /** The spotlight: a dark scrim over the whole game with a hole the
     *  highlighted box's shape, so the word is the only part not dimmed,
     *  whatever the game's colours. Under everything else. */
    val spotlight: View = object : View(context) {
        private val scrim = Color.argb(SPOTLIGHT_SCRIM_ALPHA, 0, 0, 0)
        private val hole = Path()
        private val turn = Matrix()

        override fun onDraw(canvas: Canvas) {
            val lit = highlighted?.let { boxes.getOrNull(it) } ?: return
            hole.reset()
            hole.addRoundRect(lit.rect, boxRadius, boxRadius, Path.Direction.CW)
            if (lit.angleDeg != 0f) {
                turn.setRotate(lit.angleDeg, lit.pivotX, lit.pivotY)
                hole.transform(turn)
            }
            val save = canvas.save()
            canvas.clipOutPath(hole)
            canvas.drawColor(scrim)
            canvas.restoreToCount(save)
        }
    }

    /**
     * The accent glow around the highlighted box, over the scrim, outside
     * the box only (the word stays clear). A view of its own, the box plus
     * [GLOW_REACH_DP] on every side, turned with a slanted box, on a software
     * layer, so the blur does not rest on the hardware renderer's support for
     * mask filters.
     */
    private val glow = object : View(context) {
        private val reach = dp(GLOW_REACH_DP)
        private val core = glowPaint(GLOW_CORE_ALPHA, GLOW_CORE_BLUR_DP)
        private val haze = glowPaint(GLOW_HAZE_ALPHA, GLOW_HAZE_BLUR_DP)
        /** The box in this view's frame, [reach] in from every side. */
        private val box = RectF()
        private val grown = RectF()
        private val hole = Path()

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
            visibility = GONE
        }

        private fun glowPaint(alpha: Int, blurDp: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(alpha, Color.red(accent), Color.green(accent), Color.blue(accent))
            maskFilter = BlurMaskFilter(dp(blurDp), BlurMaskFilter.Blur.NORMAL)
        }

        /** Around [b], or hidden for null. */
        fun show(b: TapLookupGeometry.WordBox?) {
            if (b == null) {
                visibility = GONE
                return
            }
            val r = b.rect
            box.set(reach, reach, reach + r.width(), reach + r.height())
            val lp = layoutParams as LayoutParams
            val w = ceil(r.width() + 2 * reach).toInt()
            val h = ceil(r.height() + 2 * reach).toInt()
            if (lp.width != w || lp.height != h) {
                lp.width = w
                lp.height = h
                layoutParams = lp
            }
            val originX = r.left - reach
            val originY = r.top - reach
            translationX = originX
            translationY = originY
            // The box's own turn about its line's pivot, as the boxes draw it.
            pivotX = b.pivotX - originX
            pivotY = b.pivotY - originY
            rotation = b.angleDeg
            visibility = VISIBLE
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            hole.reset()
            hole.addRoundRect(box, boxRadius, boxRadius, Path.Direction.CW)
            val save = canvas.save()
            canvas.clipOutPath(hole)
            drawGrown(canvas, dp(GLOW_HAZE_SPREAD_DP), haze)
            drawGrown(canvas, dp(GLOW_CORE_SPREAD_DP), core)
            canvas.restoreToCount(save)
        }

        /** The box grown by [spread] on every side, blurred by [paint]. */
        private fun drawGrown(canvas: Canvas, spread: Float, paint: Paint) {
            grown.set(box)
            grown.inset(-spread, -spread)
            canvas.drawRoundRect(grown, boxRadius + spread, boxRadius + spread, paint)
        }
    }

    /** The outlined boxes stroked, over the spotlight and its glow. */
    private val boxesView = object : View(context) {
        override fun onDraw(canvas: Canvas) {
            val only = outlined
            val em = emphasis
            for (i in boxes.indices) {
                if (only != null && i !in only) continue
                val p = paintFor(i)
                val keep = p.alpha
                if (em != null && i != em) p.alpha = (keep * EMPHASIS_DIM_ALPHA).toInt()
                strokeBox(canvas, boxes[i], p, boxRadius)
                p.alpha = keep
            }
        }
    }

    private fun paintFor(i: Int): Paint {
        val local = localStatuses.getOrNull(i)
        val sluka = statuses.getOrNull(i) ?: 0
        val color = when (LocalWordStates.toneFor(local, sluka)) {
            LocalWordStates.WordBoxTone.KNOWN -> KnownColor.KNOWN_COLOR
            LocalWordStates.WordBoxTone.LEARNING -> KnownColor.LEARNING_COLOR
            LocalWordStates.WordBoxTone.REVIEWING -> KnownColor.REVIEWING_COLOR
            LocalWordStates.WordBoxTone.IGNORED -> KnownColor.IGNORED_COLOR
            LocalWordStates.WordBoxTone.ACCENT -> accent
        }
        return statusPaints.getOrPut(color) { strokePaint(color, dp(BOX_STROKE_DP)) }
    }

    private object KnownColor {
        /** Known reads green, learning amber, reviewing blue; an ignored
         *  word is dimmed grey (and dropped by the hide-known filter when
         *  that is on). Sluka Known, Ignored and Linked fallbacks all read
         *  green, as they did before. */
        const val KNOWN_COLOR = 0xFF57C785.toInt()
        const val LEARNING_COLOR = 0xFFFFB454.toInt()
        const val REVIEWING_COLOR = 0xFF5AA9E6.toInt()
        const val IGNORED_COLOR = 0x998A8A8A.toInt()
    }

    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
        addView(spotlight, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(glow, LayoutParams(0, 0, Gravity.TOP or Gravity.LEFT))
        addView(boxesView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(
            continueButton,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(22f).toInt()
            },
        )
    }

    /** Swap the compact pill's wording (Auto mode says "Pause Auto"). */
    fun setContinueLabel(resId: Int) {
        if (resId == continueLabelRes) return
        continueLabelRes = resId
        continueButton.text = context.getString(resId)
    }

    /** Whether the compact "Continue playing" button is offered. */
    fun setContinueAllowed(allowed: Boolean) {
        if (continueAllowed == allowed) return
        continueAllowed = allowed
        syncContinue()
    }

    private fun syncContinue() {
        continueButton.visibility =
            if (continueAllowed && boxes.isNotEmpty()) VISIBLE else GONE
    }

    /** True when view-local ([x], [y]) lands on the Continue playing pill. */
    fun hitsContinue(x: Float, y: Float): Boolean {
        if (continueButton.visibility != VISIBLE) return false
        val r = android.graphics.Rect()
        continueButton.getHitRect(r)
        return r.contains(x.toInt(), y.toInt())
    }

    /** The boxes shown now. */
    val shownBoxes: List<TapLookupGeometry.WordBox> get() = boxes

    /** The boxes whose outlines are drawn now. */
    val outlinedBoxes: List<TapLookupGeometry.WordBox>
        get() = outlined?.let { only -> boxes.filterIndexed { i, _ -> i in only } } ?: boxes

    /** Show [list], with optional per-box Sluka statuses (0 = new/unknown)
     *  and local on-device states (parallel to [list]; NEW or missing means
     *  no local state). */
    fun setBoxes(
        list: List<TapLookupGeometry.WordBox>,
        statuses: List<Int> = emptyList(),
        localStatuses: List<KnowledgeStatus> = emptyList(),
    ) {
        boxes = list
        this.statuses = statuses
        this.localStatuses = localStatuses
        boxesView.invalidate()
        showHighlight()
        syncContinue()
    }

    /** The local states drawn now, parallel to [shownBoxes]. */
    internal fun localStatusesForTest(): List<KnowledgeStatus> = localStatuses

    /** The outline tone each shown box resolves to now. */
    internal fun tonesForTest(): List<LocalWordStates.WordBoxTone> =
        boxes.indices.map { i -> LocalWordStates.toneFor(localStatuses.getOrNull(i), statuses.getOrNull(i) ?: 0) }

    /** Draw the outlines of the boxes at [only] alone, the others' hidden
     *  (they stay where they are, and a tap still finds them); every box's
     *  for null. */
    fun setOutlined(only: Set<Int>?) {
        if (outlined == only) return
        outlined = only
        boxesView.invalidate()
    }

    /** Fade every box except [index] to a soft outline (null restores all
     *  to full strength), so other words stay visible and tappable when a
     *  card opens or the controller cursor moves. */
    fun setEmphasis(index: Int?) {
        if (emphasis == index) return
        emphasis = index
        boxesView.invalidate()
    }

    /** Dim the game around the box at [index] and set the glow around it,
     *  or neither for none. */
    fun setHighlight(index: Int?) {
        if (highlighted == index) return
        highlighted = index
        showHighlight()
    }

    private fun showHighlight() {
        spotlight.invalidate()
        glow.show(highlighted?.let { boxes.getOrNull(it) })
    }

    companion object {
        const val BOX_STROKE_DP = 2.2f
        const val BOX_RADIUS_DP = 4f

        /** The paint every word's box is stroked with, [widthPx] wide in
         *  the canvas's own units. */
        fun strokePaint(accent: Int, widthPx: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = widthPx
            color = accent
        }

        /** One word's box, stroked: the one drawing of a word of
         *  Definitions. This view draws its boxes with it, and so does the
         *  camera's live preview, which rasterizes each word's outline and
         *  warps it with the tracked frame
         *  ([com.huabi.lens.camera.render.rasterizeWordOutlines]), so a
         *  word looks the same live and in a review. */
        fun strokeBox(canvas: Canvas, box: TapLookupGeometry.WordBox, stroke: Paint, radius: Float) {
            val save = canvas.save()
            if (box.angleDeg != 0f) canvas.rotate(box.angleDeg, box.pivotX, box.pivotY)
            canvas.drawRoundRect(box.rect, radius, radius, stroke)
            canvas.restoreToCount(save)
        }

        /** 40% black over the game, the word's box the hole in it. */
        const val SPOTLIGHT_SCRIM_ALPHA = 0x4D
        /** Non-selected outlines keep this share of their paint alpha. */
        const val EMPHASIS_DIM_ALPHA = 0.5f
        const val GLOW_CORE_SPREAD_DP = 2f
        const val GLOW_CORE_BLUR_DP = 5f
        const val GLOW_CORE_ALPHA = 0xFF
        const val GLOW_HAZE_SPREAD_DP = 4f
        const val GLOW_HAZE_BLUR_DP = 14f
        const val GLOW_HAZE_ALPHA = 0x99
        /** The glow view's margin past the box on every side. */
        const val GLOW_REACH_DP = 30f
    }
}
