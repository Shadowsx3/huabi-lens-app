package com.huabi.lens.ask

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The built-in explanation prompts carry the structural, composition-first view. */
class AskGrammarPromptTest {

    @Test fun systemPromptTeachesRolesInsteadOfEnglishCalques() {
        val s = AskPrompts.SYSTEM
        for (token in listOf(
            "hidden as a zero pronoun", "は is the topic binder, not the subject",
            "を marks the direct object", "copula", "likeable",
            "私はハンバーガーが好きです", "た and ない attach to the stem",
            "relative clause", "passive or potential",
        )) {
            assertTrue("missing concept: $token", s.contains(token))
        }
        assertTrue(s.contains(AskPrompts.ANSWER_IN))
        assertFalse("no em dash in the prompt", s.contains('\u2014'))
    }

    @Test fun grammarBreakdownAsksForSkeletonParticlesAndComposition() {
        val g = AskPrompts.GRAMMAR_BREAKDOWN
        assertTrue(g.contains("skeleton"))
        assertTrue(g.contains("hidden or zero が"))
        assertTrue(g.contains("は binds the topic and is not the subject"))
        assertTrue(g.contains("好き"))
        assertTrue(g.contains("structure-preserving"))
        assertTrue(g.contains("passive versus potential"))
        assertFalse(g.contains('\u2014'))
    }

    @Test fun wordPromptAsksForRoleAndCompositionNotJustMeaning() {
        val w = AskPrompts.WORD_IN_SENTENCE
        assertTrue(w.contains("dictionary form"))
        assertTrue(w.contains("surface form"))
        assertTrue(w.contains("subject が including a hidden or zero が"))
        assertTrue(w.contains("structure-preserving meaning"))
        assertTrue(w.contains("likeable"))
        assertFalse(w.contains('\u2014'))
    }

    @Test fun builtMessagesKeepTokensFilledAndAnswerLanguageLast() {
        val sentence = AskSentence("猫が好きです", "ja", "en")
        val word = AskQuestion.Word("好き", "すき", listOf("好き"), "Explain")
        val built = AskPrompts.build(word, sentence)
        assertTrue(built.system.contains("Answer in English"))
        assertTrue(built.user.contains("好き"))
        assertTrue(built.user.endsWith("Answer in " + AskPrompts.answerLanguage("en") + "."))
        assertFalse(Regex("\\{[a-z_]+\\}").containsMatchIn(built.system))
    }
}
