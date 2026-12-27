package com.huabi.lens.ui.emulator

import com.huabi.lens.emulator.GbaCheatCodes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GbaCheatCodesTest {

    @Test
    fun acceptsGameSharkCodeBreakerAndActionReplayCodes() {
        assertTrue(GbaCheatCodes.isValid("82005274 0001"))
        assertTrue(GbaCheatCodes.isValid("82005274:0001"))
        assertTrue(GbaCheatCodes.isValid("82005274 00000064"))
        assertTrue(GbaCheatCodes.isValid("01FF0000:FF"))
        assertTrue(GbaCheatCodes.isValid("82005274 0001\n82005278 0002"))
        assertTrue(GbaCheatCodes.isValid("82005274 0001 + 82005278 0002"))
        assertTrue(GbaCheatCodes.isValid("  \n820052740001\n"))
    }

    @Test
    fun rejectsArbitraryOrMalformedText() {
        assertFalse(GbaCheatCodes.isValid(""))
        assertFalse(GbaCheatCodes.isValid("   "))
        assertFalse(GbaCheatCodes.isValid("ZZZZ-INVALID"))
        assertFalse(GbaCheatCodes.isValid("not a code"))
        assertFalse(GbaCheatCodes.isValid("82005274"))
        assertFalse(GbaCheatCodes.isValid("82005274 000"))
        assertFalse(GbaCheatCodes.isValid("82005274 0001 GARBAGE"))
        assertFalse(GbaCheatCodes.isValid("82005274 + "))
    }
}
