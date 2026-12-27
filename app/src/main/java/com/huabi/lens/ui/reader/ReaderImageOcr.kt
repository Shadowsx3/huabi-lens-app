package com.huabi.lens.ui.reader

import android.content.Context
import android.graphics.Bitmap
import com.huabi.lens.OcrManager
import com.huabi.lens.Prefs
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageEngines
import com.huabi.lens.language.TextOrientation
import com.huabi.lens.ocr.OcrUsageContext
import com.huabi.lens.ocr.ReaderOcrCharInput
import com.huabi.lens.ocr.ReaderOcrLineInput
import com.huabi.lens.ocr.ReaderOcrPageBuilder
import kotlinx.coroutines.CancellationException

/**
 * Pluggable on-device OCR engine for the optional image text layer. Returns
 * positioned lines/words in the coordinate space of the [Bitmap] passed in.
 * Implementations must stay offline and must never run unless the user turned
 * on the OCR text layer setting.
 */
interface ReaderOcrTextEngine {
    suspend fun readPage(ctx: Context, pageIndex: Int, bitmap: Bitmap): ReaderOcrPage

    /** Read a page with an explicit book language so the OCR engine, model
     *  and tokenizer follow the book rather than the app-wide source. Defaults
     *  to the 3-argument form for existing test/custom engines. */
    suspend fun readPage(
        ctx: Context,
        pageIndex: Int,
        bitmap: Bitmap,
        sourceLangId: SourceLangId?,
    ): ReaderOcrPage = readPage(ctx, pageIndex, bitmap)
}

/**
 * Default engine: reuses the app's public on-device OCR facade
 * [OcrManager.instance] (configured with the READING OCR context so manga and
 * books can use their own engine/model preference) and maps its line boxes
 * into the reader's positioned word boxes. Runs off the main thread at the call
 * site.
 *
 * Vertical Japanese lines are split into tokenizer word boxes positioned over
 * the engine's real per-character boxes, with furigana excluded and small kana
 * / punctuation kept with their neighboring word (see [ReaderOcrPageBuilder]).
 */
object OcrManagerTextEngine : ReaderOcrTextEngine {

    override suspend fun readPage(ctx: Context, pageIndex: Int, bitmap: Bitmap): ReaderOcrPage =
        readPage(ctx, pageIndex, bitmap, null)

    override suspend fun readPage(
        ctx: Context,
        pageIndex: Int,
        bitmap: Bitmap,
        sourceLangId: SourceLangId?,
    ): ReaderOcrPage {
        val appCtx = ctx.applicationContext
        val source = sourceLangId ?: try {
            Prefs(appCtx).sourceLangId
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            SourceLangId.JA
        }
        val rawResult: OcrManager.OcrResult? = try {
            OcrManager.instance.recognise(
                bitmap = bitmap,
                source = source,
                documentLayoutBias = true,
                ocrContext = OcrUsageContext.READING,
                // Manga/vertical Japanese must not turn furigana into words.
                filterRuby = source == SourceLangId.JA,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        if (rawResult == null) return emptyPage(pageIndex, bitmap).copy(engineLabel = "unavailable")

        val rawLines = ArrayList<ReaderOcrLineInput>()
        val lines = try {
            rawResult.groups.flatMapIndexed { groupIndex, group ->
                group.lines.map { groupIndex to it }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
        for ((groupIndex, line) in lines) {
            if (line.text.isBlank()) continue
            val bounds = line.bounds
            val chars = line.symbols.map { symbol ->
                val sb = symbol.bounds
                ReaderOcrCharInput(
                    text = symbol.text,
                    left = sb.left.toFloat(),
                    top = sb.top.toFloat(),
                    right = sb.right.toFloat(),
                    bottom = sb.bottom.toFloat(),
                    charOffset = symbol.charOffset,
                )
            }
            rawLines.add(
                ReaderOcrLineInput(
                    text = line.text,
                    left = bounds.left.toFloat(),
                    top = bounds.top.toFloat(),
                    right = bounds.right.toFloat(),
                    bottom = bounds.bottom.toFloat(),
                    vertical = line.orientation == TextOrientation.VERTICAL,
                    chars = chars,
                    groupIndex = groupIndex,
                ),
            )
        }
        if (rawLines.isEmpty()) return emptyPage(pageIndex, bitmap)

        val engine = try {
            SourceLanguageEngines.get(appCtx, source)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        val tokenLists = rawLines.map { line ->
            if (engine == null) {
                emptyList()
            } else {
                try {
                    engine.tokenizeForBoxes(line.text.trim())
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    emptyList()
                }
            }
        }
        return ReaderOcrPageBuilder.buildPage(
            pageIndex = pageIndex,
            imageWidth = bitmap.width,
            imageHeight = bitmap.height,
            rawLines = rawLines,
            tokensByLine = tokenLists,
            engineLabel = "on-device",
            sourceLang = source.code,
        )
    }

    private fun emptyPage(pageIndex: Int, bitmap: Bitmap): ReaderOcrPage = ReaderOcrPage(
        pageIndex = pageIndex,
        imageWidth = bitmap.width,
        imageHeight = bitmap.height,
        lines = emptyList(),
        engineLabel = "on-device",
    )
}
