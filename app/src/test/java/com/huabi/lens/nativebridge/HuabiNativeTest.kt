package com.huabi.lens.nativebridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Direct JNI bridge tests for [HuabiNative]. These load the host dylib built
 * by `:app:cargoBuildHuabiHost` (Gradle passes its path via
 * `-Dhuabi.core.lib=...`).
 *
 * They run under [RobolectricTestRunner] so [HuabiNative] is loaded by the
 * same sandbox classloader as every other test that touches GrammarDatabase:
 * the JVM refuses to System.load the same native library from two different
 * classloaders, so mixing plain JUnit and Robolectric tests in one worker
 * JVM would break depending on execution order.
 */
@RunWith(RobolectricTestRunner::class)
class HuabiNativeTest {

    private fun simpleHandle(
        patterns: Array<String> = arrayOf("てください", "でもいい", "かな"),
        sources: Array<String> = arrayOf("〜てください", "〜てもいい", "〜かな"),
        variantMatcher: IntArray = intArrayOf(0, 1, 2),
        variantLiteral: IntArray = intArrayOf(4, 4, 2),
        matcherIds: Array<String> = arrayOf("te-kudasai", "te-mo-ii", "kana-kashira"),
        matcherPatternLen: IntArray = intArrayOf(5, 5, 3),
        matcherLevelRank: IntArray = intArrayOf(0, 4, 4),
        matcherSkip: BooleanArray = booleanArrayOf(false, false, false),
    ): Long = HuabiNative.createMatcher(
        patterns,
        sources,
        variantMatcher,
        variantLiteral,
        matcherIds,
        matcherPatternLen,
        matcherLevelRank,
        matcherSkip,
    )

    @Test
    fun coreVersionReportsCrateVersionAndArchitecture() {
        val version = HuabiNative.coreVersion()
        assertTrue("unexpected version string: '$version'", Regex("^\\d+\\.\\d+\\.\\d+/.+").matches(version))
    }

    @Test
    fun compilesHandleMatchesAndReleases() {
        val handle = simpleHandle()
        try {
            assertTrue(handle > 0L)
            // Highest literal count wins; the matcher index is returned.
            assertArrayEquals(intArrayOf(1), HuabiNative.matchSentence(handle, "読んでもいいですか。", 6))
            assertArrayEquals(intArrayOf(0), HuabiNative.matchSentence(handle, "食べてください。", 6))
            // kana-kashira validator rejects かな inside 静かな...
            assertArrayEquals(intArrayOf(), HuabiNative.matchSentence(handle, "静かな部屋。", 6))
            assertArrayEquals(intArrayOf(2), HuabiNative.matchSentence(handle, "行くかな。", 6))
            // Non-BMP characters before the match must not shift matching.
            assertArrayEquals(intArrayOf(0), HuabiNative.matchSentence(handle, "😀食べてください😀", 6))
        } finally {
            assertTrue("first release removes the handle", HuabiNative.releaseMatcher(handle))
        }
        assertFalse("second release reports missing handle", HuabiNative.releaseMatcher(handle))
    }

    @Test
    fun maxFollowsKotlinLoopSemantics() {
        val handle = simpleHandle(
            patterns = arrayOf("てください", "ください"),
            sources = arrayOf("〜てください", "〜ください"),
            variantMatcher = intArrayOf(0, 1),
            variantLiteral = intArrayOf(4, 2),
            matcherIds = arrayOf("te-kudasai", "kudasai"),
            matcherPatternLen = intArrayOf(5, 4),
            matcherLevelRank = intArrayOf(0, 0),
            matcherSkip = booleanArrayOf(false, false),
        )
        try {
            assertArrayEquals(intArrayOf(0), HuabiNative.matchSentence(handle, "食べてください。", 1))
            // Kotlin adds the first accepted hit before checking `out.size >= max`.
            assertArrayEquals(intArrayOf(0), HuabiNative.matchSentence(handle, "食べてください。", 0))
            assertArrayEquals(intArrayOf(0), HuabiNative.matchSentence(handle, "食べてください。", -3))
            // Overlap acceptance drops the weaker ください hit inside てください.
            assertArrayEquals(intArrayOf(0), HuabiNative.matchSentence(handle, "食べてください。", 6))
            // A standalone ください still resolves to its own matcher.
            assertArrayEquals(intArrayOf(1), HuabiNative.matchSentence(handle, "お待ちください。", 6))
        } finally {
            HuabiNative.releaseMatcher(handle)
        }
    }

