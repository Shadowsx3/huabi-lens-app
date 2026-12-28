package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HuabiFontsSlotTest {

    @Test
    fun `language tags map to separate font slots`() {
        assertEquals(HuabiFonts.SLOT_EN, HuabiFonts.slotForLanguageTag("en"))
        assertEquals(HuabiFonts.SLOT_EN, HuabiFonts.slotForLanguageTag("en-US"))
        assertEquals(HuabiFonts.SLOT_ES, HuabiFonts.slotForLanguageTag("es"))
        assertEquals(HuabiFonts.SLOT_ES, HuabiFonts.slotForLanguageTag("es-419"))
        assertEquals(HuabiFonts.SLOT_JA, HuabiFonts.slotForLanguageTag("ja"))
        assertEquals(HuabiFonts.SLOT_JA, HuabiFonts.slotForLanguageTag("ja-JP"))
        assertEquals(HuabiFonts.SLOT_KO, HuabiFonts.slotForLanguageTag("ko"))
        assertEquals(HuabiFonts.SLOT_KO, HuabiFonts.slotForLanguageTag("ko-KR"))
        assertEquals(HuabiFonts.SLOT_ZH_HANS, HuabiFonts.slotForLanguageTag("zh"))
        assertEquals(HuabiFonts.SLOT_ZH_HANS, HuabiFonts.slotForLanguageTag("zh-Hans-CN"))
        assertEquals(HuabiFonts.SLOT_ZH_HANS, HuabiFonts.slotForLanguageTag("zh_CN"))
        assertEquals(HuabiFonts.SLOT_ZH_HANT, HuabiFonts.slotForLanguageTag("zh-Hant"))
        assertEquals(HuabiFonts.SLOT_ZH_HANT, HuabiFonts.slotForLanguageTag("zh-TW"))
        assertEquals(HuabiFonts.SLOT_ZH_HANT, HuabiFonts.slotForLanguageTag("zh_HK"))
        assertEquals(HuabiFonts.SLOT_ZH_HANT, HuabiFonts.slotForLanguageTag("cmn-Hant"))
        assertEquals(HuabiFonts.SLOT_TH, HuabiFonts.slotForLanguageTag("th"))
        assertEquals(HuabiFonts.SLOT_TH, HuabiFonts.slotForLanguageTag("th-TH"))
        assertEquals(HuabiFonts.SLOT_TH, HuabiFonts.slotForLanguageTag("th_TH"))
        assertEquals(HuabiFonts.SLOT_TH, HuabiFonts.slotForLanguageTag("TH"))
    }

    @Test
    fun `every font slot is offered once`() {
        val keys = HuabiFonts.slots.map { it.key }
        assertEquals(7, keys.size)
        assertEquals(keys.distinct().size, keys.size)
        assertEquals(
            setOf(
                HuabiFonts.SLOT_EN, HuabiFonts.SLOT_ES, HuabiFonts.SLOT_JA,
                HuabiFonts.SLOT_ZH_HANS, HuabiFonts.SLOT_ZH_HANT, HuabiFonts.SLOT_KO,
                HuabiFonts.SLOT_TH,
            ),
            keys.toSet(),
        )
        assertEquals(7, HuabiFonts.slots.map { it.labelRes }.distinct().size)
    }
}
