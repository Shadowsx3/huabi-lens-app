package com.huabi.lens.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.anki.AnkiDeckProfiles
import com.huabi.lens.anki.DeckMatch
import com.huabi.lens.anki.DeckProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric tests for persisted deck routing: profile CRUD, active-profile
 * quick switching, foreground-package and language-pair fallback, tags and
 * card-type overrides through [Prefs] + [AnkiDeckRouter].
 */
@RunWith(RobolectricTestRunner::class)
class AnkiDeckRouterPrefsTest {

    private val app: Context = ApplicationProvider.getApplicationContext()
    private fun sp() = app.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE)
    private fun prefs() = Prefs(app)

    private fun profile(
        id: String,
        name: String = id,
        deckId: Long,
        deckName: String,
        packages: List<String> = emptyList(),
        languagePair: String = "",
        tags: List<String> = emptyList(),
        modelId: Long? = null,
        modelName: String = "",
    ) = DeckProfile(
        id = id, name = name, deckId = deckId, deckName = deckName,
        foregroundPackages = packages, languagePair = languagePair, tags = tags,
        modelId = modelId, modelName = modelName,
    )

    @Before fun setUp() {
        sp().edit().clear().commit()
        AnkiForegroundContext.clear()
    }

    @After fun tearDown() {
        AnkiForegroundContext.clear()
        sp().edit().clear().commit()
    }

    @Test fun `fresh install has no profiles and resolves the saved deck with no tags`() {
        val p = prefs()
        p.ankiDeckId = 111L
        p.ankiDeckName = "Mining"
        assertTrue(AnkiDeckRouter.profiles(p).isEmpty())
        assertEquals("", p.ankiActiveDeckProfileId)
        val route = AnkiDeckRouter.resolve(p)
        assertEquals(111L, route.deckId)
        assertEquals("Mining", route.deckName)
        assertEquals(DeckMatch.DEFAULT, route.matchedBy)
        assertNull(route.profileId)
        assertTrue(route.tags.isEmpty())
        assertEquals("huabi", AnkiDeckRouter.noteTags(route))
        assertEquals("huabi", AnkiDeckProfiles.tagString(emptyList()))
        assertEquals("Mining", AnkiDeckRouter.displayDeckName(p))
        assertEquals(111L, AnkiDeckRouter.deckTarget(p).deckId)
    }

    @Test fun `upsert and delete profiles persist through prefs`() {
        val p = prefs()
        val genshin = profile(
            "p1", "Game: Genshin", 200L, "Genshin",
            packages = listOf("com.miHoYo.GenshinImpact"),
            tags = listOf("game", "genshin"),
            modelId = -2L, modelName = "Listening",
        )
        AnkiDeckRouter.upsertProfile(p, genshin)
        assertEquals(listOf(genshin), AnkiDeckRouter.profiles(prefs()))
        val manga = profile("p2", "Manga", 300L, "Manga", tags = listOf("manga"))
        AnkiDeckRouter.upsertProfile(p, manga)
        assertEquals(2, AnkiDeckRouter.profiles(prefs()).size)

        // Upserting the same id replaces in place.
        AnkiDeckRouter.upsertProfile(p, genshin.copy(deckName = "Genshin Impact"))
        val updated = AnkiDeckRouter.profiles(prefs())
        assertEquals(2, updated.size)
        assertEquals("Genshin Impact", updated.first { it.id == "p1" }.deckName)

        AnkiDeckRouter.deleteProfile(p, "p1")
        assertEquals(listOf("p2"), AnkiDeckRouter.profiles(prefs()).map { it.id })
        AnkiDeckRouter.deleteProfile(p, "p2")
        assertTrue(AnkiDeckRouter.profiles(prefs()).isEmpty())
    }

    @Test fun `profile storage uses per-app anki keys and prefs keys are observed`() {
        val p = prefs()
        AnkiDeckRouter.upsertProfile(p, profile("p1", deckId = 5L, deckName = "D"))
        val keys = sp().all.keys
        assertTrue(keys.any { it == "anki_deck_profiles" || it.startsWith("anki_deck_profiles.") })
        val observed = p.ankiSelectionKeys().toList()
        assertTrue(observed.any { it == "anki_deck_profiles" || it.startsWith("anki_deck_profiles.") })
        assertTrue(observed.any { it == "anki_active_deck_profile" || it.startsWith("anki_active_deck_profile.") })
    }

    @Test fun `quick switch between automatic and profiles resolves the matching deck`() {
        val p = prefs()
        p.ankiDeckId = 1L
        p.ankiDeckName = "Default"
        AnkiDeckRouter.upsertProfile(p, profile("p1", "Game: Genshin", 10L, "Genshin", tags = listOf("genshin")))
        AnkiDeckRouter.upsertProfile(p, profile("p2", "Manga", 20L, "Manga", tags = listOf("manga")))

        // Automatic: no foreground package -> default deck.
        AnkiDeckRouter.setActiveProfile(p, "")
        assertEquals(1L, AnkiDeckRouter.resolve(p).deckId)
        assertEquals(DeckMatch.DEFAULT, AnkiDeckRouter.resolve(p).matchedBy)

        // Pick a named profile manually.
        AnkiDeckRouter.setActiveProfile(p, "p1")
        assertEquals("p1", prefs().ankiActiveDeckProfileId)
        val genshin = AnkiDeckRouter.resolve(p)
        assertEquals(10L, genshin.deckId)
        assertEquals(DeckMatch.ACTIVE_PROFILE, genshin.matchedBy)
        assertEquals("huabi genshin", AnkiDeckRouter.noteTags(genshin))
        assertEquals("p1", AnkiDeckRouter.activeProfileId(prefs()))

        // Switch to another.
        AnkiDeckRouter.setActiveProfile(p, "p2")
        val manga = AnkiDeckRouter.resolve(p)
        assertEquals(20L, manga.deckId)
        assertEquals("huabi manga", AnkiDeckRouter.noteTags(manga))

        // Back to automatic.
        AnkiDeckRouter.setActiveProfile(p, "")
        assertEquals(1L, AnkiDeckRouter.resolve(p).deckId)
    }

    @Test fun `foreground package rule wins at send resolution and carries tags plus card type override`() {
        val p = prefs()
        p.ankiDeckId = 1L
        p.ankiDeckName = "Default"
        AnkiDeckRouter.upsertProfile(
            p,
            profile(
                "p1", "Game: Genshin", 10L, "Genshin",
                packages = listOf("com.miHoYo.GenshinImpact"),
                tags = listOf("genshin", "Game: Genshin"),
                modelId = -2L, modelName = "Listening",
            ),
        )
        AnkiDeckRouter.upsertProfile(p, profile("p2", "Manga", 20L, "Manga", tags = listOf("manga")))
        AnkiDeckRouter.setActiveProfile(p, "p2")

        AnkiForegroundContext.update("com.miHoYo.GenshinImpact")
        assertEquals("com.miHoYo.GenshinImpact", AnkiForegroundContext.packageName)
        val route = AnkiDeckRouter.resolve(prefs())
        assertEquals(10L, route.deckId)
        assertEquals(DeckMatch.FOREGROUND_PACKAGE, route.matchedBy)
        assertEquals(-2L, route.modelId)
        assertEquals("Listening", route.modelName)
        assertEquals("huabi genshin Game:_Genshin", AnkiDeckRouter.noteTags(route))
        assertEquals("Genshin", AnkiDeckRouter.displayDeckName(p, route))

        // The resolved deck is usable even when no default deck is selected.
        p.ankiDeckId = -1L
        p.ankiDeckName = ""
        val target = AnkiDeckRouter.deckTarget(prefs())
        assertTrue(target.hasDeck)
        assertEquals(10L, target.deckId)

        AnkiForegroundContext.clear()
        assertNull(AnkiForegroundContext.packageName)
        // Back to the active manual profile.
        val manual = AnkiDeckRouter.resolve(prefs())
        assertEquals(20L, manual.deckId)
        assertEquals(DeckMatch.ACTIVE_PROFILE, manual.matchedBy)
    }

    @Test fun `language pair fallback routes when automatic and no package matches`() {
        val p = prefs()
        p.sourceLang = "ja"
        p.setTarget("en")
        p.ankiDeckId = 1L
        p.ankiDeckName = "Default"
        AnkiDeckRouter.upsertProfile(
            p, profile("lang", "Japanese to English", 30L, "JA-EN", languagePair = "ja>en", tags = listOf("ja")),
        )
        val route = AnkiDeckRouter.resolve(p, foregroundPackage = "com.unrelated")
        assertEquals(30L, route.deckId)
        assertEquals(DeckMatch.LANGUAGE_PAIR, route.matchedBy)
        assertEquals("huabi ja", AnkiDeckRouter.noteTags(route))

        p.setTarget("es")
        val other = AnkiDeckRouter.resolve(p, foregroundPackage = null)
        assertEquals(1L, other.deckId)
        assertEquals(DeckMatch.DEFAULT, other.matchedBy)
    }

    @Test fun `deleting the active profile resets automatic mode`() {
        val p = prefs()
        p.ankiDeckId = 1L
        p.ankiDeckName = "Default"
        AnkiDeckRouter.upsertProfile(p, profile("p1", "Manga", 20L, "Manga"))
        AnkiDeckRouter.setActiveProfile(p, "p1")
        assertEquals(20L, AnkiDeckRouter.resolve(p).deckId)
        AnkiDeckRouter.deleteProfile(p, "p1")
        assertEquals("", prefs().ankiActiveDeckProfileId)
        assertEquals(1L, AnkiDeckRouter.resolve(p).deckId)
    }

    @Test fun `summary describes deck triggers tags and card type`() {
        val full = profile(
            "p1", "Game", 10L, "Genshin",
            packages = listOf("com.game", "com.other.*"), languagePair = "ja>en",
            tags = listOf("game"), modelId = -2L, modelName = "Listening",
        )
        val summary = AnkiDeckRouter.summary(full)
        assertTrue(summary.contains("Genshin"))
        assertTrue(summary.contains("app: com.game, com.other.*"))
        assertTrue(summary.contains("ja>en"))
        assertTrue(summary.contains("#game"))
        assertTrue(summary.contains("Listening"))
        val minimal = profile("p2", "Plain", 5L, "")
        assertTrue(AnkiDeckRouter.summary(minimal).contains("#5"))
    }

    @Test fun `new profile strings resolve without em dash`() {
        for (res in listOf(
            R.string.anki_deck_profiles_section_title,
            R.string.anki_deck_profiles_add,
            R.string.anki_deck_profiles_automatic,
            R.string.anki_deck_profiles_edit_title,
            R.string.anki_deck_profiles_empty,
            R.string.anki_deck_profiles_workspace_hint,
            R.string.anki_deck_profile_name_hint,
            R.string.anki_deck_profile_packages_hint,
            R.string.anki_deck_profile_language_hint,
            R.string.anki_deck_profile_tags_hint,
            R.string.anki_deck_profile_deck_label,
            R.string.anki_deck_profile_card_type_label,
            R.string.anki_deck_profile_use_current,
            R.string.anki_deck_profile_delete,
            R.string.anki_deck_profile_invalid,
        )) {
            val text = app.getString(res)
            assertTrue(text.isNotBlank())
            assertFalse(text.contains('\u2014'))
        }
    }
}
