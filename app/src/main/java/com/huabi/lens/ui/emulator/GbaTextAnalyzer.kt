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
import com.github.houbb.opencc4j.util.ZhConverterUtil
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
import kotlin.math.roundToInt

/**
 * Text-reading helpers for the built-in emulator player: on-device OCR of the
 * current game frame (any resolution / aspect, single or dual screen),
 * automatic language/script detection, offline sentence translation,
 * tokenization + dictionary lookup for tappable words, and grammar notes.
 * Everything runs on-device; the emulator never needs network or a cloud
 * account.
 */
object GbaTextAnalyzer {

    /** Rectangle normalized to 0..1 of the scanned frame (left, top, right, bottom). */
    data class NormBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

    /** Axis-aligned rectangle in frame pixels. Pure data (no Android Rect) so
     *  frame-scaling and dual-screen geometry helpers are JVM-testable. */
    data class FrameBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top

        fun clampTo(width: Int, height: Int): FrameBox {
            val w = width.coerceAtLeast(0).toFloat()
            val h = height.coerceAtLeast(0).toFloat()
            return FrameBox(
                left.coerceIn(0f, w),
                top.coerceIn(0f, h),
                right.coerceIn(0f, w),
                bottom.coerceIn(0f, h),
            )
        }
    }

    /**
     * Geometry linking the captured frame ([sourceWidth] x [sourceHeight]) to
     * the OCR working bitmap ([ocrWidth] x [ocrHeight]). The Activity passes a
     * full GLRetroView frame of any size or aspect (single screen, stacked NDS /
     * 3DS screens, side-by-side screens), so nothing here assumes the GBA
     * 240x160 frame. Normalized boxes are identical in both spaces because the
     * frame is scaled uniformly; pixel boxes map back by the per-axis ratios.
     */
    data class FrameGeometry(
        val sourceWidth: Int,
        val sourceHeight: Int,
        val ocrWidth: Int,
        val ocrHeight: Int,
    ) {
        val scaleX: Float
            get() = if (sourceWidth > 0 && ocrWidth > 0) ocrWidth.toFloat() / sourceWidth else 1f
        val scaleY: Float
            get() = if (sourceHeight > 0 && ocrHeight > 0) ocrHeight.toFloat() / sourceHeight else 1f
        val isScaled: Boolean
            get() = sourceWidth > 0 && sourceHeight > 0 &&
                (ocrWidth != sourceWidth || ocrHeight != sourceHeight)

        fun sourceToOcr(box: FrameBox): FrameBox = FrameBox(
            box.left * scaleX,
            box.top * scaleY,
            box.right * scaleX,
            box.bottom * scaleY,
        )

        fun ocrToSource(box: FrameBox): FrameBox = FrameBox(
            box.left / scaleX,
            box.top / scaleY,
            box.right / scaleX,
            box.bottom / scaleY,
        ).clampTo(sourceWidth, sourceHeight)

        /** OCR-space pixel box to a normalized frame box (clamped, ordered). */
        fun ocrToNorm(box: FrameBox): NormBox {
            val ow = ocrWidth.coerceAtLeast(1).toFloat()
            val oh = ocrHeight.coerceAtLeast(1).toFloat()
            val l = (box.left / ow).coerceIn(0f, 1f)
            val t = (box.top / oh).coerceIn(0f, 1f)
            val r = (box.right / ow).coerceIn(0f, 1f)
            val b = (box.bottom / oh).coerceIn(0f, 1f)
            return NormBox(minOf(l, r), minOf(t, b), maxOf(l, r), maxOf(t, b))
        }

        /** Normalized frame box to OCR-space pixel coordinates (inverse of [ocrToNorm]). */
        fun normToOcr(box: NormBox): FrameBox = FrameBox(
            box.left.coerceIn(0f, 1f) * ocrWidth.coerceAtLeast(1),
            box.top.coerceIn(0f, 1f) * ocrHeight.coerceAtLeast(1),
            box.right.coerceIn(0f, 1f) * ocrWidth.coerceAtLeast(1),
            box.bottom.coerceIn(0f, 1f) * ocrHeight.coerceAtLeast(1),
        )
    }

    data class RecognizedScreen(
        val language: SourceLangId,
        val text: String,
        val autoDetected: Boolean,
        /** Separate on-screen lines/items, in reading order (menus, headers, dialogue). */
        val items: List<String> = listOf(text),
        /** Normalized frame box of each item (empty when geometry is unavailable). */
        val itemBoxes: List<NormBox> = emptyList(),
        /** Per item, the normalized box of each visual line inside it. */
        val itemLineBoxes: List<List<NormBox>> = emptyList(),
        /** Per item and visual line, the normalized box of each character
         *  (null where OCR had no glyph box for that character). */
        val itemLineCharBoxes: List<List<List<NormBox?>>> = emptyList(),
    )

    private data class GamePieceLine(
        val text: String,
        val bounds: android.graphics.Rect,
        val charBoxes: List<android.graphics.Rect?> = emptyList(),
    )

    private data class GamePiece(
        val text: String,
        val bounds: android.graphics.Rect,
        val lines: List<GamePieceLine> = emptyList(),
        /** Index of the screen panel (dual-screen top/bottom or left/right) this piece belongs to. */
        val panel: Int = 0,
        /** OCR confidence 0..1 for this line, or 0 when unavailable. */
        val confidence: Float = 0f,
    )

    private data class ItemResult(
        val items: List<String>,
        val boxes: List<android.graphics.Rect>,
        val lineBoxes: List<List<android.graphics.Rect>> = emptyList(),
        val lineCharBoxes: List<List<List<android.graphics.Rect?>>> = emptyList(),
        /** Average OCR confidence 0..1, or -1 when the engine reports none. */
        val confidence: Float = -1f,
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
     * Read [bitmap] with OCR. With a trusted hint ([headerHint] or
     * [cachedDetected]) tries likely languages in order and returns the first
     * readable result. With no hint at all it tries every supported OCR
     * language (Japanese, Chinese, Korean, English), stops early on decisive
     * script evidence, and otherwise compares all passes so the right
     * reading wins. A manual override ([forcedLanguage]) uses that language
     * alone, with an English fallback when the screen has no text in it.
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
        // whole frame once (nearest-neighbour for native low-resolution pixel
        // frames, smooth filtering for larger phone captures) gives every OCR
        // engine a 1200-px-minimum working image, so thin kanji strokes and
        // small menu text survive detection without the multi-second cost of a
        // 2400-px frame. The frame is reused across language candidates and
        // recycled here; [geometry] maps every OCR box back to the original
        // frame (any aspect ratio, single or dual screen).
        val prepared = prepareFrameForOcr(bitmap)
        val geometry = FrameGeometry(
            sourceWidth = bitmap.width,
            sourceHeight = bitmap.height,
            ocrWidth = prepared.width,
            ocrHeight = prepared.height,
        )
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
                    language, text, autoDetected = false, result, geometry,
                )
            }
            val candidates = buildOcrCandidates(headerHint, cachedDetected, appLanguage)
            if (headerHint != null || cachedDetected != null) {
                // Header/cached hint is trusted for the fast path: the first
                // readable candidate wins, with the resolved script applied.
                for (candidate in candidates) {
                    val result = recognizeItems(ctx, prepared, candidate)
                    val text = result.items.joinToString("\n")
                    if (!hasReadableText(text)) continue
                    val resolved = resolveOcrLanguage(text, candidate, headerHint, appLanguage) ?: candidate
                    return toRecognizedScreen(resolved, text, autoDetected = true, result, geometry)
                }
                return null
            }
            // No hint at all (non-GBA systems without a header language):
            // try every supported OCR language. A candidate with decisive
            // script evidence stops the loop immediately; otherwise all
            // results are compared so a Latin-only misread cannot beat the
            // right Japanese/Korean/Chinese reading.
            val results = ArrayList<OcrCandidateResult>()
            val itemResults = ArrayList<ItemResult>()
            for (candidate in candidates) {
                val result = recognizeItems(ctx, prepared, candidate)
                val text = result.items.joinToString("\n")
                if (!hasReadableText(text)) continue
                val cr = OcrCandidateResult(candidate, text, result.confidence)
                val decisive = decisiveOcrLanguage(cr)
                if (decisive != null) {
                    return toRecognizedScreen(decisive, text, autoDetected = true, result, geometry)
                }
                results.add(cr)
                itemResults.add(result)
            }
            val choice = chooseAutoOcrResult(results, appLanguage) ?: return null
            return toRecognizedScreen(
                choice.language,
                results[choice.candidateIndex].text,
                autoDetected = true,
                itemResults[choice.candidateIndex],
                geometry,
            )
        } finally {
            if (prepared !== bitmap) prepared.recycle()
        }
    }

    /** Convert OCR-space item boxes to fractions of the original frame for LCD highlights. */
    private fun toRecognizedScreen(
        language: SourceLangId,
        text: String,
        autoDetected: Boolean,
        result: ItemResult,
        geometry: FrameGeometry,
    ): RecognizedScreen {
        val norm: (android.graphics.Rect) -> NormBox = { r ->
            geometry.ocrToNorm(
                FrameBox(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat()),
            )
        }
        val boxes = if (result.boxes.size == result.items.size) {
            result.boxes.map(norm)
        } else emptyList()
        val lineBoxes = if (result.lineBoxes.size == result.items.size) {
            result.lineBoxes.map { perItem -> perItem.map(norm) }
        } else emptyList()
        val lineCharBoxes = if (result.lineCharBoxes.size == result.items.size) {
            result.lineCharBoxes.map { perItem ->
                perItem.map { perLine -> perLine.map { r -> r?.let(norm) } }
            }
        } else emptyList()
        return RecognizedScreen(
            language, text, autoDetected, result.items, boxes, lineBoxes, lineCharBoxes,
        )
    }

    /** Minimum short side and maximum long side of the OCR working frame. */
    const val OCR_FRAME_MIN_SHORT_SIDE = 1200
    const val OCR_FRAME_MAX_LONG_SIDE = 2200

    /** Frames at or below this short side are native pixel-art output (GBA
     *  240x160, NES 256x240, GB 160x144, SNES 256x224, PS1 320x240, NDS
     *  256x384, 3DS 400x480, PSP 480x272, ...) and are upscaled without
     *  smoothing so crisp pixel glyph edges stay crisp for OCR. */
    const val OCR_PIXEL_ART_MAX_SHORT_SIDE = 512

    /** True when a frame should be upscaled nearest-neighbour (low-res pixel
     *  art) instead of bilinearly (phone-size capture). */
    fun useNearestNeighborScaling(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        return minOf(width, height) <= OCR_PIXEL_ART_MAX_SHORT_SIDE
    }

    /**
     * Resolve the full frame-scaling geometry for a frame of any size/aspect:
     * OCR working dimensions ([FrameGeometry.ocrWidth]/[ocrHeight]) plus the
     * exact mapping back to source-frame pixels. When no upscale is needed
     * the OCR dimensions equal the source dimensions.
     */
    fun frameScalePlan(width: Int, height: Int): FrameGeometry {
        if (width <= 0 || height <= 0) {
            return FrameGeometry(width, height, width, height)
        }
        val scale = ocrFrameScale(width, height)
        if (scale <= 1f) return FrameGeometry(width, height, width, height)
        val outW = (width * scale).roundToInt().coerceAtLeast(1)
        val outH = (height * scale).roundToInt().coerceAtLeast(1)
        return FrameGeometry(width, height, outW, outH)
    }

    /**
     * Scale a captured game frame up for OCR analysis. Returns [bitmap] itself
     * when it is already at working resolution; otherwise returns a new bitmap
     * owned by the caller (nearest-neighbour for low-res pixel-art frames,
     * smooth filtering for larger captures).
     */
    fun prepareFrameForOcr(bitmap: Bitmap): Bitmap {
        val plan = frameScalePlan(bitmap.width, bitmap.height)
        if (!plan.isScaled) return bitmap
        val smooth = !useNearestNeighborScaling(bitmap.width, bitmap.height)
        return try {
            Bitmap.createScaledBitmap(bitmap, plan.ocrWidth, plan.ocrHeight, smooth)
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

    // ── Dual-screen panel geometry ───────────────────────────────────────

    private const val PANEL_HORIZONTAL_GAP_MIN = 0.045f
    private const val PANEL_VERTICAL_GAP_MIN = 0.08f
    private const val PANEL_WIDE_CONTENT_ASPECT = 1.9f
    private const val PANEL_MIN_SIDE_ASPECT = 1.0f
    private const val PANEL_CENTER_MIN = 0.28f
    private const val PANEL_CENTER_MAX = 0.72f

    /**
     * Group OCR piece boxes (normalized to the frame) into independent screen
     * panels in reading order. Dual-screen systems (NDS, 3DS) render two
     * screens in one frame, either stacked (top above bottom) or side by side
     * (wide frame, usually landscape). A horizontal empty band between screens
     * always splits top-then-bottom (order preserved, so it is safe even for a
     * large gap within one screen). A vertical split only happens for wide
     * content (side-by-side screens) whose two columns are each
     * screen-shaped, so ordinary two-column stat menus stay one panel.
     * Returns a list of index groups referencing [boxes]; every index appears
     * exactly once.
     */
    internal fun splitDualScreenPanels(
        boxes: List<NormBox>,
        frameWidth: Int,
        frameHeight: Int,
    ): List<List<Int>> {
        if (boxes.isEmpty()) return emptyList()
        val indices = boxes.indices.toList()
        if (indices.size <= 1) return listOf(indices)

        // Horizontal gutter: widest empty band in the vertical projection.
        // Stacked screens (top above bottom) read in the same top-to-bottom
        // order as ordinary rows, so splitting here never reorders one-screen
        // content.
        val yIntervals = indices.map { boxes[it].top to boxes[it].bottom }.sortedBy { it.first }
        var maxBottom = yIntervals[0].second
        var hGap = 0f
        var hStart = 0f
        var hEnd = 0f
        for (i in 1 until yIntervals.size) {
            val (lo, hi) = yIntervals[i]
            if (lo > maxBottom) {
                val gap = lo - maxBottom
                if (gap > hGap) {
                    hGap = gap
                    hStart = maxBottom
                    hEnd = lo
                }
            }
            if (hi > maxBottom) maxBottom = hi
        }
        if (hGap >= PANEL_HORIZONTAL_GAP_MIN) {
            val split = (hStart + hEnd) / 2f
            val top = indices.filter { (boxes[it].top + boxes[it].bottom) / 2f < split }
            val bottom = indices.filterNot { (boxes[it].top + boxes[it].bottom) / 2f < split }
            if (top.isNotEmpty() && bottom.isNotEmpty()) return listOf(top, bottom)
        }

        // Vertical gutter: side-by-side screens on a wide frame (landscape
        // NDS/3DS layout). Only split when the content is wide overall and
        // both halves are each screen-shaped, so a two-column stat menu on a
        // single 4:3/3:2 screen stays one panel.
        if (frameWidth > 0 && frameHeight > 0 &&
            frameWidth.toFloat() / frameHeight >= PANEL_WIDE_CONTENT_ASPECT
        ) {
            val minLeft = indices.minOf { boxes[it].left }
            val maxRight = indices.maxOf { boxes[it].right }
            val minTop = indices.minOf { boxes[it].top }
            val maxBottomY = indices.maxOf { boxes[it].bottom }
            val contentW = (maxRight - minLeft) * frameWidth
            val contentH = (maxBottomY - minTop) * frameHeight
            val contentAspect = if (contentH > 0f) contentW / contentH else 0f

            val xIntervals = indices.map { boxes[it].left to boxes[it].right }.sortedBy { it.first }
            var maxRightSoFar = xIntervals[0].second
            var vGap = 0f
            var vStart = 0f
            var vEnd = 0f
            for (i in 1 until xIntervals.size) {
                val (lo, hi) = xIntervals[i]
                if (lo > maxRightSoFar) {
                    val gap = lo - maxRightSoFar
                    if (gap > vGap) {
                        vGap = gap
                        vStart = maxRightSoFar
                        vEnd = lo
                    }
                }
                if (hi > maxRightSoFar) maxRightSoFar = hi
            }
            val center = (vStart + vEnd) / 2f
            if (contentAspect >= PANEL_WIDE_CONTENT_ASPECT &&
                vGap >= PANEL_VERTICAL_GAP_MIN &&
                center in PANEL_CENTER_MIN..PANEL_CENTER_MAX
            ) {
                val split = center
                val left = indices.filter { (boxes[it].left + boxes[it].right) / 2f < split }
                val right = indices.filterNot { (boxes[it].left + boxes[it].right) / 2f < split }
                fun screenShaped(group: List<Int>): Boolean {
                    if (group.isEmpty()) return false
                    val w = (group.maxOf { boxes[it].right } - group.minOf { boxes[it].left }) * frameWidth
                    val h = (group.maxOf { boxes[it].bottom } - group.minOf { boxes[it].top }) * frameHeight
                    return h > 0f && w / h >= PANEL_MIN_SIDE_ASPECT
                }
                if (screenShaped(left) && screenShaped(right)) return listOf(left, right)
            }
        }

        return listOf(indices)
    }

    // ── Auto language detection for hint-less (non-GBA) frames ───────────

    /** One OCR pass result, used by the pure auto-language picker. */
    internal data class OcrCandidateResult(
        val language: SourceLangId,
        val text: String,
        val confidence: Float = -1f,
    )

    /** Chosen language plus the index of the OCR pass that produced its text. */
    internal data class AutoOcrChoice(
        val language: SourceLangId,
        val candidateIndex: Int,
    )

    /**
     * OCR languages to try, in order: header hint, cached detection, app
     * language, then every supported OCR language. Chinese variants share the
     * same OCR engine (ZH), with Simplified/Traditional resolved from the
     * recognized glyphs afterwards.
     */
    internal fun buildOcrCandidates(
        headerHint: SourceLangId?,
        cachedDetected: SourceLangId?,
        appLanguage: SourceLangId,
    ): List<SourceLangId> {
        val out = ArrayList<SourceLangId>(4)
        fun add(lang: SourceLangId?) {
            if (lang == null) return
            val ocr = if (lang == SourceLangId.ZH_HANT) SourceLangId.ZH else lang
            if (ocr in OCR_LANGUAGES && ocr !in out) out.add(ocr)
        }
        add(headerHint)
        add(cachedDetected)
        // Latin-script app languages (Spanish, French, ...) favor English first.
        if (appLanguage in OCR_LANGUAGES) add(appLanguage) else add(SourceLangId.EN)
        add(SourceLangId.JA)
        add(SourceLangId.ZH)
        add(SourceLangId.KO)
        add(SourceLangId.EN)
        return out
    }

    private data class ScriptCounts(
        val kana: Int,
        val hangul: Int,
        val hanzi: Int,
        val latin: Int,
        val other: Int,
    ) {
        val cjk: Int get() = kana + hangul + hanzi
    }

    /** Script counts over NFKC-folded text without Latin legal footers, matching
     *  the rules [resolveOcrLanguage] applies. */
    private fun scriptCounts(text: String): ScriptCounts {
        val folded = dropLegalBoilerplate(
            java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC),
        )
        var kana = 0
        var hangul = 0
        var hanzi = 0
        var latin = 0
        var other = 0
        var i = 0
        while (i < folded.length) {
            val cp = folded.codePointAt(i)
            i += Character.charCount(cp)
            when {
                isKanaCp(cp) -> kana++
                isHangulCp(cp) -> hangul++
                isHanziCp(cp) -> hanzi++
                isLatinCp(cp) -> latin++
                Character.isLetter(cp) -> other++
            }
        }
        return ScriptCounts(kana, hangul, hanzi, latin, other)
    }

    /**
     * Evidence strong enough to accept one OCR pass without running the other
     * languages: kana from the Japanese engine, Hangul from the Korean engine,
     * or Simplified-only Hanzi from the Chinese engine (Simplified Chinese
     * characters are never used in Japanese text).
     */
    private fun decisiveOcrLanguage(candidate: OcrCandidateResult): SourceLangId? {
        if (!hasReadableText(candidate.text)) return null
        val s = scriptCounts(candidate.text)
        return when (candidate.language) {
            SourceLangId.KO ->
                if (s.hangul > 0 && s.kana == 0 && s.hanzi == 0 && s.hangul * 2 >= s.latin) {
                    SourceLangId.KO
                } else null
            SourceLangId.JA ->
                if (s.kana > 0 && s.hangul == 0) SourceLangId.JA else null
            SourceLangId.ZH ->
                if (s.hanzi > 0 && s.kana == 0 && s.hangul == 0 && looksSimplifiedChinese(candidate.text)) {
                    SourceLangId.ZH
                } else null
            else -> null
        }
    }

    /**
     * Pick the OCR pass and final language from several recognized candidates,
     * used when no header/cached language hint exists (non-GBA systems).
     * Pure and JVM-testable. Kana and Hangul are decisive script evidence;
     * Hanzi-only results choose between the Japanese and Chinese readings of
     * the same glyphs using Simplified-only characters, Japanese kanji
     * markers, app language and OCR confidence; Latin-only text is English.
     */
    private data class AutoCandidateEntry(
        val index: Int,
        val candidate: OcrCandidateResult,
        val s: ScriptCounts,
    )

    internal fun chooseAutoOcrResult(
        candidates: List<OcrCandidateResult>,
        appLanguage: SourceLangId,
    ): AutoOcrChoice? {
        val entries = candidates.mapIndexedNotNull { index, c ->
            if (!hasReadableText(c.text)) null
            else AutoCandidateEntry(index, c, scriptCounts(c.text))
        }
        if (entries.isEmpty()) return null

        // 1. Kana from the Japanese model / Hangul from the Korean model.
        val jaKana = entries.filter {
            it.candidate.language == SourceLangId.JA && it.s.kana > 0 && it.s.hangul == 0
        }.maxWithOrNull(compareBy<AutoCandidateEntry>({ it.s.kana }, { it.candidate.confidence }))
        val koHangul = entries.filter {
            it.candidate.language == SourceLangId.KO && it.s.hangul > 0 && it.s.kana == 0
        }.maxWithOrNull(compareBy<AutoCandidateEntry>({ it.s.hangul }, { it.candidate.confidence }))
        if (jaKana != null || koHangul != null) {
            val preferKo = when {
                koHangul == null -> false
                jaKana == null -> true
                else -> {
                    val jc = jaKana!!.candidate.confidence
                    val kc = koHangul!!.candidate.confidence
                    if (jc >= 0f && kc >= 0f && kotlin.math.abs(kc - jc) >= 0.05f) {
                        kc > jc
                    } else {
                        koHangul.s.hangul >= jaKana.s.kana
                    }
                }
            }
            return if (preferKo) {
                AutoOcrChoice(SourceLangId.KO, koHangul!!.index)
            } else {
                AutoOcrChoice(SourceLangId.JA, jaKana!!.index)
            }
        }

        // 2. Hangul returned by another engine (mixed rows).
        val hangulEntry = entries.filter { it.s.hangul > 0 && it.s.kana == 0 }
            .maxByOrNull { it.s.hangul }
        if (hangulEntry != null) {
            val resolved = resolveOcrLanguage(
                hangulEntry.candidate.text, hangulEntry.candidate.language, null, appLanguage,
            )
            return AutoOcrChoice(resolved ?: SourceLangId.KO, hangulEntry.index)
        }

        // 3. Hanzi-only text: Japanese kanji vs Simplified/Traditional Chinese.
        val hanziEntries = entries.filter { it.s.hanzi > 0 && it.s.kana == 0 && it.s.hangul == 0 }
        if (hanziEntries.isNotEmpty()) {
            val zh = hanziEntries.filter { it.candidate.language == SourceLangId.ZH }
                .maxByOrNull { it.s.hanzi }
            val ja = hanziEntries.filter { it.candidate.language == SourceLangId.JA }
                .maxByOrNull { it.s.hanzi }
            val zhText = zh?.candidate?.text
            val jaText = ja?.candidate?.text
            if (zh != null && zhText != null && looksSimplifiedChinese(zhText)) {
                return AutoOcrChoice(SourceLangId.ZH, zh.index)
            }
            if (ja != null && jaText != null && looksJapaneseKanjiOnly(jaText)) {
                return AutoOcrChoice(SourceLangId.JA, ja.index)
            }
            if (zh != null && zhText != null && looksTraditionalChinese(zhText)) {
                return AutoOcrChoice(SourceLangId.ZH_HANT, zh.index)
            }
            if (appLanguage == SourceLangId.JA && ja != null) {
                return AutoOcrChoice(SourceLangId.JA, ja.index)
            }
            if ((appLanguage == SourceLangId.ZH || appLanguage == SourceLangId.ZH_HANT) && zh != null) {
                return AutoOcrChoice(resolveChineseScript(zh.candidate.text, appLanguage), zh.index)
            }
            if (zh != null && ja != null) {
                val zc = zh.candidate.confidence
                val jc = ja.candidate.confidence
                if (zc >= 0f && jc >= 0f) {
                    if (zc - jc >= 0.05f) {
                        return AutoOcrChoice(resolveChineseScript(zh.candidate.text, appLanguage), zh.index)
                    }
                    if (jc - zc >= 0.05f) return AutoOcrChoice(SourceLangId.JA, ja.index)
                }
                // Ambiguous traditional-style kanji: Japanese is the primary
                // retro-game case for kanji-only menus.
                return AutoOcrChoice(SourceLangId.JA, ja.index)
            }
            if (zh != null) {
                return AutoOcrChoice(resolveChineseScript(zh.candidate.text, appLanguage), zh.index)
            }
            if (ja != null && jaText != null) {
                if (looksSimplifiedChinese(jaText)) {
                    return AutoOcrChoice(resolveChineseScript(jaText, appLanguage), ja.index)
                }
                if (looksTraditionalChinese(jaText)) {
                    return AutoOcrChoice(resolveChineseScript(jaText, appLanguage), ja.index)
                }
                return AutoOcrChoice(SourceLangId.JA, ja.index)
            }
            val other = hanziEntries.maxByOrNull { it.s.hanzi }!!
            val resolved = resolveOcrLanguage(
                other.candidate.text, other.candidate.language, null, appLanguage,
            ) ?: SourceLangId.ZH
            return AutoOcrChoice(resolved, other.index)
        }

        // 4. Latin-only text is English, preferring the Latin OCR pass.
        val latinEntries = entries.filter { it.s.latin > 0 && it.s.cjk == 0 }
        if (latinEntries.isNotEmpty()) {
            val chosen = latinEntries.filter { it.candidate.language == SourceLangId.EN }
                .maxByOrNull { it.s.latin }
                ?: latinEntries.maxByOrNull { it.s.latin }!!
            return AutoOcrChoice(SourceLangId.EN, chosen.index)
        }

        // 5. Residual mixed/symbol-adjacent results: best native script fit.
        val best = entries.maxByOrNull { entry ->
            val s = entry.s
            when (entry.candidate.language) {
                SourceLangId.KO -> s.hangul * 3f - s.kana * 2f + s.latin * 0.2f
                SourceLangId.JA -> s.kana * 3f + s.hanzi * 0.5f - s.hangul * 2f + s.latin * 0.2f
                SourceLangId.ZH -> s.hanzi * 2f - s.kana * 2f - s.hangul * 2f + s.latin * 0.2f
                else -> s.latin * 1.5f - s.kana - s.hangul - s.hanzi
            }
        } ?: return null
        val resolved = resolveOcrLanguage(
            best.candidate.text, best.candidate.language, null, appLanguage,
        ) ?: best.candidate.language
        return AutoOcrChoice(resolved, best.index)
    }

    /** True when OpenCC says the text is written in Simplified Chinese: it is
     *  already Simplified (toSimple is a no-op) and changes when converted to
     *  Traditional. Japanese shinjitai do not satisfy this. */
    private fun looksSimplifiedChinese(text: String): Boolean {
        val hanzi = buildString {
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                i += Character.charCount(cp)
                if (isHanziCp(cp)) appendCodePoint(cp)
            }
        }
        if (hanzi.isEmpty()) return false
        val traditional = runCatching { ZhConverterUtil.toTraditional(hanzi) }.getOrNull() ?: return false
        val simplified = runCatching { ZhConverterUtil.toSimple(hanzi) }.getOrNull() ?: return false
        return traditional != hanzi && simplified == hanzi
    }

    /** Common Traditional-Chinese-only characters absent from Japanese usage
     *  (遊戲, 存檔, 讀取, 繼續, 選擇, 裝備, 攻擊, 防禦, 說明, 戰鬥 ...). */
    private const val TRADITIONAL_CHINESE_MARKERS =
        "戲體點檔續繼擇單們這說為與來學國會關對讀擊禦裝讓變邊還錢鐵髮鬥戰劍藥醫歲歸團圖獸獵錄驗經儲"

    private fun looksTraditionalChinese(text: String): Boolean =
        text.any { it in TRADITIONAL_CHINESE_MARKERS }

    /** Kanji-only Japanese markers that Chinese does not use (iteration mark,
     *  katakana-like okurigana markers). */
    private fun looksJapaneseKanjiOnly(text: String): Boolean =
        text.any { it in "々〆ヶ" }

    private fun resolveChineseScript(text: String, appLanguage: SourceLangId): SourceLangId {
        val fallback = if (appLanguage == SourceLangId.ZH_HANT) SourceLangId.ZH_HANT else SourceLangId.ZH
        return GbaLanguageDetector.detectChineseScript(text, fallback)
    }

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
        val lineConfidences = result.groups.flatMap { it.lines }.map { it.confidence }.filter { it > 0f }
        val avgConfidence = if (lineConfidences.isEmpty()) -1f else lineConfidences.average().toFloat()
        val dominantLineHeight = result.groups.flatMap { it.lines }
            .maxOfOrNull { it.bounds.height() } ?: 0
        val pieces = ArrayList<GamePiece>()
        for (group in result.groups) {
            if (BuildConfig.DEBUG) {
                group.lines.forEach { line ->
                    android.util.Log.d(
                        "GbaOcrLine",
                        "conf=${"%.2f".format(line.confidence)} h=${line.bounds.height()} " +
                            "text=${line.text.take(40)}",
                    )
                }
            }
            val rawPieces = dedupeGroupLines(group.lines)
            val frameHeight = bitmap.height.coerceAtLeast(1)
            val linePieces = rawPieces.filterNot { piece ->
                isDecorativeOcrNoise(piece.text) ||
                    isLowConfidenceNoise(piece, dominantLineHeight) ||
                    isTinyEdgeFragment(piece, dominantLineHeight, frameHeight)
            }
            if (rawPieces.isEmpty()) {
                cleanGameItem(group.text)
                    .takeIf { it.isNotBlank() && !isDecorativeOcrNoise(it) }
                    ?.let { text ->
                        val rect = android.graphics.Rect(group.bounds)
                        pieces.add(GamePiece(text, rect, listOf(GamePieceLine(text, rect))))
                    }
                continue
            }
            if (linePieces.isEmpty()) continue
            if (linePieces.size == 1) {
                pieces.add(linePieces[0])
                continue
            }
            if (shouldMergeWrappedGroup(linePieces)) {
                val mergedText = linePieces.joinToString("\n") { it.text.trim() }
                val bounds = android.graphics.Rect(
                    linePieces.minOf { it.bounds.left },
                    linePieces.minOf { it.bounds.top },
                    linePieces.maxOf { it.bounds.right },
                    linePieces.maxOf { it.bounds.bottom },
                )
                val confidences = linePieces.map { it.confidence }.filter { it > 0f }
                val mergedConfidence = if (confidences.isEmpty()) 0f else confidences.average().toFloat()
                pieces.add(
                    GamePiece(
                        text = mergedText,
                        bounds = bounds,
                        lines = linePieces.flatMap { it.lines },
                        confidence = mergedConfidence,
                    ),
                )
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
                val lines = pendingProse.flatMap { it.lines }
                pieces.add(GamePiece(text, bounds, lines))
                pendingProse.clear()
            }
            for (piece in linePieces) {
                val compactLength = piece.text.count { !it.isWhitespace() }
                if (compactLength <= SHORT_LINE_MAX_CHARS) {
                    flushProse()
                    pieces.add(piece)
                } else {
                    // Wrapped prose lines of one sentence merge, but a line
                    // that already ends a sentence starts the next sentence
                    // as its own item instead of dragging it into the
                    // previous translation, grammar or log entry.
                    if (pendingProse.isNotEmpty() && endsSentenceLine(pendingProse.last().text)) {
                        flushProse()
                    }
                    pendingProse.add(piece)
                }
            }
            flushProse()
        }
        if (pieces.isEmpty()) {
            val fallback = cleanOcrText(result.fullText)
            if (fallback.isBlank()) return ItemResult(emptyList(), emptyList())
            return ItemResult(
                fallback.split('\n').map { it.trim() }.filter { it.isNotEmpty() },
                emptyList(),
                confidence = avgConfidence,
            )
        }

        // Partition pieces into independent screen panels first (dual-screen
        // NDS/3DS frames: stacked top/bottom or side-by-side left/right), so
        // two screens never get glued onto one row and each screen is read in
        // its own top-to-bottom order.
        val prepW = bitmap.width.coerceAtLeast(1).toFloat()
        val prepH = bitmap.height.coerceAtLeast(1).toFloat()
        val pieceBoxes = pieces.map { piece ->
            NormBox(
                (piece.bounds.left / prepW).coerceIn(0f, 1f),
                (piece.bounds.top / prepH).coerceIn(0f, 1f),
                (piece.bounds.right / prepW).coerceIn(0f, 1f),
                (piece.bounds.bottom / prepH).coerceIn(0f, 1f),
            )
        }
        val panels = splitDualScreenPanels(pieceBoxes, bitmap.width, bitmap.height)
        for ((panelIndex, indices) in panels.withIndex()) {
            for (index in indices) {
                pieces[index] = pieces[index].copy(panel = panelIndex)
            }
        }

        // Cluster pieces into visual rows by vertical overlap, then read each
        // row left to right. Same-row labels join with one space; rows are
        // separated by newlines. Pieces from different screen panels never
        // join a row; panels are read in screen order.
        val rows = ArrayList<MutableList<GamePiece>>()
        val rowBounds = ArrayList<android.graphics.Rect>()
        val rowPanels = ArrayList<Int>()
        for (piece in pieces.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))) {
            var placed = false
            if (piece.lines.size <= 1) {
                for (i in rows.indices) {
                    if (rowPanels[i] == piece.panel &&
                        rows[i].all { it.lines.size <= 1 } &&
                        sameVisualRow(rowBounds[i], piece.bounds)
                    ) {
                        rows[i].add(piece)
                        rowBounds[i].union(piece.bounds)
                        placed = true
                        break
                    }
                }
            }
            if (!placed) {
                rows.add(mutableListOf(piece))
                rowBounds.add(android.graphics.Rect(piece.bounds))
                rowPanels.add(piece.panel)
            }
        }
        val items = ArrayList<String>()
        val boxes = ArrayList<android.graphics.Rect>()
        val lineBoxes = ArrayList<List<android.graphics.Rect>>()
        val lineCharBoxes = ArrayList<List<List<android.graphics.Rect?>>>()
        val rowOrder = rows.indices.sortedWith(
            compareBy({ rowPanels[it] }, { rowBounds[it].top }, { rowBounds[it].left }),
        )
        for (rowIndex in rowOrder) {
            val ordered = rows[rowIndex].sortedBy { it.bounds.left }
            // Drop fragments fully contained in a fuller piece on the same row.
            val kept = ordered.filterIndexed { i, piece ->
                ordered.indices.none { j ->
                    j != i && ordered[j].text.length > piece.text.length && ordered[j].text.contains(piece.text)
                }
            }
            if (kept.isEmpty()) continue
            val single = kept.singleOrNull()
            val text: String
            val itemLines: List<GamePieceLine>
            if (single != null) {
                text = single.text.trim()
                itemLines = if (single.lines.isNotEmpty() && single.lines.joinToString("\n") { it.text } == text) {
                    single.lines
                } else {
                    listOf(GamePieceLine(text, android.graphics.Rect(rowBounds[rowIndex])))
                }
            } else {
                text = kept.joinToString(" ") { it.text }.trim()
                if (kept.all { it.lines.size <= 1 }) {
                    val rowChars = ArrayList<android.graphics.Rect?>()
                    kept.forEachIndexed { idx, piece ->
                        if (idx > 0) rowChars.add(null)
                        val lineChars = piece.lines.firstOrNull()?.charBoxes
                        if (lineChars != null && lineChars.size == piece.text.length) {
                            rowChars.addAll(lineChars)
                        } else {
                            repeat(piece.text.length) { rowChars.add(null) }
                        }
                    }
                    // map char boxes to the trimmed joined text; kept texts are
                    // already trimmed, so joined length matches.
                    itemLines = listOf(
                        GamePieceLine(
                            text,
                            android.graphics.Rect(rowBounds[rowIndex]),
                            if (rowChars.size == text.length) rowChars else emptyList(),
                        ),
                    )
                } else {
                    itemLines = listOf(GamePieceLine(text, android.graphics.Rect(rowBounds[rowIndex])))
                }
            }
            if (text.isNotEmpty()) {
                items.add(text)
                boxes.add(android.graphics.Rect(rowBounds[rowIndex]))
                lineBoxes.add(itemLines.map { android.graphics.Rect(it.bounds) })
                lineCharBoxes.add(itemLines.map { it.charBoxes })
            }
        }
        return ItemResult(items, boxes, lineBoxes, lineCharBoxes, avgConfidence)
    }

    /**
     * True when the lines of one OCR group are a wrapped dialogue paragraph
     * (e.g. "誰か……誰かが" + "やったことにするんだ") rather than separate
     * stacked menu choices ("はじめから" + "ホームページごっこ"). A long line
     * or a line ending mid-sentence/on an ellipsis marks prose; a closing
     * sentence only on the final line does too. Keeping those lines in one
     * item makes the sentence tab translate the whole utterance instead of
     * two fragments.
     */
    private fun shouldMergeWrappedGroup(lines: List<GamePiece>): Boolean =
        shouldMergeWrappedTexts(lines.map { it.text })

    internal fun shouldMergeWrappedTextsForTest(lines: List<String>): Boolean =
        shouldMergeWrappedTexts(lines)

    private fun shouldMergeWrappedTexts(rawLines: List<String>): Boolean {
        if (rawLines.size < 2) return false
        val texts = rawLines.map { it.trim() }.filter { it.isNotEmpty() }
        if (texts.size < 2) return false
        val anyLong = texts.any { line ->
            line.count { !it.isWhitespace() } > SHORT_LINE_MAX_CHARS
        }
        val continues = texts.dropLast(1).any { line ->
            !endsSentenceLine(line) && endsMidSentenceOcr(line)
        }
        val onlyFinalClosed = endsSentenceLine(texts.last()) &&
            texts.dropLast(1).none { endsSentenceLine(it) }
        return anyLong || continues || onlyFinalClosed
    }

    private fun isTinyEdgeFragment(
        piece: GamePiece,
        dominantLineHeight: Int,
        frameHeight: Int,
    ): Boolean = isTinyEdgeFragmentText(
        text = piece.text,
        height = piece.bounds.height(),
        dominantLineHeight = dominantLineHeight,
        centerY = (piece.bounds.top + piece.bounds.bottom) / 2,
        frameHeight = frameHeight,
    )

    internal fun isTinyEdgeFragmentForTest(
        text: String,
        height: Int,
        dominantLineHeight: Int,
        centerY: Int,
        frameHeight: Int,
    ): Boolean = isTinyEdgeFragmentText(text, height, dominantLineHeight, centerY, frameHeight)

    /**
     * Small kana/kanji fragments hugging the top or bottom screen edge (or
     * tiny enough to be a fraction of real game text) are decorative border
     * misreads. Keeping them out before rows are assembled stops a top frame
     * from turning into a sentence of random kana. Real small labels that
     * carry digits/Latin/punctuation, or sit in the body of the screen at
     * normal label size, are preserved.
     */
    private fun isTinyEdgeFragmentText(
        text: String,
        height: Int,
        dominantLineHeight: Int,
        centerY: Int,
        frameHeight: Int,
    ): Boolean {
        if (dominantLineHeight <= 0 || frameHeight <= 0 || height <= 0) return false
        val compact = text.filterNot { it.isWhitespace() }
        if (compact.isEmpty()) return true
        if (height >= dominantLineHeight * 0.55f) return false
        if (compact.length > 4) return false
        if (compact.any { it !in '\u3040'..'\u30ff' && it !in '\u4e00'..'\u9fff' && it !in '\u3400'..'\u4dbf' }) {
            return false
        }
        val nearEdge = centerY < frameHeight * 0.18f || centerY > frameHeight * 0.82f
        return nearEdge || height < dominantLineHeight * 0.35f
    }

    private fun endsMidSentenceOcr(text: String): Boolean {
        val t = text.trimEnd()
        if (t.isEmpty()) return false
        if (t.endsWith("…") || t.endsWith("...") || t.endsWith("‥")) return true
        val last = t.last()
        if (last in "、，,：:;；「『（(【[〈《“") return true
        return last in "のをにはがでとおへやてばしも"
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
            cleanGameItem(line.text).takeIf { it.isNotBlank() }?.let { text ->
                val rect = android.graphics.Rect(line.bounds)
                val chars = charBoxesForLine(line, text)
                GamePiece(
                    text,
                    rect,
                    listOf(GamePieceLine(text, rect, chars)),
                    confidence = line.confidence,
                ) to line.confidence
            }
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

    /**
     * True when [text] closes a sentence (terminal punctuation, allowing a
     * closing quote/bracket after it). Ellipses are not a close: dialogue
     * trailing off usually continues on the next wrapped line.
     */
    internal fun endsSentenceLine(text: String): Boolean {
        val t = text.trimEnd()
        if (t.isEmpty()) return false
        if (t.endsWith("…") || t.endsWith("...") || t.endsWith("‥")) return false
        fun terminal(c: Char) = c in "。．！？!?."
        val last = t.last()
        if (terminal(last)) return true
        if (last in "」』）)\"”’'") {
            val before = t.dropLast(1).trimEnd()
            return before.isNotEmpty() && terminal(before.last())
        }
        return false
    }

    /** Map OCR per-character boxes to [cleaned] text, null where unmatched. */
    private fun charBoxesForLine(
        line: com.huabi.lens.OcrManager.LineBox,
        cleaned: String,
    ): List<android.graphics.Rect?> {
        if (cleaned.isEmpty() || line.symbols.isEmpty()) return emptyList()
        val start = line.text.indexOf(cleaned)
        if (start < 0) return emptyList()
        val out = arrayOfNulls<android.graphics.Rect>(cleaned.length)
        for (sym in line.symbols) {
            val rel = sym.charOffset - start
            val count = sym.text.length.coerceAtLeast(1)
            for (k in 0 until count) {
                val idx = rel + k
                if (idx in out.indices) out[idx] = android.graphics.Rect(sym.bounds)
            }
        }
        return if (out.any { it != null }) out.toList() else emptyList()
    }

    private const val EDGE_BULLETS = "□■▪▫●○◎◇◆▶►▸▹▻◀◁◂◃✓✔》〉›»→⇒➤➢"
    private const val LEADING_ARROWS = "▶►▸▹▻◀◁◂◃》〉›»→⇒➤➢>≫"

    private fun isCjkChar(c: Char): Boolean =
        c in '\u3040'..'\u30ff' || c in '\u4e00'..'\u9fff' ||
            c in '\u3400'..'\u4dbf' || c in '\uac00'..'\ud7a3'

    private fun isHiraganaOrHan(c: Char): Boolean =
        c in '\u3040'..'\u309f' || c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf'

    /**
     * Strip OCR misreads of small menu bullets, checkboxes and the selection
     * cursor at the edges. Game menus draw a small triangle or arrow before
     * the selected row; OCR reads it as a punctuation arrow ("》"), "D", "b"
     * or a stray checkbox, which then breaks tokenization and translation
     * ("》はじめから" translated as "> from the beginning."). A leading D is
     * only treated as the cursor when it sits before Japanese text (space or
     * punctuation separated, or directly before hiragana/kanji), so English
     * lines like "Do it" or "Dr. Mario" stay intact.
     */
    private fun cleanGameItem(raw: String): String {
        var cleaned = cleanOcrText(raw)
        if (cleaned.isEmpty()) return cleaned
        cleaned = cleaned.trim { it in EDGE_BULLETS || it.isWhitespace() }
        var changed = true
        while (changed && cleaned.isNotEmpty()) {
            changed = false
            val first = cleaned.first()
            if (first in LEADING_ARROWS) {
                cleaned = cleaned.drop(1).trimStart()
                changed = true
                continue
            }
            if (first == 'レ' || first == 'ト') {
                val next = cleaned.getOrNull(1)
                if (next != null && isHiraganaOrHan(next)) {
                    cleaned = cleaned.drop(1).trimStart()
                    changed = true
                    continue
                }
            }
            if (first == 'D' || first == 'd') {
                val rest = cleaned.drop(1)
                val after = rest.trimStart()
                val next = after.firstOrNull()
                val separated = rest.isEmpty() || rest.first().isWhitespace() ||
                    rest.first() in ".:)-|]"
                val cursor = next != null && if (separated) {
                    isCjkChar(next)
                } else {
                    // Directly attached D before Japanese text ("Dはじめから").
                    // Exclude katakana so labels like "Dボタン" survive.
                    isHiraganaOrHan(next)
                }
                if (cursor) {
                    cleaned = after
                    changed = true
                    continue
                }
            }
        }
        cleaned = cleaned.trim { it in EDGE_BULLETS || it.isWhitespace() }
        return repairOcrJapanese(cleaned)
    }

    /**
     * Small, conservative repairs for high-frequency OCR slips seen on pixel
     * fonts: a menu cursor misread as a leading kana (じ/し/レ) before a known
     * word, and dakuten moved/added on こ in common words (おとごのこ ->
     * おとこのこ, おんなのご -> おんなのこ). Without this, "おんなのご!" has no
     * dictionary entry and machine translation invents nonsense ("shhhh").
     */
    private fun repairOcrJapanese(text: String): String {
        if (text.isEmpty()) return text
        var out = text
        val known = listOf(
            "おとこのこ", "おんなのこ", "おとごのこ", "おとこのご", "おんなのご",
            "はじめから", "つづきから", "おわる", "つづける",
        )
        for (word in known) {
            for (prefix in listOf("じ", "し", "レ", "ト")) {
                val bad = prefix + word
                if (out.startsWith(bad)) {
                    val next = out.getOrNull(bad.length)
                    if (next == null || next in "！!…。？?") {
                        out = out.removePrefix(prefix)
                        break
                    }
                }
            }
        }
        return out
            .replace("おとごのこ", "おとこのこ")
            .replace("おとこのご", "おとこのこ")
            .replace("おんなのご", "おんなのこ")
            .replace("おなまえをどうそ", "おなまえをどうぞ")
            .replace("ホームページだっこ", "ホームページごっこ")
            .replace("ほーむぺーじだっこ", "ほーむぺーじごっこ")
    }

    internal fun cleanGameItemForTest(raw: String): String = cleanGameItem(raw)

    /**
     * Decorative game frames and background tiles occasionally OCR as a
     * short run of kana/kanji (border patterns like "いきき記き記き記" or
     * "学学恋"). These are not dialogue: drop lines with repeated bigrams, a
     * single kana dominating an unpunctuated run, or short kanji-only
     * fragments containing an adjacent duplicate (Japanese writes
     * reduplication with 々, not doubled kanji). Real sentences have
     * punctuation, common particles and varied glyphs, so they survive.
     */
    internal fun isDecorativeOcrNoise(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return true
        val compact = t.filterNot { it.isWhitespace() }
        if (compact.isEmpty()) return true
        if (compact.none { it.isLetterOrDigit() }) return true
        // A lone lowercase Latin letter ("r", "t") is almost always an OCR
        // speck from artwork, not a game label. Filtering it keeps a textless
        // cutscene from flipping a Japanese game to "English" with "r".
        if (compact.length == 1 && compact[0] in 'a'..'z') return true
        val hasPunctuation = compact.any { it in "。、！？!?.,:;「」『』（）()…" }
        val kana = compact.count { it in '\u3040'..'\u30ff' }
        val han = compact.count { it in '\u4e00'..'\u9fff' || it in '\u3400'..'\u4dbf' }
        val latin = compact.count { it in 'A'..'Z' || it in 'a'..'z' }
        if (!hasPunctuation && latin == 0 && kana == 0 && han in 1..4) {
            val cjk = compact.filter { it in '\u4e00'..'\u9fff' || it in '\u3400'..'\u4dbf' }
            if (cjk.zipWithNext().any { (a, b) -> a == b }) return true
        }
        if (!hasPunctuation && compact.length >= 5) {
            val cjkRun = compact.filter {
                it in '\u3040'..'\u30ff' || it in '\u4e00'..'\u9fff' || it in '\u3400'..'\u4dbf'
            }
            if (cjkRun.length >= 5) {
                val counts = cjkRun.groupingBy { it }.eachCount()
                val maxFreq = counts.values.maxOrNull() ?: 0
                val bigrams = LinkedHashMap<String, Int>()
                for (i in 0 until cjkRun.length - 1) {
                    val bg = cjkRun.substring(i, i + 2)
                    bigrams[bg] = (bigrams[bg] ?: 0) + 1
                }
                val maxBigram = bigrams.values.maxOrNull() ?: 0
                if (maxBigram >= 3) return true
                if (cjkRun.length >= 8 && maxFreq.toFloat() / cjkRun.length >= 0.34f &&
                    counts.size <= 5
                ) return true
                if (kana > 0 && maxFreq * 4 >= cjkRun.length * 3) return true
                // Decorative pixel borders often OCR as alternating hiragana
                // and isolated katakana fragments ("アたセまルをキわを...")
                // with no real word runs. Natural mixed-kana sentences keep
                // katakana together in loanword runs and have varied glyphs.
                if (cjkRun.length >= 7) {
                    var isolatedKatakana = 0
                    var runLen = 0
                    for (ch in cjkRun) {
                        if (ch in '\u30a1'..'\u30ff') {
                            runLen++
                        } else {
                            if (runLen == 1) isolatedKatakana++
                            runLen = 0
                        }
                    }
                    if (runLen == 1) isolatedKatakana++
                    val hira = cjkRun.count { it in '\u3041'..'\u3096' }
                    val kata = cjkRun.count { it in '\u30a1'..'\u30fa' }
                    if (isolatedKatakana >= 3) return true
                    if (cjkRun.length >= 9 && hira >= 4 && kata >= 2 &&
                        maxFreq.toFloat() / cjkRun.length >= 0.25f && counts.size <= 12
                    ) return true
                }
            }
        }
        return false
    }

    internal fun isDecorativeOcrNoiseForTest(text: String): Boolean = isDecorativeOcrNoise(text)

    /**
     * Low-confidence border/background specks that OCR still turns into a
     * short kana/kanji string (e.g. a lone 学 at confidence 0.45 inside a
     * bubble frame, less than half the height of real game text). Real short
     * menu labels share the game's main text height, so they survive.
     */
    private fun isLowConfidenceNoise(piece: GamePiece, dominantLineHeight: Int): Boolean {
        val c = piece.confidence
        if (c <= 0f) return false
        if (c < 0.35f) return true
        val h = piece.bounds.height()
        val small = dominantLineHeight > 0 && h > 0 && h < dominantLineHeight * 0.70f
        return c < 0.65f && small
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
        val s = scriptCounts(text)
        val kana = s.kana
        val hangul = s.hangul
        val hanzi = s.hanzi
        val latin = s.latin
        val cjk = s.cjk
        if (cjk == 0 && latin == 0 && s.other == 0) return null
        // Hangul is a strong Korean signal even in mixed UI rows such as
        // "HP 회복", "ATK 50 힘" or "Exp 50 획득": a Latin stat label must not
        // flip the line to English while Korean syllables are present.
        if (hangul > 0 && kana == 0 && hanzi == 0) return SourceLangId.KO
        if (hangul > 0 && hangul * 2 >= latin) return SourceLangId.KO
        // Kana beats a Latin tie (HP 回復); a strict Latin majority still wins
        // for English labels with a stray CJK glyph (Save セーブ).
        if (kana > 0 && latin <= cjk) return SourceLangId.JA
        if (latin > 0 && latin > cjk) return SourceLangId.EN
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
            // Hanzi-only text picks Simplified vs Traditional from the glyphs
            // themselves. A non-CJK app language must not turn an OpenCC tie
            // ("中文") into English; fall back to Japanese only when the app
            // language itself is Japanese (existing behavior).
            val fallback = when (appLanguage) {
                SourceLangId.JA, SourceLangId.ZH, SourceLangId.ZH_HANT -> appLanguage
                SourceLangId.EN -> if (headerHint == SourceLangId.ZH_HANT) SourceLangId.ZH_HANT else SourceLangId.ZH
                else -> if (headerHint == SourceLangId.ZH_HANT) SourceLangId.ZH_HANT else SourceLangId.ZH
            }
            return GbaLanguageDetector.detectChineseScript(text, fallback)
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
        cp in 0x3041..0x3096 || cp in 0x30A1..0x30FA || cp in 0x31F0..0x31FF || cp in 0xFF66..0xFF9F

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
    private val JP_MONTH_DAY = Regex("([^\\s月]{1,2})\\s*月\\s*([^\\s日]{1,2})\\s*日")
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
            "${repairDigitSlot(m.groupValues[1])}月${repairDigitSlot(m.groupValues[2])}日"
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
        part.length == 1 && (isKana(part[0]) || isHanzi(part[0]) || isHangul(part[0]))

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
        // Common menu prompts whose literal phrase confuses the small offline
        // NMT model (name entry screens appear at the start of many RPGs).
        if (target == "en") {
            val key = clean.trimEnd { it in "！!？?…。、.," }.trim()
            val override = COMMON_EN_LINE_OVERRIDES[key]
            if (override != null) return Translation(formatDictionaryGloss(override, clean), failed = false)
        }
        // Short standalone menu/dialogue labels ("おとこのこ！", "おんなのこ！",
        // "セーブ", "はじめまして！") translate far better from the installed
        // dictionary than from a tiny phrase NMT model, which tends to
        // romanize or hallucinate single words ("Otoko!", "nyako!"). Only a
        // short punctuation-trimmed word with no spaces takes this route; real
        // sentences still go to the sentence translator.
        val shortWord = clean.trimEnd { it in "！!？?…。、.," }.trim()
        if (shortWord.isNotEmpty() && shortWord.length <= 8 && shortWord.none { it.isWhitespace() } &&
            (source == SourceLangId.JA || source == SourceLangId.ZH ||
                source == SourceLangId.ZH_HANT || source == SourceLangId.KO)
        ) {
            val gloss = try {
                dictionaryTranslation(ctx, shortWord, source)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (!gloss.isNullOrBlank() &&
                !com.huabi.lens.language.OfflineFallbackTranslators.isDegenerateTranslation(gloss)
            ) {
                val formatted = formatDictionaryGloss(gloss, clean)
                val localized = if (target == "zh") {
                    localizeNewsTranslation(formatted, target, prefs.targetChineseVariant)
                } else {
                    formatted
                }
                return Translation(localized, failed = false)
            }
        }
        return try {
            val translated = withContext(Dispatchers.IO) {
                val engine = OfflineFallbackTranslators.forSentencePair(sourceCode, target)
                    ?: return@withContext null
                engine.translate(clean)
            }?.trim()
            if (translated.isNullOrEmpty() ||
                com.huabi.lens.language.OfflineFallbackTranslators.isDegenerateTranslation(translated)
            ) {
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

    /** Frequent standalone game prompts with a checked English rendering. */
    private val COMMON_EN_LINE_OVERRIDES = mapOf(
        "おなまえをどうぞ" to "Please enter your name",
        "おなまえをどうぞ!" to "Please enter your name!",
        "おなまえをどうぞ！" to "Please enter your name!",
        "きみのなまえ" to "Your name",
        "キミのなまえ" to "Your name",
        "なまえをいれてください" to "Please enter a name",
    )

    /** Sentence-style presentation for a dictionary gloss used as a line
     *  translation: capital first letter, keep !/? from the source line. */
    private fun formatDictionaryGloss(gloss: String, sourceLine: String): String {
        var out = gloss.trim()
        if (out.isEmpty()) return out
        if (out.first().isLowerCase()) out = out.replaceFirstChar { it.uppercaseChar() }
        while (out.isNotEmpty() && out.last() in ".;；。") out = out.dropLast(1).trimEnd()
        val suffix = when (sourceLine.trimEnd().lastOrNull()) {
            '！', '!' -> "!"
            '？', '?' -> "?"
            else -> ""
        }
        if (suffix.isNotEmpty() && !out.endsWith(suffix)) out += suffix
        return out
    }

    /** First concise dictionary gloss for a short single word, or null. */
    private suspend fun dictionaryTranslation(
        ctx: Context,
        word: String,
        source: SourceLangId,
    ): String? {
        if ((source == SourceLangId.ZH || source == SourceLangId.ZH_HANT) &&
            !LanguagePackStore.isInstalled(ctx.applicationContext, SourceLangId.ZH)
        ) return null
        val engine = try {
            SourceLanguageEngines.get(ctx.applicationContext, source)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } ?: return null
        val response = try {
            withContext(Dispatchers.IO) { engine.lookup(word, null) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } ?: return null
        val gloss = response.entries.asSequence()
            .flatMap { it.senses.asSequence() }
            .flatMap { it.targetDefinitions.asSequence() }
            .map { it.trim().trimEnd(';', '；', '.', '。') }
            .firstOrNull { it.isNotEmpty() }
            ?: return null
        // Reject an unexpected source-script definition.
        if (gloss.any { it in '\u3040'..'\u30ff' }) return null
        return gloss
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
                            engine?.tokenizeForBoxes(line).orEmpty()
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
                        engine?.tokenizeForBoxes(line).orEmpty()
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
        // Every occurrence keeps its own token id and position so repeated
        // particles or names each get an on-screen box, tap target and linked
        // source span. Lookup results are cached by word key upstream, so
        // repeated words still resolve once.
        val out = ArrayList<Token>(chosen.size)
        for (token in chosen) {
            if (token.surface.isBlank()) continue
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
