package com.huabi.lens.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.StaticLayout
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.toColorInt
import androidx.core.view.isGone
import androidx.core.view.isVisible
import com.huabi.lens.R
import com.huabi.lens.RegionEntry
import com.huabi.lens.isEffectivelyDark
import com.huabi.lens.overlay.Sides
import com.huabi.lens.themeColor
import com.huabi.lens.ui.retro.RetroStyle
import com.huabi.lens.ui.retro.retroStyleFor

/** Reason the floating-icon menu's warning pill is shown. None hides the
 *  pill; the other two pick the corresponding label string. Set by the
 *  accessibility service from CaptureService's (degraded, displaced)
 *  state at menu build time. */
enum class DegradedWarningKind { None, Offline, LowMemory }

/**
 * The retro Huabi palette for the floating-icon menu and its quick-settings
 * rows. Mirrors [RetroPopupUi.style] but falls back to the stock retro
 * colours when the context carries no `?attr/pt*` theme (for example a bare
 * application context in tests), so the menu never resolves a transparent
 * accent.
 */
internal fun floatingMenuRetroStyle(context: Context): RetroStyle {
    val dark = isEffectivelyDark(context)
    val accent = context.themeColor(R.attr.ptAccent).takeIf { it != 0 } ?: "#4DD0C2".toColorInt()
    val warning = context.themeColor(R.attr.ptWarning).takeIf { it != 0 }
        ?: (if (dark) "#D4A84A" else "#A67A11").toColorInt()
    val danger = context.themeColor(R.attr.ptDanger).takeIf { it != 0 }
        ?: (if (dark) "#E05D5D" else "#C8383D").toColorInt()
    return retroStyleFor(
        dark = dark,
        accent = androidx.compose.ui.graphics.Color(accent),
        warning = androidx.compose.ui.graphics.Color(warning),
        danger = androidx.compose.ui.graphics.Color(danger),
    )
}

/**
 * Retro console surface: a rounded face with a chunky ink outline and a hard
 * offset shadow drawn inside the view's bounds (the face is inset by
 * [shadowPx] on the right and bottom). With [pressedSink] the face shifts
 * into the shadow while pressed, matching the Compose `RetroButton`.
 * [topRoundedOnly] keeps the bottom corners square for a window title strip.
 */
