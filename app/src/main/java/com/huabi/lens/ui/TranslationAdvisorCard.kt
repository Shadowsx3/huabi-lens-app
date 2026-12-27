package com.huabi.lens.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.AdvisorAction
import com.huabi.lens.language.AdvisorModel
import com.huabi.lens.language.ModelAdvisor
import com.huabi.lens.language.Recommendation
import com.huabi.lens.themeColor

/**
 * Compact "Recommended for you" card for the XML [TranslationServicesActivity].
 *
 * It is inserted programmatically right after the OFFLINE TRANSLATIONS group
 * header (above the existing offline card), so the existing rows and download
 * flows are untouched. Styling mirrors the neighbouring MaterialCardView rows
 * using the same `?attr/pt*` theme tokens.
 *
 * Every button routes to an existing install/enable flow supplied by
 * [Actions]; nothing downloads automatically, and rows that are already in use
 * (or the built-in ML Kit fallback) show a status tag instead of a button.
 */
class TranslationAdvisorCard(
    private val ctx: Context,
    private val root: View,
    private val prefs: Prefs,
    private val actions: Actions,
) {
    interface Actions {
        fun installBergamot()
        fun enableBergamot()
        fun installGemmaE2b()
        fun enableGemmaE2b()
        fun installHyMt3()
        fun enableHyMt3()
        fun installQwen35()
        fun enableQwen35()
    }

    private var card: MaterialCardView? = null
    private var subtitleView: TextView? = null
    private var rowsContainer: LinearLayout? = null

    /** Recompute the recommendations and re-render the card in place. Safe to
     *  call repeatedly (bind, resume, pref changes, after downloads). */
    fun refresh() {
        if (!ensureAttached()) return
        val input = runCatching { collectAdvisorInput(ctx, prefs) }.getOrNull() ?: return
        val all = runCatching {
            ModelAdvisor.recommend(input).translation
        }.getOrDefault(emptyList())
        // Keep the card compact: best picks + the built-in ML Kit fallback note.
        val primary = all
            .filter { it.model != AdvisorModel.ML_KIT_TRANSLATION }
            .take(MAX_PRIMARY_ROWS)
        val fallback = all.firstOrNull { it.model == AdvisorModel.ML_KIT_TRANSLATION }
        render(primary + listOfNotNull(fallback))
    }

    private fun ensureAttached(): Boolean {
        if (card != null) return true
        val header = root.findViewById<View>(R.id.headerOfflineTranslations) ?: return false
        val parent = header.parent as? LinearLayout ?: return false
        val index = parent.indexOfChild(header)
        if (index < 0) return false
        val built = buildCard()
        parent.addView(
            built,
            index + 1,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            },
        )
        card = built
        return true
    }

    private fun buildCard(): MaterialCardView {
        val built = MaterialCardView(ctx).apply {
            setCardBackgroundColor(ColorStateList.valueOf(ctx.themeColor(R.attr.ptCard)))
            radius = ctx.resources.getDimension(R.dimen.pt_radius)
            strokeColor = ctx.themeColor(R.attr.ptDivider)
            strokeWidth = dp(1)
            cardElevation = 0f
            setContentPadding(dp(16), dp(12), dp(16), dp(8))
        }
        val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(ctx).apply {
            text = ctx.getString(R.string.advisor_title)
            setTextColor(ctx.themeColor(R.attr.ptText))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val subtitle = TextView(ctx).apply {
            setTextColor(ctx.themeColor(R.attr.ptTextMuted))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        val rows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        column.addView(title)
        column.addView(
            subtitle,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(2) },
        )
        column.addView(
            rows,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) },
        )
        built.addView(column)
        subtitleView = subtitle
        rowsContainer = rows
        return built
    }

    private fun render(recs: List<Recommendation>) {
        subtitleView?.text = ctx.getString(
            R.string.advisor_subtitle_translation,
            prefs.sourceLangId.displayName(),
            advisorTargetLanguageName(prefs.targetLang),
        )
        val rows = rowsContainer ?: return
        rows.removeAllViews()
        rows.isVisible = recs.isNotEmpty()
        recs.forEachIndexed { index, rec ->
            if (index > 0) rows.addView(divider())
            rows.addView(buildRow(rec))
        }
    }

    private fun buildRow(rec: Recommendation): View {
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val name = TextView(ctx).apply {
            text = ctx.getString(advisorModelNameRes(rec.model))
            setTextColor(ctx.themeColor(R.attr.ptText))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
        }
        head.addView(
            name,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )

        val actionLabelRes = advisorActionLabelRes(rec.action)
        if (rec.action != AdvisorAction.NONE && actionLabelRes != null) {
            head.addView(buildActionButton(rec, ctx.getString(actionLabelRes)))
        } else {
            val tagText = ctx.getString(
                if (rec.active) R.string.advisor_tag_in_use else R.string.advisor_tag_builtin,
            )
            head.addView(buildTag(tagText, active = rec.active))
        }
        column.addView(head)

        column.addView(
            TextView(ctx).apply {
                text = ctx.getString(advisorReasonRes(rec.reason))
                setTextColor(ctx.themeColor(R.attr.ptTextMuted))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setLineSpacing(0f, 1.05f)
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(3) },
        )

        formatAdvisorCaution(ctx, rec)?.let { caution ->
            column.addView(
                TextView(ctx).apply {
                    text = caution
                    setTextColor(ctx.themeColor(R.attr.ptTextHint))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setLineSpacing(0f, 1.05f)
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(2) },
            )
        }
        return column
    }

    private fun buildActionButton(rec: Recommendation, label: String): MaterialButton {
        val accent = ctx.themeColor(R.attr.ptAccent)
        return MaterialButton(ctx).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            setTextColor(ctx.themeColor(R.attr.ptAccentOn))
            backgroundTintList = ColorStateList.valueOf(accent)
            cornerRadius = dp(10)
            insetTop = 0
            insetBottom = 0
            insetLeft = 0
            insetRight = 0
            setPadding(dp(12), dp(4), dp(12), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setOnClickListener { onAction(rec.action) }
        }
    }

    private fun buildTag(text: String, active: Boolean): TextView {
        val fill = if (active) {
            ctx.themeColor(R.attr.ptAccentTint)
        } else {
            ctx.themeColor(R.attr.ptDivider)
        }
        val fg = if (active) {
            ctx.themeColor(R.attr.ptAccent)
        } else {
            ctx.themeColor(R.attr.ptTextMuted)
        }
        return TextView(ctx).apply {
            this.text = text.uppercase()
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(7), dp(3), dp(7), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(fill)
            }
        }
    }

    private fun divider(): View = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(1),
        )
        setBackgroundColor(ctx.themeColor(R.attr.ptDivider))
    }

    private fun onAction(action: AdvisorAction) {
        when (action) {
            AdvisorAction.INSTALL_BERGAMOT -> actions.installBergamot()
            AdvisorAction.ENABLE_BERGAMOT -> actions.enableBergamot()
            AdvisorAction.INSTALL_GEMMA_E2B -> actions.installGemmaE2b()
            AdvisorAction.ENABLE_GEMMA_E2B -> actions.enableGemmaE2b()
            AdvisorAction.INSTALL_HY_MT3 -> actions.installHyMt3()
            AdvisorAction.ENABLE_HY_MT3 -> actions.enableHyMt3()
            AdvisorAction.INSTALL_QWEN_35_2B -> actions.installQwen35()
            AdvisorAction.ENABLE_QWEN_35_2B -> actions.enableQwen35()
            else -> Unit
        }
    }

    private fun dp(value: Int): Int =
        (value * ctx.resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        /** Bergamot + the two best LLM picks; the ML Kit fallback note is always appended. */
        const val MAX_PRIMARY_ROWS = 3
    }
}
