package com.huabi.lens.dictionary.deinflect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression coverage for the Japanese open-corpus deinflection audit:
 * ないで, the common て-form auxiliaries, なくって and bare なさい. All forms
 * are embedded here; no corpus or dictionary asset is read. Candidates are
 * checked by text, transform-key chain and whether the entry class accepts
 * the resulting conditions.
 */
class JapaneseDeinflectionAuditTest {

    private fun candidates(word: String): String =
        JapaneseDeinflector.candidates(word).joinToString { "${it.text}:${it.transformKeys}->${it.conditions}" }

    private fun assertResolves(
        word: String,
        base: String,
        expectedKeys: List<String>,
        partOfSpeech: String? = null,
    ) {
        val matches = JapaneseDeinflector.candidates(word).filter { it.text == base }
        assertTrue(
            "$word should resolve to $base via $expectedKeys; got ${candidates(word)}",
            matches.any { it.transformKeys == expectedKeys },
        )
        if (partOfSpeech != null) {
            val flags = JapaneseDeinflector.posFlags(listOf(partOfSpeech))
            assertTrue(
                "$word -> $base should accept $partOfSpeech; got ${candidates(word)}",
                matches.any { JapaneseDeinflector.accepts(it, flags) },
            )
        }
    }

    @Test
    fun `naide forms reach base verbs across conjugations`() {
        assertResolves("食べないで", "食べる", listOf("negative", "-ないで"), "Ichidan verb")
        assertResolves("行かないで", "行く", listOf("negative", "-ないで"), "Godan verb with 'ku' ending")
        assertResolves("読まないで", "読む", listOf("negative", "-ないで"), "Godan verb with 'mu' ending")
        assertResolves("買わないで", "買う", listOf("negative", "-ないで"), "Godan verb with 'u' ending")
        assertResolves("しないで", "する", listOf("negative", "-ないで"), "Suru verb")
        assertResolves("来ないで", "来る", listOf("negative", "-ないで"), "Kuru verb")
        assertTrue(
            "食べないで should keep 食べない as its first candidate; got ${candidates("食べないで")}",
            JapaneseDeinflector.candidates("食べないで").first().let { it.text == "食べない" && it.transformKeys == listOf("-ないで") },
        )
    }

    @Test
    fun `te auxiliaries reach their base verbs and keep the auxiliary step`() {
        assertResolves("考えてみる", "考える", listOf("-て", "-みる"), "Ichidan verb")
        assertResolves("待ってみる", "待つ", listOf("-て", "-みる"), "Godan verb with 'tsu' ending")
        assertResolves("読んでみる", "読む", listOf("-て", "-みる"), "Godan verb with 'mu' ending")
        assertResolves("書いてある", "書く", listOf("-て", "-ある"), "Godan verb with 'ku' ending")
        assertResolves("してある", "する", listOf("-て", "-ある"), "Suru verb")
        assertResolves("読んである", "読む", listOf("-て", "-ある"), "Godan verb with 'mu' ending")
        assertResolves("してくれる", "する", listOf("-て", "-くれる"), "Suru verb")
        assertResolves("教えてくれる", "教える", listOf("-て", "-くれる"), "Ichidan verb")
        assertResolves("読んでくれる", "読む", listOf("-て", "-くれる"), "Godan verb with 'mu' ending")
        assertResolves("してやる", "する", listOf("-て", "-やる"), "Suru verb")
        assertResolves("読んでやる", "読む", listOf("-て", "-やる"), "Godan verb with 'mu' ending")
        assertResolves("してあげる", "する", listOf("-て", "-あげる"), "Suru verb")
        assertResolves("してもらう", "する", listOf("-て", "-もらう"), "Suru verb")
        assertResolves("してくださる", "する", listOf("-て", "-くださる"), "Suru verb")
        assertResolves("していただく", "する", listOf("-て", "-いただく"), "Suru verb")
        assertResolves("歩いていく", "歩く", listOf("-て", "-いく"), "Godan verb with 'ku' ending")
        assertResolves("歩いてくる", "歩く", listOf("-て", "-くる"), "Godan verb with 'ku' ending")

        // Conjugated auxiliaries chain back through -た as well.
        assertResolves("してくれた", "する", listOf("-て", "-くれる", "-た"), "Suru verb")
        assertResolves("考えてみた", "考える", listOf("-て", "-みる", "-た"), "Ichidan verb")
        assertResolves("書いてあった", "書く", listOf("-て", "-ある", "-た"), "Godan verb with 'ku' ending")

        // The inflected auxiliary's stem is a sensible intermediate candidate.
        assertTrue(
            JapaneseDeinflector.candidates("してくれる").any { it.text == "して" && it.transformKeys == listOf("-くれる") },
        )
        assertTrue(
            JapaneseDeinflector.candidates("考えてみる").any { it.text == "考えて" && it.transformKeys == listOf("-みる") },
        )
        assertTrue(
            JapaneseDeinflector.candidates("書いてある").any { it.text == "書いて" && it.transformKeys == listOf("-ある") },
        )
        assertTrue(
            JapaneseDeinflector.candidates("してやる").any { it.text == "して" && it.transformKeys == listOf("-やる") },
        )
    }

