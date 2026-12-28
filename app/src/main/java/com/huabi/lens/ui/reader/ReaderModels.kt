package com.huabi.lens.ui.reader

import com.huabi.lens.language.SourceLangId
import com.huabi.lens.reader.BookFormat
import com.huabi.lens.reader.Chapter
import java.util.Locale
import kotlin.math.roundToInt

/** Whether a book is presented as flowing text or as page images. */
enum class ReaderContentKind { TEXT, IMAGE }

/** Where a tap landed on an image page. */
enum class ReaderTapZone { LEFT, CENTER, RIGHT }

/** Reading direction of a page turn. */
enum class PageTurn { PREV, NEXT }

/** Body typeface choice for the text reader. */
enum class ReaderTypeface { SERIF, SANS }

/** Calm reading surface themes for the text reader. */
enum class ReaderPaper { PAPER, SEPIA, DARK, DIM }

/** Image page fitting mode for manga/PDF pages. */
enum class ReaderImageFit { FIT_PAGE, FIT_WIDTH }

/**
 * How PDF pages are laid out: one page at a time with page turns, or a
 * continuous vertical long scroll through every page. Both modes share one
 * saved position (page + fraction within that page), so switching modes or
 * reopening the book resumes exactly where the learner was.
 */
enum class ReaderPdfLayout { PAGED, SCROLL }

/** User-tunable display settings (persisted globally and per book). */
data class ReaderSettings(
    val fontScale: Float = 1.05f,
    val lineHeightScale: Float = 1.65f,
    val typeface: ReaderTypeface = ReaderTypeface.SERIF,
    val paper: ReaderPaper = ReaderPaper.PAPER,
    val furiganaVisible: Boolean = false,
    /** True once the learner explicitly toggled readings; old stored prefs
     *  without this marker migrate to the new off-by-default behavior. */
    val furiganaPreferenceSet: Boolean = false,
    val keepScreenOn: Boolean = true,
    val imageFit: ReaderImageFit = ReaderImageFit.FIT_PAGE,
    /** Optional on-page OCR text layer for image books. Off by default in
     *  global settings; manga (CBZ/ZIP and image folders/books) starts with
     *  it on unless the learner explicitly turns it off. */
    val ocrTextLayerEnabled: Boolean = false,
    /** True once the learner explicitly chose OCR On/Off for this book, so a
     *  stored manga setting that predates the manga-on default is upgraded
     *  while an explicit Off stays Off. */
    val ocrPreferenceSet: Boolean = false,
    /** null follows the document; true forces RTL; false forces LTR. */
    val rtlOverride: Boolean? = null,
    val spreadEnabled: Boolean = false,
    /** LingQ/Satori-style sentence mode (text books). */
    val sentenceModeEnabled: Boolean = false,
    /** Show cached sentence translations under sentences in sentence mode. */
    val sentenceTranslationVisible: Boolean = true,
    /** Tint words by local Known/Learning/Ignored states. */
    val wordColorsEnabled: Boolean = true,
    /** On-device TTS rate (0.5x..2.0x) and Full vs Sentence audio mode. */
    val ttsSpeed: Float = 1.0f,
    val ttsFullMode: Boolean = true,
    /** PDF page-by-page vs continuous long-scroll layout. */
    val pdfLayout: ReaderPdfLayout = ReaderPdfLayout.PAGED,
    /** Per-book language override for lookup, translation, TTS and OCR.
     *  null = Auto: use the book's metadata language when known, else the
     *  app-wide source language. Never stored in global reader settings. */
    val bookLanguage: SourceLangId? = null,
)

/**
 * Initial [ReaderSettings] for one book: explicit per-book settings win; when
 * the book has none yet the global settings apply, except that manga (CBZ/ZIP
 * archives and image books/folders) starts with the on-page OCR scan layer on
 * unless the user explicitly turned it off for this book. Old stored manga
 * settings without the [ReaderSettings.ocrPreferenceSet] marker migrate to on.
 */
object ReaderSettingsDefaults {
    /**
     * True for CBZ/ZIP archives and multi-page image folders, which start
     * with the on-page OCR text layer on. A single imported picture is not
     * manga-like and keeps the off-by-default OCR setting until the learner
     * turns it on in Display.
     */
    fun isMangaLike(format: BookFormat, pageCount: Int): Boolean = when (format) {
        BookFormat.ARCHIVE -> true
        BookFormat.IMAGES -> pageCount > 1
        else -> false
    }

