package com.huabi.lens.anki

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * One saved deck-routing profile: a context (named profile, foreground app
 * package rule(s), optional language-pair fallback) mapped to an Anki deck,
 * plus optional tags and an optional card-type override.
 *
 *  - [name]: the user's label ("Game: Genshin", "Manga", "News").
 *  - [deckId] / [deckName]: where cards matched by this profile go.
 *  - [foregroundPackages]: Android package names of apps that trigger this
 *    profile automatically; exact match or a trailing `*` prefix wildcard
 *    ("com.example.*"). Fed by the foreground-context hook (see
 *    [com.huabi.lens.ui.AnkiForegroundContext]).
 *  - [languagePair]: optional fallback key such as "ja>en" (source>target).
 *  - [tags]: extra Anki tags added to cards sent through this profile.
 *  - [modelId] / [modelName]: optional card-type override (-1 Default, -2
 *    Listening, or an AnkiDroid model id); null = use the saved card type.
 *  - [priority]: higher wins when several rules match; ties keep list order.
 *
 * Pure Kotlin, no Android imports; persisted with [AnkiDeckProfiles.encode].
 */
data class DeckProfile(
    val id: String,
    val name: String,
    val deckId: Long,
    val deckName: String,
    val foregroundPackages: List<String> = emptyList(),
    val languagePair: String = "",
    val tags: List<String> = emptyList(),
    val modelId: Long? = null,
    val modelName: String = "",
    val priority: Int = 0,
)

/** How a send's deck was chosen. */
enum class DeckMatch {
    FOREGROUND_PACKAGE,
    ACTIVE_PROFILE,
    LANGUAGE_PAIR,
    DEFAULT,
}

/** The outcome of routing one card: deck, tags, optional card-type override. */
data class DeckRoute(
    val deckId: Long,
    val deckName: String,
    val tags: List<String> = emptyList(),
    val modelId: Long? = null,
    val modelName: String = "",
    val profileId: String? = null,
    val profileName: String? = null,
    val matchedBy: DeckMatch = DeckMatch.DEFAULT,
) {
    val hasDeck: Boolean get() = deckId >= 0L
    val hasProfile: Boolean get() = profileId != null
}

object AnkiDeckProfiles {

    /** Anki tag added to every note (the historical addNote default). */
    const val DEFAULT_TAG = "huabi"

    private const val FIELD_SEP = "|"
    private const val RECORD_SEP = "\n"

    fun ordered(profiles: List<DeckProfile>): List<DeckProfile> =
        profiles.sortedWith(compareByDescending<DeckProfile> { it.priority })

    /**
     * Matching rules:
     *  - blank or empty pattern never matches;
     *  - a trailing `*` matches a package prefix ("com.example.*");
     *  - otherwise case-insensitive exact match.
     */
    fun packageMatches(pattern: String, packageName: String): Boolean {
        val p = pattern.trim().lowercase()
        val n = packageName.trim().lowercase()
        if (p.isEmpty() || n.isEmpty()) return false
        return if (p.endsWith("*")) n.startsWith(p.dropLast(1)) else p == n
    }

    /** Normalises a language pair to "source>target" (accepts "ja -> en",
     *  "ja/en", "JA > EN"; hyphenated codes such as zh-hant stay intact). */
    fun normalizeLanguagePair(raw: String): String {
        val text = raw.trim().lowercase()
            .replace("->", ">")
            .replace("→", ">")
            .replace("=>", ">")
        if (text.isEmpty()) return ""
        val parts = when {
            ">" in text -> text.split(">", limit = 2)
            "/" in text -> text.split("/", limit = 2)
            else -> return text.replace(Regex("\\s+"), "")
        }
        val source = parts[0].replace(Regex("\\s+"), "")
        val target = parts.getOrNull(1).orEmpty().replace(Regex("\\s+"), "")
        if (source.isEmpty()) return ""
        return if (target.isEmpty()) source else "$source>$target"
    }

    /** Key for the source/target language pair, e.g. "ja>en". */
    fun languagePairKey(sourceLang: String, targetLang: String): String =
        normalizeLanguagePair("${sourceLang.trim()}>${targetLang.trim()}")

