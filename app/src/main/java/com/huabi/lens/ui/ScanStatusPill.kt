package com.huabi.lens.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.huabi.lens.R
import com.huabi.lens.themeColor

/**
 * Small floating status chip for the compact tap-to-lookup overlay: tells the
 * reader when a scan is running, when the screen was re-read, and that
 * auto-scan is on. It never takes touches; it fades itself out after a short
 * confirmation. Used only by the compact overlay window.
 */
internal class ScanStatusPill(context: Context) : LinearLayout(context) {

    private val label = TextView(context).apply {
        setTextColor(context.themeColor(R.attr.ptText))
        textSize = 12.5f
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val spinner = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
        isIndeterminate = true
        indeterminateTintList = android.content.res.ColorStateList.valueOf(context.themeColor(R.attr.ptAccent))
        visibility = GONE
    }
    private val density = resources.displayMetrics.density
    private var generation = 0

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = false
        isFocusable = false
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        setPadding(dp(12), dp(7), dp(12), dp(7))
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(context.themeColor(R.attr.ptElevated))
            setStroke(dp(1), context.themeColor(R.attr.ptDivider))
        }
        elevation = dp(4).toFloat()
        alpha = 0f
        visibility = GONE
        spinner.layoutParams = LayoutParams(dp(16), dp(16)).also { it.marginEnd = dp(8) }
        addView(spinner)
        addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    private fun dp(v: Int): Int = (v * density).toInt()

    /** Place the pill just above a bottom inset (gesture/navigation bar) and
     *  any extra reserved controls (the compact Continue playing pill). */
    fun placeAboveBottom(bottomInsetPx: Int, extraPx: Int = 0) {
        val lp = layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val margin = bottomInsetPx + dp(14) + extraPx
        if (lp.bottomMargin != margin) {
            lp.bottomMargin = margin
            layoutParams = lp
        }
    }

    fun show(text: String, busy: Boolean, autoHideMs: Long = 0L) {
        generation++
        val token = generation
        animate().cancel()
        label.text = text
        contentDescription = text
        spinner.visibility = if (busy) VISIBLE else GONE
        visibility = VISIBLE
        animate().alpha(1f).setDuration(140).start()
        if (autoHideMs > 0L) {
            postDelayed({ if (token == generation) hide() }, autoHideMs)
        }
    }

    fun hide() {
        generation++
        animate().cancel()
        if (visibility != VISIBLE) return
        animate().alpha(0f).setDuration(220).withEndAction {
            if (alpha == 0f) visibility = GONE
        }.start()
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        super.onDetachedFromWindow()
    }
}
