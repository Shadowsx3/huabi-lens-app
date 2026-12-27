package com.huabi.lens.ocr.mida

import android.graphics.Bitmap
import android.util.Log
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONArray
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * On-device inference for the "mida + VOCR6" Japanese OCR pipeline.
 *
 * Two small models, both run through ONNX Runtime on the CPU:
 *  - **mida** ([detect]): a 4-channel line-map detector. The network sees an
 *    aspect-preserving downscaled RGB image and emits K (line kernel),
 *    O (orientation), A1/A2 (near/far edge distances in stride units) at
 *    stride 8. Connected cells of K above 0.5 become horizontal or vertical
 *    line boxes.
 *  - **VOCR6** ([recognizeGrey]): a CTC line recognizer that reads a 32-px
 *    high grayscale strip. Horizontal lines use VOCR6.2-L; vertical columns
 *    are rotated anticlockwise and read by VOCR6-V, which was trained for
 *    rotated vertical text. The horizontal text is converted back to cells
 *    with the published char-box calibration.
 *
 * The preprocessing here mirrors the model cards and reference Python
 * pipeline (integer luma, dark-text inversion, linear resize to height 32,
 * right-pad to a multiple of 8 by repeating the last column). Thread-safe
 * only under the owning engine's mutex; sessions are closed by [close].
 */