    @Test
    fun skipFlagSuppressesBareParticleMatchers() {
        val handle = simpleHandle(
            patterns = arrayOf("は", "てください"),
            sources = arrayOf("〜は", "〜てください"),
            variantMatcher = intArrayOf(0, 1),
            variantLiteral = intArrayOf(1, 4),
            matcherIds = arrayOf("wa", "te-kudasai"),
            matcherPatternLen = intArrayOf(2, 5),
            matcherLevelRank = intArrayOf(0, 0),
            matcherSkip = booleanArrayOf(true, false),
        )
        try {
            assertArrayEquals(intArrayOf(), HuabiNative.matchSentence(handle, "私は学生はです。", 6))
            assertArrayEquals(intArrayOf(1), HuabiNative.matchSentence(handle, "食べてください。", 6))
        } finally {
            HuabiNative.releaseMatcher(handle)
        }
    }

    @Test
    fun acceptsKotlinEscapedAndContextualJavaRegexDialect() {
        // kotlin.text.Regex.escape() emits \Q...\E, which Rust's regex crate
        // does not understand natively; the engine translates it.
        val escaped = Regex.escape("て") + Regex.escape("ください")
        assertEquals("\\Qて\\E\\Qください\\E", escaped)
        val handle = simpleHandle(
            patterns = arrayOf(
                escaped,
                "[おご][^\\s、。をがにはでとも]{1,8}ください",
                "的(?:な|に|の|だ|で|です|じゃ)",
            ),
            sources = arrayOf("〜てください", "context:o-kudasai", "context:teki"),
            variantMatcher = intArrayOf(0, 1, 2),
            variantLiteral = intArrayOf(4, 4, 2),
            matcherIds = arrayOf("te-kudasai", "o-kudasai-honorific", "teki"),
            matcherPatternLen = intArrayOf(5, 10, 2),
            matcherLevelRank = intArrayOf(0, 4, 4),
            matcherSkip = booleanArrayOf(false, false, false),
        )
        try {
            assertArrayEquals(intArrayOf(0), HuabiNative.matchSentence(handle, "食べてください。", 6))
            assertArrayEquals(intArrayOf(1), HuabiNative.matchSentence(handle, "少々お待ちください。", 6))
            // Java \s is ASCII whitespace only, so a full-width space is allowed inside the お〜ください slot.
            assertArrayEquals(intArrayOf(1), HuabiNative.matchSentence(handle, "お\u3000待ちください。", 6))
            // 目的 must not match 的.
            assertArrayEquals(intArrayOf(), HuabiNative.matchSentence(handle, "目的に使う。", 6))
            assertArrayEquals(intArrayOf(2), HuabiNative.matchSentence(handle, "基本的な考え。", 6))
        } finally {
            HuabiNative.releaseMatcher(handle)
        }
    }

    @Test
    fun invalidRegexFailsLoudly() {
        val error = assertThrows(IllegalStateException::class.java) {
            simpleHandle(patterns = arrayOf("(unclosed"), sources = arrayOf("x"))
        }
        assertTrue(error.message!!, error.message!!.contains("createMatcher failed"))
    }

    @Test
    fun mismatchedMetadataFailsLoudly() {
        val error = assertThrows(IllegalStateException::class.java) {
            simpleHandle(variantLiteral = intArrayOf(4, 4))
        }
        assertTrue(error.message!!, error.message!!.contains("length mismatch"))
        val error2 = assertThrows(IllegalStateException::class.java) {
            simpleHandle(variantMatcher = intArrayOf(0, 1, 9))
        }
        assertTrue(error2.message!!, error2.message!!.contains("unknown matcher index"))
    }

    @Test
    fun unknownHandleFailsLoudly() {
        val error = assertThrows(IllegalStateException::class.java) {
            HuabiNative.matchSentence(Long.MAX_VALUE, "食べてください。", 6)
        }
        assertTrue(error.message!!, error.message!!.contains("unknown matcher handle"))
    }
}
