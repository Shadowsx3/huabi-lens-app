package com.huabi.lens.language

import android.util.Log
import com.huabi.lens.PtJson
import com.huabi.lens.language.tatoeba.TatoebaExampleFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import okhttp3.HttpUrl.Companion.toHttpUrl
import com.huabi.lens.net.PtHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Fetches additional word-level example sentence pairs from Tatoeba's
 * `api.tatoeba.org/unstable/sentences` endpoint. Results are word-level,
 * NOT sense-tied — Tatoeba has no sense disambiguation — so the caller
 * should surface these under a generic "More examples" section rather
 * than under a specific definition.
 *
 * Online-only and best-effort: every failure mode (offline, API error,
 * rate limited, parse error, unsupported language code) collapses to
 * `null` so the UI can hide the section cleanly.
 *
 * The response is cached in-memory for the process lifetime so rapid
 * re-opens of the same word don't hammer the API.
 *
 * License: sentences are CC-BY-2.0-FR. Callers MUST display attribution.
 */
object TatoebaClient {

    private const val TAG = "TatoebaClient"
    private const val BASE_URL = "https://api.tatoeba.org/unstable/sentences"
    // Fetch more than we show: the filter drops inappropriate, off-target,
    // duplicate and low-quality pairs before ranking the best MAX_PAIRS.
    private const val FETCH_LIMIT = 40
    private const val MAX_PAIRS = 5

    /**
     * ISO-639-1 (what the app's pack codes use) → ISO-639-3 (what
     * Tatoeba expects). Unlisted codes return null from [fetch] —
     * better to hide the section than guess a wrong mapping.
     *
     * ZH_HANT ("zh-Hant") collapses to Mandarin because Tatoeba
     * doesn't partition simplified vs traditional — sentences are
     * tagged `cmn` regardless of script.
     */
    private val ISO_639_3 = mapOf(
        "en" to "eng", "ja" to "jpn", "zh" to "cmn", "zh-Hant" to "cmn",
        "ko" to "kor", "fr" to "fra", "de" to "deu", "es" to "spa",
        "it" to "ita", "pt" to "por", "nl" to "nld", "sv" to "swe",
        "da" to "dan", "no" to "nob", "nb" to "nob", "fi" to "fin",
        "hu" to "hun", "ro" to "ron", "ca" to "cat", "tr" to "tur",
        "vi" to "vie", "id" to "ind", "pl" to "pol",
    )

    data class SentencePair(val source: String, val target: String)

    /** Matches the smallest slice of Tatoeba's JSON we need. */
    @Serializable
    private data class ApiResponse(val data: List<ApiSentence>? = null)
    @Serializable
    private data class ApiSentence(val text: String? = null, val translations: List<ApiTranslation>? = null)
    @Serializable
    private data class ApiTranslation(val text: String? = null, val lang: String? = null)

    private val client by lazy {
        PtHttp.clientBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private val cache = TatoebaCache()

    /**
     * Returns up to [MAX_PAIRS] bilingual sentence pairs for [word] in
     * the given language pair, or null on any failure. Empty list when
     * the API responded but had no results (distinct from failure so
     * the caller can cache and avoid re-fetching known-empty words).
     */
    /**
     * True when Tatoeba can produce meaningful results for this pack
     * pair — both codes resolve and normalize to distinct Tatoeba
     * language codes. Used by the UI to decide whether to render the
     * "More examples" section at all, so an unsupported pair (e.g.
     * zh ↔ zh-Hant both collapse to `cmn`) is hidden instead of
     * rendering a placeholder that would later flip into a misleading
     * "check your connection" error.
     */
    fun supports(sourceLang: String, targetLang: String): Boolean {
        val src = ISO_639_3[sourceLang]
        val tgt = ISO_639_3[targetLang]
        return src != null && tgt != null && src != tgt
    }

    suspend fun fetch(
        word: String,
        sourceLang: String,
        targetLang: String,
        reading: String? = null,
    ): List<SentencePair>? {
        if (!supports(sourceLang, targetLang) || word.isBlank()) return null
        val src = ISO_639_3.getValue(sourceLang)
        val tgt = ISO_639_3.getValue(targetLang)

        val cacheKey = buildCacheKey(word, src, tgt, reading)
        cache.get(cacheKey)?.let { cached ->
            // Re-filter on read so pairs placed in the cache by older builds
            // or tests still pass through the same policy and ranking.
            return filterPairs(cached, word, reading, sourceLang, targetLang)
        }

        val url = BASE_URL.toHttpUrl().newBuilder()
            .addQueryParameter("q", word)
            .addQueryParameter("lang", src)
            .addQueryParameter("trans:lang", tgt)
            .addQueryParameter("sort", "relevance")
            .addQueryParameter("limit", FETCH_LIMIT.toString())
            .build()

        val req = Request.Builder().url(url).build()

        val result: List<SentencePair>? = withContext(Dispatchers.IO) {
            try {
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        Log.d(TAG, "fetch($word): HTTP ${resp.code}")
                        return@withContext null
                    }
                    val body = resp.body.string()
                    val parsed = PtJson.lenient.decodeFromString<ApiResponse>(body)
                    val sentences = parsed.data ?: return@withContext emptyList()
                    val raw = ArrayList<SentencePair>()
                    for (s in sentences) {
                        val source = s.text?.takeIf { it.isNotBlank() } ?: continue
                        for (tr in s.translations.orEmpty()) {
                            if (tr.lang != tgt) continue
                            val translation = tr.text?.takeIf { it.isNotBlank() } ?: continue
                            raw += SentencePair(source, translation)
                        }
                    }
                    filterPairs(raw, word, reading, sourceLang, targetLang)
                }
            } catch (e: Exception) {
                Log.d(TAG, "fetch($word) failed: ${e.message}")
                null
            }
        }

        if (result != null) cache.put(cacheKey, result)
        return result
    }

    private fun buildCacheKey(word: String, src: String, tgt: String, reading: String?): String {
        val base = "$word\u0001$src\u0001$tgt"
        val r = reading?.trim().orEmpty()
        return if (r.isEmpty()) base else "$base\u0001$r"
    }

    private fun filterPairs(
        pairs: List<SentencePair>,
        word: String,
        reading: String?,
        sourceLang: String,
        targetLang: String,
    ): List<SentencePair> {
        if (pairs.isEmpty()) return emptyList()
        val filtered = TatoebaExampleFilter.filterAndRank(
            examples = pairs.map { TatoebaExampleFilter.Example(it.source, it.target) },
            word = word,
            reading = reading,
            sourceLang = sourceLang,
            targetLang = targetLang,
            maxResults = MAX_PAIRS,
        )
        return filtered.map { SentencePair(it.source, it.target) }
    }
}
