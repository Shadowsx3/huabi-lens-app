package com.huabi.lens.ui

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import com.huabi.lens.R
import java.io.File
import java.io.FileOutputStream

/**
 * Per-language font policy.
 *
 * The app ships with no forced typeface: every slot defaults to the platform's
 * normal system font (Roboto / Noto with proper CJK fallback), so Latin UI
 * text no longer renders in a Japanese face and Chinese/Korean no longer
 * borrow each other's bundled fonts. A reader can import their own TrueType or
 * OpenType file for each language from Appearance; the app copies the file
 * into private storage and uses it only for that language everywhere (home
 * UI, news article body, overlays and word popups).
 */
object HuabiFonts {

    const val SLOT_EN = "en"
    const val SLOT_ES = "es"
    const val SLOT_JA = "ja"
    const val SLOT_ZH_HANS = "zh-Hans"
    const val SLOT_ZH_HANT = "zh-Hant"
    const val SLOT_KO = "ko"
    const val SLOT_TH = "th"

    private const val MAX_FONT_BYTES = 40L * 1024L * 1024L

    data class Slot(val key: String, val labelRes: Int)

    val slots: List<Slot> = listOf(
        Slot(SLOT_EN, R.string.settings_font_language_en),
        Slot(SLOT_ES, R.string.settings_font_language_es),
        Slot(SLOT_JA, R.string.settings_font_language_ja),
        Slot(SLOT_ZH_HANS, R.string.settings_font_language_zh_hans),
        Slot(SLOT_ZH_HANT, R.string.settings_font_language_zh_hant),
        Slot(SLOT_KO, R.string.settings_font_language_ko),
        Slot(SLOT_TH, R.string.settings_font_language_th),
    )

    enum class ImportError { UNREADABLE, TOO_LARGE, NOT_A_FONT, INVALID_FONT }

    sealed interface ImportResult {
        data class Success(val displayName: String) : ImportResult
        data class Failure(val error: ImportError) : ImportResult
    }

    private data class CachedTypeface(
        val path: String,
        val stamp: Long,
        val size: Long,
        val typeface: Typeface,
    )

    private data class CachedFamily(
        val stamp: Long,
        val size: Long,
        val family: FontFamily,
    )

    private var appContext: Context? = null
    private val typefaceCache = HashMap<String, CachedTypeface>()
    private val familyCache = HashMap<String, CachedFamily>()

    /** Compose-observable revision so theme recomposes after import/removal. */
    private var revision by mutableStateOf(0)

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Call after files under [fontFile] change so Compose reloads the theme. */
    fun notifyChanged() {
        synchronized(typefaceCache) { typefaceCache.clear() }
        synchronized(familyCache) { familyCache.clear() }
        revision++
    }

    /** Maps any BCP-47-ish language tag / locale code to a font slot. */
    fun slotForLanguageTag(tag: String?): String {
        val t = tag?.replace('_', '-')?.lowercase().orEmpty()
        return when {
            t.startsWith("ja") -> SLOT_JA
            t.startsWith("ko") -> SLOT_KO
            t.startsWith("zh") || t == "cmn" || t.startsWith("cmn-") -> {
                val traditional = t.contains("hant") || t.contains("-tw") || t.contains("-hk") ||
                    t.contains("-mo") || t.endsWith("tw") || t.endsWith("hk") || t.endsWith("mo")
                if (traditional) SLOT_ZH_HANT else SLOT_ZH_HANS
            }
            t.startsWith("es") -> SLOT_ES
            t.startsWith("th") -> SLOT_TH
            else -> SLOT_EN
        }
    }

    private fun safeKey(slot: String): String = slot.replace('-', '_')

    private fun fontDir(context: Context): File =
        File(context.applicationContext.filesDir, "fonts").apply { mkdirs() }

    private fun fontFile(context: Context, slot: String): File =
        File(fontDir(context), "custom_${safeKey(slot)}.font")

    private fun nameFile(context: Context, slot: String): File =
        File(fontDir(context), "custom_${safeKey(slot)}.name")

    /** Original file name shown in Appearance, or null when the slot uses the system font. */
    fun customFontName(context: Context, slot: String): String? {
        val file = fontFile(context, slot)
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching { nameFile(context, slot).takeIf { it.isFile }?.readText()?.trim() }
            .getOrNull()?.takeIf { it.isNotEmpty() } ?: file.name
    }

    private fun loadTypeface(context: Context, slot: String, bold: Boolean): Typeface? {
        val file = fontFile(context, slot)
        if (!file.isFile || file.length() <= 0L) return null
        val stamp = file.lastModified()
        val size = file.length()
        val key = "$slot:${if (bold) 1 else 0}"
        synchronized(typefaceCache) {
            typefaceCache[key]?.let { cached ->
                if (cached.path == file.absolutePath && cached.stamp == stamp && cached.size == size) {
                    return cached.typeface
                }
            }
            val base = runCatching { Typeface.createFromFile(file) }.getOrNull() ?: return null
            // Thai marks stack above and below the base letter. Many Thai fonts
            // ship a single weight, and synthetic bold thickens the loops and
            // closes tone marks, so keep the designed weight for the Thai slot
            // and let the system font's real bold handle empty slots.
            val tf = if (bold && slot != SLOT_TH) {
                runCatching { Typeface.create(base, Typeface.BOLD) }.getOrDefault(base)
            } else {
                base
            }
            typefaceCache[key] = CachedTypeface(file.absolutePath, stamp, size, tf)
            return tf
        }
    }

