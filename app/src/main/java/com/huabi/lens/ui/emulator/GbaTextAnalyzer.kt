package com.huabi.lens.ui.emulator

import android.content.Context
import android.graphics.Bitmap
import com.huabi.lens.BuildConfig
import com.hankcs.hanlp.HanLP
import com.hankcs.hanlp.dictionary.py.Pinyin
import com.huabi.lens.OcrManager
import com.huabi.lens.OcrTokenScope
import com.huabi.lens.Prefs
import com.huabi.lens.emulator.GbaLanguageDetector
import com.huabi.lens.grammar.GrammarDatabase
import com.huabi.lens.grammar.GrammarPoint
import com.huabi.lens.language.KoreanRomanizer
import com.huabi.lens.language.inflection.InflectionParadigms
import com.huabi.lens.model.HanziDetail
import com.huabi.lens.model.KanjiDetail
import com.huabi.lens.ui.InflectionChain
import com.huabi.lens.language.LanguagePackStore
import com.huabi.lens.language.OfflineFallbackTranslators
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.AnnotationDepth
import com.huabi.lens.language.SourceLanguageEngine
import com.huabi.lens.language.SourceLanguageEngines
import com.huabi.lens.language.SourceLanguageProfiles
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.news.localizeNewsTranslation
import com.huabi.lens.ocr.OcrUsageContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Text-reading helpers for the built-in GBA emulator: on-device OCR of the
 * current game frame, automatic language/script detection, offline sentence
 * translation, tokenization + dictionary lookup for tappable words, and
 * grammar notes. Everything runs on-device; the emulator never needs network
 * or a cloud account.
 */
object GbaTextAnalyzer {

    /** Rectangle normalized to 0..1 of the scanned frame (left, top, right, bottom). */
    data class NormBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

    data class RecognizedScreen(
        val language: SourceLangId,
        val text: String,
        val autoDetected: Boolean,
        /** Separate on-screen lines/items, in reading order (menus, headers, dialogue). */
        val items: List<String> = listOf(text),
        /** Normalized frame box of each item (empty when geometry is unavailable). */
        val itemBoxes: List<NormBox> = emptyList(),
    )

    private data class ItemResult(
        val items: List<String>,
        val boxes: List<android.graphics.Rect>,
    )

    data class Token(
        val id: Int,
        val surface: String,
        val lookupForm: String,
        val reading: String = "",
        /** Index into [RecognizedScreen.items] this token came from. */
        val itemIndex: Int = 0,
        /** Character offsets inside that item (trimmed item text). */
        val startInItem: Int = 0,
        val endInItem: Int = 0,
    )

    /** One run of the source sentence with an optional ruby reading and the
     *  tappable token it belongs to. */
    data class SourcePiece(
        val text: String,
        val reading: String? = null,
        val tokenId: Int? = null,
    )

    /** Short per-character kanji/hanzi summary for the reader cards. */
    data class KanjiBrief(
        val literal: String,
        val meanings: String,
        val on: String = "",
        val kun: String = "",
    )

    /** Rich word result shown in the peek/cards and the word popup. */
    data class WordInfo(
        val definitions: List<String> = emptyList(),
        val forms: List<String> = emptyList(),
        val kanji: List<KanjiBrief> = emptyList(),
    )

    data class Translation(val text: String?, val failed: Boolean)

    private val OCR_LANGUAGES = listOf(
        SourceLangId.JA, SourceLangId.ZH, SourceLangId.ZH_HANT, SourceLangId.KO,
        SourceLangId.EN,
    )

    /**
     * Read [bitmap] with OCR. In auto mode tries likely languages in order
     * ([headerHint], [cachedDetected], app language, then Japanese, Chinese,
     * English) and resolves the actual language/script from the recognized
     * text, so menus and dialogue are detected on first use. A manual override
     * ([forcedLanguage]) uses that language alone.
     */
    suspend fun recognizeScreen(
        ctx: Context,
        bitmap: Bitmap,
        forcedLanguage: SourceLangId?,
        cachedDetected: SourceLangId?,
        headerHint: SourceLangId?,
        appLanguage: SourceLangId,
    ): RecognizedScreen? {
        // Pixel-art game frames arrive at screen size (often under 1000 px)
        // and may already carry GL scanlines or LCD grid shading. Upscaling the
        // whole frame once with smooth filtering gives every OCR engine a
        // 1200-px-minimum working image (and lets the shared recipe skip its
        // own smaller upscale), so thin kanji strokes and small menu text
        // survive detection without the multi-second cost of a 2400-px frame.
        // The frame is reused across language candidates and recycled here.
        val prepared = prepareFrameForOcr(bitmap)
        try {
            if (forcedLanguage != null) {
                var result = recognizeItems(ctx, prepared, forcedLanguage)
                var language = forcedLanguage
                if (result.items.isEmpty() && forcedLanguage != SourceLangId.EN) {
                    // Fixed game language but an all-English stage/menu screen:
                    // English OCR still reads it instead of showing "no text".
                    val english = recognizeItems(ctx, prepared, SourceLangId.EN)
                    if (english.items.isNotEmpty()) {
                        result = english
                        language = SourceLangId.EN
                    }
                }
                val text = result.items.joinToString("\n")
                return if (text.isEmpty()) null else toRecognizedScreen(
                    language, text, autoDetected = false, result, prepared,
                )
            }
            val candidates = buildList {
                headerHint?.let(::add)
                cachedDetected?.let(::add)
                appLanguage.let {
                    if (it == SourceLangId.ZH_HANT) add(SourceLangId.ZH) else add(it)
                }
                add(SourceLangId.JA)
                add(SourceLangId.ZH)
                add(SourceLangId.KO)
                add(SourceLangId.EN)
            }.map { if (it == SourceLangId.ZH_HANT) SourceLangId.ZH else it }
                .filter { it in OCR_LANGUAGES }
                .distinct()

            for (candidate in candidates) {
                val result = recognizeItems(ctx, prepared, candidate)
                val text = result.items.joinToString("\n")
                if (!hasReadableText(text)) continue
                val resolved = resolveOcrLanguage(text, candidate, headerHint, appLanguage) ?: candidate
                return toRecognizedScreen(resolved, text, autoDetected = true, result, prepared)
            }
            return null
        } finally {
            if (prepared !== bitmap) prepared.recycle()
        }
    }