    fun forBook(
        stored: ReaderSettings?,
        global: ReaderSettings,
        isMangaBook: Boolean,
    ): ReaderSettings {
        val base = stored ?: global
        val ocrOn = if (isMangaBook && (stored == null || !base.ocrPreferenceSet)) {
            true
        } else {
            base.ocrTextLayerEnabled
        }
        // Language is a per-book override only: never inherit one from the
        // global settings snapshot.
        return base.copy(
            ocrTextLayerEnabled = ocrOn,
            bookLanguage = stored?.bookLanguage,
        )
    }
}

/**
 * Pure page navigation, progress and layout math shared by the reader screens.
 * Kept free of Android and Compose types so it can be unit tested on the JVM.
 */
object ReaderNav {
    const val MIN_FONT_SCALE = 0.8f
    const val MAX_FONT_SCALE = 1.8f
    const val FONT_STEP = 0.1f
    const val MIN_LINE_HEIGHT = 1.3f
    const val MAX_LINE_HEIGHT = 2.2f
    const val LINE_HEIGHT_STEP = 0.1f
    const val BASE_FONT_SP = 19f
    const val READING_COLUMN_MAX_DP = 680

    /** Text books read as text; PDF, image folders and archives read as pictures. */
    fun contentKindFor(format: BookFormat): ReaderContentKind = when (format) {
        BookFormat.EPUB, BookFormat.TEXT -> ReaderContentKind.TEXT
        BookFormat.PDF, BookFormat.IMAGES, BookFormat.ARCHIVE -> ReaderContentKind.IMAGE
    }

    /** Clamp a zero-based page index into [0, pageCount - 1]. Empty book gives 0. */
    fun clampPage(page: Int, pageCount: Int): Int =
        if (pageCount <= 0) 0 else page.coerceIn(0, pageCount - 1)

    /** Progress as a whole percentage, 1-based so the last page reads 100. */
    fun progressPercent(page: Int, pageCount: Int): Int {
        if (pageCount <= 0) return 0
        val current = clampPage(page, pageCount)
        return (((current + 1) * 100) / pageCount).coerceIn(0, 100)
    }

