package com.huabi.lens.ui.emulator

import com.huabi.lens.emulator.ConsoleSystem
import com.huabi.lens.emulator.GbaRom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure presentation logic of the GBA library screen: last-played buckets,
 * ROM size formatting, language-tag normalization and status selection.
 * No Android framework needed.
 */
class GbaLibraryLogicTest {

    @Test
    fun `never played and recent buckets`() {
        assertEquals(GbaRelativePlayed(GbaPlayedUnit.NEVER), gbaRelativeLastPlayed(0L, 1_000_000L))
        assertEquals(GbaRelativePlayed(GbaPlayedUnit.NEVER), gbaRelativeLastPlayed(-5L, 1_000_000L))
        assertEquals(
            GbaRelativePlayed(GbaPlayedUnit.JUST_NOW),
            gbaRelativeLastPlayed(1_000_000L - 59_000L, 1_000_000L),
        )
        // A future timestamp (clock skew) clamps to just now.
        assertEquals(
            GbaRelativePlayed(GbaPlayedUnit.JUST_NOW),
            gbaRelativeLastPlayed(1_000_000L + 30_000L, 1_000_000L),
        )
    }

    @Test
    fun `minutes hours and days buckets`() {
        val now = 10_000_000_000L
        assertEquals(
            GbaRelativePlayed(GbaPlayedUnit.MINUTES, 1L),
            gbaRelativeLastPlayed(now - 60_000L, now),
        )
        assertEquals(
            GbaRelativePlayed(GbaPlayedUnit.MINUTES, 59L),
            gbaRelativeLastPlayed(now - 59L * 60_000L, now),
        )
        assertEquals(
            GbaRelativePlayed(GbaPlayedUnit.HOURS, 1L),
            gbaRelativeLastPlayed(now - 60L * 60_000L, now),
        )
        assertEquals(
            GbaRelativePlayed(GbaPlayedUnit.HOURS, 23L),
            gbaRelativeLastPlayed(now - 23L * 3_600_000L, now),
        )
        assertEquals(
            GbaRelativePlayed(GbaPlayedUnit.DAYS, 1L),
            gbaRelativeLastPlayed(now - 24L * 3_600_000L, now),
        )
        assertEquals(
            GbaRelativePlayed(GbaPlayedUnit.DAYS, 2L),
            gbaRelativeLastPlayed(now - 50L * 3_600_000L, now),
        )
    }

    @Test
    fun `rom size formatting`() {
        assertEquals("0 B", gbaFormatSize(0L))
        assertEquals("512 B", gbaFormatSize(512L))
        assertEquals("1 KB", gbaFormatSize(1024L))
        assertEquals("512 KB", gbaFormatSize(512L * 1024L))
        assertEquals("16.0 MB", gbaFormatSize(16L * 1024L * 1024L))
        assertEquals("32.0 MB", gbaFormatSize(33_554_432L))
        assertEquals("2.50 GB", gbaFormatSize(2_684_354_560L))
        // Negative values clamp to zero rather than showing a minus sign.
        assertEquals("0 B", gbaFormatSize(-10L))
    }

    @Test
    fun `language tag normalization`() {
        assertEquals("ja", gbaNormalizeLanguage("ja"))
        assertEquals("ja", gbaNormalizeLanguage("ja-JP"))
        assertEquals("ja", gbaNormalizeLanguage(" JA_jp "))
        assertEquals("zh-CN", gbaNormalizeLanguage("zh"))
        assertEquals("zh-CN", gbaNormalizeLanguage("zh-CN"))
        assertEquals("zh-CN", gbaNormalizeLanguage("zh-Hans"))
        assertEquals("zh-CN", gbaNormalizeLanguage("zh_Hans_CN"))
        assertEquals("zh-TW", gbaNormalizeLanguage("zh-TW"))
        assertEquals("zh-TW", gbaNormalizeLanguage("zh-Hant"))
        assertEquals("zh-TW", gbaNormalizeLanguage("zh-HK"))
        assertEquals("en", gbaNormalizeLanguage("en"))
        assertEquals("en", gbaNormalizeLanguage("en-US"))
        assertEquals("ko", gbaNormalizeLanguage("ko"))
        assertEquals("ko", gbaNormalizeLanguage("ko-KR"))
        assertEquals("ko", gbaNormalizeLanguage(" KO_kr "))
        assertEquals("th", gbaNormalizeLanguage("th"))
        assertEquals("th", gbaNormalizeLanguage("th-TH"))
        assertEquals("th", gbaNormalizeLanguage(" TH_th "))
        assertNull(gbaNormalizeLanguage("fr"))
        assertNull(gbaNormalizeLanguage(""))
        assertNull(gbaNormalizeLanguage("   "))
        assertNull(gbaNormalizeLanguage(null))
    }

