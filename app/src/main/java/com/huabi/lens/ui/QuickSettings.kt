package com.huabi.lens.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import com.huabi.lens.R

/**
 * One row of the floating controls' quick settings. The panel behind the
 * quick menu's gear ([FloatingIconMenu]) and the detached window's Settings
 * popover list the same rows from the same models, which
 * [com.huabi.lens.OverlayUiController] builds once for both, so a row
 * reads and acts the same wherever it is shown.
 *
 * A row with a [value] shows it at its end, and setting [value] updates the
 * row on show (the Overlays row cycling, MangaOCR flipping) with no rebuild.
 * A row without one is a link with [icon] at its end.
 */
class QuickSetting(
    val id: Id,
    val title: CharSequence,
    value: CharSequence? = null,
    @DrawableRes val icon: Int? = null,
    private val onClick: (QuickSetting) -> Unit,
) {
    enum class Id { LANGUAGE, OCR, MANGA_OCR, OVERLAYS, MATCH_GAME_STYLE, OPEN_APP, DETACH }

    var value: CharSequence? = value
        set(v) {
            field = v
            valueView?.text = v
        }

    /** The row's value text while a host shows it ([QuickSettingsRows]). */
    internal var valueView: TextView? = null

    /** What a tap on the row does. */
    fun click() = onClick(this)
}

/** The quick settings' rows as views: one implementation for both hosts. */
object QuickSettingsRows {

    /** The height of one row. */
    const val CELL_HEIGHT_DP = 52

    private const val ROW_H_PAD_DP = 10
    private const val ROW_GAP_DP = 6

    /**
     * Fills [container] with [rows] as retro Huabi console rows: a soft-panel
     * face with a 2dp ink outline, hard offset shadow and pressed sink, a
     * bold ink title, and either a bright yellow value chip at the end (a
     * value row, chevron hidden) or the link icon tinted [iconTint]. Rows are
     * [CELL_HEIGHT_DP] tall with a [ROW_GAP_DP] gap, so three rows fill the
     * quick menu's expanded panel and any further rows scroll.
     *
     * Built in code rather than inflated from `settings_row_value` /
     * `settings_row_link`: those layouts are shared with the full Settings
     * screens and keep their own Material styling. The ids
     * (`tvRowTitle`, `tvRowValue`, `ivRowIcon`, `ivRowChevron`) and the
     * `quickSettingRow` tag are the same, so hosts and tests find them as
     * before.
     */
    fun populate(container: LinearLayout, rows: List<QuickSetting>, iconTint: Int) {
        val ctx = container.context
        val dp = ctx.resources.displayMetrics.density
        val retro = floatingMenuRetroStyle(ctx)
        val ink = RetroPopupUi.argb(retro.ink)
        val shadow = RetroPopupUi.argb(retro.hardShadow)
        val inkText = RetroPopupUi.argb(retro.text)
        val panelSoft = RetroPopupUi.argb(retro.panelSoft)
        val titleYellow = RetroPopupUi.argb(retro.titleYellow)
        val titleInk = RetroPopupUi.argb(retro.titleInk)
        val rowShadow = (2 * dp).toInt()
        val hPad = (ROW_H_PAD_DP * dp).toInt()
        container.removeAllViews()
        rows.forEachIndexed { i, setting ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                // Leave room for the hard shadow on the end/bottom edge.
                setPaddingRelative(hPad, 0, hPad + rowShadow, rowShadow)
                background = RetroSurfaceDrawable(
                    fillColor = panelSoft,
                    inkColor = ink,
                    shadowColor = shadow,
                    radiusPx = 10 * dp,
                    shadowPx = rowShadow.toFloat(),
                    strokePx = 1.5f * dp,
                    pressedSink = true,
                )
                isClickable = true
                isFocusable = true
                setTag(R.id.quickSettingRow, setting.id)
                setOnClickListener { setting.click() }
            }
            val title = TextView(ctx).apply {
                id = R.id.tvRowTitle
                text = setting.title
                setTextColor(inkText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = (HuabiFonts.typeface(ctx, bold=true) ?: Typeface.create("sans-serif-medium", Typeface.BOLD))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                includeFontPadding = false
            }
            row.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (setting.icon == null) {
                val value = TextView(ctx).apply {
                    id = R.id.tvRowValue
                    text = setting.value
                    setTextColor(titleInk)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = (HuabiFonts.typeface(ctx, bold=true) ?: Typeface.create("sans-serif-medium", Typeface.BOLD))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setPadding((8 * dp).toInt(), (3 * dp).toInt(), (8 * dp).toInt(), (3 * dp).toInt())
                    background = RetroPopupUi.outlined(ctx, titleYellow, ink, radiusDp = 8f, strokeDp = 1.5f)
                    maxWidth = (104 * dp).toInt()
                }
                setting.valueView = value
                row.addView(value, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = (6 * dp).toInt() })
                // Value rows do not drill down; the chevron stays hidden.
                val chevron = ImageView(ctx).apply {
                    id = R.id.ivRowChevron
                    setImageResource(R.drawable.ic_chevron_right)
                    visibility = View.GONE
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                row.addView(chevron, LinearLayout.LayoutParams((16 * dp).toInt(), (16 * dp).toInt()))
            } else {
                val icon = ImageView(ctx).apply {
                    id = R.id.ivRowIcon
                    setImageResource(setting.icon)
                    imageTintList = ColorStateList.valueOf(iconTint)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                row.addView(icon, LinearLayout.LayoutParams((18 * dp).toInt(), (18 * dp).toInt()).apply {
                    marginStart = (6 * dp).toInt()
                })
            }
            container.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, (CELL_HEIGHT_DP * dp).toInt()
                ).apply {
                    if (i > 0) topMargin = (ROW_GAP_DP * dp).toInt()
                },
            )
        }
    }
}
