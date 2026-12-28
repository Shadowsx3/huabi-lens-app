package com.huabi.lens.ui.reader

import android.content.Context
import com.huabi.lens.language.SourceLangId
import java.util.Locale

/** ARGB colours for one reading surface theme. Pure data, testable on the JVM. */
data class ReaderPaperSpec(
    val backgroundArgb: Long,
    val textArgb: Long,
    val tokenArgb: Long,
    val mutedArgb: Long,
    val ruleArgb: Long,
)

/** Calm paper palettes, one per [ReaderPaper] choice. */
object ReaderPaperPalettes {
    private val PAPER = ReaderPaperSpec(
        backgroundArgb = 0xFFF6ECD3L,
        textArgb = 0xFF2B2418L,
        tokenArgb = 0xFF1D4E89L,
        mutedArgb = 0xFF7A6A55L,
        ruleArgb = 0x332B2418L,
    )
    private val SEPIA = ReaderPaperSpec(
        backgroundArgb = 0xFFEFE2C4L,
        textArgb = 0xFF3A2A18L,
        tokenArgb = 0xFF8A4B12L,
        mutedArgb = 0xFF7D6950L,
        ruleArgb = 0x333A2A18L,
    )
    private val DARK = ReaderPaperSpec(
        backgroundArgb = 0xFF17151FL,
        textArgb = 0xFFE9E3D6L,
        tokenArgb = 0xFF93D8E8L,
        mutedArgb = 0xFF9A9488L,
        ruleArgb = 0x40E9E3D6L,
    )
    private val DIM = ReaderPaperSpec(
        backgroundArgb = 0xFF24232BL,
        textArgb = 0xFFC9C4BAL,
        tokenArgb = 0xFF9DB9C4L,
        mutedArgb = 0xFF85817AL,
        ruleArgb = 0x40C9C4BAL,
    )

    fun forPaper(paper: ReaderPaper): ReaderPaperSpec = when (paper) {
        ReaderPaper.PAPER -> PAPER
        ReaderPaper.SEPIA -> SEPIA
        ReaderPaper.DARK -> DARK
        ReaderPaper.DIM -> DIM
    }
}

/**
 * Stable string encoding for [ReaderSettings] so settings survive sessions and
 * can be stored per book without touching the shared app preferences.
 */
object ReaderSettingsCodec {
    private const val VERSION = "v=1"

    fun encode(settings: ReaderSettings): String {
        val rtl = when (settings.rtlOverride) {
            null -> "auto"
            true -> "1"
            false -> "0"
        }
        return listOf(
            VERSION,
            "font=${settings.fontScale}",
            "line=${settings.lineHeightScale}",
            "type=${settings.typeface.name}",
            "paper=${settings.paper.name}",
            "furi=${if (settings.furiganaVisible) 1 else 0}",
            "furiset=${if (settings.furiganaPreferenceSet || settings.furiganaVisible) 1 else 0}",
            "keep=${if (settings.keepScreenOn) 1 else 0}",
            "fit=${settings.imageFit.name}",
            "ocr=${if (settings.ocrTextLayerEnabled) 1 else 0}",
            "ocrset=${if (settings.ocrPreferenceSet) 1 else 0}",
            "rtl=$rtl",
            "spread=${if (settings.spreadEnabled) 1 else 0}",
            "sentence=${if (settings.sentenceModeEnabled) 1 else 0}",
            "transvis=${if (settings.sentenceTranslationVisible) 1 else 0}",
            "wordcol=${if (settings.wordColorsEnabled) 1 else 0}",
            "tts_speed=${ReaderAudioSpeeds.clamp(settings.ttsSpeed)}",
            "tts_full=${if (settings.ttsFullMode) 1 else 0}",
            "pdflayout=${settings.pdfLayout.name}",
            "lang=${settings.bookLanguage?.name ?: LANGUAGE_AUTO}",
        ).joinToString(";")
    }

