package com.huabi.lens.companion

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.PointF
import com.huabi.lens.OcrManager
import com.huabi.lens.Prefs
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.ocr.FrameReaders
import com.huabi.lens.ocr.readLines
import com.huabi.lens.sluka.SlukaStore
import com.huabi.lens.ui.JapaneseGrammar
import com.huabi.lens.ui.SourceWordLookup
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max

/**
 * Resolve a tap on the companion screen (normalized 0..1 coordinates in the
 * shown image) into a dictionary word. OCR runs on the exact frame the
 * second device is looking at; the tap picks the line and word under the
 * finger, then the same resolver the app's word boxes use returns the card.
 * The looked-up word is also added to the companion's Words log.
 */
object CompanionTap {

    private data class CachedFrame(
        val key: Int,
        val width: Int,
        val height: Int,
        val lines: List<OcrManager.OcrLine>,
    )

    /** OCR results for the last few shown frames, so repeated taps on the same
     *  companion picture skip screenshot decode + OCR entirely. */
    private val frameCache = ArrayList<CachedFrame>()
    private val tokenCache = object : LinkedHashMap<String, List<TokenSpan>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<TokenSpan>>?): Boolean =
            size > 64
    }
    private val translationCache = object : LinkedHashMap<String, String>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > 48
    }

    private fun cachedFrame(key: Int, src: SourceLangId): CachedFrame? =
        synchronized(frameCache) { frameCache.firstOrNull { it.key == key && it.lines.isNotEmpty() } }

    private fun cacheFrame(frame: CachedFrame) {
        synchronized(frameCache) {
            frameCache.removeAll { it.key == frame.key }
            frameCache.add(0, frame)
            while (frameCache.size > 4) frameCache.removeAt(frameCache.size - 1)
        }
    }

    private fun cachedTokens(app: Context, src: SourceLangId, text: String): List<TokenSpan> {
        val key = src.code + "\u0000" + text
        synchronized(tokenCache) { tokenCache[key] }?.let { return it }
        val tokens: List<TokenSpan> = runBlocking {
            withTimeoutOrNull(3000) {
                com.huabi.lens.language.SourceLanguageEngines.get(app, src).tokenizeForBoxes(text)
            } ?: emptyList()
        }
        if (tokens.isNotEmpty()) synchronized(tokenCache) { tokenCache[key] = tokens }
        return tokens
    }

    fun resolveTap(context: Context, jpeg: ByteArray, nx: Float, ny: Float): JSONObject {
        val app = context.applicationContext
        val prefs = Prefs(app)
        val src = prefs.sourceLangId
        val frameKey = jpeg.size * 31 + java.util.Arrays.hashCode(jpeg) + src.code.hashCode() * 17
        val cached = cachedFrame(frameKey, src)
        var bmp: android.graphics.Bitmap? = null
        try {
            val width: Int
            val height: Int
            val lines: List<OcrManager.OcrLine>
            if (cached != null) {
                width = cached.width
                height = cached.height
                lines = cached.lines
            } else {
                bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                    ?: return JSONObject().put("ok", false).put("error", "Bad screen image")
                width = bmp.width
                height = bmp.height
                lines = runBlocking {
                    withTimeoutOrNull(4000) {
                        FrameReaders.readerFor(src, deviceOnly = true)
                            .readLines(bmp, src, "companion-${System.nanoTime()}")
                    } ?: emptyList()
                }
                if (lines.isNotEmpty()) cacheFrame(CachedFrame(frameKey, width, height, lines))
            }
            if (lines.isEmpty()) {
                return JSONObject().put("ok", false).put("error", "No text found on this screen")
            }
            val px = nx.coerceIn(0f, 1f) * width
            val py = ny.coerceIn(0f, 1f) * height
            val hit = pickLine(lines, px, py)
                ?: return JSONObject().put("ok", false).put("error", "Tap a line of text")
            val line = hit.first
            val charIndex = charIndexAt(line, px, py)
            val tokens = cachedTokens(app, src, line.text)
            val span = pickToken(line.text, tokens, charIndex)
                ?: return JSONObject().put("ok", false).put("error", "No word under your finger")
            val resolved = runBlocking {
                withTimeoutOrNull(5000) {
                    SourceWordLookup.resolveAt(
                        app,
                        displayedText = line.text,
                        spanStart = span.first.first,
                        lookupForm = span.second.lookupForm,
                        reading = span.second.reading.orEmpty(),
                        token = span.second,
                    )
                }
            } ?: return JSONObject().put("ok", false).put("error", "Lookup timed out")
            return wordCardJson(app, prefs, src, resolved.word, line.groupText.ifBlank { line.text }, record = true)
        } catch (e: Exception) {
            return JSONObject().put("ok", false).put("error", e.message?.take(140) ?: "Lookup failed")
        } finally {
            bmp?.recycle()
        }
    }

    /** Token spans for a logged sentence, so the companion can render each
     *  word/phrase (and particle) as its own tap target. Offsets index into
     *  the exact sentence text sent by the page. */
    fun tokensJson(context: Context, text: String): JSONObject {
        val app = context.applicationContext
        val prefs = Prefs(app)
        val src = prefs.sourceLangId
        val tokens = cachedTokens(app, src, text)
        val arr = JSONArray()
        var from = 0
        for (tok in tokens) {
            if (tok.surface.isEmpty()) continue
            val idx = text.indexOf(tok.surface, from)
            if (idx < 0) continue
            arr.put(
                JSONObject()
                    .put("start", idx)
                    .put("end", idx + tok.surface.length)
                    .put("surface", tok.surface)
                    .put("lookupForm", tok.lookupForm)
                    .put("reading", tok.reading ?: ""),
            )
            from = idx + tok.surface.length
        }
        return JSONObject().put("ok", true).put("tokens", arr).put("sourceLang", src.code)
    }

    /** Look up one token tapped in a logged sentence. Returns the same word
     *  card shape as a screen tap, including a fast ML Kit sentence
     *  translation, and records the word in the companion word log. */
    fun lookupWordJson(
        context: Context,
        text: String,
        start: Int,
        surface: String,
        lookupForm: String,
        reading: String,
        record: Boolean = true,
    ): JSONObject {
        val app = context.applicationContext
        val prefs = Prefs(app)
        val src = prefs.sourceLangId
        if (surface.isBlank()) {
            return JSONObject().put("ok", false).put("error", "No word selected")
        }
        val form = lookupForm.ifBlank { surface }
        val token = TokenSpan(surface = surface, lookupForm = form, reading = reading.ifBlank { null })
        val resolved = runBlocking {
            withTimeoutOrNull(5000) {
                SourceWordLookup.resolveAt(
                    app,
                    displayedText = text,
                    spanStart = start.coerceIn(0, text.length.coerceAtLeast(0)),
                    lookupForm = form,
                    reading = reading,
                    token = token,
                )
            }
        } ?: return JSONObject().put("ok", false).put("error", "Lookup timed out")
        return wordCardJson(app, prefs, src, resolved.word, text, record = record)
    }

    /** Shared card JSON for a resolved word: meanings, Sluka status, grammar
     *  (tag notes, or parser fallback when they are empty), the context
     *  sentence and a fast ML Kit translation of it. */
    private fun wordCardJson(
        app: Context,
        prefs: Prefs,
        src: SourceLangId,
        word: SourceWordLookup.Resolved,
        sentence: String,
        record: Boolean = true,
    ): JSONObject {
        val d = word.data
        val meanings = d.senses.map { it.definition }.filter { it.isNotBlank() }.distinct().take(8)
        val grammar = if (src == SourceLangId.JA) {
            val notes = d.inflectedForms.flatMap { JapaneseGrammar.notesFor(app, it) }
                .map { "${it.title} ${it.pattern} · ${it.note}" }.distinct().take(12)
            val surfaceForm = word.surface ?: d.word
            val baseFormLine = if (d.lookupForm.isNotBlank() && d.lookupForm != d.word && d.lookupForm != word.lookupForm)
                listOf("Base form · ${d.lookupForm}")
            else if (word.lookupForm.isNotBlank() && word.lookupForm != d.word && d.inflectedForms.isNotEmpty())
                listOf("Base form · ${word.lookupForm}")
            else emptyList()
            val base = baseFormLine + notes.ifEmpty {
                val particle = d.senses.firstOrNull()?.pos?.any { it.contains("particle", ignoreCase = true) || it.equals("prt", ignoreCase = true) || it.contains("助詞") || it.equals("auxiliary", ignoreCase = true) || it.equals("aux", ignoreCase = true) } == true
                val inflected = d.inflectedForms.isNotEmpty() || word.lookupForm != d.word
                if (particle || !inflected) emptyList()
                else com.huabi.lens.dictionary.jiten.JitenGrammar.explainFor(
                    surfaceForm,
                    word.lookupForm.ifBlank { d.lookupForm }.ifBlank { d.word },
                    app,
                ).flatMap { n -> n.lines.map { "${n.surface} → ${n.base} · $it" } }.distinct().take(12)
            }
            val points = com.huabi.lens.grammar.GrammarDatabase.annotationsFor(app, sentence, 4)
            (base + points).distinct().take(16)
        } else emptyList()
        val slukaLang = SlukaStore.langFor(src)
        val status = SlukaStore.statusFor(app, slukaLang, d.lookupForm, word.lookupForm, word.word, word.surface.orEmpty())
        val label = SlukaStore.statusLabel(app, status)
        // Hover previews are peeks, not study actions: only an explicit tap or
        // click records the word in the companion Words log and history.
        if (record) {
            CompanionHub.onWordLookup(
                context = app,
                word = d.word,
                lookupForm = d.lookupForm.ifBlank { word.lookupForm },
                reading = d.reading,
                meanings = meanings,
                grammar = grammar,
                sentence = sentence,
                sourceLang = src.code,
                targetLang = prefs.targetLang,
            )
        }
        val trKey = src.code + "\u0000" + prefs.targetLang + "\u0000" + sentence
        val sentenceTranslation = if (sentence.isNotBlank() &&
            com.huabi.lens.language.SourceLanguageProfiles[src].translationCode != prefs.targetLang
        ) {
            synchronized(translationCache) { translationCache[trKey] } ?: runCatching {
                runBlocking {
                    withTimeoutOrNull(5000) {
                        com.huabi.lens.translation.MlKitBackend().translate(
                            sentence,
                            com.huabi.lens.language.SourceLanguageProfiles[src].translationCode,
                            prefs.targetLang,
                        )
                    }
                }
            }.getOrNull().orEmpty().also { tr ->
                if (tr.isNotBlank()) synchronized(translationCache) { translationCache[trKey] = tr }
            }
        } else ""
        return JSONObject()
            .put("ok", true)
            .put("word", d.word)
            .put("lookupForm", d.lookupForm.ifBlank { word.lookupForm })
            .put("reading", d.reading ?: "")
            .put("meanings", JSONArray(meanings))
            .put("grammar", JSONArray(grammar))
            .put("status", status)
            .put("statusLabel", label ?: "")
            .put("sentence", sentence)
            .put("sentenceTranslation", sentenceTranslation)
            .put("sourceLang", src.code)
            .put("targetLang", prefs.targetLang)
    }

    /** The line under (or nearest to) the tap, within a comfortable reach. */
    private fun pickLine(lines: List<OcrManager.OcrLine>, x: Float, y: Float): Pair<OcrManager.OcrLine, Float>? {
        var best: OcrManager.OcrLine? = null
        var bestDist = Float.MAX_VALUE
        for (line in lines) {
            val b = line.bounds
            val dx = max(max(b.left - x, 0f), x - b.right)
            val dy = max(max(b.top - y, 0f), y - b.bottom)
            val dist = kotlin.math.sqrt(dx * dx + dy * dy)
            if (dist < bestDist) {
                bestDist = dist
                best = line
            }
        }
        val limit = max(48f, minOf(lines.maxOf { it.bounds.height().toFloat() }, 140f))
        return if (best != null && bestDist <= limit) best to bestDist else null
    }

    /** Character offset in [line] nearest to the tapped point. Uses symbol
     *  boxes when OCR supplied them, otherwise falls back to the line's
     *  fractional position along its flow axis. */
    private fun charIndexAt(line: OcrManager.OcrLine, x: Float, y: Float): Int {
        val text = line.text
        if (text.isEmpty()) return 0
        val symbols = line.symbols
        if (symbols.isNotEmpty()) {
            var bestOffset = 0
            var bestDist = Float.MAX_VALUE
            val vertical = line.orientation == com.huabi.lens.language.TextOrientation.VERTICAL
            for (s in symbols) {
                val b = s.bounds
                val dx = max(max(b.left - x, 0f), x - b.right)
                val dy = max(max(b.top - y, 0f), y - b.bottom)
                var d = kotlin.math.sqrt(dx * dx + dy * dy)
                if (vertical && b.contains(x.toInt().coerceAtLeast(0), y.toInt().coerceAtLeast(0))) d = 0f
                if (d < bestDist) {
                    bestDist = d
                    bestOffset = s.charOffset
                }
            }
            return bestOffset.coerceIn(0, text.length - 1)
        }
        val b = line.bounds
        val frac = if (line.orientation == com.huabi.lens.language.TextOrientation.VERTICAL) {
            ((y - b.top) / b.height().toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
        } else {
            ((x - b.left) / b.width().toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
        }
        return (frac * text.length).toInt().coerceIn(0, text.length - 1)
    }

    /** Token spans over [lineText] (surface + lookup form), matched in order,
     *  then the one containing [charIndex] (or the nearest). */
    private fun pickToken(lineText: String, tokens: List<TokenSpan>, charIndex: Int): Pair<IntRange, TokenSpan>? {
        if (tokens.isEmpty()) return null
        val spans = ArrayList<Pair<IntRange, TokenSpan>>()
        var from = 0
        for (tok in tokens) {
            val surface = tok.surface
            if (surface.isEmpty()) continue
            var idx = lineText.indexOf(surface, from)
            if (idx < 0) {
                // Tokenizers may normalise width/case; fall back to nearest
                // case-insensitive search from the start.
                idx = lineText.indexOf(surface, 0, ignoreCase = true)
            }
            if (idx < 0) continue
            val range = idx until (idx + surface.length)
            spans.add(range to tok)
            from = idx + surface.length
        }
        if (spans.isEmpty()) return tokens.firstOrNull()?.let { (0 until lineText.length) to it }
        spans.firstOrNull { charIndex in it.first }?.let { return it }
        return spans.minByOrNull { span ->
            val r = span.first
            when {
                charIndex < r.first -> r.first - charIndex
                charIndex > r.last -> charIndex - r.last
                else -> 0
            }
        }
    }
}