    @Test
    fun `language status chooses forced auto or unknown`() {
        assertEquals(
            GbaLanguageStatus.Forced("ja"),
            gbaLanguageStatus("ja", "zh-CN"),
        )
        assertEquals(
            GbaLanguageStatus.Forced("ja"),
            gbaLanguageStatus("ja-JP", null),
        )
        // Unknown override codes stay visible as stored.
        assertEquals(
            GbaLanguageStatus.Forced("ko"),
            gbaLanguageStatus("ko", "ja"),
        )
        assertEquals(
            GbaLanguageStatus.Auto("zh-TW"),
            gbaLanguageStatus(null, "zh-Hant"),
        )
        assertEquals(
            GbaLanguageStatus.Auto("en"),
            gbaLanguageStatus("   ", "en-US"),
        )
        assertEquals(
            GbaLanguageStatus.AutoUnknown,
            gbaLanguageStatus(null, null),
        )
        assertEquals(
            GbaLanguageStatus.AutoUnknown,
            gbaLanguageStatus(null, "fr"),
        )
    }

    @Test
    fun `language chip selection`() {
        assertNull(gbaSelectedLanguageOverride(null))
        assertNull(gbaSelectedLanguageOverride(""))
        assertNull(gbaSelectedLanguageOverride("  "))
        assertEquals("ja", gbaSelectedLanguageOverride("ja-JP"))
        assertEquals("zh-CN", gbaSelectedLanguageOverride("zh-Hans"))
        assertEquals("zh-TW", gbaSelectedLanguageOverride("zh-Hant"))
        assertEquals("en", gbaSelectedLanguageOverride("en"))
        assertEquals("ko", gbaSelectedLanguageOverride("ko"))
        assertEquals("th", gbaSelectedLanguageOverride("th-TH"))
    }

    @Test
    fun `language choices order and canonical tags`() {
        assertEquals(listOf(null, "ja", "zh-CN", "zh-TW", "ko", "th", "en"), GBA_LANGUAGE_CHOICES)
    }

    // -----------------------------------------------------------------------
    // Multi-console library helpers
    // -----------------------------------------------------------------------

    private fun rom(id: String, system: ConsoleSystem = ConsoleSystem.GBA) = GbaRom(
        id = id,
        title = id,
        fileName = "$id.rom",
        sizeBytes = 1024L,
        importedAtMs = 1L,
        system = system,
    )

    @Test
    fun `present systems follow console order and skip absent ones`() {
        val roms = listOf(
            rom("a", ConsoleSystem.N3DS),
            rom("b", ConsoleSystem.GBA),
            rom("c", ConsoleSystem.NES),
            rom("d", ConsoleSystem.GBA),
            rom("e", ConsoleSystem.PSP),
        )
        assertEquals(
            listOf(ConsoleSystem.GBA, ConsoleSystem.NES, ConsoleSystem.PSP, ConsoleSystem.N3DS),
            gbaPresentSystems(roms),
        )
        assertEquals(listOf(ConsoleSystem.GB), gbaPresentSystems(listOf(rom("g", ConsoleSystem.GB))))
        assertEquals(emptyList<ConsoleSystem>(), gbaPresentSystems(emptyList()))
        // Legacy ROMs without an explicit system default to GBA.
        assertEquals(listOf(ConsoleSystem.GBA), gbaPresentSystems(listOf(rom("legacy"))))
    }

    @Test
    fun `filter shows all games for null blank or absent systems`() {
        val roms = listOf(
            rom("a", ConsoleSystem.N3DS),
            rom("b", ConsoleSystem.GBA),
            rom("c", ConsoleSystem.NES),
            rom("d", ConsoleSystem.GBA),
            rom("e", ConsoleSystem.GB),
            rom("f", ConsoleSystem.GB),
        )
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), gbaFilterRoms(roms, null).map { it.id })
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), gbaFilterRoms(roms, "  ").map { it.id })
        assertEquals(listOf("b", "d"), gbaFilterRoms(roms, "gba").map { it.id })
        assertEquals(listOf("e", "f"), gbaFilterRoms(roms, "gb").map { it.id })
        assertEquals(listOf("a"), gbaFilterRoms(roms, "3ds").map { it.id })
        // A filter with no matching games (for example after a delete) falls
        // back to the full list instead of an empty library.
        assertEquals(6, gbaFilterRoms(roms, "psp").size)
        assertEquals(6, gbaFilterRoms(roms, "unknown").size)
        assertEquals(emptyList<GbaRom>(), gbaFilterRoms(emptyList(), "gba"))
    }
}