    fun decode(raw: String?, defaultPaper: ReaderPaper = ReaderPaper.PAPER): ReaderSettings {
        val defaults = ReaderSettings(paper = defaultPaper)
        if (raw.isNullOrBlank()) return defaults
        val map = HashMap<String, String>()
        for (part in raw.split(';')) {
            val eq = part.indexOf('=')
            if (eq > 0) {
                map[part.substring(0, eq).trim()] = part.substring(eq + 1).trim()
            }
        }
        if (map.isEmpty()) return defaults

        val font = map["font"]?.toFloatOrNull()?.takeIf { it.isFinite() }
            ?.coerceIn(ReaderNav.MIN_FONT_SCALE, ReaderNav.MAX_FONT_SCALE) ?: defaults.fontScale
        val line = map["line"]?.toFloatOrNull()?.takeIf { it.isFinite() }
            ?.coerceIn(ReaderNav.MIN_LINE_HEIGHT, ReaderNav.MAX_LINE_HEIGHT) ?: defaults.lineHeightScale
        val typeface = map["type"]?.let { value ->
            ReaderTypeface.entries.firstOrNull { it.name == value }
        } ?: defaults.typeface
        val paper = map["paper"]?.let { value ->
            ReaderPaper.entries.firstOrNull { it.name == value }
        } ?: defaults.paper
        val hasFuriganaMarker = map.containsKey("furiset")
        val furiganaPreferenceSet = hasFuriganaMarker && parseBool(map["furiset"], false)
        val storedFurigana = parseBool(map["furi"], defaults.furiganaVisible)
        // Migration: old prefs only had furi= (written while readings were on
        // by default), so they have no furiset marker and start off; only an
        // explicit post-migration choice (furiset=1) is honored either way.
        val furigana = if (hasFuriganaMarker && furiganaPreferenceSet) {
            storedFurigana
        } else {
            defaults.furiganaVisible
        }
        val keepScreenOn = parseBool(map["keep"], defaults.keepScreenOn)
        val imageFit = map["fit"]?.let { value ->
            ReaderImageFit.entries.firstOrNull { it.name == value }
        } ?: defaults.imageFit
        val ocrTextLayer = parseBool(map["ocr"], defaults.ocrTextLayerEnabled)
        val ocrPreferenceSet = parseBool(map["ocrset"], defaults.ocrPreferenceSet)
        val rtlOverride = when (map["rtl"]) {
            "1" -> true
            "0" -> false
            else -> null
        }
        val spread = parseBool(map["spread"], defaults.spreadEnabled)
        val sentenceMode = parseBool(map["sentence"], defaults.sentenceModeEnabled)
        val translationVisible = parseBool(map["transvis"], defaults.sentenceTranslationVisible)
        val wordColors = parseBool(map["wordcol"], defaults.wordColorsEnabled)
        val ttsSpeed = map["tts_speed"]?.toFloatOrNull()?.takeIf { it.isFinite() }
            ?.let { ReaderAudioSpeeds.clamp(it) } ?: defaults.ttsSpeed
        val ttsFull = parseBool(map["tts_full"], defaults.ttsFullMode)
        val pdfLayout = map["pdflayout"]?.let { value ->
            ReaderPdfLayout.entries.firstOrNull { it.name == value }
        } ?: defaults.pdfLayout
        // Missing key on pre-language persisted settings (and AUTO) means Auto.
        val bookLanguage = map["lang"]?.takeIf { it.isNotBlank() && it != LANGUAGE_AUTO }?.let { value ->
            SourceLangId.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: ReaderBookLanguage.parseExplicit(value)
        }
        return ReaderSettings(
            fontScale = font,
            lineHeightScale = line,
            typeface = typeface,
            paper = paper,
            furiganaVisible = furigana,
            furiganaPreferenceSet = furiganaPreferenceSet,
            keepScreenOn = keepScreenOn,
            imageFit = imageFit,
            ocrTextLayerEnabled = ocrTextLayer,
            ocrPreferenceSet = ocrPreferenceSet,
            rtlOverride = rtlOverride,
            spreadEnabled = spread,
            sentenceModeEnabled = sentenceMode,
            sentenceTranslationVisible = translationVisible,
            wordColorsEnabled = wordColors,
            ttsSpeed = ttsSpeed,
            ttsFullMode = ttsFull,
            pdfLayout = pdfLayout,
            bookLanguage = bookLanguage,
        )
    }

    private const val LANGUAGE_AUTO = "AUTO"

    private fun parseBool(raw: String?, default: Boolean): Boolean = when (raw) {
        "1" -> true
        "0" -> false
        else -> default
    }
}

/**
 * Exact reading position inside one book: zero-based [page] plus [fraction]
 * (0..1) scrolled into that page. Page-mode PDF and text books always store
 * fraction 0; PDF long-scroll stores how far into the top visible page the
 * learner has scrolled so reopening or switching layouts lands in the same
 * place. [updatedAt] is epoch milliseconds for diagnostics/ordering.
 */
data class ReaderBookPosition(
    val page: Int,
    val fraction: Float = 0f,
    val layout: ReaderPdfLayout = ReaderPdfLayout.PAGED,
    val updatedAt: Long = 0L,
)

/** Compact, locale-independent string codec for [ReaderBookPosition]. */
object ReaderPositionCodec {
    fun encode(position: ReaderBookPosition): String = listOf(
        "v=1",
        "page=${position.page.coerceAtLeast(0)}",
        "f=${position.fraction.coerceIn(0f, 1f)}",
        "mode=${position.layout.name}",
        "at=${position.updatedAt}",
    ).joinToString(";")