class MidaVocrSession private constructor(
    private val env: OrtEnvironment,
    private val det: OrtSession,
    private val recH: OrtSession,
    private val recV: OrtSession,
    private val vocabH: List<String>,
    private val vocabV: List<String>,
    private val calH: IntArray,
    private val calV: IntArray,
    private val hasSectionsH: Boolean,
    private val maxWidthH: Int,
    private val maxWidthV: Int,
    private val heightH: Int,
    private val heightV: Int,
    private val strideH: Int,
    private val strideV: Int,
) : Closeable {

    data class Line(
        val x0: Float, val y0: Float, val x1: Float, val y1: Float,
        val vertical: Boolean, val confidence: Float,
    )

    data class CharCell(
        val text: String,
        /** Cell start/end along the rotated (reading) axis, in rotated crop px. */
        val x0: Float, val x1: Float,
        val charOffset: Int,
    )

    data class LineResult(
        val text: String,
        val confidence: Float,
        val chars: List<CharCell>,
    )

    // ── Detection ───────────────────────────────────────────────────────────

    /** Detect horizontal and vertical text lines in [bitmap]. Coordinates are
     *  returned in the bitmap's own pixel space. */
    fun detect(bitmap: Bitmap): List<Line> {
        val ow = bitmap.width
        val oh = bitmap.height
        if (ow <= 0 || oh <= 0) return emptyList()
        val (nh, nw) = targetSize(oh, ow, MAX_PIXELS)
        val srcPixels: IntArray
        val rw: Int
        val rh: Int
        if (nw == ow && nh == oh) {
            srcPixels = IntArray(ow * oh)
            bitmap.getPixels(srcPixels, 0, ow, 0, 0, ow, oh)
            rw = ow; rh = oh
        } else {
            val scaled = Bitmap.createScaledBitmap(bitmap, nw, nh, true)
            try {
                srcPixels = IntArray(nw * nh)
                scaled.getPixels(srcPixels, 0, nw, 0, 0, nw, nh)
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
            rw = nw; rh = nh
        }
        val plane = rw * rh
        val input = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val p = srcPixels[i]
            input[i] = ((p ushr 16) and 0xff) / 255f
            input[plane + i] = ((p ushr 8) and 0xff) / 255f
            input[2 * plane + i] = (p and 0xff) / 255f
        }
        val tensor = OnnxTensor.createTensor(env, java.nio.FloatBuffer.wrap(input), longArrayOf(1, 3, rh.toLong(), rw.toLong()))
        val mapsTensor: OnnxTensor
        val shape: LongArray
        val maps: FloatArray
        try {
            tensor.use { t ->
                det.run(mapOf("images" to t)).use { res ->
                    mapsTensor = res.get("maps").orElseThrow { IllegalStateException("mida: no maps output") } as OnnxTensor
                    // Copy out before the result is closed.
                    shape = mapsTensor.info.shape
                    val buf = mapsTensor.floatBuffer
                    maps = FloatArray(buf.remaining())
                    buf.get(maps)
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "mida detect failed", e)
            return emptyList()
        }
        if (shape.size < 4) return emptyList()
        val gh = shape[2].toInt()
        val gw = shape[3].toInt()
        if (gh <= 0 || gw <= 0 || maps.size < 4 * gh * gw) return emptyList()
        val decoded = decodeMaps(maps, gh, gw, rw, rh)
        if (decoded.isEmpty()) return emptyList()
        val sx = rw.toFloat() / ow
        val sy = rh.toFloat() / oh
        return decoded.map { line ->
            Line(
                x0 = (line.x0 / sx).coerceIn(0f, ow.toFloat()),
                y0 = (line.y0 / sy).coerceIn(0f, oh.toFloat()),
                x1 = (line.x1 / sx).coerceIn(0f, ow.toFloat()),
                y1 = (line.y1 / sy).coerceIn(0f, oh.toFloat()),
                vertical = line.vertical,
                confidence = line.confidence,
            )
        }
    }

    private fun decodeMaps(maps: FloatArray, gh: Int, gw: Int, resizedW: Int, resizedH: Int): List<Line> {
        val n = gh * gw
        val kPlane = 0
        val oPlane = n
        val a1Plane = 2 * n
        val a2Plane = 3 * n
        val kp = FloatArray(n)
        val orient = FloatArray(n)
        val active = BooleanArray(n)
        for (i in 0 until n) {
            val k = sigmoid(maps[kPlane + i].toDouble())
            kp[i] = k.toFloat()
            active[i] = k > K_THRESH
            orient[i] = sigmoid(maps[oPlane + i].toDouble()).toFloat()
        }
        val labels = IntArray(n) { -1 }
        val queue = IntArray(n)
        val out = ArrayList<Line>()
        var labelCount = 0
        for (start in 0 until n) {
            if (!active[start] || labels[start] != -1) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            labels[start] = labelCount
            var count = 0
            var sumK = 0.0
            var sumO = 0.0
            var sumNearH = 0.0
            var sumFarH = 0.0
            var sumNearV = 0.0
            var sumFarV = 0.0
            var minX = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE
            var minY = Int.MAX_VALUE
            var maxY = Int.MIN_VALUE
            while (head < tail) {
                val cell = queue[head++]
                val y = cell / gw
                val x = cell % gw
                count++
                sumK += kp[cell]
                sumO += orient[cell]
                val centreY = STRIDE * y + (STRIDE - 1) / 2.0
                val centreX = STRIDE * x + (STRIDE - 1) / 2.0
                val a1 = maps[a1Plane + cell].toDouble() * STRIDE
                val a2 = maps[a2Plane + cell].toDouble() * STRIDE
                sumNearH += centreY - a1; sumFarH += centreY + a2
                sumNearV += centreX - a1; sumFarV += centreX + a2
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                // 4-neighbour flood fill.
                if (x > 0) { val q = cell - 1; if (active[q] && labels[q] == -1) { labels[q] = labelCount; queue[tail++] = q } }
                if (x + 1 < gw) { val q = cell + 1; if (active[q] && labels[q] == -1) { labels[q] = labelCount; queue[tail++] = q } }
                if (y > 0) { val q = cell - gw; if (active[q] && labels[q] == -1) { labels[q] = labelCount; queue[tail++] = q } }
                if (y + 1 < gh) { val q = cell + gw; if (active[q] && labels[q] == -1) { labels[q] = labelCount; queue[tail++] = q } }
            }
            labelCount++
            if (count < MIN_CELLS) continue
            val conf = sumK / count
            if (conf < MIN_CONF) continue
            val vertical = (sumO / count) > 0.5
            val near = (if (vertical) sumNearV else sumNearH) / count
            val far = (if (vertical) sumFarV else sumFarH) / count
            if (far - near < MIN_ACROSS) continue
            // Axis bounding box of the component cells, expanded to cell edges.
            val aLoAxis = STRIDE * (if (vertical) minY else minX).toDouble()
            val aHi = STRIDE * ((if (vertical) maxY else maxX) + 1.0)
            val x0: Double; val x1: Double; val y0: Double; val y1: Double
            if (vertical) {
                x0 = max(0.0, near); x1 = min(resizedW.toDouble(), far)
                y0 = max(0.0, aLoAxis); y1 = min(resizedH.toDouble(), aHi)
            } else {
                x0 = max(0.0, aLoAxis); x1 = min(resizedW.toDouble(), aHi)
                y0 = max(0.0, near); y1 = min(resizedH.toDouble(), far)
            }
            if (x1 <= x0 || y1 <= y0) continue
            out += Line(x0.toFloat(), y0.toFloat(), x1.toFloat(), y1.toFloat(), vertical, conf.toFloat())
        }
        out.sortByDescending { it.confidence }
        return if (out.size > MAX_BOXES) out.subList(0, MAX_BOXES) else out
    }

    // ── Recognition ─────────────────────────────────────────────────────────

    /** Read the line crop [crop] (already sized to the vertical/horizontal
     *  model, upright pixels in the source crop's original orientation).
     *  [cropPixels] is ARGB, row-major; [vertical] is true when the crop is a
     *  vertical column whose pixels have NOT yet been rotated: this method
     *  builds the 90° anticlockwise grey view directly. */
    fun recognizeCrop(cropPixels: IntArray, cropW: Int, cropH: Int, vertical: Boolean): LineResult? {
        if (cropW <= 0 || cropH <= 0) return null
        // Build grayscale in the recognizer's orientation. Vertical columns are
        // rotated 90° anticlockwise: rotated[r', c'] = grey[c', cropW - 1 - r'].
        val rotW: Int
        val rotH: Int
        val grey: ByteArray
        if (vertical) {
            rotW = cropH
            rotH = cropW
            grey = greyRotatedCcw(cropPixels, cropW, cropH)
        } else {
            rotW = cropW
            rotH = cropH
            grey = greyUpright(cropPixels, cropW, cropH)
        }
        val session = if (vertical) recV else recH
        val vocab = if (vertical) vocabV else vocabH
        val cal = if (vertical) calV else calH
        val height = if (vertical) heightV else heightH
        val stride = if (vertical) strideV else strideH
        val maxWidth = if (vertical) maxWidthV else maxWidthH
        val hasSections = if (vertical) false else hasSectionsH
        val dark = lineDark(grey, rotW, rotH)
        if (dark) {
            for (i in grey.indices) grey[i] = (255 - (grey[i].toInt() and 0xff)).toByte()
        }
        val nw = resizedWidth(rotW, rotH, height, maxWidth, MIN_WIDTH)
        val padded = ((nw + stride - 1) / stride) * stride
        val input = resizeToHeight(grey, rotW, rotH, height, nw, padded)
        val outputs = LinkedHashSet<String>()
        outputs += "best"
        if (vertical) {
            // V model has no logits in the ONNX outputs? Request logits only when
            // it exists, for confidence; "best" alone is enough for text.
            if (hasOutput(session, "logits")) outputs += "logits"
        } else if (hasOutput(session, "logits")) {
            outputs += "logits"
        }
        return try {
            OnnxTensor.createTensor(
                env, ByteBuffer.wrap(input), longArrayOf(1, 1, height.toLong(), padded.toLong()), OnnxJavaType.UINT8,
            ).use { greyTensor ->
                val feeds = HashMap<String, OnnxTensor>()
                feeds["grey"] = greyTensor
                var sectionsTensor: OnnxTensor? = null
                if (hasSections) {
                    sectionsTensor = OnnxTensor.createTensor(env, java.lang.Boolean.TRUE)
                    feeds["head_sections"] = sectionsTensor
                }
                try {
                    session.run(feeds, outputs).use { res ->
                        val best = res.get("best").orElse(null) as? OnnxTensor ?: return null
                        val bestShape = best.info.shape
                        val frames = bestShape[0].toInt()
                        val bestBuf = best.longBuffer
                        val classes = IntArray(frames) { bestBuf.get(it).toInt() }
                        val logitsTensor = if ("logits" in outputs) res.get("logits").orElse(null) as? OnnxTensor else null
                        val logits: FloatArray? = logitsTensor?.let { t ->
                            val fb = t.floatBuffer
                            FloatArray(fb.remaining()).also { fb.get(it) }
                        }
                        val logitClasses = logitsTensor?.info?.shape?.getOrNull(1)?.toInt() ?: 0
                        decodeVocr(classes, logits, logitClasses, rotW, rotH, nw, vocab, stride, cal, height)
                    }
                } finally {
                    sectionsTensor?.close()
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "VOCR recognize failed (vertical=$vertical)", e)
            null
        }
    }

    private fun decodeVocr(
        classes: IntArray,
        logits: FloatArray?,
        logitClasses: Int,
        origW: Int,
        origH: Int,
        resizedW: Int,
        vocab: List<String>,
        stride: Int,
        cal: IntArray,
        height: Int,
    ): LineResult? {
        // Greedy CTC spans: each emitted class with its frame run.
        val spans = ArrayList<IntArray>(classes.size) // [cls, f0, f1]
        var last = 0
        var confSum = 0.0
        var confFrames = 0
        for (t in classes.indices) {
            val c = classes[t]
            if (c != 0 && c != last) {
                spans += intArrayOf(c, t, t)
            } else if (c != 0 && c == last && spans.isNotEmpty()) {
                spans[spans.lastIndex][2] = t
            }
            last = c
            if (c != 0 && logits != null && logitClasses > 0) {
                val base = t * logitClasses
                if (base + logitClasses <= logits.size && c < logitClasses) {
                    val top = logits[base + c].toDouble()
                    var sum = 0.0
                    for (j in 0 until logitClasses) {
                        val diff = logits[base + j] - top
                        if (diff > -20.0) sum += exp(diff)
                    }
                    if (sum > 0.0) {
                        confSum += 1.0 / sum
                        confFrames++
                    }
                }
            }
        }
        if (spans.isEmpty()) return null
        val sb = StringBuilder()
        val texts = ArrayList<String>(spans.size)
        for (sp in spans) {
            val cls = sp[0]
            val token = vocab.getOrNull(cls) ?: continue
            if (token.isEmpty()) continue
            texts += token
            sb.append(token)
        }
        val text = sb.toString()
        if (text.isBlank()) return null
        val conf = if (confFrames > 0) (confSum / confFrames).toFloat() else -1f
        val cells = cells(
            spans.filter { (vocab.getOrNull(it[0]) ?: "").isNotEmpty() },
            texts, origW, origH, resizedW, stride, cal,
        )
        return LineResult(text, conf, cells)
    }

    private fun cells(
        spans: List<IntArray>,
        texts: List<String>,
        origW: Int,
        origH: Int,
        resizedW: Int,
        stride: Int,
        cal: IntArray,
    ): List<CharCell> {
        if (spans.isEmpty()) return emptyList()
        val q = 16
        val centres = IntArray(spans.size)
        val groups = IntArray(spans.size)
        for (i in spans.indices) {
            val sp = spans[i]
            val token = texts.getOrNull(i) ?: ""
            val group = charGroup(token)
            groups[i] = group
            val r = q * stride * (sp[1] + sp[2] + 1) / 2 + cal[0] + cal.getOrElse(1 + group) { 0 }
            centres[i] = divRound(r * origW, resizedW).coerceIn(0, origW * q)
        }
        val diffs = ArrayList<Int>(max(0, centres.size - 1))
        for (i in 0 until centres.size - 1) diffs += centres[i + 1] - centres[i]
        diffs.sort()
        var pitch = if (diffs.isNotEmpty()) diffs[(diffs.size - 1) / 2] else origH * q
        if (pitch <= 0) pitch = origH * q
        val cuts = IntArray(max(0, centres.size - 1)) { divRound(centres[it] + centres[it + 1], 2) }
        val out = ArrayList<CharCell>(centres.size)
        var offset = 0
        for (i in centres.indices) {
            val lo = if (i == 0) max(0, centres[0] - pitch / 2) else cuts[i - 1]
            val hi = if (i == centres.size - 1) min(origW * q, centres[i] + pitch / 2) else cuts[i]
            val x1 = max(lo, hi)
            out += CharCell(texts[i], lo / q.toFloat(), x1 / q.toFloat(), offset)
            offset += texts[i].length
        }
        return out
    }

    override fun close() {
        runCatching { det.close() }
        runCatching { recH.close() }
        runCatching { recV.close() }
    }

    companion object {
        private const val TAG = "MidaVocrSession"
        private const val STRIDE = 8
        private const val MAX_PIXELS = 600_000
        private const val K_THRESH = 0.5
        private const val MIN_CELLS = 2
        private const val MIN_CONF = 0.5f
        private const val MIN_ACROSS = 2.0
        private const val MAX_BOXES = 256
        private const val MIN_WIDTH = 8
        private const val Q = 16

        /** Horizontal char-box calibration from the mida + VOCR6 provider. */
        private val CHARBOX_CAL_H = intArrayOf(-107, 0, 183, 4, 38, 7, -4, 44, 8)
        private val CHARBOX_CAL_V_FALLBACK = intArrayOf(-104, 0, 0, 0, 0, 0, 0, 0, 0)

        private const val CLOSE = "、。，．」』）】〉》〕｝］〙〗”’"
        private const val OPEN = "「『（【〈《〔｛［〘〖“‘"
        private const val DOTS = "…‥・"
        private const val SMALL = "ぁぃぅぇぉっゃゅょゎゕゖァィゥェォッャュョヮヵヶㇰㇱㇲㇳㇴㇵㇶㇷㇸㇹㇺㇻㇼㇽㇾㇿ"
        private const val LONG = "ー―─～〜－"
        private const val MARK = "！？♪☆★♥♡※"

        private fun charGroup(token: String): Int {
            if (token.length != 1) return 0
            val ch = token[0]
            if (CLOSE.indexOf(ch) >= 0) return 1
            if (OPEN.indexOf(ch) >= 0) return 2
            if (DOTS.indexOf(ch) >= 0) return 3
            if (SMALL.indexOf(ch) >= 0) return 4
            if (LONG.indexOf(ch) >= 0) return 5
            if (MARK.indexOf(ch) >= 0) return 6
            val o = ch.code
            return if (o < 0x80 || o in 0xFF61..0xFF9F) 7 else 0
        }

        private fun divRound(a: Int, b: Int): Int = if (a >= 0) (a + b / 2) / b else -((-a + b / 2) / b)

        private fun sigmoid(x: Double): Double = if (x >= 0) 1.0 / (1.0 + exp(-x)) else {
            val e = exp(x); e / (1.0 + e)
        }

        private fun targetSize(h: Int, w: Int, maxPixels: Int): Pair<Int, Int> {
            var nw = w
            var nh = h
            if (maxPixels > 0 && nw.toLong() * nh > maxPixels) {
                val f = sqrt(maxPixels.toDouble() / (nw.toDouble() * nh))
                nw = max(1, (nw * f).toInt())
                nh = max(1, (nh * f).toInt())
                while (nw.toLong() * nh > maxPixels && (nw > 1 || nh > 1)) {
                    if (nw >= nh && nw > 1) nw-- else if (nh > 1) nh--
                }
            }
            return nh to nw
        }

        /** Integer-luma gray of upright ARGB pixels: (77 R + 150 G + 29 B) >> 8. */
        private fun greyUpright(px: IntArray, w: Int, h: Int): ByteArray {
            val out = ByteArray(w * h)
            for (i in 0 until w * h) {
                val p = px[i]
                val r = (p ushr 16) and 0xff
                val g = (p ushr 8) and 0xff
                val b = p and 0xff
                out[i] = ((77 * r + 150 * g + 29 * b) ushr 8).toByte()
            }
            return out
        }

        /** Gray of the 90° anticlockwise rotation: out[r, c] = src[c, W-1-r]. */
        private fun greyRotatedCcw(px: IntArray, w: Int, h: Int): ByteArray {
            // Rotated dimensions: width = h, height = w.
            val out = ByteArray(w * h)
            for (r in 0 until w) {
                val srcX = w - 1 - r
                val dstRow = r * h
                for (c in 0 until h) {
                    val p = px[c * w + srcX]
                    val cr = (p ushr 16) and 0xff
                    val cg = (p ushr 8) and 0xff
                    val cb = p and 0xff
                    out[dstRow + c] = ((77 * cr + 150 * cg + 29 * cb) ushr 8).toByte()
                }
            }
            return out
        }

        /** Reference `line_dark`: true when ink is darker than the background. */
        private fun lineDark(grey: ByteArray, w: Int, h: Int): Boolean {
            val n = w * h
            if (n == 0) return false
            val border = IntArray(2 * (w + h) - 4.coerceAtLeast(0))
            var bi = 0
            for (x in 0 until w) {
                border[bi++] = grey[x].toInt() and 0xff
                border[bi++] = grey[(h - 1) * w + x].toInt() and 0xff
            }
            for (y in 1 until h - 1) {
                border[bi++] = grey[y * w].toInt() and 0xff
                border[bi++] = grey[y * w + w - 1].toInt() and 0xff
            }
            border.sort()
            val bg = border[border.size / 2]
            val hist = IntArray(256)
            for (i in 0 until n) hist[grey[i].toInt() and 0xff]++
            var cum = 0
            var lo = 0; var hi = 255
            val loTarget = n * 2 / 100
            val hiTarget = n * 98 / 100
            var loFound = false
            for (v in 0..255) {
                cum += hist[v]
                if (!loFound && cum >= loTarget) { lo = v; loFound = true }
                if (cum >= hiTarget) { hi = v; break }
            }
            val d = max(16, (hi - lo) / 4)
            var dark = 0
            var bright = 0
            for (i in 0 until n) {
                val v = grey[i].toInt() and 0xff
                if (v < bg - d) dark++
                if (v > bg + d) bright++
            }
            return dark > 8 * bright
        }

        /** Reference `vocr_resized_width`: round(w * height / h), half to even,
         *  clamped to [minWidth, maxWidth]. */
        private fun resizedWidth(w: Int, h: Int, height: Int, maxWidth: Int, minWidth: Int): Int {
            if (h <= 0) return minWidth
            val num = w.toLong() * height
            var q = ((2 * num + h) / (2L * h)).toInt()
            if ((2 * num + h) % (2L * h) == 0L && (q and 1) == 1) q -= 1
            return max(minWidth, min(maxWidth, q))
        }

        /** Linear resize of the grayscale strip to [height] x [paddedWidth],
         *  matching the reference integer table resize. Rows/columns outside
         *  the resized width repeat the last column. */
        private fun resizeToHeight(g: ByteArray, w: Int, h: Int, height: Int, nw: Int, paddedWidth: Int): ByteArray {
            if (w <= 0 || h <= 0) return ByteArray(height * paddedWidth)
            // Row coefficient tables (output y -> source y0/y1 + 11-bit weights).
            val sy = IntArray(height)
            val fy = FloatArray(height)
            coef(height, h, sy, fy)
            val sx = IntArray(nw)
            val fx = FloatArray(nw)
            coef(nw, w, sx, fx)
            val b0 = IntArray(height)
            val b1 = IntArray(height)
            val r0 = IntArray(height)
            val r1 = IntArray(height)
            for (i in 0 until height) {
                r0[i] = sy[i].coerceIn(0, h - 1)
                r1[i] = (sy[i] + 1).coerceIn(0, h - 1)
                b0[i] = roundEven((1f - fy[i]) * 2048f)
                b1[i] = roundEven(fy[i] * 2048f)
            }
            // Column coefficient tables for the padded width: column c samples
            // min(c, nw - 1) (pad repeats the last resized column).
            val cS0 = IntArray(paddedWidth)
            val cS1 = IntArray(paddedWidth)
            val cA0 = IntArray(paddedWidth)
            val cA1 = IntArray(paddedWidth)
            for (c in 0 until paddedWidth) {
                val srcIdx = min(c, nw - 1)
                var s = sx[srcIdx]
                var f = fx[srcIdx]
                if (s < 0) { s = 0; f = 0f }
                if (s >= w - 1) { s = w - 1; f = 0f }
                cS0[c] = s
                cS1[c] = if (s + 1 < w) s + 1 else s
                cA0[c] = roundEven((1f - f) * 2048f)
                cA1[c] = roundEven(f * 2048f)
            }
            val out = ByteArray(height * paddedWidth)
            for (y in 0 until height) {
                val row0 = r0[y] * w
                val row1 = r1[y] * w
                val wb0 = b0[y]
                val wb1 = b1[y]
                val rowOut = y * paddedWidth
                for (x in 0 until paddedWidth) {
                    val p0 = (g[row0 + cS0[x]].toInt() and 0xff) * cA0[x] +
                        (g[row0 + cS1[x]].toInt() and 0xff) * cA1[x]
                    val p1 = (g[row1 + cS0[x]].toInt() and 0xff) * cA0[x] +
                        (g[row1 + cS1[x]].toInt() and 0xff) * cA1[x]
                    val v = (((wb0 * (p0 shr 4)) shr 16) + ((wb1 * (p1 shr 4)) shr 16) + 2) shr 2
                    out[rowOut + x] = v.coerceIn(0, 255).toByte()
                }
            }
            return out
        }

        /** Source indices and fractional weights for an nIn -> nOut linear resize. */
        private fun coef(nOut: Int, nIn: Int, s: IntArray, f: FloatArray) {
            val scale = 1.0 / (nOut.toDouble() / nIn.toDouble())
            for (i in 0 until nOut) {
                val t = (i + 0.5) * scale
                var fr = (t - 0.5).toFloat()
                var si = fr.toInt()
                if (si.toFloat() > fr) si -= 1
                fr -= si.toFloat()
                s[i] = si
                f[i] = fr
            }
        }

        private fun roundEven(v: Float): Int = Math.rint(v.toDouble()).toInt()

        private fun hasOutput(session: OrtSession, name: String): Boolean =
            runCatching { session.outputNames.contains(name) }.getOrDefault(false)

        // ── Session construction ────────────────────────────────────────────

        fun create(detonnx: File, recHFile: File, recVFile: File): MidaVocrSession {
            val env = OrtEnvironment.getEnvironment()
            val detOpts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
                setInterOpNumThreads(1)
                setMemoryPatternOptimization(false)
                addConfigEntry("session.intra_op.allow_spinning", "0")
                addConfigEntry("session.inter_op.allow_spinning", "0")
            }
            val recOpts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(1)
                setInterOpNumThreads(1)
                addConfigEntry("session.intra_op.allow_spinning", "0")
            }
            val detSession = env.createSession(detonnx.absolutePath, detOpts)
            var recHSession: OrtSession? = null
            var recVSession: OrtSession? = null
            try {
                recHSession = env.createSession(recHFile.absolutePath, recOpts)
                recVSession = env.createSession(recVFile.absolutePath, recOpts)
                val mdH = recHSession.metadata.customMetadata
                val mdV = recVSession.metadata.customMetadata
                val vocabH = parseVocab(mdH["vocr.vocab"])
                val vocabV = parseVocab(mdV["vocr.vocab"])
                val calV = parseCal(mdV["vocr.charbox_cal"]) ?: CHARBOX_CAL_V_FALLBACK
                val heightH = parseMetaInt(mdH["vocr.height"], 32)
                val heightV = parseMetaInt(mdV["vocr.height"], 32)
                val strideH = parseMetaInt(mdH["vocr.stride"], 8)
                val strideV = parseMetaInt(mdV["vocr.stride"], 8)
                val maxWidthH = parseMetaInt(mdH["vocr.max_width"], 1024)
                val maxWidthV = parseMetaInt(mdV["vocr.max_width"], 1024)
                val hasSectionsH = recHSession.inputNames.contains("head_sections")
                Log.i(TAG, "sessions ready: vocabH=${vocabH.size} vocabV=${vocabV.size} h=${heightH}x$maxWidthH")
                return MidaVocrSession(
                    env, detSession, recHSession, recVSession, vocabH, vocabV,
                    CHARBOX_CAL_H, calV, hasSectionsH, maxWidthH, maxWidthV,
                    heightH, heightV, strideH, strideV,
                )
            } catch (e: Throwable) {
                runCatching { recHSession?.close() }
                runCatching { recVSession?.close() }
                runCatching { detSession.close() }
                throw e
            }
        }

        private fun parseVocab(raw: String?): List<String> {
            if (raw == null) return emptyList()
            return try {
                val arr = JSONArray(raw)
                List(arr.length()) { i ->
                    if (arr.isNull(i)) "" else arr.getString(i)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "vocab parse failed", e); emptyList()
            }
        }

        private fun parseCal(raw: String?): IntArray? {
            if (raw == null) return null
            return try {
                val arr = JSONArray(raw)
                IntArray(arr.length()) { arr.getInt(it) }
            } catch (e: Throwable) { null }
        }

        private fun parseMetaInt(raw: String?, fallback: Int): Int =
            raw?.trim()?.trim('"')?.toIntOrNull() ?: fallback

        @Suppress("unused")
        private fun abs(v: Float) = if (v < 0) -v else v
    }
}
