package com.huabi.lens.anki

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure tests for deck profiles: persistence codec, package/language matching,
 * routing precedence, tag generation and profile helpers.
 */
class AnkiDeckProfilesTest {

    private fun profile(
        id: String,
        name: String = id,
        deckId: Long = 10L,
        deckName: String = "Deck $id",
        packages: List<String> = emptyList(),
        languagePair: String = "",
        tags: List<String> = emptyList(),
        modelId: Long? = null,
        modelName: String = "",
        priority: Int = 0,
    ) = DeckProfile(
        id = id, name = name, deckId = deckId, deckName = deckName,
        foregroundPackages = packages, languagePair = languagePair, tags = tags,
        modelId = modelId, modelName = modelName, priority = priority,
    )

    // ─── Codec ───────────────────────────────────────────────────────────

    @Test fun `encode and decode round-trip every field`() {
        val profiles = listOf(
            profile(
                id = "p1", name = "Game: 原神", deckId = 123L, deckName = "Japanese::Genshin",
                packages = listOf("com.miHoYo.GenshinImpact", "com.example.*"),
                languagePair = "ja > en", tags = listOf("game", "genshin"),
                modelId = -2L, modelName = "Listening", priority = 5,
            ),
            profile(
                id = "p2", name = "Manga", deckId = 456L, deckName = "Japanese::Manga | Reading",
                tags = listOf("manga"), modelId = 789L, modelName = "Cloze",
            ),
        )
        val raw = AnkiDeckProfiles.encode(profiles)
        assertTrue(raw.isNotBlank())
        val decoded = AnkiDeckProfiles.decode(raw)
        assertEquals(2, decoded.size)
        val first = decoded[0]
        assertEquals("p1", first.id)
        assertEquals("Game: 原神", first.name)
        assertEquals(123L, first.deckId)
        assertEquals("Japanese::Genshin", first.deckName)
        assertEquals(listOf("com.miHoYo.GenshinImpact", "com.example.*"), first.foregroundPackages)
        assertEquals("ja>en", first.languagePair)
        assertEquals(listOf("game", "genshin"), first.tags)
        assertEquals(-2L, first.modelId)
        assertEquals("Listening", first.modelName)
        assertEquals(5, first.priority)
        val second = decoded[1]
        assertEquals("p2", second.id)
        assertEquals("Japanese::Manga | Reading", second.deckName)
        assertEquals(789L, decoded[1].modelId)
        assertEquals("", second.languagePair)
    }

    @Test fun `blank and malformed stored text decodes as an empty list`() {
        assertTrue(AnkiDeckProfiles.decode(null).isEmpty())
        assertTrue(AnkiDeckProfiles.decode("").isEmpty())
        assertTrue(AnkiDeckProfiles.decode("   ").isEmpty())
        assertTrue(AnkiDeckProfiles.decode("garbage").isEmpty())
        assertTrue(AnkiDeckProfiles.decode("not|enough|fields").isEmpty())
        assertEquals("", AnkiDeckProfiles.encode(emptyList()))
    }

    @Test fun `malformed record is skipped while valid records still load`() {
        val good = AnkiDeckProfiles.encode(listOf(profile("p1", deckName = "Good")))
        val decoded = AnkiDeckProfiles.decode("bad-line\n$good\np2|x|notanumber|d|%20|%20|%20|||0")
        assertEquals(1, decoded.size)
        assertEquals("Good", decoded[0].deckName)
    }

    // ─── Matching helpers ────────────────────────────────────────────────

    @Test fun `package matching is exact case-insensitive and supports trailing star`() {
        assertTrue(AnkiDeckProfiles.packageMatches("com.example.game", "com.example.game"))
        assertTrue(AnkiDeckProfiles.packageMatches("COM.Example.Game", "com.example.game"))
        assertTrue(AnkiDeckProfiles.packageMatches("com.example.*", "com.example.game"))
        assertTrue(AnkiDeckProfiles.packageMatches("com.example*", "com.example.game"))
        assertFalse(AnkiDeckProfiles.packageMatches("com.example.game", "com.example.game2"))
        assertFalse(AnkiDeckProfiles.packageMatches("com.example.*", "org.other.app"))
        assertFalse(AnkiDeckProfiles.packageMatches("", "com.example.game"))
        assertFalse(AnkiDeckProfiles.packageMatches("com.example.game", " "))
    }