    /** Progress as a 0..1 fraction, 1-based so the last page is complete. */
    fun progressFraction(page: Int, pageCount: Int): Float {
        if (pageCount <= 0) return 0f
        val current = clampPage(page, pageCount)
        return ((current + 1).toFloat() / pageCount.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * Page reached by a horizontal swipe.
     *
     * [dragRight] is true when the finger moved toward the right edge of the
     * screen (content dragged right). In LTR layouts dragging right goes back a
     * page; in RTL layouts (manga) dragging right advances to the next page.
     */
    fun pageAfterSwipe(
        current: Int,
        pageCount: Int,
        dragRight: Boolean,
        rtl: Boolean,
        step: Int = 1,
    ): Int {
        if (pageCount <= 0) return 0
        val advance = if (rtl) dragRight else !dragRight
        val safeStep = step.coerceAtLeast(1)
        val target = if (advance) current + safeStep else current - safeStep
        return clampPage(target, pageCount)
    }

    /** Which third of the page width a tap landed in. */
    fun tapZone(x: Float, width: Float): ReaderTapZone {
        if (width <= 0f) return ReaderTapZone.CENTER
        val fraction = x / width
        return when {
            fraction < 1f / 3f -> ReaderTapZone.LEFT
            fraction > 2f / 3f -> ReaderTapZone.RIGHT
            else -> ReaderTapZone.CENTER
        }
    }

    /**
     * Page reached by tapping a side third. LTR: right third advances, left
     * third goes back. RTL: left third advances, right third goes back.
     * Center taps return null (reserved for the host).
     */
    fun pageForTapZone(
        zone: ReaderTapZone,
        current: Int,
        pageCount: Int,
        rtl: Boolean,
        step: Int = 1,
    ): Int? {
        val advance = when (zone) {
            ReaderTapZone.LEFT -> rtl
            ReaderTapZone.RIGHT -> !rtl
            ReaderTapZone.CENTER -> return null
        }
        val safeStep = step.coerceAtLeast(1)
        val target = if (advance) current + safeStep else current - safeStep
        return clampPage(target, pageCount)
    }

    /** Page reached by pressing previous/next. */
    fun pageForTurn(current: Int, pageCount: Int, turn: PageTurn, step: Int = 1): Int {
        if (pageCount <= 0) return 0
        val safeStep = step.coerceAtLeast(1)
        val target = when (turn) {
            PageTurn.PREV -> current - safeStep
            PageTurn.NEXT -> current + safeStep
        }
        return clampPage(target, pageCount)
    }

    /** Page step used for a turn: two pages when a spread is active. */
    fun stepForTurn(spreadEnabled: Boolean, isWide: Boolean): Int =
        if (spreadEnabled && isWide) 2 else 1

    /**
     * Page indices of a spread in left-to-right visual order. The current page
     * is the right-hand page in RTL books, so its partner sits to its left. The
     * final unpaired page is returned alone.
     */
    fun spreadVisualOrder(current: Int, pageCount: Int, rtl: Boolean): List<Int> {
        if (pageCount <= 0) return emptyList()
        val cur = clampPage(current, pageCount)
        val next = (cur + 1).takeIf { it < pageCount }
        if (next == null) return listOf(cur)
        return if (rtl) listOf(next, cur) else listOf(cur, next)
    }

    /** True when two pages should be drawn side by side for [current]. */
    fun shouldSpread(
        spreadEnabled: Boolean,
        isWide: Boolean,
        pageCount: Int,
        current: Int,
    ): Boolean {
        if (!spreadEnabled || !isWide || pageCount <= 1) return false
        val cur = clampPage(current, pageCount)
        return cur + 1 < pageCount
    }

    /** Screen-width heuristic for two-page spreads (tablets and landscape phones). */
    fun isWideForSpread(widthDp: Int, heightDp: Int): Boolean =
        widthDp >= 700 || (widthDp >= 600 && widthDp > heightDp)

    /** Effective right-to-left flag: explicit override, else page or book RTL. */
    fun effectiveRtl(override: Boolean?, pageRtl: Boolean, bookRtl: Boolean): Boolean =
        override ?: (pageRtl || bookRtl)

    /** Step font scale by +/- 0.1 clamped to [MIN_FONT_SCALE, MAX_FONT_SCALE]. */
    fun stepFontScale(current: Float, increase: Boolean): Float {
        val raw = current + if (increase) FONT_STEP else -FONT_STEP
        val clamped = raw.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
        val rounded = (clamped * 10f).roundToInt() / 10f
        return rounded.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
    }

    /** Step line-height multiplier by +/- 0.1 clamped to the comfortable range. */
    fun stepLineHeightScale(current: Float, increase: Boolean): Float {
        val raw = current + if (increase) LINE_HEIGHT_STEP else -LINE_HEIGHT_STEP
        val clamped = raw.coerceIn(MIN_LINE_HEIGHT, MAX_LINE_HEIGHT)
        val rounded = (clamped * 10f).roundToInt() / 10f
        return rounded.coerceIn(MIN_LINE_HEIGHT, MAX_LINE_HEIGHT)
    }

    /** Title of the chapter that contains [page], if any. */
    fun chapterTitleFor(page: Int, chapters: List<Chapter>): String? {
        val hit = chapters.firstOrNull { chapter ->
            chapter.title.isNotBlank() && page in chapter.startPage..chapter.endPage
        } ?: return null
        return hit.title.trim().takeIf { it.isNotEmpty() }
    }
}

/** Pure chrome visibility policy for the distraction-free reader. */
object ReaderChromePolicy {
    const val AUTO_HIDE_MS = 4200L

    /** Chrome auto-hides only while visible and not editing settings. */
    fun shouldAutoHide(chromeVisible: Boolean, settingsOpen: Boolean): Boolean =
        chromeVisible && !settingsOpen

    fun toggled(current: Boolean): Boolean = !current
}


/**
 * Chooses the source language a book is read in. A book's own language
 * metadata (EPUB dc:language, fixture language) wins over the app-wide source
 * language so a Chinese book gets its Chinese tokenizer/pinyin and an English
 * book its English engine even when the app is set to Japanese.
 */
object ReaderBookLanguage {
    /** Explicit choices offered in Display settings, in display order. */
    val EXPLICIT_CHOICES: List<SourceLangId> = listOf(
        SourceLangId.JA,
        SourceLangId.ZH,
        SourceLangId.ZH_HANT,
        SourceLangId.KO,
        SourceLangId.EN,
        SourceLangId.TH,
    )

    fun langIdFor(language: String?, fallback: SourceLangId): SourceLangId {
        val raw = language?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (raw.isEmpty()) return fallback
        val normalized = raw.replace('_', '-')
        val base = normalized.substringBefore('-')
        if (base == "zh" || base == "cmn" || base == "yue") {
            // BCP-47 script/region subtags plus the legacy Windows/Taiwan
            // "zh-CHT" (Traditional) / "zh-CHS" (Simplified) tags. An explicit
            // Hans/CHS script outranks the region (zh-Hans-TW is Simplified).
            val parts = normalized.split('-')
            if (parts.any { it == "hans" || it == "chs" }) return SourceLangId.ZH
            val traditional = parts.any { it == "hant" || it == "cht" || it == "tw" || it == "hk" || it == "mo" } ||
                normalized.contains("traditional") || normalized.contains("big5")
            return if (traditional) SourceLangId.ZH_HANT else SourceLangId.ZH
        }
        return SourceLangId.entries.firstOrNull {
            it.code.equals(normalized, ignoreCase = true) || it.code.equals(base, ignoreCase = true)
        } ?: fallback
    }

    /**
     * Parses an explicit stored language value: enum names ("ZH_HANT"), BCP-47
     * codes ("zh-Hant", "zh-TW", "zh-CHT", "cmn-Hant-TW") or null when
     * unknown. Unlike [langIdFor] no app fallback is applied, so a corrupt
     * stored value degrades to Auto.
     */
    fun parseExplicit(raw: String?): SourceLangId? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        SourceLangId.entries.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }?.let { return it }
        val normalized = trimmed.lowercase(Locale.ROOT).replace('_', '-')
        val base = normalized.substringBefore('-')
        if (base == "zh" || base == "cmn" || base == "yue") {
            return langIdFor(normalized, SourceLangId.ZH)
        }
        return SourceLangId.fromCode(normalized)
    }

