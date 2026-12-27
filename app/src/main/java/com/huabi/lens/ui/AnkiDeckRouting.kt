package com.huabi.lens.ui

import android.content.Context
import android.content.pm.PackageManager
import com.huabi.lens.Prefs
import com.huabi.lens.anki.AnkiDeckProfiles
import com.huabi.lens.anki.DeckMatch
import com.huabi.lens.anki.DeckProfile
import com.huabi.lens.anki.DeckRoute

/**
 * In-memory source of the current foreground Android package, for deck
 * profile package rules. Nothing in the app tracked this before; the
 * accessibility service's `onAccessibilityEvent` (a non-owned file) needs a
 * one-line call to [update] to feed it, as does any future capture-package
 * source. No permissions, storage or network are touched, and until wired
 * the value stays null so package rules simply never fire.
 */
object AnkiForegroundContext {
    @Volatile
    var packageName: String? = null
        private set

    /** Records the foreground package (null / blank clears it). */
    fun update(pkg: String?) {
        packageName = pkg?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun clear() {
        packageName = null
    }
}

/**
 * Runtime deck-profile store and resolver over [Prefs]. Pure resolution
 * rules live in [AnkiDeckProfiles]; this object only bridges Prefs, the
 * foreground package holder and language pair.
 */
object AnkiDeckRouter {

    fun profiles(prefs: Prefs): List<DeckProfile> =
        AnkiDeckProfiles.decode(prefs.ankiDeckProfiles)

    fun saveProfiles(prefs: Prefs, profiles: List<DeckProfile>) {
        prefs.ankiDeckProfiles = AnkiDeckProfiles.encode(profiles)
    }

    fun activeProfileId(prefs: Prefs): String = prefs.ankiActiveDeckProfileId

    /** Sets the active manual profile ("" = automatic). */
    fun setActiveProfile(prefs: Prefs, profileId: String) {
        prefs.ankiActiveDeckProfileId = profileId.trim()
    }

    /** Adds or replaces [profile] (matched by id) and returns the new list. */
    fun upsertProfile(prefs: Prefs, profile: DeckProfile): List<DeckProfile> {
        val current = profiles(prefs).toMutableList()
        val index = current.indexOfFirst { it.id == profile.id }
        if (index >= 0) current[index] = profile else current += profile
        saveProfiles(prefs, current)
        return current
    }

    fun deleteProfile(prefs: Prefs, profileId: String): List<DeckProfile> {
        val current = profiles(prefs).filterNot { it.id == profileId }
        saveProfiles(prefs, current)
        if (prefs.ankiActiveDeckProfileId == profileId) {
            prefs.ankiActiveDeckProfileId = ""
        }
        return current
    }

    /**
     * Resolves the route for the next card: foreground package rule ->
     * active manual profile -> language-pair fallback -> saved default deck.
     * Blank or deleted profile decks are skipped by the pure resolver.
     */
    fun resolve(
        prefs: Prefs,
        foregroundPackage: String? = AnkiForegroundContext.packageName,
    ): DeckRoute {
        val pair = AnkiDeckProfiles.languagePairKey(prefs.sourceLangId.code, prefs.targetLang)
        return AnkiDeckProfiles.resolve(
            profiles = profiles(prefs),
            defaultDeckId = prefs.ankiDeckId,
            defaultDeckName = prefs.ankiDeckName,
            foregroundPackage = foregroundPackage,
            activeProfileId = prefs.ankiActiveDeckProfileId,
            languagePair = pair,
        )
    }

    /**
     * The app + resolved deck for a send: a matching profile's deck wins
     * over the saved default deck, so a user with profiles needs no default
     * deck selected. Still an [com.huabi.lens.AnkiDeckTarget]; the dispatch
     * resolves the route again at insert time and applies the same deck.
     */
    fun deckTarget(prefs: Prefs, route: DeckRoute = resolve(prefs)): com.huabi.lens.AnkiDeckTarget {
        val app = prefs.ankiApp
        val deckId = if (route.hasDeck) route.deckId else prefs.ankiDeckTarget.deckId
        return com.huabi.lens.AnkiDeckTarget(app, deckId)
    }

    /** Deck name shown in headings/subtitles; resolved route first. */
    fun displayDeckName(prefs: Prefs, route: DeckRoute = resolve(prefs)): String =
        route.deckName.ifBlank { prefs.ankiDeckName }

    /** Resolution tag string for a route (base "huabi" + profile tags). */
    fun noteTags(route: DeckRoute): String = AnkiDeckProfiles.tagString(route.tags)

    /** One-line summary of a profile for pickers and settings rows. */
    fun summary(profile: DeckProfile): String {
        val parts = ArrayList<String>()
        parts += profile.deckName.ifBlank { "#${profile.deckId}" }
        if (profile.foregroundPackages.isNotEmpty()) {
            parts += "app: " + profile.foregroundPackages.joinToString(", ")
        }
        if (profile.languagePair.isNotBlank()) parts += profile.languagePair
        if (profile.tags.isNotEmpty()) parts += "#" + profile.tags.joinToString(" #")
        if (profile.modelId != null) {
            parts += profile.modelName.ifBlank { "card type ${profile.modelId}" }
        }
        return parts.joinToString(" · ")
    }

    /** Optional human label for a foreground package (best effort, for UI). */
    fun packageLabel(ctx: Context, pkg: String): String = try {
        val pm = ctx.packageManager
        val info = if (android.os.Build.VERSION.SDK_INT >= 33) {
            pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(pkg, 0)
        }
        pm.getApplicationLabel(info).toString()
    } catch (_: Exception) {
        pkg
    }

    /** Whether [route] came from a profile rule (not the default deck). */
    fun isProfileRoute(route: DeckRoute): Boolean = route.matchedBy != DeckMatch.DEFAULT
}