    @Test fun `language pair normalization accepts arrows slashes and spaces`() {
        assertEquals("ja>en", AnkiDeckProfiles.normalizeLanguagePair("ja>en"))
        assertEquals("ja>en", AnkiDeckProfiles.normalizeLanguagePair("JA -> EN"))
        assertEquals("ja>en", AnkiDeckProfiles.normalizeLanguagePair("ja / en"))
        assertEquals("ja>en", AnkiDeckProfiles.normalizeLanguagePair(" ja => en "))
        assertEquals("zh-hant>en", AnkiDeckProfiles.normalizeLanguagePair("zh-Hant > EN"))
        assertEquals("ja", AnkiDeckProfiles.normalizeLanguagePair("ja"))
        assertEquals("", AnkiDeckProfiles.normalizeLanguagePair("   "))
        assertEquals("ja>en", AnkiDeckProfiles.languagePairKey("JA", "en"))
    }

    @Test fun `parsePackages splits and deduplicates`() {
        assertEquals(
            listOf("com.a", "com.b.*", "org.c"),
            AnkiDeckProfiles.parsePackages("com.a, com.b.*; org.c  com.a"),
        )
        assertTrue(AnkiDeckProfiles.parsePackages("  , ; ").isEmpty())
    }

    @Test fun `tags are sanitized stripped of hashes spaces and duplicates`() {
        assertEquals("game", AnkiDeckProfiles.normalizeTag(" #game "))
        assertEquals("Game:_Genshin", AnkiDeckProfiles.normalizeTag("Game: Genshin"))
        assertEquals("a_b", AnkiDeckProfiles.normalizeTag("a\tb"))
        assertNull(AnkiDeckProfiles.normalizeTag("   "))
        assertNull(AnkiDeckProfiles.normalizeTag("#"))
        assertEquals(listOf("game", "manga"), AnkiDeckProfiles.parseTags("game, #manga, game"))
        assertEquals(
            listOf("game", "Game:_Genshin"),
            AnkiDeckProfiles.parseTags("game; Game: Genshin"),
        )
    }

    @Test fun `tagString keeps the base tag first and adds profile tags without duplicates`() {
        assertEquals("huabi", AnkiDeckProfiles.tagString(emptyList()))
        assertEquals("huabi game genshin", AnkiDeckProfiles.tagString(listOf("#game", "genshin", "game")))
        assertEquals("huabi game", AnkiDeckProfiles.tagString(listOf("huabi", "game")))
        assertEquals("base game", AnkiDeckProfiles.tagString(listOf("game"), baseTags = listOf("base")))
        assertEquals("huabi Game:_Genshin", AnkiDeckProfiles.tagString(listOf("Game: Genshin")))
    }

    // ─── Resolution precedence ───────────────────────────────────────────

    private val packageRule = profile(
        id = "pkg", name = "Genshin", deckId = 100L, deckName = "Genshin",
        packages = listOf("com.miHoYo.GenshinImpact"), tags = listOf("genshin"),
    )
    private val activeRule = profile(
        id = "manual", name = "Manga", deckId = 200L, deckName = "Manga",
        tags = listOf("manga"), modelId = 55L, modelName = "Cloze",
    )
    private val languageRule = profile(
        id = "lang", name = "Japanese study", deckId = 300L, deckName = "JA",
        languagePair = "ja>en", tags = listOf("ja"),
    )

    @Test fun `foreground package wins over active profile and language pair`() {
        val route = AnkiDeckProfiles.resolve(
            profiles = listOf(languageRule, activeRule, packageRule),
            defaultDeckId = 1L, defaultDeckName = "Default",
            foregroundPackage = "com.miHoYo.GenshinImpact",
            activeProfileId = "manual",
            languagePair = "ja>en",
        )
        assertEquals(100L, route.deckId)
        assertEquals("Genshin", route.deckName)
        assertEquals(DeckMatch.FOREGROUND_PACKAGE, route.matchedBy)
        assertEquals("pkg", route.profileId)
        assertEquals("Genshin", route.profileName)
        assertEquals(listOf("genshin"), route.tags)
        assertTrue(route.hasDeck)
        assertTrue(route.hasProfile)
    }

    @Test fun `wildcard package rule matches a prefix`() {
        val wildcard = profile(id = "w", deckId = 101L, deckName = "Wild", packages = listOf("com.miHoYo.*"))
        val route = AnkiDeckProfiles.resolve(
            profiles = listOf(wildcard), defaultDeckId = 1L, defaultDeckName = "Default",
            foregroundPackage = "com.miHoYo.GenshinImpact",
        )
        assertEquals(101L, route.deckId)
        assertEquals(DeckMatch.FOREGROUND_PACKAGE, route.matchedBy)
    }

    @Test fun `active manual profile wins over language pair when no package matches`() {
        val route = AnkiDeckProfiles.resolve(
            profiles = listOf(languageRule, activeRule),
            defaultDeckId = 1L, defaultDeckName = "Default",
            foregroundPackage = "com.unrelated.app",
            activeProfileId = "manual",
            languagePair = "ja>en",
        )
        assertEquals(200L, route.deckId)
        assertEquals(DeckMatch.ACTIVE_PROFILE, route.matchedBy)
        assertEquals(55L, route.modelId)
        assertEquals("Cloze", route.modelName)
        assertEquals(listOf("manga"), route.tags)
    }

