package com.huabi.lens.ui.reader

import android.content.Context
import android.graphics.Bitmap
import com.huabi.lens.OcrManager
import com.huabi.lens.Prefs
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ocr.OcrUsageContext
import com.huabi.lens.reader.BookPage
import kotlinx.coroutines.CancellationException

/** Outcome of an on-page OCR attempt for an image/manga/PDF page. */
sealed interface ReaderPageOcrResult {
    data class Text(val text: String) : ReaderPageOcrResult
    data object NoText : ReaderPageOcrResult
    data object Unavailable : ReaderPageOcrResult
}

/**
 * Extension point for "Look up on page" over image/manga/PDF pages. The reader
 * only depends on this interface so OCR wiring can be swapped or deferred
 * without touching the page viewer.
 */
interface ReaderPageOcrHook {
    suspend fun readPage(ctx: Context, page: BookPage.Image, bitmap: Bitmap): ReaderPageOcrResult

    /** Read [page] with the reader's resolved book language. Defaults to the
     *  3-argument form for existing test/custom hooks. */
    suspend fun readPage(
        ctx: Context,
        page: BookPage.Image,
        bitmap: Bitmap,
        sourceLangId: SourceLangId?,
    ): ReaderPageOcrResult = readPage(ctx, page, bitmap)
}

/**
 * Whole-page OCR hook backed by the app's on-device [OcrManager] pipeline.
 * This is the default for "Look up on page" over image/manga/PDF pages; the
 * reader's OCR layer (off by default) runs the same engine per page.
 */
object OcrManagerReaderOcrHook : ReaderPageOcrHook {
    override suspend fun readPage(ctx: Context, page: BookPage.Image, bitmap: Bitmap): ReaderPageOcrResult =
        readPage(ctx, page, bitmap, null)

    override suspend fun readPage(
        ctx: Context,
        page: BookPage.Image,
        bitmap: Bitmap,
        sourceLangId: SourceLangId?,
    ): ReaderPageOcrResult {
        return try {
            val source = sourceLangId ?: Prefs(ctx).sourceLangId
            val result = OcrManager.instance.recognise(
                bitmap = bitmap,
                source = source,
                documentLayoutBias = true,
                ocrContext = OcrUsageContext.READING,
                filterRuby = source == SourceLangId.JA,
            )
            val text = result?.fullText?.trim().orEmpty()
            if (text.isEmpty()) ReaderPageOcrResult.NoText else ReaderPageOcrResult.Text(text)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            ReaderPageOcrResult.Unavailable
        }
    }
}
