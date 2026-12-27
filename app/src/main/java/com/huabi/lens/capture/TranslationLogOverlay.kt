package com.huabi.lens.capture

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.huabi.lens.CaptureService
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.overlay.OverlayEnvironment
import com.huabi.lens.overlay.OverlayHost
import com.huabi.lens.overlay.OverlayPlacement
import com.huabi.lens.overlay.OwnWindows
import com.huabi.lens.overlayThemedContext
import com.huabi.lens.themeColor
import com.huabi.lens.ui.RegionDragView
import com.huabi.lens.ui.RegionEditorControls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Owns the optional Translation Log overlay window and its area editor.
 *
 * The log is split into two windows registered with the active backend's
 * [OverlayHost] so clean captures blank it like every other overlay and its
 * visible rects never reach an OCR frame (raw captures black them out via
 * [ocrRects]):
 *  - a compact touchable header strip (title, collapse/expand, edit, clear,
 *    stop, and drag-to-move), and
 *  - when expanded, a body window carrying the scrollable entries with
 *    FLAG_NOT_TOUCHABLE, so touches across the log body pass through to the
 *    game underneath. Android applies touchability flags per window, which is
 *    why the header and body are separate windows rather than one panel.
 *
 * When collapsed only the header strip exists. A drag on the header moves
 * both windows and persists the new area. Main-thread only.
 */
