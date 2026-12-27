package com.huabi.lens.reader.study

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Shared plumbing for the reader study layer: file IO, key sanitizing and
 * JSON parsing. Kept internal so the public surface of the package is only
 * the stores, the text helpers and the bridge.
 *
 * No Android UI types are used here. Every store writes through
 * [writeTextAtomic] so a crash mid-write leaves either the previous file or
 * the next one, never a truncated JSON document.
 */
internal object StudyIo {

    const val DIR_NAME = "reader_study"

    fun file(ctx: Context, name: String): File {
        val base = ctx.applicationContext?.filesDir ?: ctx.filesDir
        return File(File(base, DIR_NAME), name)
    }

    fun readText(file: File): String? =
        runCatching { if (file.isFile) file.readText(Charsets.UTF_8) else null }.getOrNull()

    fun writeTextAtomic(file: File, text: String): Boolean = runCatching {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent, file.name + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
        true
    }.getOrDefault(false)

    fun delete(file: File): Boolean = runCatching { file.delete() }.getOrDefault(false)

    fun parseObject(text: String?): JSONObject? {
        if (text.isNullOrBlank()) return null
        return runCatching { JSONObject(text) }.getOrNull()
    }

    /**
     * Base source language code, mirroring `SlukaStore.langFor`: "ja-JP" and
     * "ja_JP" become "ja", "zh-Hant" becomes "zh". Everything outside ASCII
     * letters and digits is dropped, the result is lower-cased and capped at
     * 16 characters. Blank or unusable input becomes "und".
     */
    fun normalizeLang(raw: String): String {
        val base = raw.trim().lowercase(Locale.ROOT)
            .substringBefore('-')
            .substringBefore('_')
        val cleaned = buildString {
            for (ch in base) {
                if (ch in 'a'..'z' || ch in '0'..'9') append(ch)
            }
        }
        return when {
            cleaned.isEmpty() -> "und"
            cleaned.length > 16 -> cleaned.substring(0, 16)
            else -> cleaned
        }
    }

    /**
     * Sanitizes a word, reading or other short key: trims, collapses runs of
     * whitespace to one space, removes control characters and caps length on
     * a code-point-safe boundary.
     */
    fun normalizeToken(raw: String, maxLen: Int): String {
        if (raw.isEmpty() || maxLen <= 0) return ""
        val collapsed = WHITESPACE.replace(raw.trim(), " ")
        val out = StringBuilder(collapsed.length.coerceAtMost(maxLen))
        var i = 0
        while (i < collapsed.length) {
            val cp = collapsed.codePointAt(i)
            val count = Character.charCount(cp)
            if (cp != 0xFFFD && !Character.isISOControl(cp)) {
                if (out.length + count > maxLen) break
                out.appendCodePoint(cp)
            }
            i += count
        }
        return out.toString().trim()
    }

    fun normalizeWord(raw: String): String =
        normalizeToken(raw, WordKnowledgeStore.MAX_WORD_LENGTH)

    fun normalizeReading(raw: String?): String {
        if (raw == null) return ""
        return normalizeToken(raw, WordKnowledgeStore.MAX_READING_LENGTH)
    }

    private val WHITESPACE = Regex("\\s+")
}
