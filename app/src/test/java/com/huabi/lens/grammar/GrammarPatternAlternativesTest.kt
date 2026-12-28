package com.huabi.lens.grammar

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure pattern-shape tests behind the grammar matcher. They pin the
 * alternative splitter that keeps a slash inside a parenthetical usage
 * qualifier (〜らしい（hearsay/conjecture）) from being torn into two broken
 * patterns whose English letters became mandatory regex literals.
 */
class GrammarPatternAlternativesTest {

    @Test fun slashInsideUsageQualifierStaysInOneAlternative() {
        assertEquals(
            listOf("〜らしい（hearsay/conjecture）"),
            splitPatternAlternatives("〜らしい（hearsay/conjecture）"),
        )
        assertEquals(
            listOf("〜らしい(hearsay/conjecture)"),
            splitPatternAlternatives("〜らしい(hearsay/conjecture)"),
        )
    }

    @Test fun topLevelSlashStillSplitsAlternatives() {
        assertEquals(
            listOf("〜くらい", "〜ぐらい（approximately）"),
            splitPatternAlternatives("〜くらい / 〜ぐらい（approximately）"),
        )
        assertEquals(
            listOf("〜てくださる", "〜ていただく"),
            splitPatternAlternatives("〜てくださる / 〜ていただく"),
        )
        assertEquals(
            listOf("〜(よ)うが", "〜(よ)うと"),
            splitPatternAlternatives("〜(よ)うが / 〜(よ)うと"),
        )
    }

    @Test fun surroundingWhitespaceAndEmptyAlternativesAreDropped() {
        assertEquals(
            listOf("あげる", "くれる", "もらう"),
            splitPatternAlternatives("あげる / くれる / もらう"),
        )
        assertEquals(
            listOf("〜ば", "〜たら"),
            splitPatternAlternatives("〜ば /  / 〜たら"),
        )
    }
}
