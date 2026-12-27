package com.huabi.lens.anki

import java.util.Base64

/**
 * Which dictionaries may write definitions into an Anki card's definition /
 * glossary fields.
 *
 * The stored form is the set of EXCLUDED dictionary keys, so an absent or
 * blank preference means "all dictionaries included" (the behavior every
 * existing install already has, and new dictionaries are included by
 * default). Keys are:
 *  - [BUILT_IN_KEY] for the app's built-in dictionary / pack senses;
 *  - `dict:<dictId>` for an imported Yomitan term dictionary.
 *
 * The preference string is a URL-safe Base64 encoding of the sorted keys
 * separated by newlines, so arbitrary dictionary ids survive untouched.
 * Pure Kotlin, no Android imports.
 */
object AnkiDictionarySelection {

    /** Stable key for the built-in dictionary rows. */
    const val BUILT_IN_KEY = "__builtin__"

    private const val IMPORTED_PREFIX = "dict:"

    /** Key for an imported dictionary's [dictId], or [BUILT_IN_KEY]. */
    fun keyFor(imported: Boolean, dictId: String?): String =
        if (!imported) BUILT_IN_KEY else IMPORTED_PREFIX + dictId.orEmpty()

    /** Whether the dictionary named by [key] is included. */
    fun allows(excluded: Set<String>, key: String): Boolean = key !in excluded

    /** Whether a definition row (imported flag + dict id) is included. */
    fun allows(excluded: Set<String>, imported: Boolean, dictId: String?): Boolean =
        allows(excluded, keyFor(imported, dictId))

    /** Flips [key]'s inclusion and returns the new excluded set. */
    fun toggle(excluded: Set<String>, key: String): Set<String> =
        if (key in excluded) excluded - key else excluded + key

    /** Encodes an excluded set for [com.huabi.lens.Prefs]. Empty -> "". */
    fun encode(excluded: Set<String>): String {
        val clean = excluded.filter { it.isNotBlank() }.toSet()
        if (clean.isEmpty()) return ""
        val joined = clean.sorted().joinToString("\n")
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(joined.toByteArray(Charsets.UTF_8))
    }

    /** Decodes the stored preference. Blank or malformed -> empty (all). */
    fun parse(raw: String?): Set<String> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptySet()
        return try {
            val decoded = String(Base64.getUrlDecoder().decode(text), Charsets.UTF_8)
            decoded.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }
}