internal class RetroSurfaceDrawable(
    fillColor: Int,
    inkColor: Int,
    shadowColor: Int,
    private val radiusPx: Float,
    private val shadowPx: Float,
    private val strokePx: Float,
    private val pressedSink: Boolean = false,
    private val topRoundedOnly: Boolean = false,
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()
    private val radii = FloatArray(8)
    private var fill = fillColor
    private var ink = inkColor
    private val shadow = shadowColor
    private var pressed = false
    private var alphaScale = 255

    fun setFill(color: Int) {
        if (fill != color) {
            fill = color
            invalidateSelf()
        }
    }

    fun setInk(color: Int) {
        if (ink != color) {
            ink = color
            invalidateSelf()
        }
    }

    private fun drawShape(canvas: Canvas, r: Float) {
        if (topRoundedOnly) {
            radii[0] = r; radii[1] = r; radii[2] = r; radii[3] = r
            radii[4] = 0f; radii[5] = 0f; radii[6] = 0f; radii[7] = 0f
            path.reset()
            path.addRoundRect(rect, radii, Path.Direction.CW)
            canvas.drawPath(path, paint)
        } else {
            canvas.drawRoundRect(rect, r, r, paint)
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val s = shadowPx
        val p = if (pressed && pressedSink) s else 0f
        val faceW = (b.width() - s).coerceAtLeast(1f)
        val faceH = (b.height() - s).coerceAtLeast(1f)
        val r = radiusPx.coerceAtMost(minOf(faceW, faceH) / 2f)
        if (s > 0f) {
            paint.style = Paint.Style.FILL
            paint.color = shadow
            paint.alpha = alphaScale
            rect.set(b.left + s, b.top + s, b.left + s + faceW, b.top + s + faceH)
            drawShape(canvas, r)
        }
        paint.style = Paint.Style.FILL
        paint.color = fill
        paint.alpha = alphaScale
        rect.set(b.left + p, b.top + p, b.left + p + faceW, b.top + p + faceH)
        drawShape(canvas, r)
        paint.style = Paint.Style.STROKE
        paint.color = ink
        paint.alpha = alphaScale
        paint.strokeWidth = strokePx
        val half = strokePx / 2f
        val rr = (r - half).coerceAtLeast(0f)
        rect.set(
            b.left + p + half, b.top + p + half,
            b.left + p + faceW - half, b.top + p + faceH - half,
        )
        drawShape(canvas, rr)
    }

    override fun isStateful(): Boolean = pressedSink

    override fun onStateChange(state: IntArray): Boolean {
        val now = pressedSink && state.contains(android.R.attr.state_pressed)
        if (now != pressed) {
            pressed = now
            invalidateSelf()
            return true
        }
        return false
    }

    override fun setAlpha(alpha: Int) {
        alphaScale = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Full-screen overlay that dims the screen and shows a small popup menu
 * next to the floating icon. Tapping outside the menu dismisses it.
 *
 * The card is a retro Huabi console window: a bright title strip naming the
 * app and the live context (auto mode + capture region), a left lane of
 * three labelled secondary actions (Edit region, Settings, Hide / Turn Off)
 * and a right lane of two large labelled primary actions (Capture, then the
 * Auto toggle with its ON/OFF state badge). The gear expands an inline
 * quick-settings panel in place of the primaries.
 *
 * Also supports drag-to-select: dragging outside the menu draws a selection
 * rectangle and fires [onRegionSelected] with fractional coordinates. A drag
 * released within [MIN_DRAG_MS] is an accidental touch: nothing is selected
 * and the menu comes back.
 */
class FloatingIconMenu(context: Context) : FrameLayout(context) {

    companion object {
        /** A drag-to-select released sooner than this is an accidental touch
         *  and restores the menu instead of selecting. Measured on the Thor
         *  (2026-10-07, eight gestures a side): brushes and flicks were 42 to
         *  85 ms from down to up, every aimed drawing 340 ms or more, nothing
         *  between. Size separates nothing, since a flick across the screen
         *  leaves a region-sized box. 150 ms is 1.8x the slowest flick and
         *  0.44x the quickest drawing, nearer the flick side because a flick's
         *  duration is bounded by physiology and a quick hand's small box is
         *  not. */
        const val MIN_DRAG_MS = 150L
    }

    private val dp = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    /** Placement anchor for the chrome this menu positions in absolute screen
     *  pixels: menu card, record button, instruction pill, placed buttons.
     *
     *  Deliberately absolute LEFT, not relative START. This view is a root
     *  WindowManager window, so ViewRootImpl stamps the window configuration's
     *  layout direction onto it (performTraversals, since our own direction is
     *  INHERIT). Under an Arabic system locale it turns RTL, START resolves to
     *  RIGHT, and FrameLayout then computes childLeft as
     *  `parentRight - width - rightMargin`, DISCARDING the leftMargin every
     *  placement below sets, while topMargin still applies. LEFT carries no
     *  relative bit, so the screen-pixel arithmetic means what it says in
     *  either locale.
     *
     *  This anchors PLACEMENT only. Each child's own layoutDirection still
     *  inherits the locale, so the card's labels and rows stay RTL in Arabic. */
    private val absoluteTopLeft = Gravity.TOP or Gravity.LEFT

    // Margin the menu card keeps from the icon's dock line and the screen
    // edges, and the clearance the drag-hint pill keeps from the card / screen
    // edges. See collapsedCardLeft and positionInstructionPill.
    private val screenMargin = (16 * dp).toInt()
    private val pillBuffer = (16 * dp).toInt()

    // Retro console geometry shared by init and the expand/collapse
    // animation: lanes padding, gap between the lanes, secondary lane width
    // and the card's hard-shadow inset.
    private val lanePadPx = (8 * dp).toInt()
    private val laneGapPx = (8 * dp).toInt()
    private val secondaryWidthPx = (104 * dp).toInt()
    private val cardShadowPx = (4 * dp).toInt()

    // Retro Huabi palette, resolved from the current light/dark mode and the
    // user's accent. The field names below are kept for compatibility with
    // existing callers/tests; each maps onto a retro token.
    private val retro: RetroStyle = floatingMenuRetroStyle(context)
    private val accentColor: Int = RetroPopupUi.argb(retro.accent)
    private val onAccentColor: Int = RetroPopupUi.argb(retro.titleInk)
    private val cardColor: Int = RetroPopupUi.argb(retro.panel)
    private val textColor: Int = RetroPopupUi.argb(retro.text)
    private val mutedColor: Int = RetroPopupUi.argb(retro.textMuted)
    private val bgColor: Int = RetroPopupUi.argb(retro.panelInset)
    private val dangerColor: Int = RetroPopupUi.argb(retro.danger)
    private val hintColor: Int = RetroPopupUi.argb(retro.textHint)
    private val accentTintColor: Int = RetroPopupUi.argb(retro.panelSoft)
    private val inkColor: Int = RetroPopupUi.argb(retro.ink)
    private val hardShadowColor: Int = RetroPopupUi.argb(retro.hardShadow)
    private val panelColor: Int = RetroPopupUi.argb(retro.panel)
    private val panelSoftColor: Int = RetroPopupUi.argb(retro.panelSoft)
    private val panelInsetColor: Int = RetroPopupUi.argb(retro.panelInset)
    private val titleInkColor: Int = RetroPopupUi.argb(retro.titleInk)
    private val titleTealColor: Int = RetroPopupUi.argb(retro.titleTeal)
    private val titleYellowColor: Int = RetroPopupUi.argb(retro.titleYellow)
    private val titlePinkColor: Int = RetroPopupUi.argb(retro.titlePink)
    private val ledOnColor: Int = RetroPopupUi.argb(retro.ledOn)
    private val ledOffColor: Int = RetroPopupUi.argb(retro.ledOff)

    var onHideIcon: (() -> Unit)? = null
    var onHideTemporary: (() -> Unit)? = null
    var onCloseRequested: (() -> Unit)? = null
    var onDismiss: (() -> Unit)? = null
    var onRegionSelected: ((RegionEntry) -> Unit)? = null
    var onClearRegion: (() -> Unit)? = null
    var onToggleLive: (() -> Unit)? = null
    /** Momentary one-shot: capture-and-translate the current region. */
    var onTranslateOnce: (() -> Unit)? = null
    var onCaptureRegion: (() -> Unit)? = null
    /** "Record audio" — request the MediaProjection consent that game-audio
     *  recording rides on. Wired only when [showRecordAudio]. */
    var onRecordAudio: (() -> Unit)? = null
    /** Show the full-width "Record audio" accent button under the menu card.
     *  Set by showFloatingMenu when game-audio recording is enabled but the
     *  MediaProjection consent it needs is not held; the button is the
     *  in-game twin of Settings' audio repair row. Positioning happens in
     *  [positionNearIcon]. */
    var showRecordAudio: Boolean = false
    var isSingleScreen: Boolean = false

    /** True in MediaProjection mode or single-screen — the Hide control then
     *  swaps to "Turn Off" (power glyph, pink fill) and confirms turning
     *  Huabi Lens off. Set by showFloatingMenu. */
    var exitFlow: Boolean = false
        set(value) {
            field = value
            hideIcon.setImageResource(
                if (value) R.drawable.ic_mode_off_on else R.drawable.ic_exit_to_app
            )
            val labelRes = if (value) R.string.floating_icon_close_label_turn_off
            else R.string.floating_icon_close_label_hide
            hideLabel.setText(labelRes)
            hideBtn.contentDescription = context.getString(labelRes)
            updateHideButton()
        }

    /** Current active capture region as fractional coordinates (top, bottom, left, right).
     *  null or (0,1,0,1) means full screen — no region highlight shown. */
    var activeRegion: RegionEntry? = null
        set(value) {
            field = value
            // The drag-hint pill shows only for a full-screen region, and never
            // while the settings panel is open (the panel fades it out).
            applyInstructionPillVisibility()
            // Capture button reflects full screen vs custom region.
            updateCaptureButton()
            // Header context chip names the region (Full screen / region name).
            updateHeader()
            // Region chrome and the pill's clearance depend on the region.
            repositionIfPlaced()
        }
    /** Label for the hint-text overlay mode ("Furigana", "Pinyin", etc.), or null for translation mode. */
    var hintModeLabel: String? = null
        set(value) {
            field = value
            updateLiveButton()
            updateHeader()
        }
    var isLiveMode: Boolean = false
        set(value) {
            field = value
            updateLiveButton()
            // Capture button restyles to the neutral look while live.
            updateCaptureButton()
            // Title strip colour, LED and the drag hint follow the live state.
            updateHeader()
            updateInstructionText()
            repositionIfPlaced()
        }

    /** Which primary carries the strong accent when not live: true = the
     *  capture button, false = auto-translate (the default). Tracks the
     *  most-recently-used primary; [isLiveMode] overrides it. */
    var captureHighlighted: Boolean = false
        set(value) {
            field = value
            updateLiveButton()
            updateCaptureButton()
        }

    /** Kind of warning to show on the bottom-center pill.
     *  [DegradedWarningKind.None] hides the pill;
     *  [DegradedWarningKind.Offline] / [DegradedWarningKind.LowMemory] show
     *  it with the appropriate label. Set by the accessibility service at
     *  menu build time based on the current
     *  [com.huabi.lens.CaptureService] state.
     *
     *  [cooldown] refines the Offline label: non-null means the
     *  degradation is an active cooldown with a known retry time and a
     *  typed cause, so the pill shows the cause-appropriate wording via
     *  [DegradedMessages.pillText] instead of the misleading bare
     *  "Offline" (the field report behind this: users read the pill as
     *  a connectivity claim and debugged their internet). */
    fun setDegradedWarning(
        kind: DegradedWarningKind,
        cooldown: com.huabi.lens.translation.ActiveCooldown? = null,
    ) {
        when (kind) {
            DegradedWarningKind.None ->
                degradedWarningView?.visibility = View.GONE
            DegradedWarningKind.Offline -> {
                if (cooldown != null) {
                    degradedWarningLabel?.text = DegradedMessages.pillText(context, cooldown)
                } else {
                    degradedWarningLabel?.setText(R.string.degraded_warning_offline)
                }
                degradedWarningView?.visibility = View.VISIBLE
            }
            DegradedWarningKind.LowMemory -> {
                degradedWarningLabel?.setText(R.string.degraded_warning_low_memory)
                degradedWarningView?.visibility = View.VISIBLE
            }
        }
    }

    private val dimPaint = Paint().apply {
        // Match the region-editing view's dim (alpha 200) — a little less see-through.
        color = Color.argb(200, 0, 0, 0)
    }
    private val clearPaint = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val selectionBasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = panelColor
        strokeWidth = 2f * dp
    }
    private val selectionDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = accentColor
        strokeWidth = 2f * dp
        strokeCap = Paint.Cap.ROUND
    }
    private val selDashLen = 8f
    private val selGapLen = 6f

    private val regionFillPaint = Paint().apply {
        // Half the previous 60 — a lighter wash so the game shows through more.
        color = Color.argb(30, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        style = Paint.Style.FILL
    }

    // Scratch RectF reused in onDraw — allocating per frame is lint DrawAllocation.
    private val regionRect = RectF()

    // Chrome over the active custom region, both built by [showRegionChrome]:
    // the region's name on a pill above (or below) it, and the round clear
    // button on its top corner, wrapped in a bigger transparent tap target.
    private var regionNamePill: View? = null
    private var removeRegionButton: View? = null
    private var degradedWarningView: View? = null
    /** TextView inside [degradedWarningView] holding the pill's label.
     *  Stored so [degradedWarningKind]'s setter can rewrite it on-the-fly
     *  instead of teardown/rebuild. Set during inflation. */
    private var degradedWarningLabel: TextView? = null

    private val menuCard: LinearLayout
    /** The two lanes, side by side, below the title strip: [applyLaneOrder]
     *  orders its children. */
    private val lanesRow: LinearLayout
    /** Bright retro title strip: app name, live LED, auto-mode chip and
     *  region chip. Its fill swaps teal/pink with [isLiveMode]. */
    private val headerStrip: LinearLayout
    private val headerTitle: TextView
    private val modeChip: TextView
    private val regionChip: TextView
    private val liveLed: View

    // Full-width "Record audio" accent bar, detached below (or above, when
    // the icon sits near the bottom edge) the menu card. Built hidden;
    // sized/placed against the card's collapsed footprint by
    // [positionNearIcon], hidden while the settings panel is expanded.
    private val recordAudioBtn: LinearLayout
    private val instructionPill: LinearLayout
    // The pill's label, kept as a field so positionInstructionPill can cap its
    // width (forcing a wrap) when the pill can't fit on one line.
    private val instructionLabel: TextView

    // Capture button (right lane, top). [updateCaptureButton] sets its glyph +
    // label from the active region (full screen vs custom) and its colors from
    // live state (accent when it is the active primary, soft panel otherwise,
    // neutral inset while live).
    private val captureBtn: MenuActionButton
    // Auto toggle (right lane, bottom). The icon, fill and ON/OFF badge swap
    // on [updateLiveButton] between play/accent (off) and pause/pink (on).
    private val liveBtn: MenuActionButton
    // Hide / Turn Off (left lane, bottom). [exitFlow] swaps hideIcon's glyph,
    // the visible label and the accessibility label on hideBtn.
    private val hideIcon: ImageView
    private val hideLabel: TextView
    private val hideBtn: LinearLayout
    // Settings gear (left lane, middle). Toggles the inline expanded panel
    // rather than opening the app; [updateSettingsButton] swaps its styling.
    private val settingsBtn: LinearLayout
    private val settingsIcon: ImageView
    private val settingsLabel: TextView
    // The two big primaries ([primaryLane]) and the expanded-panel
    // [contentArea] share [rightStack]; expanding fades the primaries out and
    // widens the rightStack (and the whole card) to [expandedRightWidthPx].
    private val primaryLane: View
    private val rightStack: FrameLayout
    private val contentArea: FrameLayout
    /** The compact labelled secondary lane; [positionNearIcon] orders it vs.
     *  [rightStack] so the big lane sits nearest the floating icon (flipped
     *  when the icon is on the left edge). */
    private val secondaryLane: LinearLayout
    // Expanded-panel table: a scrolling list of retro rows, populated by
    // [setPanelRows]. Cell height set so three cells span the secondary lane.
    private val panelRows: LinearLayout
    /** The rows the panel lists ([setPanelRows]). */
    private var panelSettings: List<QuickSetting> = emptyList()

    // ── Expanded settings panel state ─────────────────────────────────────
    private var expanded = false
    private var widthAnimator: ValueAnimator? = null
    private var collapsedRightWidthPx = 0
    private var expandedRightWidthPx = 0
    /** Collapsed menu-card footprint. The drag-hint pill only shows while the
     *  card is collapsed, so it's positioned against these dims rather than the
     *  live (possibly expanded) measurement. */
    private var collapsedCardWidthPx = 0
    private var collapsedCardHeightPx = 0
    /** Gates the drag-hint pill hidden until [positionInstructionPill] runs once,
     *  so it never flashes at screen-center before being placed. */
    private var instructionPillPlaced = false
    /** Collapsed left margin + right-edge anchoring, captured by
     *  [positionNearIcon] so the width animation grows the card toward screen
     *  center rather than off the icon's edge. */
    private var collapsedLeftMargin = 0
    private var menuAnchorRight = false

    // ── Drag state ────────────────────────────────────────────────────────
    private var isDragging = false
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var selectionRect: RectF? = null
    private var potentialDrag = false
    /** Whether the record bar was showing when a drag hid it, so a rejected
     *  drag puts back exactly that: its placement leaves the bar hidden
     *  when the screen has no room for it, whatever [showRecordAudio] says. */
    private var recordAudioHiddenByDrag = false

    init {
        setWillNotDraw(false)
        setLayerType(LAYER_TYPE_HARDWARE, null)
        clipChildren = false
        clipToPadding = false

        // Retro console geometry. The card face is the lanes row plus the
        // hard shadow inset on the right/bottom (menuCard padding).
        val pad = lanePadPx
        val laneGap = laneGapPx
        val cardShadow = cardShadowPx
        val headerMinHeight = (48 * dp).toInt()
        val secondaryWidth = secondaryWidthPx
        val secondaryHeight = (48 * dp).toInt()
        val primaryWidth = (116 * dp).toInt()
        val primaryHeight = (73 * dp).toInt()
        val primaryGap = (6 * dp).toInt()
        // Secondary lane: three 48dp buttons with 4dp gaps = 152dp.
        // Primary lane: two 73dp buttons with a 6dp gap = 152dp.
        val laneHeight = primaryHeight * 2 + primaryGap
        val expandedCardWidthPx = (320 * dp).toInt()
        collapsedRightWidthPx = primaryWidth
        expandedRightWidthPx = expandedCardWidthPx - cardShadow - (pad * 2 + secondaryWidth + laneGap)
        // Collapsed card = shadow + padding + secondary lane + gap + primary lane.
        collapsedCardWidthPx = cardShadow + pad * 2 + secondaryWidth + laneGap + collapsedRightWidthPx
        collapsedCardHeightPx = cardShadow + headerMinHeight + laneHeight + 2 * pad
        // Width of the card's face (everything except the shadow inset). The
        // title strip and cloud strip are given this exact width so they span
        // the card in a wrap-content column; [toggleExpanded] follows the
        // animated width when the panel opens.
        val collapsedFaceWidthPx = collapsedCardWidthPx - cardShadow

        // ── Title strip: app name, live LED, auto mode + region chips ─────
        val headerPadH = (10 * dp).toInt()
        val chipPadH = (5 * dp).toInt()
        val chipPadV = (2 * dp).toInt()
        headerTitle = TextView(context).apply {
            text = context.getString(R.string.app_name)
            setTextColor(titleInkColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface((HuabiFonts.typeface(context, bold=true) ?: Typeface.create("sans-serif-medium", Typeface.BOLD)))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            includeFontPadding = false
        }
        liveLed = View(context).apply {
            background = ledDrawable(ledOffColor)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(headerTitle, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(liveLed, LinearLayout.LayoutParams((10 * dp).toInt(), (10 * dp).toInt()).apply {
                marginStart = (6 * dp).toInt()
            })
        }
        modeChip = TextView(context).apply {
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTypeface((HuabiFonts.typeface(context, bold=true) ?: Typeface.create("sans-serif-medium", Typeface.BOLD)))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = false
            setPadding(chipPadH, chipPadV, chipPadH, chipPadV)
            background = RetroPopupUi.outlined(context, panelColor, inkColor, radiusDp = 6f, strokeDp = 1.5f)
            maxWidth = (124 * dp).toInt()
        }
        regionChip = TextView(context).apply {
            setTextColor(titleInkColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTypeface((HuabiFonts.typeface(context, bold=true) ?: Typeface.create("sans-serif-medium", Typeface.BOLD)))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = false
            setPadding(chipPadH, chipPadV, chipPadH, chipPadV)
            background = RetroPopupUi.outlined(context, titleYellowColor, inkColor, radiusDp = 6f, strokeDp = 1.5f)
            maxWidth = (95 * dp).toInt()
        }
        val contextRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(modeChip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(regionChip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = (5 * dp).toInt() })
        }
        headerStrip = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = headerMinHeight
            setPadding(headerPadH, (4 * dp).toInt(), headerPadH, (6 * dp).toInt())
            // Top-rounded bright strip; its 2dp ink stroke doubles as the
            // separator between the title strip and the lanes below.
            background = RetroSurfaceDrawable(
                fillColor = titleTealColor,
                inkColor = inkColor,
                shadowColor = Color.TRANSPARENT,
                radiusPx = 16 * dp,
                shadowPx = 0f,
                strokePx = 2 * dp,
                topRoundedOnly = true,
            )
            addView(titleRow, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(contextRow, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (3 * dp).toInt() })
        }

        // ── Secondary lane (left): three labelled compact buttons ─────────
        val editIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_crop)
        }
        val editLabel = TextView(context).apply {
            setText(R.string.floating_menu_edit_region)
        }
        val editBtn = makeSecondaryButton(
            editIcon, editLabel, context.getString(R.string.floating_menu_edit_region)
        ) { onCaptureRegion?.invoke() }

        settingsIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_settings)
        }
        settingsLabel = TextView(context).apply {
            setText(R.string.nav_settings)
        }
        settingsBtn = makeSecondaryButton(
            settingsIcon, settingsLabel, context.getString(R.string.nav_settings)
        ) { toggleExpanded() }

        hideIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_exit_to_app)
        }
        hideLabel = TextView(context).apply {
            setText(R.string.floating_icon_close_label_hide)
        }
        hideBtn = makeSecondaryButton(
            hideIcon, hideLabel, context.getString(R.string.floating_icon_close_label_hide)
        ) { onCloseRequested?.invoke() }

        secondaryLane = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, laneHeight
            ).apply { marginEnd = laneGap }
            addView(editBtn, LinearLayout.LayoutParams(secondaryWidth, secondaryHeight))
            addView(laneSpacer())
            addView(settingsBtn, LinearLayout.LayoutParams(secondaryWidth, secondaryHeight))
            addView(laneSpacer())
            addView(hideBtn, LinearLayout.LayoutParams(secondaryWidth, secondaryHeight))
        }

        // ── Primary lane (right): Capture + Auto toggle ───────────────────
        // The capture button's glyph, label and colors are populated by
        // updateCaptureButton() from the active region + live state, below.
        captureBtn = MenuActionButton(primaryWidth, primaryHeight).apply {
            layoutParams = LinearLayout.LayoutParams(primaryWidth, primaryHeight)
            setOnClickListener { onTranslateOnce?.invoke() }
        }

        liveBtn = MenuActionButton(primaryWidth, primaryHeight).apply {
            layoutParams = LinearLayout.LayoutParams(primaryWidth, primaryHeight).apply {
                topMargin = primaryGap
            }
            setOnClickListener { onToggleLive?.invoke() }
        }

        primaryLane = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(captureBtn)
            addView(liveBtn)
        }

        // The primaries sit in front of a content area (the expanded panel's
        // scrolling table); both share rightStack. Its fixed height keeps the
        // card height constant when the primaries fade out; its width animates
        // between collapsed/expanded.
        // Compact rows ([QuickSettingsRows.CELL_HEIGHT_DP]); any rows beyond
        // what fits in the menu height scroll.
        panelRows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        contentArea = FrameLayout(context).apply {
            visibility = View.GONE
            addView(
                ScrollView(context).apply {
                    isVerticalScrollBarEnabled = false
                    addView(panelRows, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ))
                },
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }
        rightStack = FrameLayout(context).apply {
            // Span the lanes row's full height — into its top/bottom padding
            // via negative margins — so the expanded panel's scroll view runs
            // from the title strip to the card's bottom. The margins cancel,
            // so the row's height is unchanged (lanesRow's clipToPadding=false
            // lets it draw to the edges).
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, laneHeight + 2 * pad
            ).apply { topMargin = -pad; bottomMargin = -pad }
            addView(contentArea, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
            // Keep the two big buttons aligned with the secondary lane (centered in
            // the taller stack), not pushed up to the card's top edge.
            addView(primaryLane, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER_VERTICAL })
        }

        // ── Container: title strip over both lanes on one retro panel ─────
        lanesRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(pad, pad, pad, pad)
            addView(secondaryLane)
            addView(rightStack)
        }
        menuCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = RetroSurfaceDrawable(
                fillColor = panelColor,
                inkColor = inkColor,
                shadowColor = hardShadowColor,
                radiusPx = 16 * dp,
                shadowPx = cardShadow.toFloat(),
                strokePx = 2 * dp,
            )
            // Reserve the hard shadow's right/bottom inset so children stay
            // inside the outlined face.
            setPadding(0, 0, cardShadow, cardShadow)
            clipChildren = false
            clipToPadding = false
            visibility = View.INVISIBLE
            addView(headerStrip, LinearLayout.LayoutParams(
                collapsedFaceWidthPx, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(lanesRow, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        addView(menuCard, LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        // "Record audio" bar — the height of the secondary (48dp) buttons,
        // the full width of the menu card, accent-filled with the record
        // glyph leading the label. Hidden until positionNearIcon sizes and
        // places it (only when [showRecordAudio]).
        val recordIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_record_circle)
            imageTintList = ColorStateList.valueOf(titleInkColor)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LinearLayout.LayoutParams((20 * dp).toInt(), (20 * dp).toInt()).apply {
                marginEnd = (8 * dp).toInt()
            }
        }
        val recordLabel = TextView(context).apply {
            text = context.getString(R.string.record_audio_action)
            setTextColor(titleInkColor)
            textSize = 13f
            setTypeface((HuabiFonts.typeface(context, bold=true) ?: Typeface.create("sans-serif-medium", Typeface.BOLD)))
        }
        val recordShadow = (2 * dp).toInt()
        recordAudioBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            contentDescription = context.getString(R.string.record_audio_action)
            setPadding((12 * dp).toInt(), 0, (12 * dp).toInt() + recordShadow, recordShadow)
            background = RetroSurfaceDrawable(
                fillColor = accentColor,
                inkColor = inkColor,
                shadowColor = hardShadowColor,
                radiusPx = 12 * dp,
                shadowPx = recordShadow.toFloat(),
                strokePx = 2 * dp,
                pressedSink = true,
            )
            visibility = View.GONE
            addView(recordIcon)
            addView(recordLabel)
            setOnClickListener { onRecordAudio?.invoke() }
        }
        addView(recordAudioBtn, LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, (48 * dp).toInt()
        ))

        // Drag-hint pill — placed by positionInstructionPill; hidden until then.
        val pillShadow = (2 * dp).toInt()
        val instructionIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_gesture_select)
            imageTintList = ColorStateList.valueOf(textColor)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams((18 * dp).toInt(), (18 * dp).toInt()).apply {
                marginEnd = (8 * dp).toInt()
            }
        }
        instructionLabel = TextView(context).apply {
            setText(R.string.floating_menu_hint_drag_capture)
            setTextColor(textColor)
            textSize = 13f
            setTypeface((HuabiFonts.typeface(context, bold=true) ?: Typeface.create("sans-serif-medium", Typeface.BOLD)))
        }
        instructionPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // Hidden until positioned, so it can't appear at screen-center first.
            visibility = View.INVISIBLE
            setPadding(
                (14 * dp).toInt(), (8 * dp).toInt(),
                (14 * dp).toInt() + pillShadow, (8 * dp).toInt() + pillShadow
            )
            background = RetroSurfaceDrawable(
                fillColor = panelColor,
                inkColor = inkColor,
                shadowColor = hardShadowColor,
                radiusPx = 14 * dp,
                shadowPx = pillShadow.toFloat(),
                strokePx = 2 * dp,
            )
            addView(instructionIcon)
            addView(instructionLabel)
        }
        addView(instructionPill, LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER
        })

        // Degraded translation warning pill at bottom-center (initially hidden)
        val warningShadow = (2 * dp).toInt()
        degradedWarningView = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                (12 * dp).toInt(), (7 * dp).toInt(),
                (12 * dp).toInt() + warningShadow, (7 * dp).toInt() + warningShadow
            )
            background = RetroSurfaceDrawable(
                fillColor = titleYellowColor,
                inkColor = inkColor,
                shadowColor = hardShadowColor,
                radiusPx = 12 * dp,
                shadowPx = warningShadow.toFloat(),
                strokePx = 2 * dp,
            )
            visibility = View.GONE
            val icon = TextView(context).apply {
                text = "⚠"
                textSize = 14f
                setTextColor(titleInkColor)
            }
            val label = TextView(context).apply {
                // Initial text is a safe default — overwritten by
                // [degradedWarningKind]'s setter before the pill is shown.
                setText(R.string.degraded_warning_offline)
                setTextColor(titleInkColor)
                textSize = 12f
                setTypeface((HuabiFonts.typeface(context, bold=true) ?: Typeface.create("sans-serif-medium", Typeface.BOLD)))
            }
            degradedWarningLabel = label
            addView(icon)
            addView(label, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                // Visual gap between the ⚠ icon glyph and the label.
                // Previously the resource strings carried two leading
                // spaces; consolidated to a marginStart so translators
                // don't have to preserve invisible whitespace.
                marginStart = (6 * dp).toInt()
            })
        }
        addView(degradedWarningView, LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = (32 * dp).toInt()
        })

        // Initial state (the controller may overwrite these right after
        // construction; the setters refresh the same views).
        updateHeader()
        updateCaptureButton()
        updateLiveButton()
        updateSettingsButton()
        updateHideButton()
        updateInstructionText()
    }

    /** Equal-weight filler that pushes the secondary lane's three buttons to a
     *  space-between distribution within the fixed lane height. */
    private fun laneSpacer(): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        )
    }

    private fun ledDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke((1.5f * dp).toInt().coerceAtLeast(1), inkColor)
    }

    /** The auto mode's name as the header chip and idle Auto button show it:
     *  "Auto Definitions", "Auto Furigana", "Auto Pinyin" or "Auto Translate". */
    private fun autoModeLabel(): String =
        hintModeLabel?.let { context.getString(R.string.live_mode_auto_with_hint, it) }
            ?: context.getString(R.string.live_mode_auto_translate_label)

    /** Refreshes the title strip: app name stays, the mode chip names the
     *  current auto mode, the region chip names the active region (Full
     *  screen or the region's own name), and the strip/LED follow live mode. */
    private fun updateHeader() {
        modeChip.text = autoModeLabel()
        regionChip.text = activeRegion?.displayName(context)
            ?: context.getString(R.string.region_default_full_screen)
        (headerStrip.background as? RetroSurfaceDrawable)?.setFill(
            if (isLiveMode) titlePinkColor else titleTealColor
        )
        liveLed.background = ledDrawable(if (isLiveMode) ledOnColor else ledOffColor)
    }

    /** Refreshes the capture button's glyph + label from the active region
     *  (full screen -> "Capture screen"; a custom region -> "Capture region"),
     *  and its colors from live state: the accent when it is the active
     *  primary, the soft panel fill otherwise, and the neutral inset while
     *  auto mode runs. */
    private fun updateCaptureButton() {
        val fullScreen = activeRegion?.isFullScreen ?: true
        val fill: Int
        val content: Int
        when {
            isLiveMode -> {
                fill = panelInsetColor
                content = mutedColor
            }
            captureHighlighted -> {
                fill = accentColor
                content = titleInkColor
            }
            else -> {
                fill = panelSoftColor
                content = textColor
            }
        }
        captureBtn.show(
            iconRes = if (fullScreen) R.drawable.ic_capture else R.drawable.ic_picture_in_picture_alt,
            text = context.getString(
                if (fullScreen) R.string.floating_menu_capture_screen
                else R.string.floating_menu_btn_capture_region
            ),
            fill = fill,
            content = content,
            badgeText = null,
        )
        captureBtn.contentDescription = context.getString(
            if (fullScreen) R.string.cd_detached_capture_screen
            else R.string.cd_detached_capture_region
        )
    }

    /** Toggle the inline expanded settings panel: the gear takes the accent
     *  styling, the two primaries fade out, and the card widens to 320dp with
     *  an ease-out animation (and back). */
    private fun toggleExpanded() {
        expanded = !expanded
        updateSettingsButton()

        val startRight = rightStack.width.takeIf { it > 0 } ?: collapsedRightWidthPx
        val targetRight = if (expanded) expandedRightWidthPx else collapsedRightWidthPx

        if (expanded) {
            // Fade the panel's table in.
            contentArea.animate().cancel()
            contentArea.alpha = 0f
            contentArea.visibility = View.VISIBLE
            contentArea.animate().alpha(1f).setDuration(200).start()
            primaryLane.animate().cancel()
            primaryLane.animate().alpha(0f).setDuration(160).withEndAction {
                if (expanded) primaryLane.visibility = View.GONE
            }.start()
            // Fade the drag-finger hint out while the panel is open.
            if (instructionPill.isVisible) {
                instructionPill.animate().cancel()
                instructionPill.animate().alpha(0f).setDuration(160).withEndAction {
                    if (expanded) { instructionPill.visibility = View.GONE; instructionPill.alpha = 1f }
                }.start()
            }
            // The record bar is sized to the collapsed card — hide it while
            // the card is expanded (its placement stays valid for collapse).
            if (recordAudioBtn.isVisible) {
                recordAudioBtn.animate().cancel()
                recordAudioBtn.animate().alpha(0f).setDuration(160).withEndAction {
                    if (expanded) { recordAudioBtn.visibility = View.GONE; recordAudioBtn.alpha = 1f }
                }.start()
            }
        } else {
            // Fade the panel's table out, then hide it.
            contentArea.animate().cancel()
            contentArea.animate().alpha(0f).setDuration(160).withEndAction {
                if (!expanded) contentArea.visibility = View.GONE
            }.start()
            primaryLane.animate().cancel()
            primaryLane.visibility = View.VISIBLE
            primaryLane.animate().alpha(1f).setDuration(200).start()
            // Fade the drag-finger hint back in if the current region warrants it.
            if (activeRegion?.isFullScreen != false) {
                instructionPill.animate().cancel()
                instructionPill.alpha = 0f
                instructionPill.visibility = View.VISIBLE
                instructionPill.animate().alpha(1f).setDuration(200).start()
            }
            // And the record bar, where positionRecordAudioButton left it.
            if (showRecordAudio) {
                recordAudioBtn.animate().cancel()
                recordAudioBtn.alpha = 0f
                recordAudioBtn.visibility = View.VISIBLE
                recordAudioBtn.animate().alpha(1f).setDuration(200).start()
            }
        }

        widthAnimator?.cancel()
        var cancelled = false
        widthAnimator = ValueAnimator.ofInt(startRight, targetRight).apply {
            duration = 260
            interpolator = DecelerateInterpolator() // ease-out
            addUpdateListener { a ->
                val w = a.animatedValue as Int
                rightStack.layoutParams = rightStack.layoutParams.apply { width = w }
                // Keep the title strip spanning the card as the big lane
                // widens/narrows toward the expanded panel.
                val faceW = lanePadPx * 2 + secondaryWidthPx + laneGapPx + w
                if (headerStrip.layoutParams.width != faceW) {
                    headerStrip.layoutParams = headerStrip.layoutParams.apply { width = faceW }
                }
                // Right-anchored: keep the right edge fixed so the card grows
                // leftward (toward screen center) instead of off the icon's edge.
                if (menuAnchorRight) {
                    (menuCard.layoutParams as LayoutParams).let {
                        it.leftMargin = collapsedLeftMargin - (w - collapsedRightWidthPx)
                        menuCard.layoutParams = it
                    }
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    // Re-wrap to the primaries' width once collapsed; the next
                    // animation owns the end state if this one was superseded.
                    if (cancelled || expanded) return
                    rightStack.layoutParams = rightStack.layoutParams.apply {
                        width = ViewGroup.LayoutParams.WRAP_CONTENT
                    }
                }
            })
            start()
        }
    }

    /** Accent-filled "active" look while the panel is expanded; the soft
     *  panel secondary look when collapsed. */
    private fun updateSettingsButton() {
        val bg = settingsBtn.background as? RetroSurfaceDrawable
        if (expanded) {
            bg?.setFill(accentColor)
            settingsIcon.imageTintList = ColorStateList.valueOf(titleInkColor)
            settingsLabel.setTextColor(titleInkColor)
        } else {
            bg?.setFill(panelSoftColor)
            settingsIcon.imageTintList = ColorStateList.valueOf(textColor)
            settingsLabel.setTextColor(textColor)
        }
    }

    /** Pink "Turn Off" look in exit flow; soft panel "Hide" otherwise. */
    private fun updateHideButton() {
        val bg = hideBtn.background as? RetroSurfaceDrawable
        if (exitFlow) {
            bg?.setFill(titlePinkColor)
            hideIcon.imageTintList = ColorStateList.valueOf(titleInkColor)
            hideLabel.setTextColor(titleInkColor)
        } else {
            bg?.setFill(panelSoftColor)
            hideIcon.imageTintList = ColorStateList.valueOf(textColor)
            hideLabel.setTextColor(textColor)
        }
    }

    /** Populate the expanded panel's table with the quick settings' [rows]
     *  ([QuickSettingsRows], the one row implementation the detached window's
     *  Settings popover shares). */
    fun setPanelRows(rows: List<QuickSetting>) {
        panelSettings = rows
        QuickSettingsRows.populate(panelRows, rows, iconTint = textColor)
    }

    /** The panel's row for [id], if it lists one. */
    fun panelSetting(id: QuickSetting.Id): QuickSetting? = panelSettings.firstOrNull { it.id == id }

    /** Builds a 48dp-tall labelled secondary button: retro soft-panel face,
     *  2dp ink outline, hard offset shadow and a pressed sink. The caller
     *  supplies the [icon] and [label] and keeps any reference it needs to
     *  mutate later. */
    private fun makeSecondaryButton(
        icon: ImageView,
        label: TextView,
        desc: CharSequence,
        onClick: () -> Unit,
    ): LinearLayout {
        val shadow = (2 * dp).toInt()
        icon.apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            imageTintList = ColorStateList.valueOf(textColor)
            // The clickable button carries the label; keep the glyph out of
            // the accessibility tree.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        label.apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            maxLines = 2
            setTypeface((HuabiFonts.typeface(context, bold=true) ?: Typeface.create("sans-serif-medium", Typeface.BOLD)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            includeFontPadding = false
            setAutoSizeTextTypeUniformWithConfiguration(8, 11, 1, TypedValue.COMPLEX_UNIT_SP)
            setTextColor(textColor)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt() + shadow, shadow)
            background = RetroSurfaceDrawable(
                fillColor = panelSoftColor,
                inkColor = inkColor,
                shadowColor = hardShadowColor,
                radiusPx = 10 * dp,
                shadowPx = shadow.toFloat(),
                strokePx = 2 * dp,
                pressedSink = true,
            )
            // Label the clickable control itself — this is the node TalkBack
            // focuses and activates, so the description must live here.
            contentDescription = desc
            isClickable = true
            isFocusable = true
            addView(icon, LinearLayout.LayoutParams((18 * dp).toInt(), (18 * dp).toInt()).apply {
                marginEnd = (5 * dp).toInt()
            })
            // Exact width (weight) and height (match_parent) so the label's
            // auto-size can shrink it to fit two lines at large font scales.
            addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            setOnClickListener { onClick() }
        }
    }

    /** Refreshes the Auto toggle: running shows the pause glyph, "Pause Auto"
     *  and an ON badge on the bright pink fill; resting shows the play glyph,
     *  the auto mode's name and an OFF badge, with the strong accent when it
     *  is the active primary and the soft panel fill otherwise. */
    private fun updateLiveButton() {
        val badgeFill = titleInkColor
        if (isLiveMode) {
            liveBtn.show(
                iconRes = R.drawable.ic_pause,
                text = context.getString(R.string.live_mode_pause_auto_label),
                fill = titlePinkColor,
                content = titleInkColor,
                badgeText = context.getString(R.string.floating_menu_state_on),
                badgeFill = badgeFill,
                badgeTextColor = titlePinkColor,
            )
        } else {
            val strong = !captureHighlighted
            liveBtn.show(
                iconRes = R.drawable.ic_play,
                text = autoModeLabel(),
                fill = if (strong) accentColor else panelSoftColor,
                content = if (strong) titleInkColor else textColor,
                badgeText = context.getString(R.string.floating_menu_state_off),
                badgeFill = badgeFill,
                badgeTextColor = if (strong) accentColor else titleYellowColor,
            )
        }
    }

    /** The drag-hint pill's wording follows live mode: a drag draws a one-shot
     *  capture area while idle, and changes the live capture area while auto
     *  mode runs. */
    private fun updateInstructionText() {
        instructionLabel.setText(
            if (isLiveMode) R.string.floating_menu_hint_drag_live
            else R.string.floating_menu_hint_drag_capture
        )
    }

    /** Re-runs placement for the newest anchor when the menu is already on
     *  screen and a state change altered the card, pill or region chrome. */
    private fun repositionIfPlaced() {
        val a = appliedAnchor ?: return
        positionNearIcon(a.iconCx, a.iconCy, a.edge, a.screenW, a.screenH, a.covered, animateEntrance = false)
    }

    override fun onDraw(canvas: Canvas) {
        val sel = selectionRect
        if (sel != null && isDragging) {
            // User is dragging a new region selection
            val sc = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
            canvas.drawRect(sel, clearPaint)
            canvas.restoreToCount(sc)
            // Card-colored base border + accent dashes (screen-space stable)
            drawDashedBorder(canvas, sel)
        } else {
            val region = activeRegion
            if (region != null && !region.isFullScreen) {
                // Show the active capture region as a clear window
                val w = width.toFloat()
                val h = height.toFloat()
                regionRect.set(
                    region.left * w, region.top * h,
                    region.right * w, region.bottom * h
                )
                canvas.drawRect(0f, 0f, w, h, dimPaint)
                canvas.drawRect(regionRect, regionFillPaint)
                // Same separated-line boundary as region editing. The region's
                // name pill and clear button are child views
                // ([showRegionChrome]) — the button has to be tappable.
                drawDashedBorder(canvas, regionRect)
            } else {
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
            }
        }
    }

    /** Required by ClickableViewAccessibility — the menu intercepts touches
     *  to detect tap-outside-the-card dismissal, not "click on the menu
     *  itself". No accessibility-click action to expose; the menu's row
     *  buttons (which use setOnClickListener) are the actionable items
     *  TalkBack should focus and activate. */
    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    // onTouchEvent detects tap-outside-the-card dismissal, not clicks on
    // this view — no click semantic to wire through performClick. The
    // inner row buttons have their own setOnClickListener.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val loc = IntArray(2)
                menuCard.getLocationOnScreen(loc)
                val menuRect = RectF(
                    loc[0].toFloat(), loc[1].toFloat(),
                    loc[0].toFloat() + menuCard.width, loc[1].toFloat() + menuCard.height
                )
                if (menuRect.contains(event.rawX, event.rawY)) {
                    return super.onTouchEvent(event)
                }
                // The detached "Record audio" bar sits outside the card's
                // rect — without its own carve-out, the dismiss/drag logic
                // here would eat its clicks.
                if (recordAudioBtn.isVisible) {
                    recordAudioBtn.getLocationOnScreen(loc)
                    val recordRect = RectF(
                        loc[0].toFloat(), loc[1].toFloat(),
                        loc[0].toFloat() + recordAudioBtn.width,
                        loc[1].toFloat() + recordAudioBtn.height
                    )
                    if (recordRect.contains(event.rawX, event.rawY)) {
                        return super.onTouchEvent(event)
                    }
                }
                potentialDrag = true
                dragStartX = event.x
                dragStartY = event.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!potentialDrag) return super.onTouchEvent(event)
                val dx = event.x - dragStartX
                val dy = event.y - dragStartY
                if (!isDragging && (dx * dx + dy * dy > touchSlop * touchSlop)) {
                    isDragging = true
                    menuCard.isGone = true
                    recordAudioHiddenByDrag = recordAudioBtn.isVisible
                    recordAudioBtn.isGone = true
                    instructionPill.isGone = true
                    regionNamePill?.visibility = View.GONE
                    removeRegionButton?.visibility = View.GONE
                }
                if (isDragging) {
                    // The box becomes fractions of this view, so it ends at
                    // the view's edges whatever the gesture reports.
                    val x = event.x.coerceIn(0f, width.toFloat())
                    val y = event.y.coerceIn(0f, height.toFloat())
                    val left   = minOf(dragStartX, x)
                    val top    = minOf(dragStartY, y)
                    val right  = maxOf(dragStartX, x)
                    val bottom = maxOf(dragStartY, y)
                    selectionRect = RectF(left, top, right, bottom)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (isDragging) {
                    val sel = selectionRect
                    val held = event.eventTime - event.downTime
                    // Slop on both axes rules out a line; the duration floor
                    // rules out a flick, whatever its size.
                    val passes = sel != null && sel.width() > touchSlop && sel.height() > touchSlop &&
                        held >= MIN_DRAG_MS
                    logDragSample(event, if (passes) "drag accepted" else "drag rejected")
                    isDragging = false
                    potentialDrag = false
                    selectionRect = null
                    val w = width.toFloat()
                    val h = height.toFloat()
                    if (sel != null && passes && w > 0 && h > 0) {
                        onRegionSelected?.invoke(
                            // Unnamed: RegionEntry.displayName resolves the
                            // empty label to the generic "Capture region".
                            RegionEntry("", sel.top / h, sel.bottom / h, sel.left / w, sel.right / w)
                        )
                    } else {
                        restoreChromeAfterDrag()
                    }
                    return true
                }
                potentialDrag = false
                onDismiss?.invoke()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                val wasDragging = isDragging
                if (wasDragging) logDragSample(event, "drag cancelled")
                isDragging = false
                potentialDrag = false
                selectionRect = null
                if (wasDragging) restoreChromeAfterDrag() else invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** One line per drag outside the card: how long the finger was down, the
     *  box's extents in dp and the tool. [MIN_DRAG_MS] was sized from these
     *  lines; they stay so a field report carries the same numbers. */
    private fun logDragSample(event: MotionEvent, kind: String) {
        val sel = selectionRect ?: return
        Log.d(
            "IconMenuDrag",
            "$kind ms=${event.eventTime - event.downTime} w=${(sel.width() / dp).toInt()}dp " +
                "h=${(sel.height() / dp).toInt()}dp tool=${event.getToolType(0)}",
        )
    }

    /** Brings back the chrome a drag hid: the card; the record bar, if the
     *  drag found it showing; the drag hint by its own rule; the region
     *  chrome, which exists only for a non-full region. A
     *  rejected drag thus ends where it began, with the menu open, rather
     *  than as a tap outside the card does, so an accidental touch costs
     *  nothing and a drawing that was too quick is redone from the menu. */
    private fun restoreChromeAfterDrag() {
        menuCard.isVisible = true
        if (recordAudioHiddenByDrag) recordAudioBtn.visibility = View.VISIBLE
        applyInstructionPillVisibility()
        regionNamePill?.visibility = View.VISIBLE
        removeRegionButton?.visibility = View.VISIBLE
        invalidate()
    }

    // ── Positioning ──────────────────────────────────────────────────────

    /** The separated-line border shared by the drag selection and the active-region
     *  preview: a card-colored base + accent dashes (screen-space stable). */
    private fun drawDashedBorder(canvas: Canvas, r: RectF) {
        canvas.drawRect(r, selectionBasePaint)
        val dashPx = selDashLen * dp
        val period = dashPx + selGapLen * dp
        drawScreenDashes(canvas, r.left, r.top, r.right, r.top, dashPx, period, true)
        drawScreenDashes(canvas, r.right, r.top, r.right, r.bottom, dashPx, period, false)
        drawScreenDashes(canvas, r.left, r.bottom, r.right, r.bottom, dashPx, period, true)
        drawScreenDashes(canvas, r.left, r.top, r.left, r.bottom, dashPx, period, false)
    }

    @Suppress("UNUSED_PARAMETER")
    /** Draws dashes along a line at fixed screen-space positions. */
    private fun drawScreenDashes(
        canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float,
        dashPx: Float, period: Float, horizontal: Boolean
    ) {
        if (horizontal) {
            val y = y1
            var pos = (x1 / period).toInt() * period
            if (pos > x1) pos -= period
            while (pos < x2) {
                val s = pos.coerceAtLeast(x1)
                val e = (pos + dashPx).coerceAtMost(x2)
                if (e > s) canvas.drawLine(s, y, e, y, selectionDashPaint)
                pos += period
            }
        } else {
            val x = x1
            var pos = (y1 / period).toInt() * period
            if (pos > y1) pos -= period
            while (pos < y2) {
                val s = pos.coerceAtLeast(y1)
                val e = (pos + dashPx).coerceAtMost(y2)
                if (e > s) canvas.drawLine(x, s, x, e, selectionDashPaint)
                pos += period
            }
        }
    }

    /** Order the two lanes so the big (primary/content) lane sits nearest the
     *  floating icon: small lane left + big lane right by default (icon on the
     *  right edge), flipped when the icon is on the left edge. The lane gap rides
     *  the first lane's marginEnd. The expanded panel follows since it lives in
     *  the big lane ([rightStack]). */
    private fun applyLaneOrder(iconEdge: FloatingOverlayIcon.Edge) {
        val bigLaneFirst = iconEdge == FloatingOverlayIcon.Edge.LEFT
        val first: View = if (bigLaneFirst) rightStack else secondaryLane
        val second: View = if (bigLaneFirst) secondaryLane else rightStack
        (first.layoutParams as LinearLayout.LayoutParams).marginEnd = (8 * dp).toInt()
        (second.layoutParams as LinearLayout.LayoutParams).marginEnd = 0
        if (lanesRow.getChildAt(0) !== first) {
            lanesRow.removeAllViews()
            lanesRow.addView(first)
            lanesRow.addView(second)
        }
    }

    /** The collapsed card's left edge beside an icon whose dock line (its
     *  centre x) is [iconCx] on [iconEdge]: a margin inboard of that line,
     *  clamped to the screen. The line and the display edge coincide while
     *  the icon docks on the edge, and part when it docks inboard of a side
     *  navigation bar on the MediaProjection backend ([FloatingOverlayIcon]),
     *  where a card placed from the edge sat under the bar (Codex review,
     *  2026-10-11). The one derivation of where the collapsed card is: the
     *  card's own placement, the "Record audio" bar and the drag-hint pill's
     *  obstacle all read it from [positionNearIcon]. Until 2026-10-11 each
     *  of the three derived it from the display edge, and only the card's
     *  moved to the dock line (Codex review, 2026-10-11: the bar and the
     *  pill's obstacle stayed a bar's width outboard of the card). */
    private fun collapsedCardLeft(iconCx: Int, iconEdge: FloatingOverlayIcon.Edge, clear: ClearArea): Int {
        val left = if (iconEdge == FloatingOverlayIcon.Edge.LEFT) iconCx + screenMargin
        else iconCx - collapsedCardWidthPx - screenMargin
        return left.coerceIn(clear.left, (clear.right - collapsedCardWidthPx).coerceAtLeast(clear.left))
    }

    /** The collapsed card's top edge: centred on the icon's [iconCy], kept a
     *  margin inside the clear area. */
    private fun collapsedCardTop(iconCy: Int, clear: ClearArea): Int =
        (iconCy - collapsedCardHeightPx / 2).coerceInMargin(clear, collapsedCardHeightPx, screenMargin)

    /** The part of the screen nothing covers: the screen less the bars and
     *  cutout that lie over this window ([OverlayEnvironment.covered]). The
     *  card and everything placed around it stay inside; the region chrome,
     *  drawn over the capture, does not. */
    private data class ClearArea(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val centerX get() = (left + right) / 2
        val centerY get() = (top + bottom) / 2
    }

    private fun clearArea(screenW: Int, screenH: Int, covered: Sides) =
        ClearArea(covered.left, covered.top, screenW - covered.right, screenH - covered.bottom)

    /** This top edge for something [size] tall, kept [margin] inside [clear]
     *  vertically (pinned to the top margin when it cannot fit). */
    private fun Int.coerceInMargin(clear: ClearArea, size: Int, margin: Int): Int {
        val lo = clear.top + margin
        return coerceIn(lo, (clear.bottom - size - margin).coerceAtLeast(lo))
    }

    /** One placement of the card: the icon's window centre and edge, and the
     *  screen with what covers it. */
    private data class Anchor(
        val iconCx: Int,
        val iconCy: Int,
        val edge: FloatingOverlayIcon.Edge,
        val screenW: Int,
        val screenH: Int,
        val covered: Sides,
    )
    /** The newest anchor asked for ([placeNear]). */
    private var requestedAnchor: Anchor? = null
    /** The anchor the card is laid out on. */
    private var appliedAnchor: Anchor? = null
    private var placementPosted = false

    /**
     * Place the card beside the icon whose window centre is ([iconCx],
     * [iconCy]) on [iconEdge], on a [screenW]x[screenH] screen of which
     * [covered] is under bars or cutout. The menu's layout: the host runs it
     * whenever it lays the display out ([com.huabi.lens.overlay.OverlayPlacement.Placed]),
     * most often for something that does not move the card, so an anchor
     * equal to the one applied does nothing (a re-anchor ends an
     * expand/collapse animation in flight, see [positionNearIcon]). Posted,
     * because the card is measured first; the posted block applies the
     * newest anchor asked for, so an older request can never land after a
     * newer one. The first placement plays the entrance; later ones
     * re-anchor in place.
     */
    fun placeNear(
        iconCx: Int,
        iconCy: Int,
        iconEdge: FloatingOverlayIcon.Edge,
        screenW: Int,
        screenH: Int,
        covered: Sides,
    ) {
        requestedAnchor = Anchor(iconCx, iconCy, iconEdge, screenW, screenH, covered)
        if (placementPosted || requestedAnchor == appliedAnchor) return
        placementPosted = true
        post {
            placementPosted = false
            val a = requestedAnchor ?: return@post
            if (a == appliedAnchor) return@post
            val entrance = appliedAnchor == null
            appliedAnchor = a
            positionNearIcon(a.iconCx, a.iconCy, a.edge, a.screenW, a.screenH, a.covered, animateEntrance = entrance)
        }
    }

    /** Anchor the menu card beside the icon on a [screenW]x[screenH] screen,
     *  inside what [covered] leaves clear, now ([placeNear] posts it).
     *
     *  [animateEntrance] plays the fade/scale-in used when the menu first
     *  opens; pass false to re-anchor an already-open menu in place, matching
     *  the icon's silent move to its new place. */
    internal fun positionNearIcon(
        iconCx: Int,
        iconCy: Int,
        iconEdge: FloatingOverlayIcon.Edge,
        screenW: Int,
        screenH: Int,
        covered: Sides,
        animateEntrance: Boolean = true,
    ) {
            // A re-anchor that lands mid-[toggleExpanded] would measure the card
            // at the animator's transient rightStack width and poison
            // collapsedLeftMargin (the running animator keeps applying it,
            // detaching the card from the icon's edge). Settle any in-flight
            // expand/collapse to its target first so the measure below reads the
            // logical collapsed/expanded geometry. Only the in-place re-anchor
            // can collide; the entrance path has no animator running.
            if (!animateEntrance) widthAnimator?.end()
            applyLaneOrder(iconEdge)
            val clear = clearArea(screenW, screenH, covered)
            menuCard.measure(
                MeasureSpec.makeMeasureSpec(clear.right - clear.left, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(clear.bottom - clear.top, MeasureSpec.AT_MOST)
            )
            val mw = menuCard.measuredWidth
            val mh = menuCard.measuredHeight
            // The card's height is content-driven (font scale can grow the
            // title strip), so the placement footprint reads the measured
            // height rather than the construction estimate.
            collapsedCardHeightPx = mh
            val margin = (16 * dp).toInt()

            val lp = menuCard.layoutParams as LayoutParams

            // The collapsed card's footprint, derived once ([collapsedCardLeft],
            // [collapsedCardTop]) and read by the card's own placement, the
            // "Record audio" bar and the drag-hint pill's obstacle below.
            val cardLeft = collapsedCardLeft(iconCx, iconEdge, clear)
            val cardTop = collapsedCardTop(iconCy, clear)
            // The card as laid out now. Expanded on a re-anchor, a
            // left-anchored card grows rightward from the same left, and a
            // right-anchored one keeps its right edge, so its left sits the
            // expansion further out. Clamped to the clear area like [menuY].
            val menuX = if (expanded && iconEdge == FloatingOverlayIcon.Edge.RIGHT) {
                cardLeft - (mw - collapsedCardWidthPx)
            } else {
                cardLeft
            }.coerceIn(clear.left, (clear.right - mw).coerceAtLeast(clear.left))

            val menuY = (iconCy - mh / 2).coerceInMargin(clear, mh, margin)

            lp.gravity = absoluteTopLeft
            lp.leftMargin = menuX
            lp.topMargin = menuY
            menuCard.layoutParams = lp
            menuCard.isVisible = true
            // The collapsed anchor the expand/collapse width animation grows
            // the card from, toward screen center rather than off the icon's
            // edge.
            menuAnchorRight = iconEdge == FloatingOverlayIcon.Edge.RIGHT
            collapsedLeftMargin = cardLeft

            if (animateEntrance) {
                menuCard.alpha = 0f
                menuCard.scaleX = 0.8f
                menuCard.scaleY = 0.8f
                menuCard.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(150)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }

            // The detached "Record audio" bar rides the card's collapsed
            // footprint; entrance fades it alongside the card.
            positionRecordAudioButton(cardLeft, cardTop, clear)
            if (animateEntrance && recordAudioBtn.isVisible) {
                recordAudioBtn.alpha = 0f
                recordAudioBtn.animate().alpha(1f).setDuration(150).start()
            }

            // The degraded-mode warning sits its margin above the clear
            // bottom, centred in the clear width.
            degradedWarningView?.let { warning ->
                val wlp = warning.layoutParams as LayoutParams
                val bottom = (32 * dp).toInt() + covered.bottom
                if (wlp.bottomMargin != bottom || wlp.leftMargin != covered.left || wlp.rightMargin != covered.right) {
                    wlp.bottomMargin = bottom
                    wlp.leftMargin = covered.left
                    wlp.rightMargin = covered.right
                    warning.layoutParams = wlp
                }
            }

            // Name pill + clear button over the active region (custom only),
            // kept clear of the menu card's current footprint.
            val cardRect = RectF(
                menuX.toFloat(), menuY.toFloat(),
                (menuX + mw).toFloat(), (menuY + mh).toFloat(),
            )
            showRegionChrome(iconEdge, screenW, screenH, cardRect)

            // Keep the drag-hint pill clear of the menu card.
            positionInstructionPill(cardLeft, cardTop, iconEdge, clear)
    }

    /** Vertical band (top..bottom) the "Record audio" bar occupies for a
     *  collapsed card spanning [cardTop]..[cardBottom], or null when the bar
     *  isn't showing. One placement rule shared by
     *  [positionRecordAudioButton] and the drag-hint pill's obstacle math:
     *  11dp below the card, flipped above when the bottom edge has no room. */
    private fun recordAudioBand(cardTop: Int, cardBottom: Int, clear: ClearArea): IntRange? {
        if (!showRecordAudio) return null
        val gap = (11 * dp).toInt()
        val h = (48 * dp).toInt()
        val below = cardBottom + gap
        return if (below + h <= clear.bottom - screenMargin) below..(below + h)
        else (cardTop - gap - h)..(cardTop - gap)
    }

    /** Size + place the "Record audio" bar against the menu card's COLLAPSED
     *  footprint, whose top-left corner is [cardLeft], [cardTop] (same
     *  convention as [positionInstructionPill] — the bar only shows while the
     *  card is collapsed; [toggleExpanded] hides it): the card's full width,
     *  secondary-button (48dp) height. */
    private fun positionRecordAudioButton(cardLeft: Int, cardTop: Int, clear: ClearArea) {
        if (!showRecordAudio) {
            recordAudioBtn.visibility = View.GONE
            return
        }
        val band = recordAudioBand(cardTop, cardTop + collapsedCardHeightPx, clear) ?: return
        val lp = recordAudioBtn.layoutParams as LayoutParams
        lp.gravity = absoluteTopLeft
        lp.width = collapsedCardWidthPx
        lp.height = band.last - band.first
        lp.leftMargin = cardLeft
        lp.topMargin = band.first
        recordAudioBtn.layoutParams = lp
        recordAudioBtn.visibility = if (expanded) View.GONE else View.VISIBLE
    }

    /** The drag-hint pill shows only for a full-screen region, never while the
     *  settings panel is open, and not until it's been positioned once. */
    private fun applyInstructionPillVisibility() {
        instructionPill.visibility = when {
            !instructionPillPlaced -> View.INVISIBLE
            expanded || activeRegion?.isFullScreen == false -> View.GONE
            else -> View.VISIBLE
        }
    }

    /** Place the drag-hint pill so it never collides with the collapsed menu
     *  card, whose top-left corner is [collapsedLeft], [collapsedTop].
     *  Preference order:
     *   1. Centered on screen, when there's a [pillBuffer] gap to the card.
     *   2. Centered horizontally, vertically halved into the larger of the bands
     *      above / below the card — the bottom band stops at the degraded-warning
     *      pill's top edge when that pill is showing, so the two never collide.
     *   3. Centered vertically, horizontally halved into the gap between the
     *      card's inner edge and the opposite screen edge.
     *  In cases 2 and 3 the pill wraps onto extra lines when its single-line
     *  width won't fit the available width (minus buffers). */
    private fun positionInstructionPill(
        collapsedLeft: Int,
        collapsedTop: Int,
        iconEdge: FloatingOverlayIcon.Edge,
        clear: ClearArea,
    ) {
        val cardOnLeft = iconEdge == FloatingOverlayIcon.Edge.LEFT
        val cardLeft = collapsedLeft
        val cardRight = cardLeft + collapsedCardWidthPx
        var cardTop = collapsedTop
        var cardBottom = cardTop + collapsedCardHeightPx
        // The "Record audio" bar extends the card's obstacle band (same width,
        // detached above/below) so the pill's placement clears both.
        recordAudioBand(cardTop, cardBottom, clear)?.let { band ->
            cardTop = minOf(cardTop, band.first)
            cardBottom = maxOf(cardBottom, band.last)
        }
        val centerX = clear.centerX
        val centerY = clear.centerY

        // Natural single-line size, plus the fixed chrome (icon + padding) so a
        // wrap target can be expressed as a label maxWidth.
        val unspec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        instructionLabel.maxWidth = Int.MAX_VALUE
        instructionPill.measure(unspec, unspec)
        val naturalW = instructionPill.measuredWidth
        val naturalH = instructionPill.measuredHeight
        val chrome = naturalW - instructionLabel.measuredWidth

        // Bottom band stops at the degraded-warning pill's top edge when it's
        // shown (it sits 32dp up from the bottom), so the buffer applied by
        // centering keeps the two pills from touching.
        val warning = degradedWarningView
        val effBottom = if (warning != null && warning.isVisible) {
            warning.measure(unspec, unspec)
            clear.bottom - (32 * dp).toInt() - warning.measuredHeight
        } else clear.bottom

        // Commit a placement: wrap to [availW] when the single line overflows,
        // then center the (possibly taller) pill at (cx, cy), clamped on-screen.
        fun place(cx: Int, cy: Int, availW: Int) {
            var pw = naturalW
            var ph = naturalH
            if (naturalW > availW) {
                instructionLabel.maxWidth = (availW - chrome).coerceAtLeast((48 * dp).toInt())
                instructionPill.measure(
                    MeasureSpec.makeMeasureSpec(availW.coerceAtLeast(0), MeasureSpec.AT_MOST),
                    unspec,
                )
                pw = instructionPill.measuredWidth
                ph = instructionPill.measuredHeight
            }
            val lp = instructionPill.layoutParams as LayoutParams
            lp.gravity = absoluteTopLeft
            lp.leftMargin = (cx - pw / 2).coerceIn(clear.left, (clear.right - pw).coerceAtLeast(clear.left))
            lp.topMargin = (cy - ph / 2).coerceIn(clear.top, (clear.bottom - ph).coerceAtLeast(clear.top))
            instructionPill.layoutParams = lp
            instructionPillPlaced = true
            applyInstructionPillVisibility()
        }

        // Case 1: centered, if it clears the card horizontally by a buffer.
        val centeredTop = centerY - naturalH / 2
        val centeredBottom = centerY + naturalH / 2
        val verticallyOverlapsCard = centeredBottom > cardTop && centeredTop < cardBottom
        val clearsCard = if (cardOnLeft)
            centerX - naturalW / 2 >= cardRight + pillBuffer
        else
            centerX + naturalW / 2 <= cardLeft - pillBuffer
        val clearW = clear.right - clear.left
        if (!verticallyOverlapsCard || clearsCard) {
            place(centerX, centerY, clearW)
            return
        }

        // Case 2: the larger of the bands above / below the card, if it fits.
        val spaceAbove = cardTop - clear.top
        val spaceBelow = effBottom - cardBottom
        val useTop = spaceAbove >= spaceBelow
        val band = if (useTop) spaceAbove else spaceBelow
        if (band >= naturalH + 2 * pillBuffer) {
            val cy = if (useTop) (clear.top + cardTop) / 2 else (cardBottom + effBottom) / 2
            place(centerX, cy, clearW - 2 * pillBuffer)
            return
        }

        // Case 3: the gap beside the card, between its inner edge and the
        // opposite edge of the clear area.
        val gapStart = if (cardOnLeft) cardRight else clear.left
        val gapEnd = if (cardOnLeft) clear.right else cardLeft
        place((gapStart + gapEnd) / 2, centerY, (gapEnd - gapStart) - 2 * pillBuffer)
    }

    /** Chrome over the active custom region: a round clear button straddling
     *  the region's top corner on the side away from the menu card, plus the
     *  region's name on a pill centered above the region (below it when the
     *  top edge leaves no room) — the region picker preview's placement rule.
     *  Rebuilt on every [positionNearIcon]; a full-screen region gets neither.
     *
     *  Two size gates keep the chrome off small regions: under 120dp on an
     *  axis the button steps outside that edge (8dp clear of it) instead of
     *  covering the region, and the name is dropped entirely below 120dp wide
     *  or 60dp tall.
     *
     *  [cardRect] is the menu card's current footprint: the name pill steps to
     *  the other side of the region, or slides beside the card, rather than
     *  drawing over the menu. */
    private fun showRegionChrome(
        iconEdge: FloatingOverlayIcon.Edge,
        screenW: Int,
        screenH: Int,
        cardRect: RectF? = null,
    ) {
        removeRegionChrome()

        val region = activeRegion ?: return
        if (region.isFullScreen) return

        val margin = (8 * dp).toInt()
        val btnSize = (32 * dp).toInt()
        val touchSize = (48 * dp).toInt()
        val hostsButton = 120 * dp
        val rect = RectF(
            region.left * screenW, region.top * screenH,
            region.right * screenW, region.bottom * screenH
        )

        // Chrome is placed by absolute margins, clamped to stay on screen.
        fun clampLeft(w: Int, left: Int) =
            left.coerceIn(margin, (screenW - w - margin).coerceAtLeast(margin))

        fun clampTop(h: Int, top: Int) =
            top.coerceIn(margin, (screenH - h - margin).coerceAtLeast(margin))

        fun place(view: View, w: Int, h: Int, left: Int, top: Int) {
            addView(view, LayoutParams(w, h).apply {
                gravity = absoluteTopLeft
                leftMargin = clampLeft(w, left)
                topMargin = clampTop(h, top)
            })
        }

        // Top corner opposite the menu card, with the button centered on it —
        // stepped outside the region on any axis too narrow to host it.
        val atLeftCorner = iconEdge == FloatingOverlayIcon.Edge.RIGHT
        val outside = margin + btnSize / 2f
        val btnCx = when {
            rect.width() >= hostsButton -> if (atLeftCorner) rect.left else rect.right
            atLeftCorner -> rect.left - outside
            else -> rect.right + outside
        }
        val btnCy = if (rect.height() >= hostsButton) rect.top else rect.top - outside

        val btnShadow = (2 * dp).toInt()
        val circle = ImageView(context).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(titleInkColor)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val glyphInset = ((btnSize - btnShadow - 14 * dp) / 2).toInt().coerceAtLeast(0)
            setPadding(glyphInset, glyphInset, glyphInset + btnShadow, glyphInset + btnShadow)
            background = RetroSurfaceDrawable(
                fillColor = titlePinkColor,
                inkColor = inkColor,
                shadowColor = hardShadowColor,
                radiusPx = btnSize / 2f,
                shadowPx = btnShadow.toFloat(),
                strokePx = 2 * dp,
            )
        }
        // The visible button is 32dp; it rides a transparent 48dp container so
        // the tap target clears the accessibility floor.
        val clearBtn = FrameLayout(context).apply {
            contentDescription = context.getString(R.string.region_action_remove)
            addView(circle, FrameLayout.LayoutParams(btnSize, btnSize).apply {
                gravity = Gravity.CENTER
            })
            setOnClickListener { clearActiveRegion() }
        }
        val btnLeft = clampLeft(touchSize, (btnCx - touchSize / 2).toInt())
        val btnTop = clampTop(touchSize, (btnCy - touchSize / 2).toInt())
        place(clearBtn, touchSize, touchSize, btnLeft, btnTop)
        removeRegionButton = clearBtn

        // Below either gate the name has nowhere to sit without crowding the
        // region it labels, so it's dropped rather than shrunk.
        if (rect.width() < 120 * dp || rect.height() < 60 * dp) return

        val namePill = regionPill(region.displayName(context), screenW - 2 * margin)
        val unspec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        namePill.measure(unspec, unspec)
        val nameW = namePill.measuredWidth
        val nameH = namePill.measuredHeight
        var nameLeft = clampLeft(nameW, (rect.centerX() - nameW / 2f).toInt())
        // The region preview's rule: an 8dp gap above the region, or the same
        // gap below it when the top edge leaves no room.
        val aboveY = rect.top.toInt() - margin - nameH
        val onTopEdge = aboveY >= margin
        var nameTop = clampTop(nameH, if (onTopEdge) aboveY else rect.bottom.toInt() + margin)
        // A long name reaches the corner button; step over it rather than
        // running the two into each other.
        val hitsButton = nameLeft < btnLeft + touchSize && nameLeft + nameW > btnLeft &&
            nameTop < btnTop + touchSize && nameTop + nameH > btnTop
        if (hitsButton) {
            nameTop = if (onTopEdge) btnTop - margin - nameH else btnTop + touchSize + margin
        }
        // Keep the name pill off the menu card: try the other side of the
        // region first, then slide horizontally beside the card.
        if (cardRect != null) {
            val keepOut = RectF(
                cardRect.left - margin, cardRect.top - margin,
                cardRect.right + margin, cardRect.bottom + margin,
            )
            fun pillRect(left: Int, top: Int) =
                RectF(left.toFloat(), top.toFloat(), (left + nameW).toFloat(), (top + nameH).toFloat())
            if (RectF.intersects(pillRect(nameLeft, nameTop), keepOut)) {
                val altTop = clampTop(nameH, if (onTopEdge) rect.bottom.toInt() + margin else aboveY)
                if (!RectF.intersects(pillRect(nameLeft, altTop), keepOut)) {
                    nameTop = altTop
                } else {
                    val leftOfCard = cardRect.left.toInt() - margin - nameW
                    val rightOfCard = cardRect.right.toInt() + margin
                    val candidate = when {
                        leftOfCard >= margin -> leftOfCard
                        rightOfCard + nameW <= screenW - margin -> rightOfCard
                        else -> nameLeft
                    }
                    nameLeft = clampLeft(nameW, candidate)
                }
            }
        }
        place(namePill, nameW, nameH, nameLeft, nameTop)
        regionNamePill = namePill
    }

    /** The region's name pill in retro chrome: 12sp bold ink label on a bright
     *  yellow fill with a 2dp ink outline and hard offset shadow. Capped to
     *  [maxWidthPx] so a long name ellipsizes instead of running off screen. */
    private fun regionPill(text: String, maxWidthPx: Int): LinearLayout {
        val padH = (10 * dp).toInt()
        val shadow = (2 * dp).toInt()
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, (5 * dp).toInt(), padH + shadow, (5 * dp).toInt() + shadow)
            background = RetroSurfaceDrawable(
                fillColor = titleYellowColor,
                inkColor = inkColor,
                shadowColor = hardShadowColor,
                radiusPx = 10 * dp,
                shadowPx = shadow.toFloat(),
                strokePx = 2 * dp,
            )
            addView(TextView(context).apply {
                setText(text)
                setTextColor(titleInkColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = (HuabiFonts.typeface(context, bold=true) ?: Typeface.create("sans-serif-medium", Typeface.BOLD))
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = (maxWidthPx - 2 * padH - shadow).coerceAtLeast((48 * dp).toInt())
            })
        }
    }

    /** The clear button's action. Outside live mode the menu stays open and
     *  flips to its full-screen state (chrome gone, capture button back to
     *  "Capture screen"); in live mode it closes, as the old clear button did. */
    private fun clearActiveRegion() {
        onClearRegion?.invoke()
        if (isLiveMode) {
            onDismiss?.invoke()
        } else {
            removeRegionChrome()
            activeRegion = null
            invalidate()
        }
    }

    private fun removeRegionChrome() {
        regionNamePill?.let { removeView(it) }
        regionNamePill = null
        removeRegionButton?.let { removeView(it) }
        removeRegionButton = null
    }

    /**
     * A large labelled primary action: retro chunky face (2dp ink outline,
     * hard offset shadow, pressed sink), a glyph over a bold up-to-two-line
     * label fitted to the button width, and an optional small state badge in
     * the top-end corner ("ON"/"OFF"). The host decides what it says and in
     * which colours ([show]); the button owns the shape.
     */
    private inner class MenuActionButton(
        private val widthPx: Int,
        private val heightPx: Int,
    ) : FrameLayout(this@FloatingIconMenu.context) {

        private val shadowPx = (3 * dp).toInt()
        private val face = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((6 * dp).toInt(), (5 * dp).toInt(), (6 * dp).toInt(), (5 * dp).toInt())
        }
        private val icon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private val label = TextView(context).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            setTypeface((HuabiFonts.typeface(context, bold=true) ?: Typeface.create("sans-serif-medium", Typeface.BOLD)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            includeFontPadding = false
        }
        private val badge = TextView(context).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setTypeface((HuabiFonts.typeface(context, bold=true) ?: Typeface.create("sans-serif-medium", Typeface.BOLD)))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            includeFontPadding = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        private val bg = RetroSurfaceDrawable(
            fillColor = panelSoftColor,
            inkColor = inkColor,
            shadowColor = hardShadowColor,
            radiusPx = 12 * dp,
            shadowPx = shadowPx.toFloat(),
            strokePx = 2 * dp,
            pressedSink = true,
        )

        init {
            background = bg
            isClickable = true
            isFocusable = true
            addView(face, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            face.addView(icon, LinearLayout.LayoutParams((20 * dp).toInt(), (20 * dp).toInt()))
            face.addView(label, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (3 * dp).toInt() })
            addView(badge, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = (5 * dp).toInt()
                marginEnd = shadowPx + (5 * dp).toInt()
            })
        }

        fun show(
            iconRes: Int,
            text: CharSequence,
            fill: Int,
            content: Int,
            badgeText: CharSequence? = null,
            badgeFill: Int = inkColor,
            badgeTextColor: Int = content,
            iconTint: Int = content,
        ) {
            icon.setImageResource(iconRes)
            icon.imageTintList = ColorStateList.valueOf(iconTint)
            label.text = text
            label.setTextColor(content)
            contentDescription = text.toString().replace('\n', ' ')
            bg.setFill(fill)
            if (badgeText != null) {
                badge.text = badgeText
                badge.setTextColor(badgeTextColor)
                badge.setPadding((5 * dp).toInt(), (1 * dp).toInt(), (5 * dp).toInt(), (1 * dp).toInt())
                badge.background = RetroPopupUi.outlined(context, badgeFill, inkColor, radiusDp = 5f, strokeDp = 1.5f)
                badge.visibility = View.VISIBLE
            } else {
                badge.visibility = View.GONE
            }
            fitLabel()
        }

        /** Sizes the label down from 11sp until it fits two lines inside the
         *  face's text column, mirroring the view's own wrap. */
        private fun fitLabel() {
            val column = (widthPx - shadowPx - (12 * dp).toInt()).coerceAtLeast(1)
            val text = label.text?.toString().orEmpty()
            if (text.isBlank()) return
            var size = 11f
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            while (size > 8.5f && !labelFits(text, column)) {
                size -= 0.5f
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            }
        }

        private fun labelFits(text: String, column: Int): Boolean {
            val layout = StaticLayout.Builder
                .obtain(text, 0, text.length, label.paint, column)
                .setBreakStrategy(label.breakStrategy)
                .setHyphenationFrequency(label.hyphenationFrequency)
                .build()
            if (layout.lineCount > 2) return false
            for (i in 0 until layout.lineCount) {
                if (layout.getLineWidth(i) > column) return false
            }
            return true
        }
    }
}
