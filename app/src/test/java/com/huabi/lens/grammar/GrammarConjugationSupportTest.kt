package com.huabi.lens.grammar

import android.app.Activity
import android.os.Bundle
import com.huabi.lens.R
import com.huabi.lens.dictionary.jiten.JitenGrammar
import com.huabi.lens.ui.ConjugationSteps
import com.huabi.lens.ui.SenseDisplay
import com.huabi.lens.ui.WordDefinitionData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The explicit auxiliary, obligation, irregular-adjective, そう and classical
 * chains added to JitenGrammar and ConjugationSteps. They cover N1+ forms the
 * raw finite-state rules leave unassembled or attach to a wrong base.
 */
@RunWith(RobolectricTestRunner::class)
class GrammarConjugationSupportTest {

    class Host : Activity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_Huabi)
            super.onCreate(savedInstanceState)
        }
    }

    private lateinit var ctx: Activity

    @Before fun setUp() {
        ctx = Robolectric.buildActivity(Host::class.java).setup().get()
    }

    private fun data(word: String, reading: String, pos: List<String>) = WordDefinitionData(
        word = word,
        reading = reading,
        senses = listOf(SenseDisplay(pos, "gloss", emptyList())),
        freqScore = 0,
        isCommon = true,
        lookupForm = word,
    )

    private fun steps(word: String, reading: String, pos: List<String>, surface: String) =
        ConjugationSteps.build(ctx, data(word, reading, pos), surface, word).steps

    // ── JitenGrammar: giving / receiving / trying helpers ───────────────

    @Test fun givingAndReceivingHelpersReachTheMainVerb() {
        val kureta = JitenGrammar.explainFor("食べてくれた", "食べる", ctx).firstOrNull()
        assertNotNull(kureta)
        val ret = kureta!!
        assertEquals("食べる", ret.base)
        val joined = ret.lines.joinToString(" | ").lowercase()
        assertTrue(joined, joined.contains("do for me (てくれる)"))
        val iPast = ret.lines.indexOfFirst { it.contains("past") }
        val iKureru = ret.lines.indexOfFirst { it.contains("do for me") }
        val iTe = ret.lines.indexOfFirst { it.contains("te-form") }
        assertTrue(ret.lines.toString(), iPast >= 0 && iPast < iKureru && iKureru < iTe)

        val itadaku = JitenGrammar.explainFor("教えていただけませんか", "教える", ctx).firstOrNull()
        assertNotNull(itadaku)
        val ita = itadaku!!
        assertEquals("教える", ita.base)
        val itaText = ita.lines.joinToString(" | ").lowercase()
        assertTrue(itaText, itaText.contains("potential"))
        assertTrue(itaText, itaText.contains("polite negative"))
        assertTrue(itaText, itaText.contains("ていただく"))
        assertTrue(itaText, itaText.contains("te-form"))

        val morau = JitenGrammar.explainFor("読んでもらえますか", "読む", ctx).firstOrNull()
        assertNotNull(morau)
        val mo = morau!!
        assertEquals("読む", mo.base)
        val moText = mo.lines.joinToString(" | ").lowercase()
        assertTrue(moText, moText.contains("potential"))
        assertTrue(moText, moText.contains("polite"))
        assertTrue(moText, moText.contains("receive favor"))

        val ageru = JitenGrammar.explainFor("食べてあげました", "食べる", ctx).firstOrNull()
        assertNotNull(ageru)
        val ag = ageru!!
        val agText = ag.lines.joinToString(" | ").lowercase()
        assertTrue(agText, agText.contains("polite past"))
        assertTrue(agText, agText.contains("do for someone"))
        assertTrue(agText, agText.contains("te-form"))

        val yaru = JitenGrammar.explainFor("行ってやった", "行く", ctx).firstOrNull()
        assertNotNull(yaru)
        val ya = yaru!!
        assertEquals("行く", ya.base)
        val yaText = ya.lines.joinToString(" | ").lowercase()
        assertTrue(yaText, yaText.contains("do for someone (て + やる)"))
        assertTrue(yaText, yaText.contains("past"))
    }

    @Test fun tryingHelperAndGenericExplainPickTheRightMainVerb() {
        val note = JitenGrammar.explain("食べてみたい", ctx).firstOrNull()
        assertNotNull(note)
        val n = note!!
        assertEquals("食べる", n.base)
        val lines = n.lines
        assertTrue(lines.toString(), lines.any { it.contains("te-form") })
        val want = lines.indexOfFirst { it.contains("want") }
        val tryDoing = lines.indexOfFirst { it.contains("try doing") }
        assertTrue(lines.toString(), want >= 0 && want < tryDoing)
    }

    // ── JitenGrammar: obligation chains ─────────────────────────────────

    @Test fun obligationChainsExplainMainVerbNegativeAndObligation() {
        val nakucha = JitenGrammar.explain("行かなくちゃ", ctx).firstOrNull()
        assertNotNull(nakucha)
        val nk = nakucha!!
        assertEquals("行く", nk.base)
        assertTrue(nk.lines.toString(), nk.lines.first().contains("must / have to"))
        assertTrue(nk.lines.toString(), nk.lines.any { it.contains("negative") })

        val nakereba = JitenGrammar.explainFor("食べなければならない", "食べる", ctx).firstOrNull()
        assertNotNull(nakereba)
        val nr = nakereba!!
        assertEquals("食べる", nr.base)
        assertTrue(nr.lines.toString(), nr.lines.first().contains("must / have to"))
        assertTrue(nr.lines.toString(), nr.lines.any { it.contains("negative") })

        val nakya = JitenGrammar.explainFor("行かなきゃいけない", "行く", ctx).firstOrNull()
        assertNotNull(nakya)
        val ny = nakya!!
        assertEquals("行く", ny.base)
        assertTrue(ny.lines.toString(), ny.lines.first().contains("must / have to"))
    }

    // ── JitenGrammar: irregular いい, そう and classical auxiliaries ──────

    @Test fun irregularIiExplainedWithItsYoStem() {
        val yokatta = JitenGrammar.explain("よかった", ctx).firstOrNull()
        assertNotNull(yokatta)
        val yk = yokatta!!
        assertEquals("いい", yk.base)
        val joined = yk.lines.joinToString(" | ").lowercase()
        assertTrue(joined, joined.contains("past"))
        assertTrue(joined, joined.contains("irregular"))

        val kakkoyokatta = JitenGrammar.explainFor("かっこよかった", "かっこいい", ctx).firstOrNull()
        assertNotNull(kakkoyokatta)
        val kk = kakkoyokatta!!
        assertEquals("かっこいい", kk.base)
        assertTrue(kk.lines.toString(), kk.lines.any { it.contains("irregular") })
        assertTrue(kk.lines.toString(), kk.lines.any { it.contains("past") })
    }

    @Test fun souChainsSeparateAppearanceFromHearsay() {
        val oishii = JitenGrammar.explain("おいしそうだった", ctx).firstOrNull()
        assertNotNull(oishii)
        val oi = oishii!!
        assertEquals("おいしい", oi.base)
        val joined = oi.lines.joinToString(" | ").lowercase()
        assertTrue(joined, joined.contains("seems"))
        assertTrue(joined, joined.contains("past"))

        val furu = JitenGrammar.explainFor("降りそうだった", "降る", ctx).firstOrNull()
        assertNotNull(furu)
        val fu = furu!!
        assertEquals("降る", fu.base)
        assertTrue(fu.lines.toString(), fu.lines.any { it.contains("seems") })

        val hearsay = JitenGrammar.explainFor("降るそうだった", "降る", ctx).firstOrNull()
        assertNotNull(hearsay)
        val he = hearsay!!
        assertEquals("降る", he.base)
        assertTrue(he.lines.toString(), he.lines.any { it.contains("hearsay") })

        val noun = JitenGrammar.explainFor("学生だそうだ", "学生", ctx).firstOrNull()
        assertNotNull(noun)
        val nn = noun!!
        assertEquals("学生", nn.base)
        val nounLines = nn.lines.joinToString(" | ").lowercase()
        assertTrue(nounLines, nounLines.contains("copula"))
        assertTrue(nounLines, nounLines.contains("hearsay"))
    }

    @Test fun classicalAuxiliariesResolveToADictionaryBase() {
        val keri = JitenGrammar.explain("行きけり", ctx).firstOrNull()
        assertNotNull(keri)
        val ke = keri!!
        assertEquals("行く", ke.base)
        assertTrue(ke.lines.toString(), ke.lines.any { it.contains("classical past") })

        val zariki = JitenGrammar.explain("あらざりき", ctx).firstOrNull()
        assertNotNull(zariki)
        val za = zariki!!
        assertEquals("ある", za.base)
        val z = za.lines.joinToString(" | ").lowercase()
        assertTrue(z, z.contains("classical past"))
        assertTrue(z, z.contains("classical negative"))

        val beshi = JitenGrammar.explain("行くべし", ctx).firstOrNull()
        assertNotNull(beshi)
        val be = beshi!!
        assertEquals("行く", be.base)
        assertTrue(be.lines.toString(), be.lines.any { it.contains("classical obligation") })

        val bekaranu = JitenGrammar.explainFor("するべからず", "する", ctx).firstOrNull()
        assertNotNull(bekaranu)
        val bk = bekaranu!!
        assertEquals("する", bk.base)
        assertTrue(bk.lines.toString(), bk.lines.any { it.contains("classical prohibition") })

        val maji = JitenGrammar.explain("行くまじ", ctx).firstOrNull()
        assertNotNull(maji)
        val ma = maji!!
        assertEquals("行く", ma.base)
        assertTrue(ma.lines.toString(), ma.lines.any { it.contains("classical negative conjecture") })
    }

    // ── ConjugationSteps: Cure-Dolly-style numbered chains ──────────────

    @Test fun conjugationStepsBuildGivingAndTryingChains() {
        val kureta = steps("食べる", "たべる", listOf("v1"), "食べてくれた")
        assertEquals(listOf("食べて", "食べてくれる", "食べてくれた"), kureta.map { it.form })
        assertEquals(listOf("たべて", "たべてくれる", "たべてくれた"), kureta.map { it.reading })
        assertTrue(kureta[1].note.contains("do for me"))

        val mitai = steps("行く", "いく", listOf("v5k"), "行ってみたい")
        assertEquals(listOf("行って", "行ってみる", "行ってみたい"), mitai.map { it.form })
        assertEquals(listOf("いって", "いってみる", "いってみたい"), mitai.map { it.reading })
        assertTrue(mitai[1].title.contains("みる"))
        assertTrue(mitai[2].title.contains("たい"))

        val itadaku = steps("教える", "おしえる", listOf("v1"), "教えていただけませんか")
        assertEquals(
            listOf("教えて", "教えていただく", "教えていただける", "教えていただけませんか"),
            itadaku.map { it.form },
        )
        assertEquals(
            listOf("おしえて", "おしえていただく", "おしえていただける", "おしえていただけませんか"),
            itadaku.map { it.reading },
        )
        assertTrue(itadaku[2].title.contains("Potential"))
        assertTrue(itadaku.last().note.contains("could you"))
    }

    @Test fun conjugationStepsBuildObligationChains() {
        val nakute = steps("行く", "いく", listOf("v5k"), "行かなくてはいけない")
        assertEquals(listOf("行かない", "行かなくては", "行かなくてはいけない"), nakute.map { it.form })
        assertEquals(listOf("いかない", "いかなくては", "いかなくてはいけない"), nakute.map { it.reading })
        assertTrue(nakute[1].note.contains("must") || nakute[1].note.contains("have to"))

        val nakya = steps("行く", "いく", listOf("v5k"), "行かなきゃ")
        assertEquals(listOf("行かない", "行かなきゃ"), nakya.map { it.form })
        assertEquals(listOf("いかない", "いかなきゃ"), nakya.map { it.reading })
        assertTrue(nakya.last().note.contains("Casual"))

        val nakereba = steps("食べる", "たべる", listOf("v1"), "食べなければならない")
        assertEquals(listOf("食べない", "食べなければ", "食べなければならない"), nakereba.map { it.form })
        assertEquals(listOf("たべない", "たべなければ", "たべなければならない"), nakereba.map { it.reading })
    }

    @Test fun conjugationStepsBuildVerbNasasugiAndIrregularIi() {
        val nasa = steps("行く", "いく", listOf("v5k"), "行かなさすぎた")
        assertEquals(listOf("行かない", "行かなさすぎる", "行かなさすぎた"), nasa.map { it.form })
        assertEquals(listOf("いかない", "いかなさすぎる", "いかなさすぎた"), nasa.map { it.reading })
        assertTrue(nasa[0].note.contains("verb"))

        val kakkoyokatta = steps("格好いい", "かっこいい", listOf("adj-i"), "格好よかった")
        assertEquals(listOf("格好よ", "格好よかった"), kakkoyokatta.map { it.form })
        assertEquals(listOf("かっこよ", "かっこよかった"), kakkoyokatta.map { it.reading })
        assertTrue(kakkoyokatta[0].note.contains("irregular"))

        val yokatta = steps("いい", "いい", listOf("adj-i"), "よかった")
        assertEquals(listOf("よ", "よかった"), yokatta.map { it.form })
        assertTrue(yokatta.last().note.contains("past") || yokatta.last().note.contains("かった"))
    }

    @Test fun conjugationStepsBuildSouAndNegativeRequestChains() {
        val furu = steps("降る", "ふる", listOf("v5r"), "降りそうだった")
        assertEquals(listOf("降り", "降りそう", "降りそうだった"), furu.map { it.form })
        assertEquals(listOf("ふり", "ふりそう", "ふりそうだった"), furu.map { it.reading })
        assertTrue(furu[2].note.contains("past"))

        val oishii = steps("おいしい", "おいしい", listOf("adj-i"), "おいしそうだった")
        assertEquals(listOf("おいし", "おいしそう", "おいしそうだった"), oishii.map { it.form })
        assertTrue(oishii[1].title.contains("そう"))

        val naide = steps("忘れる", "わすれる", listOf("v1"), "忘れないでください")
        assertEquals(listOf("忘れない", "忘れないでください"), naide.map { it.form })
        assertEquals(listOf("わすれない", "わすれないでください"), naide.map { it.reading })
        assertTrue(naide.last().note.contains("please don't") || naide.last().note.contains("without doing"))
    }
}
