package com.huabi.lens.language

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class KoreanSupplementDictionaryTest {

    @Test
    fun bundledSupplementFindsCommonWordsMissingFromPack() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dict = KoreanSupplementDictionary(ctx)
        try {
            val japan = dict.lookup("일본")
            assertNotNull(japan)
            assertEquals("Japan", japan!!.entries.single().senses.single().targetDefinitions.single())
            val korea = dict.lookup("한국")
            assertNotNull(korea)
            assertTrue(korea!!.entries.single().senses.single().targetDefinitions.any { it.contains("Korea") })
        } finally {
            dict.close()
        }
    }

    @Test
    fun prefixSearchIncludesExactSupplementHeadword() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dict = KoreanSupplementDictionary(ctx)
        try {
            val hits = dict.searchPrefix("일본", 10)
            assertTrue("Expected 일본 first in $hits", hits.firstOrNull() == "일본")
            assertTrue(hits.contains("일본어"))
        } finally {
            dict.close()
        }
    }
}
