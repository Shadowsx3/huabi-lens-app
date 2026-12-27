package com.huabi.lens.capture

import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.huabi.lens.CaptureService
import com.huabi.lens.overlay.OverlayPlacement
import com.huabi.lens.overlay.OwnWindows
import com.huabi.lens.overlayThemedContext
import com.huabi.lens.ui.RegionDragView
import com.huabi.lens.ui.RegionEditorControls

/**
 * Full-screen drag/resize editor for a display-fraction rectangle over the
 * game display, opened from the Auto touch-region settings. Reuses the
 * existing [RegionDragView] box and [RegionEditorControls] chrome, hosted on
 * the active backend's overlay host so clean captures blank it. Main-thread
 * only.
 */
internal class OverlayAreaEditor(private val service: CaptureService) {
    private var drag: RegionDragView? = null
    private var bar: View? = null
    private var label: View? = null
    private var editing = false

    val isEditing: Boolean get() = editing

    fun open(
        displayId: Int,
        initial: TouchRegion,
        instructionRes: Int,
        onConfirmed: (TouchRegion) -> Unit,
        onReset: () -> Unit,
        onCancelled: () -> Unit,
    ): Boolean {
        if (editing) return false
        val host = CaptureBackendResolver.active().overlayHost ?: return false
        val dm = service.getSystemService(android.hardware.display.DisplayManager::class.java)
        val display = dm?.getDisplay(displayId) ?: return false
        val displayCtx = service.createDisplayContext(display)
        val wm = OwnWindows.manager(displayCtx) ?: return false
        val themed = overlayThemedContext(displayCtx)
        val dp = displayCtx.resources.displayMetrics.density

        val dragView = RegionDragView(displayCtx).apply {
            setRegion(initial.top, initial.bottom, initial.left, initial.right)
        }
        val dragParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            host.windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        if (!host.addOverlayWindow(dragView, wm, dragParams, displayId, OverlayPlacement.CaptureSpace)) {
            return false
        }
        drag = dragView
        editing = true
        service.onOverlayAreaEditorStarted()

        fun close() {
            val h = CaptureBackendResolver.active().overlayHost ?: host
            bar?.let { try { h.removeOverlayWindow(it) } catch (_: Exception) {} }
            label?.let { try { h.removeOverlayWindow(it) } catch (_: Exception) {} }
            drag?.let { try { h.removeOverlayWindow(it) } catch (_: Exception) {} }
            bar = null; label = null; drag = null
            editing = false
            service.onOverlayAreaEditorFinished()
        }

        val actionBar = RegionEditorControls.bar(
            displayCtx, themed,
            onCancel = {
                close()
                onCancelled()
            },
            onClear = {
                close()
                onReset()
            },
            onConfirm = {
                val dv = drag
                val region = if (dv != null) {
                    TouchRegion(dv.leftFraction, dv.topFraction, dv.rightFraction, dv.bottomFraction).clamped()
                } else {
                    initial
                }
                close()
                onConfirmed(region)
            },
        )
        val pill = RegionEditorControls.pill(displayCtx, themed, instructionRes)
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        actionBar.measure(unspecified, unspecified)
        pill.measure(unspecified, unspecified)
        val barW = actionBar.measuredWidth
        val barH = actionBar.measuredHeight
        val pillW = pill.measuredWidth
        val pillH = pill.measuredHeight

        val barParams = WindowManager.LayoutParams(
            barW, barH, host.windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        val pillParams = WindowManager.LayoutParams(
            pillW, pillH, host.windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        val barPlacement = OverlayPlacement.Placed { env, p ->
            p.gravity = Gravity.TOP or Gravity.START
            p.width = barW; p.height = barH
            p.x = ((env.geometry.width - barW) / 2).coerceAtLeast(0)
            p.y = (env.geometry.height - barH - (72 * dp).toInt()).coerceAtLeast(0)
        }
        val pillPlacement = OverlayPlacement.Placed { env, p ->
            p.gravity = Gravity.TOP or Gravity.START
            p.width = pillW; p.height = pillH
            p.x = ((env.geometry.width - pillW) / 2).coerceAtLeast(0)
            p.y = (48 * dp).toInt()
        }
        if (!host.addOverlayWindow(actionBar, wm, barParams, displayId, barPlacement)) {
            close()
            onCancelled()
            return false
        }
        bar = actionBar
        if (!host.addOverlayWindow(pill, wm, pillParams, displayId, pillPlacement)) {
            close()
            onCancelled()
            return false
        }
        label = pill
        dragView.onDragStart = {
            actionBar.visibility = View.INVISIBLE
            pill.visibility = View.INVISIBLE
        }
        dragView.onDragEnd = {
            actionBar.visibility = View.VISIBLE
            pill.visibility = View.VISIBLE
        }
        return true
    }
}
