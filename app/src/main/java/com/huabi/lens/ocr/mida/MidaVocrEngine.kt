package com.huabi.lens.ocr.mida

import android.util.Log
import com.huabi.lens.language.TextOrientation
import com.huabi.lens.ocr.composites.DetectThenRecognize
import com.huabi.lens.ocr.core.OcrBox
import com.huabi.lens.ocr.core.OcrCapabilities
import com.huabi.lens.ocr.core.OcrEngine
import com.huabi.lens.ocr.core.OcrImage
import com.huabi.lens.ocr.core.OcrOrientationSupport
import com.huabi.lens.ocr.core.DetectedRegion
import com.huabi.lens.ocr.core.TextDetector
import com.huabi.lens.ocr.core.TextRecognizer
import com.huabi.lens.ocr.registry.OcrPackModelHelper
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor

/**
 * [TextDetector] over the mida line detector. Emits one [DetectedRegion] per
 * line (horizontal or vertical) with the raw line box and confidence; the
 * recognizer expands that box into the crop the VOCR6 models were trained to
 * read. Like the other neural readers, it self-preprocesses (the model does
 * its own RGB normalization and aspect-preserving downscale), so the pipeline
 * passes the original bitmap and no character boxes are emitted here.
 */
class MidaDetector(private val session: MidaVocrSession) : TextDetector {

    override val capabilities = OcrCapabilities(
        orientation = OcrOrientationSupport.BOTH,
        emitsCharBoxes = false,
        emitsElementBoxes = false,
        wholeRegionInput = false,
        threadSafe = false,
        selfPreprocesses = true,
        emitsSubLineBoxes = false,
    )

    override suspend fun detect(image: OcrImage): List<DetectedRegion> {
        val w = image.bitmap.width
        val h = image.bitmap.height
        if (w <= 0 || h <= 0) return emptyList()
        return session.detect(image.bitmap).mapNotNull { line ->
            val left = floor(line.x0.toDouble()).toInt().coerceIn(0, w - 1)
            val top = floor(line.y0.toDouble()).toInt().coerceIn(0, h - 1)
            val right = ceil(line.x1.toDouble()).toInt().coerceIn(left + 1, w)
            val bottom = ceil(line.y1.toDouble()).toInt().coerceIn(top + 1, h)
            if (right - left < 2 || bottom - top < 2) return@mapNotNull null
            DetectedRegion(
                box = OcrBox.upright(android.graphics.Rect(left, top, right, bottom)),
                quad = null,
                orientation = if (line.vertical) TextOrientation.VERTICAL else TextOrientation.HORIZONTAL,
                confidence = line.confidence.coerceIn(0f, 1f),
            )
        }
    }

    override fun close() { /* session lifecycle is owned by MidaVocrBridge */ }
}

/**
 * [TextRecognizer] over VOCR6. Crops each [DetectedRegion] with the crop
 * expansion the pipeline uses (a little breathing room along the line ends and
 * across its thickness), rotates vertical columns anticlockwise, runs the
 * matching horizontal/vertical CTC recognizer and returns the text plus
 * per-character cells mapped into the source bitmap's coordinates.
 *
 * A single bitmap's pixels are cached across a frame's regions (the composite
 * feeds regions sequentially) to avoid re-reading the whole bitmap per line.
 */
class MidaRecognizer(private val session: MidaVocrSession) : TextRecognizer {

    override val capabilities = OcrCapabilities(
        orientation = OcrOrientationSupport.BOTH,
        emitsCharBoxes = true,
        emitsElementBoxes = false,
        wholeRegionInput = false,
        threadSafe = false,
        selfPreprocesses = true,
        emitsSubLineBoxes = false,
    )

    private var cachedBitmap: android.graphics.Bitmap? = null
    private var cachedPixels: IntArray? = null