    fun decode(raw: String?): ReaderBookPosition? {
        if (raw.isNullOrBlank()) return null
        val map = HashMap<String, String>()
        for (part in raw.split(';')) {
            val eq = part.indexOf('=')
            if (eq > 0) map[part.substring(0, eq).trim()] = part.substring(eq + 1).trim()
        }
        val page = map["page"]?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val fraction = map["f"]?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val layout = map["mode"]?.let { value ->
            ReaderPdfLayout.entries.firstOrNull { it.name == value }
        } ?: ReaderPdfLayout.PAGED
        val at = map["at"]?.toLongOrNull() ?: 0L
        return ReaderBookPosition(page = page, fraction = fraction, layout = layout, updatedAt = at)
    }
}

/**
 * Reader-local preference store: a private SharedPreferences file for global
 * reader appearance, per-book settings snapshots and page bookmarks. Kept
 * separate from the app's shared Prefs so the reader can evolve independently.
 */
class ReaderPrefs(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadGlobal(defaultPaper: ReaderPaper = ReaderPaper.PAPER): ReaderSettings =
        ReaderSettingsCodec.decode(prefs.getString(KEY_GLOBAL, null), defaultPaper)

    fun saveGlobal(settings: ReaderSettings) {
        prefs.edit().putString(KEY_GLOBAL, ReaderSettingsCodec.encode(settings)).apply()
    }

    /** Per-book remembered settings, or null when this book has none yet. */
    fun loadForBook(bookId: String, defaultPaper: ReaderPaper = ReaderPaper.PAPER): ReaderSettings? {
        val raw = prefs.getString(bookKey(bookId), null) ?: return null
        return ReaderSettingsCodec.decode(raw, defaultPaper)
    }

    fun saveForBook(bookId: String, settings: ReaderSettings) {
        prefs.edit().putString(bookKey(bookId), ReaderSettingsCodec.encode(settings)).apply()
    }

    fun bookmarks(bookId: String): Set<Int> =
        prefs.getStringSet(bookmarksKey(bookId), emptySet()).orEmpty()
            .mapNotNull { it.toIntOrNull() }
            .toSet()

    fun isBookmarked(bookId: String, page: Int): Boolean = page in bookmarks(bookId)

    /** Toggles [page] for [bookId] and returns the new bookmark set. */
    fun toggleBookmark(bookId: String, page: Int): Set<Int> {
        val updated = bookmarks(bookId).toMutableSet()
        if (!updated.add(page)) updated.remove(page)
        prefs.edit()
            .putStringSet(bookmarksKey(bookId), updated.map { it.toString() }.toSet())
            .apply()
        return updated
    }

    fun clearBookmarks(bookId: String) {
        prefs.edit().remove(bookmarksKey(bookId)).apply()
    }

    /** Last exact position for [bookId], or null when the book was never opened. */
    fun loadPosition(bookId: String): ReaderBookPosition? =
        ReaderPositionCodec.decode(prefs.getString(positionKey(bookId), null))

    /**
     * Stores the exact reading position. Uses apply() so the in-memory value is
     * visible to an immediate reopen even if the process dies before the disk
     * flush; the library's lastPage is still updated by ReaderProgressWriter.
     */
    fun savePosition(
        bookId: String,
        page: Int,
        fraction: Float = 0f,
        layout: ReaderPdfLayout = ReaderPdfLayout.PAGED,
        atMs: Long = System.currentTimeMillis(),
    ) {
        val pos = ReaderBookPosition(
            page = page.coerceAtLeast(0),
            fraction = fraction.coerceIn(0f, 1f),
            layout = layout,
            updatedAt = atMs,
        )
        prefs.edit().putString(positionKey(bookId), ReaderPositionCodec.encode(pos)).apply()
    }

    fun clearPosition(bookId: String) {
        prefs.edit().remove(positionKey(bookId)).apply()
    }

    /** True once the learner has dismissed the first-run reading tips card. */
    fun tipsSeen(): Boolean = prefs.getBoolean(KEY_TIPS_SEEN, false)

    fun markTipsSeen() {
        prefs.edit().putBoolean(KEY_TIPS_SEEN, true).apply()
    }

    /** Lets the Display settings "Reading tips" action show the card again. */
    fun resetTips() {
        prefs.edit().putBoolean(KEY_TIPS_SEEN, false).apply()
    }

    /** Format a float without locale-dependent decimal separators (tests/debug). */
    fun formatScale(value: Float): String = String.format(Locale.US, "%.2f", value)

    private fun bookKey(bookId: String): String = "book_settings_$bookId"
    private fun bookmarksKey(bookId: String): String = "book_bookmarks_$bookId"
    private fun positionKey(bookId: String): String = "book_position_$bookId"

    companion object {
        const val PREFS_NAME = "huabi_reader_prefs"
        private const val KEY_GLOBAL = "reader_settings_global_v1"
        private const val KEY_TIPS_SEEN = "reader_tips_seen_v1"
    }
}