    private fun familyForSlot(context: Context, slot: String): FontFamily {
        val file = fontFile(context, slot)
        if (!file.isFile || file.length() <= 0L) return FontFamily.Default
        val stamp = file.lastModified()
        val size = file.length()
        synchronized(familyCache) {
            familyCache[slot]?.let { cached ->
                if (cached.stamp == stamp && cached.size == size) return cached.family
            }
        }
        val typeface = loadTypeface(context, slot, bold = false) ?: return FontFamily.Default
        val family = runCatching { FontFamily(typeface) }.getOrNull() ?: FontFamily.Default
        synchronized(familyCache) { familyCache[slot] = CachedFamily(stamp, size, family) }
        return family
    }

    /** Compose family for a language tag (e.g. "ja", "zh-Hant", "ko", "en"). */
    fun familyForLanguageTag(tag: String?): FontFamily {
        // Read the state so composables recompose when a font is imported/removed.
        val revisionRead = revision
        if (revisionRead < 0) return FontFamily.Default
        val ctx = appContext ?: return FontFamily.Default
        return familyForSlot(ctx, slotForLanguageTag(tag))
    }

    /** Compose family for the current app/device locale slot. */
    @Composable
    fun forCurrentLocale(): FontFamily {
        val revisionRead = revision
        if (revisionRead < 0) return FontFamily.Default
        val locales = LocalConfiguration.current.locales
        val tag = if (locales.isEmpty) "" else locales[0].toLanguageTag()
        return familyForLanguageTag(tag)
    }

    private fun currentLocaleTag(context: Context): String {
        val locales = context.resources.configuration.locales
        return if (locales.isEmpty) "" else locales[0].toLanguageTag()
    }

    /** View/XML typeface for the current app locale slot, or null for the system font. */
    fun typeface(context: Context, bold: Boolean = false): Typeface? {
        val slot = slotForLanguageTag(currentLocaleTag(context))
        return loadTypeface(context, slot, bold)
    }

    /** Typeface override for a known content language, or null for the system font. */
    fun typefaceForLanguage(context: Context, lang: String?, bold: Boolean = false): Typeface? {
        if (lang.isNullOrBlank()) return typeface(context, bold)
        return loadTypeface(context, slotForLanguageTag(lang), bold)
    }

    /** TrueType/OpenType/TTC signature check before trying to load the file. */
    private fun hasFontSignature(header: ByteArray): Boolean {
        if (header.size < 4) return false
        val b0 = header[0].toInt() and 0xFF
        val b1 = header[1].toInt() and 0xFF
        val b2 = header[2].toInt() and 0xFF
        val b3 = header[3].toInt() and 0xFF
        // 00 01 00 00 (TrueType), 'true' (Apple TrueType), 'OTTO' (OpenType CFF), 'ttcf' (collection).
        return (b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) ||
            (b0 == 't'.code && b1 == 'r'.code && b2 == 'u'.code && b3 == 'e'.code) ||
            (b0 == 'O'.code && b1 == 'T'.code && b2 == 'T'.code && b3 == 'O'.code) ||
            (b0 == 't'.code && b1 == 't'.code && b2 == 'c'.code && b3 == 'f'.code)
    }

    private fun displayName(context: Context, uri: Uri): String {
        val fromProvider = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
        val fallback = uri.lastPathSegment?.substringAfterLast('/')
        return (fromProvider ?: fallback ?: "Custom font").trim().take(80).ifBlank { "Custom font" }
    }

    /**
     * Copies a user-picked font file into app storage for [slot]. Blocking
     * (file IO + typeface validation) — call from a background dispatcher.
     */
    fun importFont(context: Context, slot: String, uri: Uri): ImportResult {
        val resolver = context.contentResolver
        val dir = fontDir(context)
        val tmp = File(dir, "import_${safeKey(slot)}.tmp")
        tmp.delete()
        try {
            val input = resolver.openInputStream(uri)
                ?: return ImportResult.Failure(ImportError.UNREADABLE)
            val header = ByteArray(4)
            var total = 0L
            input.use { stream ->
                FileOutputStream(tmp).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var headerFilled = 0
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        if (headerFilled < 4) {
                            val take = minOf(4 - headerFilled, read)
                            System.arraycopy(buffer, 0, header, headerFilled, take)
                            headerFilled += take
                        }
                        total += read
                        if (total > MAX_FONT_BYTES) {
                            return ImportResult.Failure(ImportError.TOO_LARGE)
                        }
                        out.write(buffer, 0, read)
                    }
                }
            }
            if (total <= 0L) return ImportResult.Failure(ImportError.UNREADABLE)
            if (!hasFontSignature(header)) return ImportResult.Failure(ImportError.NOT_A_FONT)
            runCatching { Typeface.createFromFile(tmp) }.getOrNull()
                ?: return ImportResult.Failure(ImportError.INVALID_FONT)
            val target = fontFile(context, slot)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            val name = displayName(context, uri)
            runCatching { nameFile(context, slot).writeText(name) }
            notifyChanged()
            // Force a load check on the final file; a font that only loaded from
            // the temp name can be rejected here (never leave a broken slot).
            if (loadTypeface(context, slot, bold = false) == null) {
                fontFile(context, slot).delete()
                nameFile(context, slot).delete()
                notifyChanged()
                return ImportResult.Failure(ImportError.INVALID_FONT)
            }
            return ImportResult.Success(name)
        } catch (_: Throwable) {
            return ImportResult.Failure(ImportError.UNREADABLE)
        } finally {
            runCatching { if (tmp.exists()) tmp.delete() }
        }
    }

    /** Removes the imported font for [slot], restoring the system font. */
    fun removeFont(context: Context, slot: String) {
        runCatching { fontFile(context, slot).delete() }
        runCatching { nameFile(context, slot).delete() }
        notifyChanged()
    }
}