    override suspend fun recognize(image: OcrImage, region: DetectedRegion): com.huabi.lens.ocr.core.RecognizedRegion? {
        val src = image.bitmap
        val bw = src.width
        val bh = src.height
        if (bw <= 0 || bh <= 0) return null
        val r = region.box.bounds
        val vertical = region.orientation == TextOrientation.VERTICAL
        val x0 = r.left.toFloat()
        val y0 = r.top.toFloat()
        val x1 = r.right.toFloat()
        val y1 = r.bottom.toFloat()
        val length = if (vertical) y1 - y0 else x1 - x0
        val thickness = if (vertical) x1 - x0 else y1 - y0
        if (length < MIN_LENGTH || thickness < MIN_THICKNESS) return null
        val end = (if (vertical) END_GROW_V else END_GROW_H) * thickness + END_PAD
        val across = (if (vertical) ACROSS_GROW_V else ACROSS_GROW_H) * thickness
        val shift = if (vertical) SHIFT_V else 0f
        val growX0: Float
        val growX1: Float
        val growY0: Float
        val growY1: Float
        if (vertical) {
            growX0 = x0 - across - shift
            growX1 = x1 + across + shift
            growY0 = y0 - end
            growY1 = y1 + end
        } else {
            growX0 = x0 - end
            growX1 = x1 + end
            growY0 = y0 - across
            growY1 = y1 + across
        }
        val cx0 = floor(growX0.toDouble()).toInt().coerceIn(0, bw - 1)
        val cy0 = floor(growY0.toDouble()).toInt().coerceIn(0, bh - 1)
        val cx1 = ceil(growX1.toDouble()).toInt().coerceIn(cx0 + 1, bw)
        val cy1 = ceil(growY1.toDouble()).toInt().coerceIn(cy0 + 1, bh)
        val cw = cx1 - cx0
        val ch = cy1 - cy0
        if (cw < 2 || ch < 2) return null

        val all = pixelsFor(src)
        val crop = IntArray(cw * ch)
        for (row in 0 until ch) {
            System.arraycopy(all, (cy0 + row) * bw + cx0, crop, row * cw, cw)
        }
        val res = session.recognizeCrop(crop, cw, ch, vertical) ?: return null
        if (res.text.isBlank()) return null

        val cropRect = android.graphics.Rect(cx0, cy0, cx1, cy1)
        val box = OcrBox.upright(cropRect)
        val chars = ArrayList<com.huabi.lens.ocr.core.CharBox>(res.chars.size)
        for (c in res.chars) {
            val left: Int; val top: Int; val right: Int; val bottom: Int
            if (vertical) {
                left = cx0; right = cx1
                top = (cy0 + c.x0).toInt().coerceIn(cy0, cy1)
                bottom = (cy0 + c.x1).toInt().coerceIn(cy0, cy1)
            } else {
                left = (cx0 + c.x0).toInt().coerceIn(cx0, cx1)
                right = (cx0 + c.x1).toInt().coerceIn(cx0, cx1)
                top = cy0; bottom = cy1
            }
            if (right <= left || bottom <= top) continue
            chars += com.huabi.lens.ocr.core.CharBox(
                text = c.text,
                box = OcrBox.upright(android.graphics.Rect(left, top, right, bottom)),
                charOffset = c.charOffset,
            )
        }
        val line = com.huabi.lens.ocr.core.RecognizedLine(
            text = res.text,
            box = box,
            orientation = region.orientation,
            chars = chars,
            confidence = res.confidence,
        )
        return com.huabi.lens.ocr.core.RecognizedRegion(
            text = res.text,
            box = box,
            orientation = region.orientation,
            confidence = res.confidence,
            lines = listOf(line),
            origin = com.huabi.lens.ocr.core.RegionOrigin.LINE,
        )
    }

    private fun pixelsFor(bitmap: android.graphics.Bitmap): IntArray {
        cachedPixels?.let { if (cachedBitmap === bitmap) return it }
        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        cachedBitmap = bitmap
        cachedPixels = px
        return px
    }

    override fun close() {
        cachedBitmap = null
        cachedPixels = null
    }

    private companion object {
        // Crop expansion parameters for the horizontal and vertical recognizers.
        const val END_GROW_H = 0.4f
        const val END_GROW_V = 0.15f
        const val END_PAD = 4f
        const val ACROSS_GROW_H = 0f
        const val ACROSS_GROW_V = 0.2f
        const val SHIFT_V = 2f
        const val MIN_LENGTH = 12f
        const val MIN_THICKNESS = 4f
    }
}

/**
 * Owner of the mida + VOCR6 ONNX Runtime sessions (one owner lifecycle, like
 * [com.huabi.lens.ocr.paddle.PaddleOcrBridge]): builds a [DetectThenRecognize]
 * over the bundled pack files, caches the engine per pack key, and closes
 * native sessions only at quiescent teardown (never on an engine switch).
 *
 * Pack layout (`noBackupFilesDir/models/<packKey>/`): `mida_det.onnx`,
 * `vocr_h.onnx`, `vocr_v.onnx`. The pack is bundled in the APK and copied
 * into place on first use by [OcrPackModelHelper.ensureBundledMaterialized].
 */
object MidaVocrBridge {

    private const val TAG = "MidaVocrBridge"

    private val sessions = HashMap<String, MidaVocrSession>()
    private val engines = HashMap<String, OcrEngine>()

    @Synchronized
    fun engine(ctx: android.content.Context, packKey: String): OcrEngine? {
        engines[packKey]?.let { return it }
        val s = sessionFor(ctx, packKey) ?: return null
        return DetectThenRecognize(MidaDetector(s), MidaRecognizer(s)).also { engines[packKey] = it }
    }

    @Synchronized
    fun isLoaded(packKey: String): Boolean = sessions.containsKey(packKey)

    @Synchronized
    fun close(packKey: String) {
        engines.remove(packKey)?.let { runCatching { it.close() } }
        sessions.remove(packKey)?.let { runCatching { it.close() } }
    }

    private fun sessionFor(ctx: android.content.Context, packKey: String): MidaVocrSession? {
        sessions[packKey]?.let { return it }
        val helper = OcrPackModelHelper(packKey)
        helper.ensureBundledMaterialized(ctx)
        val dir = helper.file(ctx)
        val det = File(dir, "mida_det.onnx")
        val recH = File(dir, "vocr_h.onnx")
        val recV = File(dir, "vocr_v.onnx")
        if (!det.exists() || !recH.exists() || !recV.exists()) {
            Log.w(TAG, "models missing in ${dir.absolutePath} " +
                "(det=${det.exists()} recH=${recH.exists()} recV=${recV.exists()}) — falling back")
            return null
        }
        return try {
            MidaVocrSession.create(det, recH, recV)
                .also { sessions[packKey] = it; Log.i(TAG, "mida + VOCR6 session ready ($packKey)") }
        } catch (e: Throwable) {
            Log.e(TAG, "MidaVocrSession.create failed ($packKey) — falling back", e); null
        }
    }

    @Synchronized
    fun close() {
        engines.values.forEach { runCatching { it.close() } }; engines.clear()
        sessions.values.forEach { runCatching { it.close() } }; sessions.clear()
    }
}
