package com.huabi.lens.ui

import android.content.Context
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.res.ResourcesCompat
import com.huabi.lens.R

/**
 * Bundled friendly round typefaces:
 *  - Zen Maru Gothic (regular + bold) for the Japanese interface and readings;
 *  - LXGW WenKai (regular) for Simplified and Traditional Chinese.
 *
 * Both are SIL Open Font License 1.1 fonts; the licence texts ship in
 * assets/fonts. Compose uses [japanese] / [chinese] through the theme
 * Typography, while XML/legacy views and code-drawn popup text use
 * [typeface] / [typefaceForLanguage].
 */
object HuabiFonts {
    val japanese: FontFamily = FontFamily(
        Font(R.font.zen_maru_gothic_regular, FontWeight.Normal),
        Font(R.font.zen_maru_gothic_bold, FontWeight.Bold),
    )

    val chinese: FontFamily = FontFamily(
        Font(R.font.lxgw_wenkai_regular, FontWeight.Normal),
    )

    fun familyForLanguageTag(tag: String?): FontFamily =
        if (tag != null && (tag.startsWith("zh", ignoreCase = true) || tag.equals("cmn", true))) {
            chinese
        } else {
            japanese
        }

    /** Compose family for the current app/device locale: Chinese locales get
     *  LXGW WenKai, all others (English, Spanish, Japanese, etc.) Zen Maru. */
    @Composable
    fun forCurrentLocale(): FontFamily {
        val locales = LocalConfiguration.current.locales
        val lang = if (locales.isEmpty) "" else locales[0].language
        return familyForLanguageTag(lang)
    }

    /** Programme-drawn View text (popups, overlay pills, drawer rows):
     *  Zen Maru Gothic regular or bold, falling back to the system face only
     *  if the bundled resource cannot be loaded. */
    fun typeface(context: Context, bold: Boolean = false): Typeface? =
        runCatching {
            ResourcesCompat.getFont(
                context,
                if (bold) R.font.zen_maru_gothic_bold else R.font.zen_maru_gothic_regular,
            )
        }.getOrNull()

    /** Chinese text in Views/WebViews when the language is known: LXGW WenKai. */
    fun chineseTypeface(context: Context): Typeface? =
        runCatching { ResourcesCompat.getFont(context, R.font.lxgw_wenkai_regular) }.getOrNull()

    fun typefaceForLanguage(context: Context, lang: String?, bold: Boolean = false): Typeface? =
        if (lang != null && (lang.startsWith("zh", ignoreCase = true) || lang.equals("cmn", true))) {
            chineseTypeface(context)
        } else {
            typeface(context, bold)
        }
}
