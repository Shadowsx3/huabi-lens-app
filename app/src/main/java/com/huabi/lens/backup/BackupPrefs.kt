package com.huabi.lens.backup

import org.json.JSONArray
import org.json.JSONObject
import java.util.TreeMap
import java.util.TreeSet

/**
 * The only SharedPreferences files the backup centre touches. Both belong to
 * the reader and hold non-secret preferences only. `huabi_prefs` (API keys,
 * tokens, cloud service settings) and every other preferences file are never
 * read or written by the backup code.
 */
internal enum class PrefsKind(val prefsName: String) {
    READER_PREFS("huabi_reader_prefs"),
    READER_SAVED_WORDS("huabi_reader_saved_words"),
    ;

    val archivePath: String get() = "prefs/$prefsName.json"
}

internal sealed interface PrefValue {
    data class Str(val value: String) : PrefValue
    data class StrSet(val values: Set<String>) : PrefValue
}

/**
 * JSON wrapper for an allowlisted slice of reader preferences:
 * `{"version":1,"prefs":"<name>","entries":{"<key>":{"type":"string","value":"..."},"<key>":{"type":"string_set","value":["..."]}}}`.
 * Keys are validated against [isAllowedKey] on both export and restore.
 */
internal object PrefsCodec {
    const val VERSION = 1
    const val MAX_ENTRIES = 5_000
    const val MAX_SET_SIZE = 20_000
    const val MAX_STRING_CHARS = 32_768
    const val GLOBAL_SETTINGS_KEY = "reader_settings_global_v1"

    fun isAllowedKey(kind: PrefsKind, key: String): Boolean = when (kind) {
        PrefsKind.READER_PREFS ->
            key == GLOBAL_SETTINGS_KEY ||
                key.startsWith("book_settings_") ||
                key.startsWith("book_bookmarks_") ||
                key.startsWith("book_position_")
        PrefsKind.READER_SAVED_WORDS -> key == "entries"
    }

    fun encode(kind: PrefsKind, entries: Map<String, PrefValue>): String {
        val entriesObj = JSONObject()
        for (key in entries.keys.sorted()) {
            val obj = JSONObject()
            when (val value = entries.getValue(key)) {
                is PrefValue.Str -> {
                    obj.put("type", "string")
                    obj.put("value", value.value)
                }
                is PrefValue.StrSet -> {
                    obj.put("type", "string_set")
                    val arr = JSONArray()
                    for (item in value.values.sorted()) arr.put(item)
                    obj.put("value", arr)
                }
            }
            entriesObj.put(key, obj)
        }
        return JSONObject()
            .put("version", VERSION)
            .put("prefs", kind.prefsName)
            .put("entries", entriesObj)
            .toString()
    }

    /** Parses and validates an archived prefs wrapper. Throws [BackupValidationException] on anything unexpected. */
    fun decode(kind: PrefsKind, text: String): Map<String, PrefValue> {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw BackupValidationException("The backup contains damaged reader settings.")
        }
        if (root.optInt("version", -1) != VERSION || root.optString("prefs", "") != kind.prefsName) {
            throw BackupValidationException("The backup contains damaged reader settings.")
        }
        val entriesObj = root.optJSONObject("entries")
            ?: throw BackupValidationException("The backup contains damaged reader settings.")
        if (entriesObj.length() > MAX_ENTRIES) {
            throw BackupValidationException("The backup contains too many reader settings entries.")
        }
        val out = TreeMap<String, PrefValue>()
        val keys = entriesObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (!isAllowedKey(kind, key)) {
                throw BackupValidationException("The backup contains unsupported reader settings entries.")
            }
            val obj = entriesObj.optJSONObject(key)
                ?: throw BackupValidationException("The backup contains damaged reader settings.")
            val value = when (obj.optString("type", "")) {
                "string" -> {
                    val raw = obj.opt("value") as? String
                        ?: throw BackupValidationException("The backup contains damaged reader settings.")
                    if (raw.length > MAX_STRING_CHARS) {
                        throw BackupValidationException("The backup contains damaged reader settings.")
                    }
                    PrefValue.Str(raw)
                }
                "string_set" -> {
                    val arr = obj.optJSONArray("value")
                        ?: throw BackupValidationException("The backup contains damaged reader settings.")
                    if (arr.length() > MAX_SET_SIZE) {
                        throw BackupValidationException("The backup contains damaged reader settings.")
                    }
                    val set = TreeSet<String>()
                    for (i in 0 until arr.length()) {
                        val item = arr.opt(i) as? String
                            ?: throw BackupValidationException("The backup contains damaged reader settings.")
                        if (item.length > MAX_STRING_CHARS) {
                            throw BackupValidationException("The backup contains damaged reader settings.")
                        }
                        set.add(item)
                    }
                    PrefValue.StrSet(set)
                }
                else -> throw BackupValidationException("The backup contains damaged reader settings.")
            }
            out[key] = value
        }
        return out
    }
}