    /** Convert prepared-frame item boxes to fractions of the frame for LCD highlights. */
    private fun toRecognizedScreen(
        language: SourceLangId,
        text: String,
        autoDetected: Boolean,
        result: ItemResult,
        prepared: Bitmap,
    ): RecognizedScreen {
        val w = prepared.width.coerceAtLeast(1).toFloat()
        val h = prepared.height.coerceAtLeast(1).toFloat()
        val boxes = if (result.boxes.size == result.items.size) {
            result.boxes.map {
                NormBox(
                    left = (it.left / w).coerceIn(0f, 1f),
                    top = (it.top / h).coerceIn(0f, 1f),
                    right = (it.right / w).coerceIn(0f, 1f),
                    bottom = (it.bottom / h).coerceIn(0f, 1f),
                )
            }
        } else emptyList()
        return RecognizedScreen(language, text, autoDetected, result.items, boxes)
    }

    /** Minimum short side and maximum long side of the OCR working frame. */
    const val OCR_FRAME_MIN_SHORT_SIDE = 1200
    const val OCR_FRAME_MAX_LONG_SIDE = 2200

    /**
     * Scale a captured game frame up for OCR analysis. Returns [bitmap] itself
     * when it is already at working resolution; otherwise returns a new
     * smoothly filtered bitmap owned by the caller.
     */
    fun prepareFrameForOcr(bitmap: Bitmap): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return bitmap
        val scale = ocrFrameScale(w, h)
        if (scale <= 1f) return bitmap
        val outW = (w * scale).toInt().coerceAtLeast(1)
        val outH = (h * scale).toInt().coerceAtLeast(1)
        return try {
            Bitmap.createScaledBitmap(bitmap, outW, outH, true)
        } catch (_: Throwable) {
            bitmap
        }
    }

    /**
     * Scale factor used by [prepareFrameForOcr]: at least
     * [OCR_FRAME_MIN_SHORT_SIDE] on the short side, never beyond
     * [OCR_FRAME_MAX_LONG_SIDE] on the long side, and never a shrink.
     */
    fun ocrFrameScale(width: Int, height: Int): Float {
        if (width <= 0 || height <= 0) return 1f
        val shortSide = minOf(width, height)
        val longSide = maxOf(width, height)
        var scale = if (shortSide < OCR_FRAME_MIN_SHORT_SIDE) {
            OCR_FRAME_MIN_SHORT_SIDE.toFloat() / shortSide
        } else 1f
        if (longSide * scale > OCR_FRAME_MAX_LONG_SIDE) {
            scale = OCR_FRAME_MAX_LONG_SIDE.toFloat() / longSide
        }
        return if (scale <= 1.01f) 1f else scale
    }

    /** One positioned text piece from the OCR frame. */
    private data class GamePiece(val text: String, val bounds: android.graphics.Rect)

    /**
     * Run OCR and return the game's visual rows as cleaned text lines instead
     * of one run-together string. OcrManager's `fullText` joins groups with
     * no separator for CJK (correct for prose paragraphs), which turned menu
     * labels and separate values into one long sentence. Here:
     *  - overlapping OCR fragments of the same box are deduped;
     *  - short labels/placeholder rows stay individual pieces, while wrapped
     *    prose lines inside one group merge into one translated sentence
     *    with their visual line breaks kept in the source text;
     *  - pieces that sit on the same visual row (menu columns, stat label +
     *    value, confirm choices) join with a single space, and every new row
     *    becomes a new line. This matches how the game reads without
     *    gluing a whole menu into one sentence.
     */
    private suspend fun recognizeItems(
        ctx: Context,
        bitmap: Bitmap,
        language: SourceLangId,
    ): ItemResult {
        val result = try {
            OcrManager.instance.recognise(
                bitmap = bitmap,
                source = language,
                screenshotWidth = bitmap.width,
                scope = OcrTokenScope.GLOBAL,
                ocrContext = OcrUsageContext.GAME_SCAN,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } ?: return ItemResult(emptyList(), emptyList())
        if (BuildConfig.DEBUG) {
            // Counts and geometry only; text is logged by OcrManager's own
            // DEBUG gate elsewhere.
            android.util.Log.d(
                "GbaOcr",
                "lang=$language groups=${result.groups.size} lines=${result.groups.sumOf { it.lines.size }} " +
                    result.groups.mapIndexed { i, g -> "[$i:${g.text.take(24)}|${g.bounds.toShortString()}]" }.joinToString(" "),
            )
        }
        val pieces = ArrayList<GamePiece>()
        for (group in result.groups) {
            val linePieces = dedupeGroupLines(group.lines)
            if (linePieces.isEmpty()) {
                cleanGameItem(group.text).takeIf { it.isNotBlank() }?.let { pieces.add(GamePiece(it, android.graphics.Rect(group.bounds))) }
                continue
            }
            if (linePieces.size == 1) {
                pieces.add(linePieces[0])
                continue
            }
            val pendingProse = ArrayList<GamePiece>()
            fun flushProse() {
                if (pendingProse.isEmpty()) return
                val text = pendingProse.joinToString("\n") { it.text }
                val bounds = android.graphics.Rect(
                    pendingProse.minOf { it.bounds.left },
                    pendingProse.minOf { it.bounds.top },
                    pendingProse.maxOf { it.bounds.right },
                    pendingProse.maxOf { it.bounds.bottom },
                )
                pieces.add(GamePiece(text, bounds))
                pendingProse.clear()
            }
            for (piece in linePieces) {
                val compactLength = piece.text.count { !it.isWhitespace() }
                if (compactLength <= SHORT_LINE_MAX_CHARS) {
                    flushProse()
                    pieces.add(piece)
                } else {
                    pendingProse.add(piece)
                }
            }
            flushProse()
        }
        if (pieces.isEmpty()) {
            val fallback = cleanOcrText(result.fullText)
            if (fallback.isBlank()) return ItemResult(emptyList(), emptyList())
            return ItemResult(fallback.split('\n').map { it.trim() }.filter { it.isNotEmpty() }, emptyList())
        }

        // Cluster pieces into visual rows by vertical overlap, then read each
        // row left to right. Same-row labels join with one space; rows are
        // separated by newlines.
        val rows = ArrayList<MutableList<GamePiece>>()
        val rowBounds = ArrayList<android.graphics.Rect>()
        for (piece in pieces.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))) {
            var placed = false
            for (i in rows.indices) {
                if (sameVisualRow(rowBounds[i], piece.bounds)) {
                    rows[i].add(piece)
                    rowBounds[i].union(piece.bounds)
                    placed = true
                    break
                }
            }
            if (!placed) {
                rows.add(mutableListOf(piece))
                rowBounds.add(android.graphics.Rect(piece.bounds))
            }
        }
        val items = ArrayList<String>()
        val boxes = ArrayList<android.graphics.Rect>()
        val rowOrder = rows.indices.sortedWith(compareBy({ rowBounds[it].top }, { rowBounds[it].left }))
        for (rowIndex in rowOrder) {
            val ordered = rows[rowIndex].sortedBy { it.bounds.left }
            // Drop fragments fully contained in a fuller piece on the same row.
            val kept = ordered.filterIndexed { i, piece ->
                ordered.indices.none { j ->
                    j != i && ordered[j].text.length > piece.text.length && ordered[j].text.contains(piece.text)
                }
            }
            val text = kept.joinToString(" ") { it.text }.trim()
            if (text.isNotEmpty()) {
                items.add(text)
                boxes.add(android.graphics.Rect(rowBounds[rowIndex]))
            }
        }
        return ItemResult(items, boxes)
    }

    /**
     * Dedupe overlapping OCR fragments of the same visual box (outlined or
     * glowing game text often yields a full line plus a shorter fragment box
     * on the same row) and strip menu-bullet misreads. Genuinely separate
     * labels in different columns survive because their boxes do not overlap
     * horizontally; stacked placeholder rows like "???" do not overlap
     * vertically and all survive.
     */
    private fun dedupeGroupLines(lines: List<com.huabi.lens.OcrManager.LineBox>): List<GamePiece> {
        if (lines.isEmpty()) return emptyList()
        val cleaned = lines.mapNotNull { line ->
            cleanGameItem(line.text).takeIf { it.isNotBlank() }?.let { GamePiece(it, android.graphics.Rect(line.bounds)) to line.confidence }
        }
        if (cleaned.size <= 1) return cleaned.map { it.first }
        val kept = ArrayList<GamePiece>()
        for (i in cleaned.indices) {
            val (piece, confidence) = cleaned[i]
            val shadowed = cleaned.indices.any { j ->
                if (j == i) return@any false
                val (other, otherConfidence) = cleaned[j]
                val sameRegion = sameVisualRow(piece.bounds, other.bounds) &&
                    horizontalOverlapFraction(piece.bounds, other.bounds) >= 0.5f
                if (!sameRegion) return@any false
                // Keep the fuller reading (longer text), then the more
                // confident box, then the earlier one.
                other.text.length > piece.text.length ||
                    (other.text.length == piece.text.length && otherConfidence > confidence) ||
                    (other.text.length == piece.text.length && otherConfidence == confidence && j < i)
            }
            if (!shadowed) kept.add(piece)
        }
        return kept
    }

    private fun horizontalOverlapFraction(a: android.graphics.Rect, b: android.graphics.Rect): Float {
        val overlap = minOf(a.right, b.right) - maxOf(a.left, b.left)
        if (overlap <= 0) return 0f
        val minWidth = minOf(a.width(), b.width()).coerceAtLeast(1)
        return overlap.toFloat() / minWidth
    }

    private fun sameVisualRow(a: android.graphics.Rect, b: android.graphics.Rect): Boolean {
        val h = minOf(a.height(), b.height()).coerceAtLeast(1)
        val overlap = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        return overlap >= h * 0.4f
    }

    /** Strip OCR misreads of small menu bullets/checkboxes at the edges. */
    private fun cleanGameItem(raw: String): String {
        val cleaned = cleanOcrText(raw)
        if (cleaned.isEmpty()) return cleaned
        val edge = "□■▪▫●○◎◇◆▶►▸▹✓✔"
        return cleaned.trim { it in edge || it.isWhitespace() }
    }

    /**
     * Decide what language recognized [text] actually is, given the OCR
     * language that produced it and context hints. Pure and unit-testable.
     * Kana always means Japanese; Hanzi with no kana means Chinese (script
     * chosen from the glyphs) unless the ROM header says Japanese and the OCR
     * engine was Japanese (kanji-only Japanese menus); Latin-only text is
     * English.
     */
    fun resolveOcrLanguage(
        text: String,
        ocrLanguage: SourceLangId,
        headerHint: SourceLangId?,
        appLanguage: SourceLangId,
    ): SourceLangId? {
        if (text.isBlank()) return null
        // Script scoring runs on NFKC text so full-width Latin (ＳＡＶＥ) and
        // ligatures count as Latin. Latin wins on a tie or majority, which keeps
        // a single stray kana/hanzi from turning an English menu into Japanese
        // or Chinese; CJK still wins when it dominates the line.
        val folded = dropLegalBoilerplate(
            java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC),
        )
        var kana = 0
        var hangul = 0
        var hanzi = 0
        var latin = 0
        var otherLetters = 0
        var i = 0
        while (i < folded.length) {
            val cp = folded.codePointAt(i)
            i += Character.charCount(cp)
            when {
                isKanaCp(cp) -> kana++
                isHangulCp(cp) -> hangul++
                isHanziCp(cp) -> hanzi++
                isLatinCp(cp) -> latin++
                Character.isLetter(cp) -> otherLetters++
            }
        }
        val cjk = kana + hangul + hanzi
        if (cjk == 0 && latin == 0 && otherLetters == 0) return null
        // Hangul is a strong Korean signal even in mixed UI rows such as
        // "HP 회복" or "Exp 50 획득": a short Latin stat label must not flip
        // the line to English while Korean syllables are present alongside it.
        if (hangul > 0 && hangul * 2 >= latin) return SourceLangId.KO
        if (latin > 0 && latin >= cjk) return SourceLangId.EN
        if (kana > 0) return SourceLangId.JA
        if (hangul > 0) return SourceLangId.KO
        if (hanzi > 0) {
            // A Japanese ROM's kanji-only menu stays Japanese when the
            // Japanese reader produced it: header-derived hints are reliable
            // for the cartridge region, while Chinese translations carry a C
            // region hint and reach the Chinese detection branch below.
            if (ocrLanguage == SourceLangId.JA && headerHint == SourceLangId.JA) {
                return SourceLangId.JA
            }
            GbaLanguageDetector.detectFromText(text, fallbackLanguage(appLanguage))?.let { detected ->
                if (detected == SourceLangId.JA || detected == SourceLangId.EN) return detected
                return detected
            }
            return if (headerHint == SourceLangId.JA) SourceLangId.JA else SourceLangId.ZH
        }
        return if (latin > 0) SourceLangId.EN else null
    }

    // Copyright / publisher footers are common on Japanese and Korean game
    // title screens and swamp the CJK script count with Latin letters,
    // flipping the screen to English. Pixel-font OCR mangles them too
    // ("2001ALLRIGHTSRE3EFvED"), so match tolerant caps/digit furniture
    // rather than exact words. Only ignored when CJK text remains elsewhere,
    // so an English-only legal screen is still English.
    private val LEGAL_FURNITURE_WORDS = listOf(
        "ALLRIGHTS", "RIGHTSRESERVED", "COPYRIGHT", "LTD", "COMC", "LICENSED", "TRADEMARK",
    )

    /** True for copyright / logo / legal footer lines that survive OCR as
     *  caps-and-digits Latin furniture. Used to keep those lines out of the
     *  translation and word chips of a CJK game screen (the source text still
     *  shows them verbatim). */
    fun isLatinFurnitureLine(line: String): Boolean = looksLikeLatinFurniture(line)

    private fun looksLikeLatinFurniture(line: String): Boolean {
        val compact = line.uppercase().filter { it.isLetterOrDigit() }
        if (compact.length < 8) return false
        if (LEGAL_FURNITURE_WORDS.any { compact.contains(it) }) return true
        val latin = line.count { it in 'A'..'Z' || it in 'a'..'z' }
        if (latin < 8) return false
        val upper = line.count { it in 'A'..'Z' }
        val digits = line.count { it.isDigit() }
        val cjk = line.count { c -> isKanaCp(c.code) || isHangulCp(c.code) || isHanziCp(c.code) }
        // Dense capitals + digits with almost no CJK: logo / legal footer.
        return upper >= latin * 0.8 && digits >= 2 && cjk <= 2
    }

    private fun dropLegalBoilerplate(text: String): String {
        if (!text.contains('\n')) return text
        val lines = text.lines()
        val kept = lines.filterNot(::looksLikeLatinFurniture)
        if (kept.size == lines.size) return text
        val hasCjk = kept.any { line -> line.any { c -> isKanaCp(c.code) || isHangulCp(c.code) || isHanziCp(c.code) } }
        return if (hasCjk) kept.joinToString("\n") else text
    }

    private fun isKanaCp(cp: Int): Boolean =
        cp in 0x3040..0x30FF || cp in 0x31F0..0x31FF || cp in 0xFF66..0xFF9F

    private fun isHangulCp(cp: Int): Boolean =
        cp in 0xAC00..0xD7A3 || cp in 0x1100..0x11FF || cp in 0x3130..0x318F ||
            cp in 0xA960..0xA97F || cp in 0xD7B0..0xD7FF

    private fun isHanziCp(cp: Int): Boolean =
        cp in 0x3400..0x4DBF || cp in 0x4E00..0x9FFF || cp in 0xF900..0xFAFF ||
            cp in 0x20000..0x2A6DF || cp in 0x2A700..0x2EBEF || cp in 0x30000..0x323AF ||
            cp == 0x3007

    private fun isLatinCp(cp: Int): Boolean =
        cp in 'A'.code..'Z'.code || cp in 'a'.code..'z'.code ||
            Character.isLetter(cp) && (
                Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN ||
                    cp in 0x1E00..0x1EFF
                )

    private fun fallbackLanguage(appLanguage: SourceLangId): SourceLangId = when (appLanguage) {
        SourceLangId.JA, SourceLangId.ZH, SourceLangId.ZH_HANT, SourceLangId.KO, SourceLangId.EN -> appLanguage
        else -> SourceLangId.EN
    }

    /** Trim OCR noise, collapse runaway blank lines, and join runs of single
     *  CJK characters that the recognizer separated with spaces on one line.
     *  A wider gap between multi-character runs (menu columns such as
     *  "萨姆斯 数据") stays a space so separate items are not glued together. */
    fun cleanOcrText(raw: String): String {
        if (raw.isBlank()) return ""
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n')
            .split('\n')
            .map { line ->
                val normalized = line.trim().replace(Regex("\\s+"), " ").trim()
                repairOcrNumericContext(collapseSpacedSingleCjk(normalized))
            }
            .filter { it.isNotEmpty() }
        return lines.joinToString("\n").trim()
    }

    // Characters pixel-font OCR commonly substitutes for digits. Applied
    // ONLY inside numeric grammar slots (a month before 月 + day 日, or an
    // hour/minute before 時/分), so ordinary words like 日月 stay untouched.
    private val OCR_DIGIT_CONFUSABLES: Map<Char, Char> = mapOf(
        '日' to '8', 'B' to '8',
        '口' to '0', 'O' to '0', 'o' to '0', 'D' to '0',
        'l' to '1', 'I' to '1', '|' to '1',
        'Z' to '2', 'z' to '2',
        'S' to '5', 's' to '5',
        'g' to '9', 'q' to '9',
    )
    private val JP_MONTH_DAY = Regex("([^\\d\\s]{1,2})\\s*月\\s*(\\d{1,2})\\s*日")
    private val JP_HOUR_MINUTE = Regex("(午前|午後)?\\s*([^\\s時]{1,2})\\s*時\\s*([^\\s分]{1,2})\\s*分")
    private val JP_KANJI_NUMERALS = "〇一二三四五六七八九十"

    /** One numeric slot of a date/time expression: keep valid digits and kanji
     *  numerals, otherwise map OCR confusables when the whole slot resolves to
     *  digits. Returns the slot unchanged if it is not a recoverable number. */
    private fun repairDigitSlot(slot: String): String {
        if (slot.isEmpty()) return slot
        if (slot.all { it.isDigit() || it in JP_KANJI_NUMERALS }) return slot
        if (slot.length == 1) OCR_DIGIT_CONFUSABLES[slot[0]]?.let { return it.toString() }
        val mapped = slot.map { c -> OCR_DIGIT_CONFUSABLES[c] ?: c }.joinToString("")
        return if (mapped.all { it.isDigit() }) mapped else slot
    }

    /**
     * Parser-guided OCR numeral cleanup. Only month/day and hour/minute slots
     * are repaired, and only when a slot fails to parse as a number, so the
     * same glyphs in ordinary prose (日月, B, S, 時) stay exactly as read.
     */
    internal fun repairOcrNumericContext(line: String): String {
        var out = line
        out = JP_MONTH_DAY.replace(out) { m ->
            "${repairDigitSlot(m.groupValues[1])}月${m.groupValues[2]}日"
        }
        out = JP_HOUR_MINUTE.replace(out) { m ->
            val prefix = m.groupValues[1]
            "${prefix}${repairDigitSlot(m.groupValues[2])}時${repairDigitSlot(m.groupValues[3])}分"
        }
        return out
    }

    private fun collapseSpacedSingleCjk(line: String): String {
        if (!line.contains(' ')) return line
        val parts = line.split(' ').filter { it.isNotEmpty() }
        if (parts.size <= 1) return parts.joinToString("")
        val out = StringBuilder()
        var i = 0
        while (i < parts.size) {
            var j = i
            while (j + 1 < parts.size && isSingleCjk(parts[j]) && isSingleCjk(parts[j + 1])) j++
            if (j > i) {
                out.append(parts.subList(i, j + 1).joinToString(""))
                i = j + 1
            } else {
                out.append(parts[i])
                i++
            }
            if (i < parts.size) out.append(' ')
        }
        return out.toString()
    }

    private fun isSingleCjk(part: String): Boolean =
        part.length == 1 && (isKana(part[0]) || isHanzi(part[0]))

    private fun hasReadableText(text: String): Boolean =
        text.any { it.isLetterOrDigit() }

    private fun isKana(c: Char): Boolean =
        c in '\u3040'..'\u30FF' || c in '\u31F0'..'\u31FF' || c in '\uFF66'..'\uFF9F'

    private fun isHanzi(c: Char): Boolean =
        c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF' ||
            c in '\uF900'..'\uFAFF' || c == '\u3007'

    private fun isHangul(c: Char): Boolean =
        c in '\uAC00'..'\uD7A3' || c in '\u1100'..'\u11FF' ||
            c in '\u3130'..'\u318F' || c in '\uA960'..'\uA97F' || c in '\uD7B0'..'\uD7FF'

    /** Offline sentence translation from [source] to the app's target
     *  language. Returns [Translation.failed] when no on-device engine can
     *  serve the pair or the model is unavailable, so the panel can show a
     *  retry instead of silently swallowing the failure. */
    suspend fun translate(
        ctx: Context,
        text: String,
        source: SourceLangId,
    ): Translation {
        val clean = text.trim()
        if (clean.isEmpty()) return Translation(null, failed = false)
        val prefs = Prefs(ctx.applicationContext)
        val target = prefs.targetLang.ifBlank { "en" }
        val sourceCode = SourceLanguageProfiles[source].translationCode
        if (sourceCode.equals(target, ignoreCase = true)) {
            // Same language: Chinese source/target still respects script choice.
            if (sourceCode == "zh" && (source == SourceLangId.ZH_HANT) !=
                com.huabi.lens.language.ChineseScriptVariant.isTraditionalTarget(prefs.targetChineseVariant)
            ) {
                val converted = localizeNewsTranslation(
                    clean, target, prefs.targetChineseVariant,
                    inputIsTraditional = source == SourceLangId.ZH_HANT,
                )
                return Translation(converted, failed = false)
            }
            return Translation(null, failed = false)
        }
        return try {
            val translated = withContext(Dispatchers.IO) {
                val engine = OfflineFallbackTranslators.forPair(sourceCode, target)
                    ?: return@withContext null
                engine.translate(clean)
            }?.trim()
            if (translated.isNullOrEmpty()) {
                Translation(null, failed = true)
            } else {
                val localized = if (target == "zh") {
                    localizeNewsTranslation(translated, target, prefs.targetChineseVariant)
                } else {
                    translated
                }
                Translation(localized, failed = false)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            Translation(null, failed = true)
        }
    }

    private fun com.huabi.lens.language.ChineseScriptVariant.Companion.isTraditionalTarget(
        variant: com.huabi.lens.language.ChineseScriptVariant,
    ): Boolean = variant != com.huabi.lens.language.ChineseScriptVariant.SIMPLIFIED

    /** Dictionary-worthy words from the recognized text, deduplicated and in
     *  reading order. Falls back to script runs when the language pack is not
     *  installed yet so tapping still works for installed dictionaries. */
    suspend fun tokenize(
        ctx: Context,
        text: String,
        source: SourceLangId,
        items: List<String>? = null,
    ): List<Token> {
        val chinese = source == SourceLangId.ZH || source == SourceLangId.ZH_HANT
        // The Chinese engine's HanLP tokenizer needs the downloaded pack. On a
        // fresh install without it, touching HanLP throws CoreDictionary
        // init errors; skip the engine entirely and use the script fallback.
        val chinesePackReady = !chinese || runCatching {
            LanguagePackStore.isInstalled(ctx.applicationContext, SourceLangId.ZH)
        }.getOrDefault(false)
        val engine = if (chinese && !chinesePackReady) {
            null
        } else {
            try {
                SourceLanguageEngines.get(ctx.applicationContext, source)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
        // Each visual line carries its owning item index and character offset
        // inside that item, so the UI can place a tapped word on the LCD.
        data class LineMeta(val line: String, val itemIndex: Int, val startInItem: Int)
        val lineMeta = if (items != null && items.joinToString("\n") == text) {
            val out = ArrayList<LineMeta>()
            items.forEachIndexed { itemIndex, item ->
                var offset = 0
                for (raw in item.split('\n')) {
                    val trimmed = raw.trim()
                    if (trimmed.isNotEmpty()) {
                        val lead = raw.indexOf(trimmed).coerceAtLeast(0)
                        out.add(LineMeta(trimmed, itemIndex, offset + lead))
                    }
                    offset += raw.length + 1
                }
            }
            out
        } else {
            text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
                .map { LineMeta(it, 0, 0) }
        }
        val chosen = withContext(Dispatchers.Default) {
            val collected = ArrayList<Token>()
            for (meta in lineMeta.ifEmpty { listOf(LineMeta(text, 0, 0)) }) {
                val line = meta.line
                val lineTokens = if (chinese) {
                    val annotated = if (engine != null && chinesePackReady) chineseAnnotatedTokens(engine, line) else null
                    val engineTokens = annotated ?: run {
                        if (!chinesePackReady) return@run emptyList()
                        val spans: List<TokenSpan> = try {
                            engine?.tokenize(line).orEmpty()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            emptyList()
                        }
                        spans.mapNotNull { span ->
                            val surface = span.surface.trim()
                            if (surface.isEmpty() || surface.none { it.isLetterOrDigit() || isHanzi(it) }) null
                            else Token(0, surface, span.lookupForm.ifBlank { surface }, span.reading.orEmpty())
                        }
                    }
                    if (engineTokens.isNotEmpty()) {
                        if (chinesePackReady) {
                            engineTokens.map { token ->
                                if (token.reading.isNotBlank()) token
                                else token.copy(reading = hanlpPinyinFor(token.surface))
                            }
                        } else {
                            engineTokens
                        }
                    } else if (chinesePackReady) {
                        hanlpChineseTokens(line)
                    } else {
                        // Pack missing on a fresh install: never touch HanLP's
                        // tokenizer; script runs + best-effort pinyin only.
                        fallbackTokens(line).map { token ->
                            if (token.reading.isNotBlank()) token
                            else token.copy(reading = hanlpPinyinFor(token.surface))
                        }
                    }
                } else {
                    val spans: List<TokenSpan> = try {
                        engine?.tokenize(line).orEmpty()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    val fromEngine = spans.mapNotNull { span ->
                        val surface = span.surface.trim()
                        if (surface.isEmpty() || surface.none { it.isLetterOrDigit() || isHanzi(it) }) null
                        else Token(0, surface, span.lookupForm.ifBlank { surface }, span.reading.orEmpty())
                    }
                    fromEngine.ifEmpty { fallbackTokens(line) }
                }
                val merged = mergeChineseSingletons(lineTokens, source)
                var cursor = 0
                for (tok in merged) {
                    var at = line.indexOf(tok.surface, cursor)
                    if (at < 0) at = line.indexOf(tok.surface)
                    if (at < 0) at = cursor.coerceAtMost(line.length)
                    cursor = (at + tok.surface.length).coerceAtMost(line.length)
                    val start = (meta.startInItem + at).coerceAtMost(Int.MAX_VALUE)
                    collected.add(
                        tok.copy(
                            itemIndex = meta.itemIndex,
                            startInItem = start,
                            endInItem = (start + tok.surface.length).coerceAtMost(
                                meta.startInItem + line.length,
                            ),
                        ),
                    )
                }
            }
            collected
        }
        val seen = HashSet<String>()
        val out = ArrayList<Token>()
        for (token in chosen) {
            val key = token.lookupForm + "\u001F" + token.surface
            if (!seen.add(key)) continue
            out.add(token.copy(id = out.size))
            if (out.size >= MAX_WORDS) break
        }
        return out
    }

    /**
     * Chinese tokens with real pinyin readings. ChineseEngine.tokenize()
     * carries only heteronym corrections in TokenSpan.reading; the per-hanzi
     * tone-marked pinyin lives in AnnotatedSpan.furigana, so project tokens
     * from the WORDS annotation and join that pinyin into each token reading.
     * Returns null on failure so the caller falls back to plain tokenize().
     */
    private suspend fun chineseAnnotatedTokens(
        engine: SourceLanguageEngine,
        line: String,
    ): List<Token>? {
        val annotation = try {
            engine.annotate(line, AnnotationDepth.WORDS)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return null
        }
        val tokens = ArrayList<Token>()
        for (span in annotation.spans) {
            if (span.start < 0) continue
            val lookup = span.lookupForm?.trim().orEmpty()
            val surface = span.surface.trim()
            if (lookup.isEmpty() || surface.isEmpty()) continue
            if (surface.none { it.isLetterOrDigit() || isHanzi(it) }) continue
            val pinyin = span.furigana.mapNotNull { part ->
                part.reading?.trim()?.takeIf { it.isNotEmpty() }
            }.joinToString(" ").trim()
            val reading = pinyin.ifBlank { span.reading.orEmpty() }
            tokens.add(Token(0, surface, lookup, reading))
        }
        return tokens.ifEmpty { null }
    }

    /** Tone-marked per-hanzi pinyin from HanLP's portable table, or "". */
    private fun hanlpPinyinFor(text: String): String {
        if (text.isBlank()) return ""
        val list = try {
            HanLP.convertToPinyinList(text)
        } catch (_: Throwable) {
            return ""
        }
        val parts = list.mapNotNull { p ->
            p.takeIf { it != Pinyin.none5 }?.pinyinWithToneMark?.takeIf { it.isNotBlank() }
        }
        return parts.joinToString(" ")
    }

    /**
     * Pack-less Chinese segmentation + pinyin from HanLP's portable model.
     * Gives usable word chips and tone-marked readings even before the full
     * Chinese dictionary pack is downloaded; words the mini dictionary lacks
     * still come through as single characters and are merged by
     * [mergeChineseSingletons] into name/loanword chips.
     */
    private fun hanlpChineseTokens(line: String): List<Token> {
        val terms = try {
            HanLP.segment(line)
        } catch (_: Throwable) {
            return emptyList()
        }
        val charPinyin = try {
            HanLP.convertToPinyinList(line)
        } catch (_: Throwable) {
            null
        }
        val out = ArrayList<Token>()
        var cursor = 0
        for (term in terms) {
            val word = term.word?.trim().orEmpty()
            if (word.isEmpty()) continue
            val at = line.indexOf(word, cursor)
            if (at < 0) continue
            cursor = at + word.length
            if (word.none { it.isLetterOrDigit() || isHanzi(it) }) continue
            val readings = word.mapIndexed { k, _ ->
                charPinyin?.getOrNull(at + k)
                    ?.takeIf { it != Pinyin.none5 }
                    ?.pinyinWithToneMark
                    ?.takeIf { it.isNotBlank() }
            }
            val reading = if (readings.any { it != null }) {
                readings.filterNotNull().joinToString(" ")
            } else {
                ""
            }
            out.add(Token(0, word, word, reading))
        }
        return out
    }

    /** Frequent single characters that should stay independent words. */
    private const val COMMON_SINGLE_HANZI =
        "的了在是我你他她它们这那哪有不和就都也很还要会能可以去来到上下中大小人日月年时分秒个们到说看听想做给吧呢啊呀吗嘛哦嗯之与及或而且但却太更最只再又已经没别"

    private fun isMergeableSingle(token: Token): Boolean {
        val surface = token.surface
        if (surface.length != 1) return false
        val c = surface[0]
        return (c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF') && c !in COMMON_SINGLE_HANZI
    }

    /**
     * HanLP splits transliterated names with no dictionary entry into single
     * hanzi (萨/姆/斯). Re-join a run of two or more such unknown singleton
     * characters into one word chip, keeping their pinyin readings when every
     * character carries one. Exposed for JVM tests.
     */
    internal fun mergeChineseSingletons(tokens: List<Token>, source: SourceLangId): List<Token> {
        if (source != SourceLangId.ZH && source != SourceLangId.ZH_HANT) return tokens
        val out = ArrayList<Token>(tokens.size)
        var i = 0
        while (i < tokens.size) {
            if (isMergeableSingle(tokens[i])) {
                var j = i + 1
                while (j < tokens.size && isMergeableSingle(tokens[j])) j++
                if (j - i >= 2) {
                    val run = tokens.subList(i, j)
                    val surface = run.joinToString("") { it.surface }
                    val readings = run.map { it.reading }
                    val reading = if (readings.all { it.isNotBlank() }) readings.joinToString(" ") else ""
                    out.add(Token(0, surface, surface, reading))
                    i = j
                    continue
                }
            }
            out.add(tokens[i])
            i++
        }
        return out
    }

    /**
     * Source text split into ruby-annotated, token-linked pieces for the
     * emulator reader: Japanese kanji carry furigana, Chinese hanzi carry
     * pinyin, and each piece knows which tappable [Token] it belongs to so
     * tapping a word in the sentence opens the same rich popup as a chip.
     * Falls back to one plain piece when annotation is unavailable or does
     * not reproduce the exact text.
     */
    suspend fun annotateSource(
        ctx: Context,
        text: String,
        source: SourceLangId,
        tokens: List<Token>,
        items: List<String>,
    ): List<SourcePiece> {
        if (text.isEmpty()) return emptyList()
        val plain = listOf(SourcePiece(text))
        val hasItems = items.isNotEmpty() && items.joinToString("\n") == text
        val itemStarts = IntArray(items.size)
        run {
            var at = 0
            for (i in items.indices) {
                itemStarts[i] = at
                at += items[i].length + 1
            }
        }
        val tokenRanges = if (hasItems) {
            tokens.mapNotNull { tok ->
                val itemStart = itemStarts.getOrNull(tok.itemIndex) ?: return@mapNotNull null
                val start = itemStart + tok.startInItem
                val end = start + (tok.endInItem - tok.startInItem)
                if (start < 0 || end > text.length || end <= start) null
                else Triple(start, end, tok.id)
            }
        } else emptyList()
        if (source != SourceLangId.JA && source != SourceLangId.ZH && source != SourceLangId.ZH_HANT) {
            // Korean / English have no ruby here, but the same word ranges stay
            // tappable in the source sentence, opening the word popup like the
            // chips and the reader's lookup surfaces.
            if (tokenRanges.isEmpty()) return plain
            val out = ArrayList<SourcePiece>(tokenRanges.size * 2 + 2)
            var cursor = 0
            for ((start, end, id) in tokenRanges.sortedBy { it.first }) {
                if (start < cursor) continue
                if (start > cursor) out.add(SourcePiece(text.substring(cursor, start)))
                out.add(SourcePiece(text.substring(start, end), null, id))
                cursor = end
            }
            if (cursor < text.length) out.add(SourcePiece(text.substring(cursor)))
            return if (out.joinToString("") { it.text } == text) out else plain
        }
        fun tokenAt(start: Int, end: Int): Int? =
            tokenRanges.firstOrNull { start >= it.first && end <= it.second }?.third
        val engine = try {
            SourceLanguageEngines.get(ctx.applicationContext, source)
        } catch (_: Throwable) {
            null
        } ?: return plain
        val pieces = ArrayList<SourcePiece>(tokens.size * 2 + 4)
        fun addPiece(raw: String, reading: String? = null, flatStart: Int) {
            if (raw.isEmpty()) return
            val r = reading?.takeIf { it.isNotBlank() && it != raw }
            pieces.add(SourcePiece(raw, r, tokenAt(flatStart, flatStart + raw.length)))
        }
        val lines = text.split('\n')
        var flat = 0
        for ((lineIndex, line) in lines.withIndex()) {
            if (line.isNotEmpty()) {
                val ann = try {
                    engine.annotate(line, AnnotationDepth.WORDS)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
                val spans = ann?.spans.orEmpty().sortedBy { it.start }
                if (spans.isEmpty()) {
                    addPiece(line, null, flat)
                } else {
                    var cursor = 0
                    for (span in spans) {
                        if (span.start < cursor || span.end > line.length || span.start >= span.end) continue
                        if (span.start > cursor) addPiece(line.substring(cursor, span.start), null, flat + cursor)
                        val slice = line.substring(span.start, span.end)
                        val parts = span.furigana
                        val partsTotal = parts.sumOf { it.text.length }
                        if (parts.isNotEmpty() && partsTotal == slice.length) {
                            var local = 0
                            for (part in parts) {
                                val raw = slice.substring(local, local + part.text.length)
                                addPiece(raw, part.reading, flat + span.start + local)
                                local += part.text.length
                            }
                        } else {
                            val reading = span.reading?.takeIf { it != slice && hasKanjiChar(slice) }
                            addPiece(slice, reading, flat + span.start)
                        }
                        cursor = span.end
                    }
                    if (cursor < line.length) addPiece(line.substring(cursor), null, flat + cursor)
                }
            }
            if (lineIndex < lines.lastIndex) {
                pieces.add(SourcePiece("\n"))
                flat += 1
            }
            flat += line.length
        }
        return if (pieces.joinToString("") { it.text } == text) pieces else plain
    }

    private fun hasKanjiChar(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0xF900..0xFAFF ||
                cp in 0x20000..0x2FA1F || cp == 0x3005
            ) return true
            i += Character.charCount(cp)
        }
        return false
    }

    /** Test seam for the script-run fallback tokenizer. */
    internal fun fallbackTokensForTest(text: String): List<Token> = fallbackTokens(text)

    private fun fallbackTokens(text: String): List<Token> {
        val matches = Regex(
            "[\\u3040-\\u30FF\\u4E00-\\u9FFF\\u3400-\\u4DBF\\uF900-\\uFAFF\\u3007" +
                "\\uAC00-\\uD7A3\\u1100-\\u11FF\\u3130-\\u318F]+|" +
                "[A-Za-z\\u00C0-\\u024F]+(?:['\\u2019][A-Za-z\\u00C0-\\u024F]+)*",
        ).findAll(text)
        return matches.mapIndexedNotNull { index, match ->
            val surface = match.value.trim()
            if (surface.isEmpty()) null
            else {
                val hangul = surface.any(::isHangul)
                val reading = if (hangul) KoreanRomanizer.romanize(surface) else ""
                val key = if (hangul) surface
                else com.huabi.lens.language.LatinEngine.normalizeLatinLookupKey(surface).lowercase()
                Token(index, surface, key, reading)
            }
        }.toList()
    }

    /** Short definitions for a tapped word from the installed dictionary. */
    suspend fun lookup(
        ctx: Context,
        token: Token,
        source: SourceLangId,
    ): List<String> = lookupWord(ctx, token, source).definitions

    /**
     * Full word card for the emulator reader: dictionary definitions, the
     * conjugation/derivation line, and per-kanji meanings and readings. The
     * same data seeds the peek card, the inline definition card and the Anki
     * word popup.
     */
    suspend fun lookupWord(
        ctx: Context,
        token: Token,
        source: SourceLangId,
    ): WordInfo {
        if ((source == SourceLangId.ZH || source == SourceLangId.ZH_HANT) &&
            !LanguagePackStore.isInstalled(ctx.applicationContext, SourceLangId.ZH)
        ) {
            return WordInfo()
        }
        val engine = try {
            SourceLanguageEngines.get(ctx.applicationContext, source)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return WordInfo()
        }
        // The GBA chip keeps the HanLP per-character display reading in
        // token.reading, but the dictionary lookup must not be narrowed by
        // that unvalidated guess (dōng xī would pick "east and west" over
        // the default "thing"). Chinese resolves by the pack's own defaults.
        val readingHint = if (source == SourceLangId.ZH || source == SourceLangId.ZH_HANT) {
            null
        } else {
            token.reading.ifBlank { null }
        }
        val response = try {
            withContext(Dispatchers.IO) { engine.lookup(token.lookupForm, readingHint) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        val definitions = response?.entries.orEmpty()
            .asSequence()
            .flatMap { it.senses.asSequence() }
            .flatMap { it.targetDefinitions.asSequence() }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(4)
            .toList()
        val forms = try {
            val entries = response?.entries.orEmpty()
            val lines = InflectionChain.lines(
                token.surface,
                response?.deinflection.orEmpty(),
                emptyList(),
                InflectionParadigms.readingsOf(source, entries, entries.firstOrNull()?.slug),
            )
            lines.map { InflectionChain.format(ctx, it) }.filter { it.isNotBlank() }.distinct().take(3)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
        val targetLang = Prefs(ctx.applicationContext).targetLang.ifBlank { "en" }
        val kanji = try {
            withContext(Dispatchers.IO) {
                engine.characterBreakdown(
                    token.surface, token.reading.ifBlank { null }, targetLang,
                )
            }.mapNotNull { detail ->
                when (detail) {
                    is KanjiDetail -> KanjiBrief(
                        literal = detail.literal.toString(),
                        meanings = detail.meanings.take(3).joinToString(", "),
                        on = detail.onReadings.take(4).joinToString("、"),
                        kun = detail.kunReadings.take(4).joinToString("、"),
                    )
                    is HanziDetail -> {
                        val first = detail.entries.firstOrNull() ?: return@mapNotNull null
                        KanjiBrief(
                            literal = detail.literal.toString(),
                            meanings = first.meanings.take(3).joinToString(", "),
                            on = first.readings.take(4).joinToString(" "),
                        )
                    }
                    else -> null
                }
            }.take(6)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
        return WordInfo(definitions, forms, kanji)
    }

    /** Grammar points matched in the recognized text, formatted for the
     *  compact info panel. */
    suspend fun grammarNotes(
        ctx: Context,
        text: String,
        source: SourceLangId,
    ): List<GbaGrammarNote> = try {
        withContext(Dispatchers.Default) {
            GrammarDatabase.matchForLanguage(ctx.applicationContext, text, 3, source)
                .map { grammarNoteFrom(it) }
                .distinctBy { it.id }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        emptyList()
    }

    /**
     * Convert a grammar point to the emulator's display model, keeping the
     * readings the UI shows when a note is tapped: pinyin for Chinese patterns
     * and examples, and furigana-like readings for Japanese examples.
     */
    internal fun grammarNoteFrom(point: GrammarPoint): GbaGrammarNote {
        val chinese = point.language == "zh"
        val patternReading = if (chinese) {
            point.romaji.ifBlank { point.reading }
        } else {
            point.reading.ifBlank { point.romaji }
        }
        return GbaGrammarNote(
            id = point.id,
            pattern = point.pattern,
            reading = patternReading.trim(),
            meaning = point.meaning.trim(),
            formation = point.formation.trim(),
            notes = point.notes.trim(),
            examples = point.examples.map { example ->
                val reading = if (chinese) {
                    example.pinyin.ifBlank { example.furigana }.trim()
                } else {
                    furiganaMarkupToReading(example.furigana).trim().let { text ->
                        if (text == example.ja.trim()) "" else text
                    }
                }
                GbaGrammarExample(
                    text = example.ja.trim(),
                    reading = reading,
                    translation = example.en.trim(),
                )
            },
        )
    }

    /** Turn `{漢字|かんじ}` ruby markup into `漢字(かんじ)` reading text. */
    fun furiganaMarkupToReading(markup: String): String {
        if (markup.isBlank()) return ""
        val ruby = Regex("\\{([^|{}]+)\\|([^{}]+)\\}")
        return markup.replace(ruby) { match ->
            "${match.groupValues[1]}(${match.groupValues[2]})"
        }.replace("{", "").replace("}", "")
    }

    /** Friendly localized label for a language/script code. */
    fun languageLabel(language: SourceLangId, locale: Locale = Locale.getDefault()): String =
        runCatching { language.displayName(locale) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: language.code

    private const val MAX_WORDS = 48
    private const val SHORT_LINE_MAX_CHARS = 11
}
