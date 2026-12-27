package com.huabi.lens.language

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.huabi.lens.dictionary.prefixUpperBound
import com.huabi.lens.model.DictionaryEntry
import com.huabi.lens.model.DictionaryResponse
import com.huabi.lens.model.Headword
import com.huabi.lens.model.Sense
import java.io.File
import java.text.Normalizer

/**
 * Bundled Korean dictionary supplement built from Kengdic (MPL-2.0 /
 * LGPL-2.0-or-later, see `assets/korean/NOTICE.txt`).
 *
 * The downloadable Korean pack is Wiktionary-derived and misses several very
 * common hanja words (for example 일본 and 한국). This supplement fills those
 * gaps locally, with no network call: [KoreanEngine] consults it only when the
 * pack returns no entry for a word or one of its morphology candidates. The
 * database is copied from assets once and opened read-only.
 */
internal class KoreanSupplementDictionary(private val context: Context) {

    private var db: SQLiteDatabase? = null
    private var closed = false

    private fun open(): SQLiteDatabase? {
        if (closed) return null
        db?.let { if (it.isOpen) return it }
        return try {
            val dir = File(context.filesDir, "korean").apply { mkdirs() }
            val target = File(dir, "ko_supplement_v1.sqlite")
            if (!target.isFile || target.length() == 0L) {
                val tmp = File(dir, "ko_supplement_v1.sqlite.tmp")
                context.assets.open(ASSET_PATH).use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
            SQLiteDatabase.openDatabase(
                target.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY,
            ).also { db = it }
        } catch (e: Exception) {
            Log.w(TAG, "Korean supplement unavailable", e)
            null
        }
    }

    private fun normalize(text: String): String =
        Normalizer.normalize(text.trim(), Normalizer.Form.NFC)

    /** Exact-word lookup. Returns null on miss or when the asset cannot open. */
    fun lookup(word: String): DictionaryResponse? {
        val surface = normalize(word)
        if (surface.isEmpty()) return null
        val database = open() ?: return null
        return try {
            database.rawQuery(
                "SELECT hanja, gloss, level FROM supplement WHERE surface = ? LIMIT 1",
                arrayOf(surface),
            ).use { cursor ->
                if (!cursor.moveToFirst()) return null
                val hanja = cursor.getString(0).orEmpty()
                val glosses = cursor.getString(1).orEmpty()
                    .split('\t')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                val level = cursor.getString(2).orEmpty()
                if (glosses.isEmpty()) return null
                DictionaryResponse(
                    entries = listOf(buildEntry(surface, glosses, hanja, level)),
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Korean supplement lookup failed for $surface", e)
            null
        }
    }

    /** Prefix completions, ordered common-first. */
    fun searchPrefix(query: String, limit: Int): List<String> {
        if (limit <= 0) return emptyList()
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        val upper = prefixUpperBound(q) ?: return emptyList()
        val database = open() ?: return emptyList()
        return try {
            val out = ArrayList<String>()
            database.rawQuery(
                "SELECT surface FROM supplement WHERE surface >= ? AND surface < ? " +
                    "ORDER BY CASE WHEN surface = ? THEN 0 WHEN level = 'A' THEN 1 " +
                    "WHEN level = 'B' THEN 2 WHEN level = 'C' THEN 3 ELSE 4 END, " +
                    "length(surface), surface LIMIT ?",
                arrayOf(q, upper, q, limit.toString()),
            ).use { cursor ->
                while (cursor.moveToNext()) out.add(cursor.getString(0))
            }
            out
        } catch (e: Exception) {
            Log.w(TAG, "Korean supplement prefix search failed for $q", e)
            emptyList()
        }
    }

    fun close() {
        closed = true
        runCatching { db?.close() }
        db = null
    }

    companion object {
        private const val TAG = "KoreanSupplement"
        private const val ASSET_PATH = "korean/ko_supplement.sqlite"

        /** Builds the dictionary card for [surface] from supplement columns. */
        internal fun buildEntry(
            surface: String,
            glosses: List<String>,
            hanja: String,
            level: String,
        ): DictionaryEntry {
            val common = level == "A" || level == "B"
            val freq = when (level) {
                "A" -> 4
                "B" -> 3
                "C" -> 2
                else -> 1
            }
            return DictionaryEntry(
                slug = surface,
                packId = null,
                isCommon = common,
                tags = emptyList(),
                jlpt = emptyList(),
                headwords = listOf(Headword(written = surface, reading = null, hasPriority = common)),
                senses = listOf(
                    Sense(
                        targetDefinitions = glosses,
                        partsOfSpeech = emptyList(),
                        tags = emptyList(),
                        restrictions = emptyList(),
                        info = emptyList(),
                        misc = if (hanja.isNotBlank()) listOf(hanja) else emptyList(),
                        examples = emptyList(),
                    ),
                ),
                freqScore = freq,
            )
        }
    }
}