    @Test
    fun `naku tte contraction resolves to the base verb`() {
        assertResolves("行かなくって", "行く", listOf("negative", "-なくって"), "Godan verb with 'ku' ending")
        assertResolves("食べなくって", "食べる", listOf("negative", "-なくって"), "Ichidan verb")
        assertResolves("しなくって", "する", listOf("negative", "-なくって"), "Suru verb")
        assertResolves("来なくって", "来る", listOf("negative", "-なくって"), "Kuru verb")
        assertTrue(
            JapaneseDeinflector.candidates("行かなくって").any { it.text == "行かない" && it.transformKeys == listOf("-なくって") },
        )
    }

    @Test
    fun `nasai forms resolve and bare nasai is the honorific imperative of nasaru`() {
        assertResolves("食べなさい", "食べる", listOf("-なさい"), "Ichidan verb")
        assertResolves("書きなさい", "書く", listOf("-なさい"), "Godan verb with 'ku' ending")
        assertResolves("しなさい", "する", listOf("-なさい"), "Suru verb")
        assertResolves("来なさい", "来る", listOf("-なさい"), "Kuru verb")
        assertResolves("勉強しなさい", "勉強する", listOf("-なさい"), "Suru verb")

        assertResolves("なさい", "なさる", listOf("-なさい"), "Godan verb with 'ru' ending")
        assertEquals(
            "bare なさい should prefer なさる over the ichidan suffix fallback る; got ${candidates("なさい")}",
            "なさる",
            JapaneseDeinflector.candidates("なさい").first().text,
        )
        assertResolves("ご覧なさい", "ご覧なさる", listOf("-なさい"), "Godan verb with 'ru' ending")
        assertResolves("御覧なさい", "御覧なさる", listOf("-なさい"), "Godan verb with 'ru' ending")
    }

    @Test
    fun `common inflected forms still resolve`() {
        assertResolves(
            "食べさせられなかった",
            "食べる",
            listOf("causative", "potential or passive", "negative", "-た"),
            "Ichidan verb",
        )
        assertResolves("行かなければ", "行く", listOf("negative", "-ば"), "Godan verb with 'ku' ending")
        assertResolves("読んでいた", "読む", listOf("-て", "-いる", "-た"), "Godan verb with 'mu' ending")
        assertResolves("買っておいた", "買う", listOf("-て", "-おく", "-た"), "Godan verb with 'u' ending")
        assertResolves("食べませんでした", "食べる", listOf("-ます", "negative", "-た"), "Ichidan verb")
        assertResolves("学生ではありませんでした", "学生ではある", listOf("-ます", "negative", "-た"))
        assertResolves("食べないでおく", "食べる", listOf("negative", "-おく"), "Ichidan verb")
        assertResolves("行かなくちゃ", "行く", listOf("negative", "-なくちゃ"), "Godan verb with 'ku' ending")
    }
}
