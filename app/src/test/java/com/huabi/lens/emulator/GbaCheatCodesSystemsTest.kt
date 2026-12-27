package com.huabi.lens.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GbaCheatCodesSystemsTest {

    @Test
    fun supportsCheatsForEveryCoreWithRetroCheatSet() {
        assertTrue(GbaCheatCodes.supportsCheats(ConsoleSystem.GBA))
        assertTrue(GbaCheatCodes.supportsCheats(ConsoleSystem.GB))
        assertTrue(GbaCheatCodes.supportsCheats(ConsoleSystem.NDS))
        assertTrue(GbaCheatCodes.supportsCheats(ConsoleSystem.NES))
        assertTrue(GbaCheatCodes.supportsCheats(ConsoleSystem.SNES))
        assertTrue(GbaCheatCodes.supportsCheats(ConsoleSystem.PS1))
        assertTrue(GbaCheatCodes.supportsCheats(ConsoleSystem.PSP))
        assertFalse(GbaCheatCodes.supportsCheats(ConsoleSystem.N3DS))
    }

    @Test
    fun gbaOverloadKeepsExistingRules() {
        assertTrue(GbaCheatCodes.isValid("82005274 0001", ConsoleSystem.GBA))
        assertTrue(GbaCheatCodes.isValid("82005274:0001", ConsoleSystem.GBA))
        assertTrue(GbaCheatCodes.isValid("82005274 0001\n82005278 0002", ConsoleSystem.GBA))
        assertFalse(GbaCheatCodes.isValid("82005274 0001 GARBAGE", ConsoleSystem.GBA))
    }

    @Test
    fun gbAcceptsGameGenieGameSharkCodeBreakerAndVba() {
        assertTrue(GbaCheatCodes.isValid("01FF56C0", ConsoleSystem.GB))
        assertTrue(GbaCheatCodes.isValid("01FF:FF", ConsoleSystem.GB))
        assertTrue(GbaCheatCodes.isValid("ABCDEF-12", ConsoleSystem.GB))
        assertTrue(GbaCheatCodes.isValid("ABC-DEF-123", ConsoleSystem.GB))
        assertTrue(GbaCheatCodes.isValid("ABC-DEF", ConsoleSystem.GB))
        assertTrue(GbaCheatCodes.isValid("01FF56C0\n01FF:FF", ConsoleSystem.GB))
        assertTrue(GbaCheatCodes.isValid("01FF56C0 + ABC-DEF-123", ConsoleSystem.GB))

        assertFalse(GbaCheatCodes.isValid("", ConsoleSystem.GB))
        assertFalse(GbaCheatCodes.isValid("01FF56C", ConsoleSystem.GB))
        assertFalse(GbaCheatCodes.isValid("01FF:FFF", ConsoleSystem.GB))
        assertFalse(GbaCheatCodes.isValid("ABC-DEF-G12", ConsoleSystem.GB))
        assertFalse(GbaCheatCodes.isValid("not a code", ConsoleSystem.GB))
    }

    @Test
    fun nesAcceptsGameGenieProActionRockyAndRawCodes() {
        assertTrue(GbaCheatCodes.isValid("SXIOPO", ConsoleSystem.NES))
        assertTrue(GbaCheatCodes.isValid("APZLGITY", ConsoleSystem.NES))
        assertTrue(GbaCheatCodes.isValid("00C5:63", ConsoleSystem.NES))
        assertTrue(GbaCheatCodes.isValid("00C5?12:63", ConsoleSystem.NES))
        assertTrue(GbaCheatCodes.isValid("00112233", ConsoleSystem.NES))
        assertTrue(GbaCheatCodes.isValid("SXIOPO 00C5:63", ConsoleSystem.NES))
        assertTrue(GbaCheatCodes.isValid("00112233,00C5?12:63", ConsoleSystem.NES))
        assertTrue(GbaCheatCodes.isValid("SXIOPO\n00C5:63", ConsoleSystem.NES))

        assertFalse(GbaCheatCodes.isValid("", ConsoleSystem.NES))
        assertFalse(GbaCheatCodes.isValid("SXIOP", ConsoleSystem.NES))
        assertFalse(GbaCheatCodes.isValid("00C5:6", ConsoleSystem.NES))
        assertFalse(GbaCheatCodes.isValid("00C5?1:63", ConsoleSystem.NES))
        assertFalse(GbaCheatCodes.isValid("ZZZZ-INVALID", ConsoleSystem.NES))
        assertFalse(GbaCheatCodes.isValid("not a code", ConsoleSystem.NES))
    }

    @Test
    fun snesAcceptsGameGenieProActionReplayAndHiganCodes() {
        assertTrue(GbaCheatCodes.isValid("7E0A5A01", ConsoleSystem.SNES))
        assertTrue(GbaCheatCodes.isValid("ABCD-EF01", ConsoleSystem.SNES))
        assertTrue(GbaCheatCodes.isValid("00C5A5=63", ConsoleSystem.SNES))
        assertTrue(GbaCheatCodes.isValid("00C5A5=63?12", ConsoleSystem.SNES))
        assertTrue(GbaCheatCodes.isValid("7e0a5a01", ConsoleSystem.SNES))
        assertTrue(GbaCheatCodes.isValid("7E0A5A01\n00C5A5=63", ConsoleSystem.SNES))

        assertFalse(GbaCheatCodes.isValid("", ConsoleSystem.SNES))
        assertFalse(GbaCheatCodes.isValid("1234567", ConsoleSystem.SNES))
        assertFalse(GbaCheatCodes.isValid("ZZZZ-XXXX", ConsoleSystem.SNES))
        assertFalse(GbaCheatCodes.isValid("00C5A5=6", ConsoleSystem.SNES))
        assertFalse(GbaCheatCodes.isValid("00C5A5=63?1", ConsoleSystem.SNES))
        assertFalse(GbaCheatCodes.isValid("7E0A5A01 GARBAGE", ConsoleSystem.SNES))
    }

    @Test
    fun ndsAcceptsActionReplayHexWords() {
        assertTrue(GbaCheatCodes.isValid("020F1F84 00000063", ConsoleSystem.NDS))
        assertTrue(GbaCheatCodes.isValid("020F1F84+00000063", ConsoleSystem.NDS))
        assertTrue(GbaCheatCodes.isValid("020F1F84-00000063", ConsoleSystem.NDS))
        assertTrue(GbaCheatCodes.isValid("020F1F84 00000063\n020F1F88 00000001", ConsoleSystem.NDS))
        assertTrue(GbaCheatCodes.isValid("020f1f84 00000063", ConsoleSystem.NDS))

        assertFalse(GbaCheatCodes.isValid("", ConsoleSystem.NDS))
        assertFalse(GbaCheatCodes.isValid("020F1F84 0000006", ConsoleSystem.NDS))
        assertFalse(GbaCheatCodes.isValid("ZZZZZZZZ 00000001", ConsoleSystem.NDS))
        assertFalse(GbaCheatCodes.isValid("020F1F84 00000063 GARBAGE", ConsoleSystem.NDS))
    }

    @Test
    fun ps1AcceptsAddressValuePairsPerLine() {
        assertTrue(GbaCheatCodes.isValid("80012345 0001", ConsoleSystem.PS1))
        assertTrue(GbaCheatCodes.isValid("80012345 00000001", ConsoleSystem.PS1))
        assertTrue(GbaCheatCodes.isValid("80012345:0001", ConsoleSystem.PS1))
        assertTrue(GbaCheatCodes.isValid("80012345 0001\n80012346 0002", ConsoleSystem.PS1))
        assertTrue(GbaCheatCodes.isValid("  D01A3456 0001  ", ConsoleSystem.PS1))

        assertFalse(GbaCheatCodes.isValid("", ConsoleSystem.PS1))
        assertFalse(GbaCheatCodes.isValid("80012345", ConsoleSystem.PS1))
        assertFalse(GbaCheatCodes.isValid("8001234 0001", ConsoleSystem.PS1))
        assertFalse(GbaCheatCodes.isValid("80012345 ZZZZ", ConsoleSystem.PS1))
        assertFalse(GbaCheatCodes.isValid("80012345 0001 0002", ConsoleSystem.PS1))
        assertFalse(GbaCheatCodes.isValid("not a code", ConsoleSystem.PS1))
    }

    @Test
    fun pspAcceptsCwCheatTokenPairs() {
        assertTrue(GbaCheatCodes.isValid("_L 0x20400000 0x000F423F", ConsoleSystem.PSP))
        assertTrue(GbaCheatCodes.isValid("0x20400000 0x000F423F", ConsoleSystem.PSP))
        assertTrue(GbaCheatCodes.isValid("20400000 000F423F", ConsoleSystem.PSP))
        assertTrue(GbaCheatCodes.isValid("_L 0x20400000 0x000F423F\n_L 0x20400004 0x00000001", ConsoleSystem.PSP))
        assertTrue(GbaCheatCodes.isValid("_C0 Max Money\n_L 0x20400000 0x000F423F", ConsoleSystem.PSP))
        assertTrue(GbaCheatCodes.isValid("0x20400000 0x000F423F 0x20400004 0x00000001", ConsoleSystem.PSP))

        assertFalse(GbaCheatCodes.isValid("", ConsoleSystem.PSP))
        assertFalse(GbaCheatCodes.isValid("_C0 Max Money", ConsoleSystem.PSP))
        assertFalse(GbaCheatCodes.isValid("_L 0x20400000", ConsoleSystem.PSP))
        assertFalse(GbaCheatCodes.isValid("_L 0x20400000 0xGGGGGGGG", ConsoleSystem.PSP))
        assertFalse(GbaCheatCodes.isValid("hello world", ConsoleSystem.PSP))
    }

    @Test
    fun n3dsNeverValidatesBecauseCoreCheatSetIsNoOp() {
        assertFalse(GbaCheatCodes.isValid("00000000 00000000", ConsoleSystem.N3DS))
        assertFalse(GbaCheatCodes.isValid("not a code", ConsoleSystem.N3DS))
        assertTrue(GbaCheatCodes.entriesForCore("00000000 00000000", ConsoleSystem.N3DS).isEmpty())
    }

    @Test
    fun entriesForCoreNormalizesFormatsForEachCore() {
        assertEquals(
            listOf("7e0a5a01", "abcd-ef01"),
            GbaCheatCodes.entriesForCore("7E0A5A01\nABCD-EF01", ConsoleSystem.SNES),
        )
        assertEquals(
            listOf("SXIOPO 00C5:63"),
            GbaCheatCodes.entriesForCore("SXIOPO\n00C5:63", ConsoleSystem.NES),
        )
        assertEquals(
            listOf("80012345 0001\n80012346 0002"),
            GbaCheatCodes.entriesForCore("80012345   0001\n 80012346:0002 ", ConsoleSystem.PS1),
        )
        assertEquals(
            listOf("0x20400000 0x000F423F 0x20400004 0x00000001"),
            GbaCheatCodes.entriesForCore(
                "_C0 Demo\n_L 0x20400000 0x000F423F\n_L 0x20400004 0x00000001",
                ConsoleSystem.PSP,
            ),
        )
        assertEquals(
            listOf("020F1F84 00000063"),
            GbaCheatCodes.entriesForCore(" 020F1F84 00000063 ", ConsoleSystem.NDS),
        )
        assertEquals(
            listOf("82005274 0001"),
            GbaCheatCodes.entriesForCore(" 82005274 0001 ", ConsoleSystem.GBA),
        )
        assertEquals(emptyList<String>(), GbaCheatCodes.entriesForCore("   ", ConsoleSystem.GB))
    }
}