    /**
     * Effective reader language: an explicit per-book override wins; Auto
     * ([override] == null) derives from the book's metadata language when it is
     * known, and otherwise falls back to the app-wide source language.
     */
    fun resolve(
        override: SourceLangId?,
        bookLanguage: String?,
        appFallback: SourceLangId,
    ): SourceLangId = override ?: langIdFor(bookLanguage, appFallback)

    /** Short language badge shown in the reader header, e.g. JA, ZH, ZH-T, KO, EN. */
    fun indicatorLabel(id: SourceLangId): String = when (id) {
        SourceLangId.ZH_HANT -> "ZH-T"
        else -> id.code.substringBefore('-').uppercase(Locale.ROOT)
    }

    /** Reading hints (furigana or pinyin) only make sense for JA and Chinese. */
    fun supportsReadingHints(id: SourceLangId): Boolean = when (id) {
        SourceLangId.JA, SourceLangId.ZH, SourceLangId.ZH_HANT -> true
        else -> false
    }

    fun supportsReadingHints(code: String?): Boolean =
        SourceLangId.fromCode(code)?.let(::supportsReadingHints) == true

    /** Chinese books label the reading-hint toggle Pinyin instead of Furigana. */
    fun usesPinyin(id: SourceLangId): Boolean =
        id == SourceLangId.ZH || id == SourceLangId.ZH_HANT

    fun usesPinyin(code: String?): Boolean =
        SourceLangId.fromCode(code)?.let(::usesPinyin) == true

    private enum class ScriptKind { HANGUL, KANA, HAN, THAI }

    private fun scriptKind(text: String): ScriptKind? {
        var hasHan = false
        for (ch in text) {
            val code = ch.code
            when {
                code in 0xAC00..0xD7A3 || code in 0x1100..0x11FF || code in 0x3130..0x318F ->
                    return ScriptKind.HANGUL
                code in 0x3040..0x30FF -> return ScriptKind.KANA
                code in 0x0E00..0x0E7F -> return ScriptKind.THAI
                code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF || code == 0x3005 -> hasHan = true
            }
        }
        return if (hasHan) ScriptKind.HAN else null
    }

    /**
     * Language to use for a word/sentence lookup inside a book. Language
     * textbooks often carry English metadata while their examples are
     * Japanese, Korean or Chinese; trusting the metadata alone would send a
     * tapped Hangul word to the English dictionary. When the text's script is
     * unambiguous (Hangul, kana) or matches a CJK book language, route the
     * lookup there. Han-only text keeps the book language when it is CJK and
     * otherwise follows the learner's app language, falling back to Japanese.
     */
    fun lookupLanguageFor(
        text: String,
        bookLanguage: SourceLangId?,
        appFallback: SourceLangId,
    ): SourceLangId {
        val script = scriptKind(text) ?: return bookLanguage ?: appFallback
        return when (script) {
            ScriptKind.HANGUL -> SourceLangId.KO
            ScriptKind.KANA -> SourceLangId.JA
            // Thai script is unambiguous like Hangul/kana: a Thai line inside
            // an English-metadata textbook still goes to the Thai dictionary,
            // translator and voice instead of the book's metadata language.
            ScriptKind.THAI -> SourceLangId.TH
            ScriptKind.HAN -> when {
                bookLanguage == SourceLangId.JA ||
                    bookLanguage == SourceLangId.ZH ||
                    bookLanguage == SourceLangId.ZH_HANT -> bookLanguage
                appFallback == SourceLangId.ZH || appFallback == SourceLangId.ZH_HANT -> appFallback
                else -> SourceLangId.JA
            }
        }
    }
}