    @Test fun `language pair fallback applies when no package or active profile matches`() {
        val route = AnkiDeckProfiles.resolve(
            profiles = listOf(activeRule, languageRule),
            defaultDeckId = 1L, defaultDeckName = "Default",
            foregroundPackage = null,
            activeProfileId = "",
            languagePair = "ja>en",
        )
        assertEquals(300L, route.deckId)
        assertEquals(DeckMatch.LANGUAGE_PAIR, route.matchedBy)
        assertEquals(listOf("ja"), route.tags)
    }

    @Test fun `unmatched packages and wrong language fall back to the default deck`() {
        val route = AnkiDeckProfiles.resolve(
            profiles = listOf(packageRule, activeRule, languageRule),
            defaultDeckId = 9L, defaultDeckName = "Default Deck",
            foregroundPackage = "com.other",
            activeProfileId = "missing-id",
            languagePair = "ko>en",
        )
        assertEquals(9L, route.deckId)
        assertEquals("Default Deck", route.deckName)
        assertEquals(DeckMatch.DEFAULT, route.matchedBy)
        assertNull(route.profileId)
        assertNull(route.profileName)
        assertTrue(route.tags.isEmpty())
        assertNull(route.modelId)
        assertFalse(route.hasProfile)
    }

    @Test fun `no profiles at all returns the saved default deck unchanged`() {
        val route = AnkiDeckProfiles.resolve(
            profiles = emptyList(), defaultDeckId = 7L, defaultDeckName = "Mining",
            foregroundPackage = "com.game", activeProfileId = "p1", languagePair = "ja>en",
        )
        assertEquals(7L, route.deckId)
        assertEquals("Mining", route.deckName)
        assertEquals(DeckMatch.DEFAULT, route.matchedBy)
    }

    @Test fun `higher priority wins among matching package rules and ties keep list order`() {
        val low = profile(id = "low", deckId = 1L, deckName = "Low", packages = listOf("com.game"), priority = 1)
        val high = profile(id = "high", deckId = 2L, deckName = "High", packages = listOf("com.game*"), priority = 5)
        val tieFirst = profile(id = "a", deckId = 3L, deckName = "A", packages = listOf("com.game"))
        val tieSecond = profile(id = "b", deckId = 4L, deckName = "B", packages = listOf("com.game"))
        val route = AnkiDeckProfiles.resolve(
            listOf(low, high, tieFirst, tieSecond), 0L, "Default", foregroundPackage = "com.game",
        )
        assertEquals("high", route.profileId)
        val tie = AnkiDeckProfiles.resolve(
            listOf(tieFirst, tieSecond), 0L, "Default", foregroundPackage = "com.game",
        )
        assertEquals("a", tie.profileId)
    }

    @Test fun `profile with negative deck id is skipped`() {
        val broken = profile(id = "broken", deckId = -1L, deckName = "", packages = listOf("com.game"))
        val route = AnkiDeckProfiles.resolve(
            listOf(broken), defaultDeckId = 8L, defaultDeckName = "Default",
            foregroundPackage = "com.game", activeProfileId = "broken",
        )
        assertEquals(8L, route.deckId)
        assertEquals(DeckMatch.DEFAULT, route.matchedBy)
    }

    @Test fun `profile tags in a route are sanitized`() {
        val messy = profile(
            id = "m", deckId = 5L, deckName = "D", packages = listOf("com.game"),
            tags = listOf(" #Game ", "Game: Genshin", "Game: Genshin"),
        )
        val route = AnkiDeckProfiles.resolve(listOf(messy), 0L, "Default", foregroundPackage = "com.game")
        assertEquals(listOf("Game", "Game:_Genshin"), route.tags)
        assertEquals("huabi Game Game:_Genshin", AnkiDeckProfiles.tagString(route.tags))
    }

    // ─── Ids and ordering ────────────────────────────────────────────────

    @Test fun `nextId picks the next free numeric suffix`() {
        assertEquals("p1", AnkiDeckProfiles.nextId(emptyList()))
        assertEquals("p2", AnkiDeckProfiles.nextId(listOf(profile("p1"))))
        assertEquals("p4", AnkiDeckProfiles.nextId(listOf(profile("p1"), profile("p3"))))
        assertEquals("p2", AnkiDeckProfiles.nextId(listOf(profile("custom"), profile("p1"))))
    }

    @Test fun `ordered sorts by priority descending and keeps list order on ties`() {
        val a = profile("a", priority = 1)
        val b = profile("b", priority = 5)
        val c = profile("c", priority = 1)
        assertEquals(listOf("b", "a", "c"), AnkiDeckProfiles.ordered(listOf(a, b, c)).map { it.id })
    }
}