internal class TranslationLogOverlay(
    private val service: CaptureService,
    private val onClear: () -> Unit,
    private val onStop: () -> Unit,
    private val onEditRequested: () -> Unit,
) {
    private val density = service.resources.displayMetrics.density

    private var headerRoot: LinearLayout? = null
    private var bodyRoot: ScrollView? = null
    private var headerTitle: TextView? = null
    private var collapseButton: TextView? = null
    private var entriesBox: LinearLayout? = null
    private var bodyScroll: ScrollView? = null
    private var host: OverlayHost? = null
    private var wm: WindowManager? = null
    private var headerParams: WindowManager.LayoutParams? = null
    private var bodyParams: WindowManager.LayoutParams? = null
    private var themed: Context? = null
    private var displayId: Int = -1
    private var windowDisplayId: Int = -1
    private var envWidth: Int = 0
    private var envHeight: Int = 0
    private var headerRect: Rect? = null
    private var bodyRect: Rect? = null
    private var shownSignature: List<Any?>? = null
    private var lastEntries: List<TranslationLogEntry> = emptyList()
    private var lastSessionActive: Boolean = false
    private var area: TranslationLogArea = TranslationLogArea.DEFAULT
    private var collapsed: Boolean = false

    // Region editor state
    private var editorDrag: RegionDragView? = null
    private var editorBar: View? = null
    private var editorLabel: View? = null
    private var editing = false
    private var editorDisplayId = -1

    val isShowing: Boolean get() = headerRoot?.isAttachedToWindow == true
    val isEditing: Boolean get() = editing

    fun show(
        displayId: Int,
        entries: List<TranslationLogEntry>,
        sessionActive: Boolean,
    ) {
        val prefs = Prefs(service)
        if (!prefs.translationLogEnabled) {
            hide()
            return
        }
        this.area = prefs.translationLogArea
        this.collapsed = prefs.translationLogCollapsed
        this.displayId = displayId
        lastEntries = entries
        lastSessionActive = sessionActive
        if (editing) return
        if (!ensureWindow(displayId)) return
        ensureBodyState()
        render(entries, sessionActive)
    }

    fun updateEntries(displayId: Int, entries: List<TranslationLogEntry>, sessionActive: Boolean) {
        if (editing) {
            lastEntries = entries
            lastSessionActive = sessionActive
            this.displayId = displayId
            return
        }
        show(displayId, entries, sessionActive)
    }

    fun hide() {
        val h = host
        val hr = headerRoot
        val br = bodyRoot
        if (h != null) {
            if (hr != null) try { h.removeOverlayWindow(hr) } catch (_: Exception) {}
            if (br != null) try { h.removeOverlayWindow(br) } catch (_: Exception) {}
        }
        headerRoot = null
        bodyRoot = null
        headerTitle = null
        collapseButton = null
        entriesBox = null
        bodyScroll = null
        headerParams = null
        bodyParams = null
        host = null
        wm = null
        themed = null
        envWidth = 0
        envHeight = 0
        headerRect = null
        bodyRect = null
        windowDisplayId = -1
        shownSignature = null
    }

    /** Screen rectangles the visible log windows occupy on [displayId], for
     *  OCR blackout. Expanded returns one union rect covering the old log
     *  area; collapsed returns only the header strip's rect. */
    fun ocrRects(displayId: Int): List<Rect> {
        if (editing || !isShowing || displayId != windowDisplayId) return emptyList()
        val hr = headerRect ?: return emptyList()
        if (hr.width() <= 0 || hr.height() <= 0) return emptyList()
        val br = bodyRect?.takeIf {
            bodyRoot?.isAttachedToWindow == true && it.width() > 0 && it.height() > 0
        }
        if (br == null) return listOf(Rect(hr))
        return listOf(
            Rect(
                minOf(hr.left, br.left),
                minOf(hr.top, br.top),
                maxOf(hr.right, br.right),
                maxOf(hr.bottom, br.bottom),
            )
        )
    }

    fun onAreaChanged() {
        area = Prefs(service).translationLogArea
        if (editing) return
        applyWindowGeometry()
    }

    private fun ensureWindow(displayId: Int): Boolean {
        val activeHost = CaptureBackendResolver.active().overlayHost ?: return false
        if (headerRoot?.isAttachedToWindow == true &&
            host === activeHost && windowDisplayId == displayId
        ) {
            return true
        }
        val dm = service.getSystemService(android.hardware.display.DisplayManager::class.java)
        val display = dm?.getDisplay(displayId) ?: return false
        val displayCtx = service.createDisplayContext(display)
        val w = OwnWindows.manager(displayCtx) ?: return false
        hide()
        val themedCtx = overlayThemedContext(displayCtx)
        val header = buildHeaderView(themedCtx)
        val lp = WindowManager.LayoutParams(
            dp(200),
            dp(TranslationLogWindowPolicy.HEADER_HEIGHT_DP),
            activeHost.windowType,
            windowFlags(TranslationLogWindowKind.HEADER),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            windowAnimations = 0
        }
        val placement = OverlayPlacement.Placed { env, p -> placeHeader(p, env) }
        if (!activeHost.addOverlayWindow(header, w, lp, displayId, placement)) {
            hide()
            return false
        }
        headerRoot = header
        headerParams = lp
        host = activeHost
        wm = w
        themed = themedCtx
        windowDisplayId = displayId
        this.displayId = displayId
        updateCollapseButton()
        return true
    }

    private fun windowFlags(kind: TranslationLogWindowKind): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (!TranslationLogWindowPolicy.isTouchable(kind)) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return flags
    }

    private fun layoutNow(): TranslationLogLayout? {
        if (envWidth <= 0 || envHeight <= 0) return null
        return TranslationLogWindowPolicy.layout(
            area, envWidth, envHeight, density, collapsed, dp(200), dp(120),
        )
    }

    private fun placeHeader(p: WindowManager.LayoutParams, env: OverlayEnvironment) {
        val w = env.geometry.width
        val h = env.geometry.height
        if (w <= 0 || h <= 0) return
        envWidth = w
        envHeight = h
        val layout = TranslationLogWindowPolicy.layout(
            area, w, h, density, collapsed, dp(200), dp(120),
        )
        applyRect(p, layout.header)
        headerRect = layout.header.toAndroidRect()
        if (layout.body == null) bodyRect = null
    }

    private fun placeBody(p: WindowManager.LayoutParams, env: OverlayEnvironment) {
        val w = env.geometry.width
        val h = env.geometry.height
        if (w <= 0 || h <= 0) return
        envWidth = w
        envHeight = h
        val layout = TranslationLogWindowPolicy.layout(
            area, w, h, density, collapsed, dp(200), dp(120),
        )
        headerRect = layout.header.toAndroidRect()
        val body = layout.body
        if (body != null) {
            applyRect(p, body)
            bodyRect = body.toAndroidRect()
        } else {
            bodyRect = null
        }
    }

    private fun applyRect(p: WindowManager.LayoutParams, r: TranslationLogRect) {
        p.gravity = Gravity.TOP or Gravity.START
        p.x = r.left
        p.y = r.top
        p.width = r.width
        p.height = r.height
    }

    private fun applyWindowGeometry() {
        val layout = layoutNow() ?: return
        headerRect = layout.header.toAndroidRect()
        headerParams?.let { p ->
            applyRect(p, layout.header)
            try { wm?.updateViewLayout(headerRoot, p) } catch (_: Exception) {}
        }
        val body = layout.body
        val bp = bodyParams
        if (body != null && bp != null && bodyRoot != null) {
            bodyRect = body.toAndroidRect()
            applyRect(bp, body)
            try { wm?.updateViewLayout(bodyRoot, bp) } catch (_: Exception) {}
        } else {
            bodyRect = null
        }
    }

    private fun ensureBodyState() {
        if (collapsed) {
            removeBodyWindow()
            return
        }
        if (bodyRoot?.isAttachedToWindow == true && bodyParams != null) return
        val h = host ?: return
        val w = wm ?: return
        val themedCtx = themed ?: return
        val body = buildBodyView(themedCtx)
        val lp = WindowManager.LayoutParams(
            dp(200),
            dp(120),
            h.windowType,
            windowFlags(TranslationLogWindowKind.BODY),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            windowAnimations = 0
        }
        val placement = OverlayPlacement.Placed { env, p -> placeBody(p, env) }
        if (!h.addOverlayWindow(body, w, lp, windowDisplayId, placement)) {
            entriesBox = null
            bodyScroll = null
            return
        }
        bodyRoot = body
        bodyParams = lp
        shownSignature = null
    }

    private fun removeBodyWindow() {
        val h = host
        val b = bodyRoot
        if (h != null && b != null) {
            try { h.removeOverlayWindow(b) } catch (_: Exception) {}
        }
        bodyRoot = null
        bodyParams = null
        entriesBox = null
        bodyScroll = null
        bodyRect = null
        shownSignature = null
    }

    private fun panelBackground(themed: Context): GradientDrawable {
        val surface = themed.themeColor(R.attr.ptSurface)
        val accent = themed.themeColor(R.attr.ptAccent)
        return GradientDrawable().apply {
            setColor(Color.argb(242, Color.red(surface), Color.green(surface), Color.blue(surface)))
            setStroke(dp(2), accent)
            cornerRadius = dp(12).toFloat()
        }
    }

    private fun buildHeaderView(themed: Context): LinearLayout {
        val textColor = themed.themeColor(R.attr.ptText)
        val muted = themed.themeColor(R.attr.ptTextMuted)
        val root = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = panelBackground(themed)
            elevation = dp(8).toFloat()
            clipToOutline = true
        }
        val title = TextView(themed).apply {
            text = themed.getString(R.string.translation_log_title)
            setTextColor(themed.themeColor(R.attr.ptAccent))
            textSize = 13f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        root.addView(title)
        val collapse = headerButton(
            themed,
            themed.getString(
                if (collapsed) R.string.translation_log_expand else R.string.translation_log_collapse
            ),
            textColor,
        ) {
            toggleCollapsed()
        }
        root.addView(collapse)
        root.addView(headerButton(themed, themed.getString(R.string.translation_log_edit), textColor) {
            onEditRequested()
        })
        root.addView(headerButton(themed, themed.getString(R.string.translation_log_clear), textColor) {
            shownSignature = null
            onClear()
        })
        root.addView(headerButton(themed, themed.getString(R.string.translation_log_stop), muted) {
            onStop()
        })
        attachDragHandler(root)
        headerTitle = title
        collapseButton = collapse
        return root
    }

    private fun buildBodyView(themed: Context): ScrollView {
        val scroll = ScrollView(themed).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            background = panelBackground(themed)
            elevation = dp(8).toFloat()
            clipToOutline = true
            setPadding(dp(12), dp(8), dp(12), dp(10))
        }
        val entries = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        scroll.addView(entries)
        entriesBox = entries
        bodyScroll = scroll
        return scroll
    }

    private fun headerButton(themed: Context, label: String, color: Int, onClick: () -> Unit): TextView =
        TextView(themed).apply {
            text = label
            setTextColor(color)
            textSize = 11.5f
            gravity = Gravity.CENTER
            setPadding(dp(7), dp(6), dp(7), dp(6))
            isClickable = true
            isFocusable = false
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener { onClick() }
        }

    private fun updateCollapseButton() {
        collapseButton?.text = service.getString(
            if (collapsed) R.string.translation_log_expand else R.string.translation_log_collapse
        )
    }

    private fun toggleCollapsed() {
        val next = !collapsed
        collapsed = next
        Prefs(service).translationLogCollapsed = next
        updateCollapseButton()
        if (headerRoot == null) return
        if (next) {
            removeBodyWindow()
            applyWindowGeometry()
        } else {
            ensureBodyState()
            applyWindowGeometry()
            render(lastEntries, lastSessionActive)
        }
    }

    private fun attachDragHandler(view: View) {
        val touchSlop = ViewConfiguration.get(service).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startArea: TranslationLogArea? = null
        var dragging = false
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startArea = area
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val start = startArea
                    if (start != null && envWidth > 0 && envHeight > 0) {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        if (!dragging && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                            dragging = true
                        }
                        if (dragging) {
                            val w = start.right - start.left
                            val h = start.bottom - start.top
                            val nl = (start.left + dx / envWidth).coerceIn(0f, (1f - w).coerceAtLeast(0f))
                            val nt = (start.top + dy / envHeight).coerceIn(0f, (1f - h).coerceAtLeast(0f))
                            area = TranslationLogArea(nl, nt, nl + w, nt + h).clamped()
                            applyWindowGeometry()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val moved = dragging
                    dragging = false
                    startArea = null
                    if (moved) Prefs(service).translationLogArea = area
                    true
                }
                else -> false
            }
        }
    }

    private fun render(entries: List<TranslationLogEntry>, sessionActive: Boolean) {
        headerTitle?.text = if (sessionActive) {
            service.getString(R.string.translation_log_title_active)
        } else {
            service.getString(R.string.translation_log_title)
        }
        val box = entriesBox ?: return
        val signature: List<Any?> = entries.map { listOf(it.id, it.translation, it.failed) }
        if (signature == shownSignature) return
        shownSignature = signature
        box.removeAllViews()
        if (entries.isEmpty()) {
            box.addView(TextView(box.context).apply {
                text = box.context.getString(R.string.translation_log_empty)
                setTextColor(box.context.themeColor(R.attr.ptTextMuted))
                textSize = 12.5f
                setPadding(0, dp(8), 0, dp(4))
            })
        } else {
            val srcColor = box.context.themeColor(R.attr.ptText)
            val muted = box.context.themeColor(R.attr.ptTextMuted)
            val accent = box.context.themeColor(R.attr.ptAccent)
            val danger = box.context.themeColor(R.attr.ptDanger)
            val pending = box.context.getString(R.string.translation_log_pending)
            val failed = box.context.getString(R.string.translation_log_failed)
            entries.forEach { e ->
                val row = LinearLayout(box.context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(4), 0, dp(6))
                }
                row.addView(TextView(box.context).apply {
                    text = TranslationLogPolicy.normalize(e.source)
                    setTextColor(srcColor)
                    textSize = 13f
                    setLineSpacing(dp(1).toFloat(), 1.05f)
                })
                row.addView(TextView(box.context).apply {
                    text = when {
                        e.failed -> failed
                        e.translation == null -> pending
                        else -> TranslationLogPolicy.normalize(e.translation)
                    }
                    setTextColor(
                        when {
                            e.failed -> danger
                            e.pending -> muted
                            else -> accent
                        }
                    )
                    textSize = 13f
                    setLineSpacing(dp(1).toFloat(), 1.05f)
                })
                box.addView(row)
            }
        }
        bodyScroll?.post { bodyScroll?.fullScroll(View.FOCUS_DOWN) }
    }

    // ── Area editor ──────────────────────────────────────────────────────

    /** Opens the drag/resize editor over the game display. The log windows are
     *  hidden while editing; [onFinished] runs when the editor closes. */
    fun openEditor(displayId: Int, onFinished: () -> Unit): Boolean {
        if (editing) return false
        val h = CaptureBackendResolver.active().overlayHost ?: return false
        val dm = service.getSystemService(android.hardware.display.DisplayManager::class.java)
        val display = dm?.getDisplay(displayId) ?: return false
        val displayCtx = service.createDisplayContext(display)
        val w = OwnWindows.manager(displayCtx) ?: return false
        val themed = overlayThemedContext(displayCtx)
        editorDisplayId = displayId
        val cur = Prefs(service).translationLogArea
        val drag = RegionDragView(displayCtx).apply {
            setRegion(cur.top, cur.bottom, cur.left, cur.right)
        }
        val dragParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            h.windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        if (!h.addOverlayWindow(drag, w, dragParams, displayId, OverlayPlacement.CaptureSpace)) return false
        editorDrag = drag
        editing = true

        fun close(restoreLog: Boolean) {
            val hostNow = CaptureBackendResolver.active().overlayHost ?: h
            editorBar?.let { try { hostNow.removeOverlayWindow(it) } catch (_: Exception) {} }
            editorLabel?.let { try { hostNow.removeOverlayWindow(it) } catch (_: Exception) {} }
            editorDrag?.let { try { hostNow.removeOverlayWindow(it) } catch (_: Exception) {} }
            editorBar = null; editorLabel = null; editorDrag = null
            editing = false
            editorDisplayId = -1
            if (restoreLog) onAreaChanged()
            onFinished()
        }

        val bar = RegionEditorControls.bar(
            displayCtx, themed,
            onCancel = { close(restoreLog = true) },
            onClear = {
                Prefs(service).resetTranslationLogArea()
                close(restoreLog = true)
            },
            onConfirm = {
                val dv = editorDrag
                if (dv != null) {
                    Prefs(service).translationLogArea = TranslationLogArea(
                        dv.leftFraction, dv.topFraction, dv.rightFraction, dv.bottomFraction,
                    )
                }
                close(restoreLog = true)
            },
        )
        val label = RegionEditorControls.pill(
            displayCtx, themed, R.string.region_overlay_translation_log_instruction,
        )
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        bar.measure(unspecified, unspecified)
        label.measure(unspecified, unspecified)
        val barW = bar.measuredWidth; val barH = bar.measuredHeight
        val labelW = label.measuredWidth; val labelH = label.measuredHeight

        val barParams = WindowManager.LayoutParams(
            barW, barH, h.windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        val labelParams = WindowManager.LayoutParams(
            labelW, labelH, h.windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        val barPlacement = OverlayPlacement.Placed { env, p ->
            p.gravity = Gravity.TOP or Gravity.START
            p.width = barW; p.height = barH
            p.x = ((env.geometry.width - barW) / 2).coerceAtLeast(0)
            p.y = (env.geometry.height - barH - dp(72)).coerceAtLeast(0)
        }
        val labelPlacement = OverlayPlacement.Placed { env, p ->
            p.gravity = Gravity.TOP or Gravity.START
            p.width = labelW; p.height = labelH
            p.x = ((env.geometry.width - labelW) / 2).coerceAtLeast(0)
            p.y = dp(48)
        }
        if (!h.addOverlayWindow(bar, w, barParams, displayId, barPlacement)) {
            close(restoreLog = true)
            return false
        }
        if (!h.addOverlayWindow(label, w, labelParams, displayId, labelPlacement)) {
            close(restoreLog = true)
            return false
        }
        editorBar = bar
        editorLabel = label
        drag.onDragStart = {
            bar.visibility = View.INVISIBLE
            label.visibility = View.INVISIBLE
        }
        drag.onDragEnd = {
            bar.visibility = View.VISIBLE
            label.visibility = View.VISIBLE
        }
        // Hide the log windows while editing so they don't sit under the box.
        hide()
        return true
    }

    fun onConfigurationChanged() {
        if (editing) return
        val h = host ?: return
        try { h.invalidateLayout(displayId) } catch (_: Exception) {}
        onAreaChanged()
    }

    private fun dp(v: Int): Int = (v * density).toInt()

    private fun TranslationLogRect.toAndroidRect(): Rect =
        Rect(left, top, right, bottom)
}

/**
 * Glue between the capture pipeline and the log: gates detected lines, fills
 * in translations off the capture hot path through the existing translation
 * waterfall, and drives [TranslationLogOverlay].
 */
internal class TranslationLogController(private val service: CaptureService) {
    private val book = TranslationLogBook()
    private val overlay = TranslationLogOverlay(
        service,
        onClear = { book.clear(); refresh(show = true) },
        onStop = { stopSession() },
        onEditRequested = { editArea(service.primaryGameDisplayId()) },
    )
    private val translateGate = Semaphore(2)

    /** User pressed Stop: log stays silent until the next scan session or
     *  until the pref is toggled back on. */
    private var stopped = false
    private var displayId: Int = android.view.Display.DEFAULT_DISPLAY
    private var sessionActive = false
    private val translationJobs = mutableListOf<kotlinx.coroutines.Job>()

    fun onSessionStarted(displayId: Int) {
        val prefs = Prefs(service)
        if (!prefs.translationLogEnabled) return
        this.displayId = displayId
        stopped = false
        sessionActive = true
        // A new auto-scan session starts clean: drop the previous session's
        // lines and cancel its pending translations so stale text never
        // lingers or blocks a recurring line from being logged again.
        resetSessionLog()
        refresh(show = true)
    }

    fun onSessionStopped() {
        sessionActive = false
        if (stopped || !Prefs(service).translationLogEnabled) return
        // Keep the last entries visible as a finished-session readout, marked
        // non-live by the title; the next session start clears them.
        overlay.updateEntries(displayId, book.snapshot(), sessionActive = false)
    }

    fun onPrefChanged() {
        val prefs = Prefs(service)
        if (!prefs.translationLogEnabled) {
            stopped = false
            sessionActive = false
            resetSessionLog()
            overlay.hide()
            return
        }
        stopped = false
        displayId = service.primaryGameDisplayId()
        // Only a real running auto session may claim the live title; toggling
        // the pref on in settings is not itself a scan session.
        sessionActive = service.isLive
        refresh(show = true)
    }

    fun onAreaChanged() = overlay.onAreaChanged()

    /** Re-add the log windows above a newly added touch-region window. The
     *  windows are rebuilt as fresh views (never the same view re-added) so
     *  the window-churn gate stays safe, and only when already showing. */
    fun raiseIfShown() {
        if (!overlay.isShowing) return
        val prefs = Prefs(service)
        if (!prefs.translationLogEnabled || stopped) return
        overlay.hide()
        overlay.show(displayId, book.snapshot(), sessionActive)
    }

    fun refresh(show: Boolean = true) {
        val prefs = Prefs(service)
        if (!prefs.translationLogEnabled || stopped) {
            overlay.hide()
            return
        }
        if (show) overlay.show(displayId, book.snapshot(), sessionActive)
        else overlay.updateEntries(displayId, book.snapshot(), sessionActive)
    }

    /** Feed OCR groups from an auto scan session. Never touches the capture
     *  hot path: noise/dedupe gating is synchronous, translation runs in
     *  background jobs. Manual one-shots outside an auto session are ignored. */
    fun onGroupsScanned(displayId: Int, groups: List<com.huabi.lens.OcrManager.OcrGroup>, srcId: com.huabi.lens.language.SourceLangId) {
        val prefs = Prefs(service)
        if (!prefs.translationLogEnabled || stopped || !sessionActive) return
        if (groups.isEmpty()) return
        this.displayId = displayId
        var added = false
        for (g in groups) {
            val entry = book.addDetected(g.text) ?: continue
            added = true
            launchTranslation(entry, srcId)
        }
        if (added) refresh(show = true) else overlay.updateEntries(displayId, book.snapshot(), sessionActive)
    }

    private fun finishTranslation(entry: TranslationLogEntry, translation: String?, failed: Boolean) {
        // Skip failed or blank results and translations that add nothing over
        // the source (verbatim names, same-language pass-through): those are
        // untranslated noise, not useful log pairs.
        val clean = if (failed) null else translation?.trim()?.takeIf { it.isNotEmpty() }
        if (clean == null || TranslationLogPolicy.isRedundantTranslation(entry.source, clean)) {
            book.discard(entry.id)
        } else {
            book.complete(entry.id, clean, failed = false)
        }
    }

    private fun launchTranslation(entry: TranslationLogEntry, srcId: com.huabi.lens.language.SourceLangId) {
        // Cached translation serves immediately (same offline pipeline, no
        // backend call). Otherwise translate asynchronously, at most two at a
        // time; failures are dropped so no stale pending row remains.
        val cached = try { service.getCachedTranslation(entry.source) } catch (_: Exception) { null }
        if (cached != null && cached.text.isNotBlank()) {
            finishTranslation(entry, cached.text, failed = false)
            return
        }
        val job = service.serviceScope.launch {
            try {
                translateGate.withPermit {
                    val result = service.translateGroupsSeparately(listOf(entry.source), srcId)
                    val text = result.firstOrNull()?.text
                    finishTranslation(entry, text, failed = text.isNullOrBlank())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                book.discard(entry.id)
            }
            refresh(show = true)
        }
        translationJobs.removeAll { !it.isActive }
        translationJobs.add(job)
    }

    private fun resetSessionLog() {
        translationJobs.forEach { it.cancel() }
        translationJobs.clear()
        book.clear()
    }

    fun ocrRects(displayId: Int): List<Rect> = overlay.ocrRects(displayId)

    fun editArea(displayId: Int): Boolean {
        val wasActive = sessionActive && !stopped && Prefs(service).translationLogEnabled
        val started = overlay.openEditor(displayId) {
            service.onTranslationLogEditorFinished()
            refresh(show = wasActive)
        }
        if (started) service.onTranslationLogEditorStarted()
        return started
    }

    private fun stopSession() {
        stopped = true
        sessionActive = false
        overlay.hide()
    }

    fun hide() {
        overlay.hide()
    }

    fun destroy() {
        resetSessionLog()
        overlay.hide()
    }
}