    /**
     * Picks the profile for a send, in precedence order:
     *  1. foreground package rule (highest [DeckProfile.priority], then list order);
     *  2. active manual profile (named context the user picked);
     *  3. language-pair rule;
     *  4. the saved default deck.
     * Profiles without a valid deck id are skipped. Never throws; returns a
     * [DeckRoute] whose [DeckMatch] says how it was chosen.
     */
    fun resolve(
        profiles: List<DeckProfile>,
        defaultDeckId: Long,
        defaultDeckName: String,
        foregroundPackage: String? = null,
        activeProfileId: String? = null,
        languagePair: String = "",
    ): DeckRoute {
        val ordered = ordered(profiles).filter { it.deckId >= 0L }
        val pkg = foregroundPackage?.trim().orEmpty()
        var profile: DeckProfile? = null
        var matchedBy = DeckMatch.DEFAULT

        if (pkg.isNotEmpty()) {
            profile = ordered.firstOrNull { p ->
                p.foregroundPackages.any { packageMatches(it, pkg) }
            }
            if (profile != null) matchedBy = DeckMatch.FOREGROUND_PACKAGE
        }
        if (profile == null) {
            val active = activeProfileId?.trim().orEmpty()
            if (active.isNotEmpty()) {
                profile = ordered.firstOrNull { it.id == active }
                if (profile != null) matchedBy = DeckMatch.ACTIVE_PROFILE
            }
        }
        if (profile == null) {
            val pair = normalizeLanguagePair(languagePair)
            if (pair.isNotEmpty()) {
                profile = ordered.firstOrNull {
                    val rule = normalizeLanguagePair(it.languagePair)
                    rule.isNotEmpty() && rule == pair
                }
                if (profile != null) matchedBy = DeckMatch.LANGUAGE_PAIR
            }
        }
        val match = profile
        return if (match != null) {
            DeckRoute(
                deckId = match.deckId,
                deckName = match.deckName.ifBlank { defaultDeckName },
                tags = sanitizeTags(match.tags),
                modelId = match.modelId,
                modelName = match.modelName,
                profileId = match.id,
                profileName = match.name,
                matchedBy = matchedBy,
            )
        } else {
            DeckRoute(
                deckId = defaultDeckId,
                deckName = defaultDeckName,
                tags = emptyList(),
                modelId = null,
                modelName = "",
                profileId = null,
                profileName = null,
                matchedBy = DeckMatch.DEFAULT,
            )
        }
    }

    /** Splits a comma/space/semicolon-separated package list into distinct
     *  non-blank patterns. */
    fun parsePackages(raw: String): List<String> =
        raw.split(",", ";", " ", "\n", "\t")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    /**
     * Sanitises one Anki tag: trimmed, no leading '#', whitespace runs
     * replaced with '_' (Anki tags cannot contain spaces). Null when blank.
     */
    fun normalizeTag(raw: String): String? {
        val trimmed = raw.trim().trimStart('#').trim()
        if (trimmed.isEmpty()) return null
        val cleaned = trimmed.replace(Regex("\\s+"), "_")
        return cleaned.ifEmpty { null }
    }

    fun sanitizeTags(tags: List<String>): List<String> =
        tags.mapNotNull(::normalizeTag).distinct()

    /** Splits a comma/semicolon/newline-separated tag list and sanitises it. */
    fun parseTags(raw: String): List<String> =
        sanitizeTags(raw.split(",", ";", "\n", "\t").map { it.trim() })

    /**
     * The note's Anki tags field value: [DEFAULT_TAG] first (existing
     * behavior), then sanitized profile tags, deduplicated in order,
     * space-separated as Anki expects.
     */
    fun tagString(
        profileTags: List<String>,
        baseTags: List<String> = listOf(DEFAULT_TAG),
    ): String = sanitizeTags(baseTags + profileTags).joinToString(" ")

    /** Deterministic next profile id ("p1", "p2", ...). */
    fun nextId(profiles: List<DeckProfile>): String {
        val max = profiles.mapNotNull { p ->
            if (p.id.startsWith("p")) p.id.drop(1).toIntOrNull() else null
        }.maxOrNull() ?: 0
        return "p${max + 1}"
    }

    /** Stable encoding for Prefs: one URL-encoded record per line. */
    fun encode(profiles: List<DeckProfile>): String =
        profiles.joinToString(RECORD_SEP) { p ->
            listOf(
                enc(p.id),
                enc(p.name),
                p.deckId.toString(),
                enc(p.deckName),
                enc(parsePackages(p.foregroundPackages.joinToString(",")).joinToString(",")),
                enc(normalizeLanguagePair(p.languagePair)),
                enc(sanitizeTags(p.tags).joinToString(",")),
                enc(p.modelId?.toString().orEmpty()),
                enc(p.modelName),
                p.priority.toString(),
            ).joinToString(FIELD_SEP)
        }

    /** Decodes [encode]'s output; blank or malformed records are skipped. */
    fun decode(raw: String?): List<DeckProfile> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<DeckProfile>()
        for (line in text.split(RECORD_SEP)) {
            if (line.isBlank()) continue
            val parts = line.split(FIELD_SEP)
            if (parts.size < 10) continue
            try {
                val id = dec(parts[0]).trim()
                val name = dec(parts[1]).trim()
                val deckId = parts[2].toLongOrNull() ?: continue
                if (id.isEmpty() || name.isEmpty()) continue
                val deckName = dec(parts[3]).trim()
                val packages = parsePackages(dec(parts[4]))
                val language = normalizeLanguagePair(dec(parts[5]))
                val tags = sanitizeTags(dec(parts[6]).split(",").map { it.trim() })
                val modelId = dec(parts[7]).trim().toLongOrNull()
                val modelName = dec(parts[8]).trim()
                val priority = parts[9].toIntOrNull() ?: 0
                out += DeckProfile(
                    id = id,
                    name = name,
                    deckId = deckId,
                    deckName = deckName,
                    foregroundPackages = packages,
                    languagePair = language,
                    tags = tags,
                    modelId = modelId,
                    modelName = modelName,
                    priority = priority,
                )
            } catch (_: Exception) {
                // Malformed record: skip it; the rest of the list still loads.
            }
        }
        return out
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
    private fun dec(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (_: Exception) {
        ""
    }
}
