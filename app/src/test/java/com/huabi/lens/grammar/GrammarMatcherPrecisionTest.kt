package com.huabi.lens.grammar

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Precision and recall of GrammarDatabase.matchSentence: real conjugated and
 * contracted endings should be found, while short patterns must not fire
 * inside unrelated words, names or alternative conjugations.
 */
@RunWith(RobolectricTestRunner::class)
class GrammarMatcherPrecisionTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun hit(text: String): List<String> =
        GrammarDatabase.matchSentence(ctx, text, 8).map { it.pattern }

    private fun assertFinds(text: String, patternPart: String) {
        val patterns = hit(text)
        assertTrue("'$text' should match '$patternPart', got $patterns", patterns.any { it.contains(patternPart) })
    }

    private fun assertAvoids(text: String, patternPart: String) {
        val patterns = hit(text)
        assertFalse("'$text' should not match '$patternPart', got $patterns", patterns.any { it.contains(patternPart) })
    }

    @Test
    fun recallForN1AndN2ConjugatedEndings() {
        assertFinds("彼は来ざるを得なかった。", "ざるを得ない")
        assertFinds("彼を愛してやまない。", "てやまない")
        assertFinds("それは間違いに違いない。", "に違いない")
        assertFinds("家に着くが早いか、電話が鳴った。", "が早いか")
        assertFinds("彼女は来てからというもの、ずっと元気だ。", "てからというもの")
        assertFinds("部長ともなると、責任も重い。", "ともなると")
        assertFinds("これは京都ならではの景色だ。", "ならでは")
        assertFinds("早く行くべく、支度した。", "べく")
        assertFinds("行かずにはいられない。", "ずにはいられない")
        assertFinds("見ないではいられない。", "ずにはいられない")
        assertFinds("やらずにはおかない。", "ずにはおかない")
        assertFinds("やらないではおかない。", "ずにはおかない")
        assertFinds("やらずにはすまない。", "ずにはすまない")
        assertFinds("やらないではすまない。", "ずにはすまない")
        assertFinds("それは彼に違いなかった。", "に違いない")
        assertFinds("食べるべきではなかった。", "べきだ")
        assertFinds("やらざるべからず。", "べからず")
        assertFinds("知らざるべからず。", "べからず")
    }

    @Test
    fun recallForObligationAndContractedForms() {
        assertFinds("行かなくてはならない。", "なければならない")
        assertFinds("行かなくてはいけない。", "なければならない")
        assertFinds("行かなくちゃいけない。", "なければならない")
        assertFinds("行かなきゃいけない。", "なければならない")
        assertFinds("行かなければ。", "なければならない")
        assertFinds("行かなけりゃ。", "なければならない")
        assertFinds("行かねばならない。", "なければならない")
        assertFinds("行かないといけない。", "ないといけない")
        assertFinds("食べなければいけない。", "なければならない")
        assertFinds("食べてはいけない。", "てはいけない")
        assertFinds("食べちゃいけない。", "ちゃいけない")
        assertFinds("食べじゃいけない。", "じゃいけない")

        assertFinds("食べちゃった。", "てしまう")
        assertFinds("読んじゃった。", "てしまう")
        assertFinds("食べちまった。", "てしまう")
        assertFinds("行っとく。", "ておく")
        assertFinds("読んどく。", "ておく")
        assertFinds("食べてる。", "ている")
        assertFinds("見てる。", "ている")
        assertFinds("読んでる。", "ている")
        assertFinds("知ってて。", "ている")
        assertFinds("食べてた。", "ている")
        assertFinds("食べてない。", "ている")
        assertFinds("まだ食べてない。", "まだ〜ていない")
        assertFinds("行ってく。", "ていく")
        assertFinds("食べてく。", "ていく")
        assertFinds("持って帰る。", "て")
        assertFinds("食べてくれた。", "てくれる")
        assertFinds("食べてくださった。", "てくださる")
        assertFinds("教えていただいた。", "てくださる")
        assertFinds("教えていただけませんか。", "ていただけませんか")
        assertFinds("行っていただけますか。", "てくださる")
        assertFinds("読んでもらえますか。", "てもらう")
        assertFinds("読んでもらえませんか。", "てもらう")
        assertFinds("食べてあげました。", "てあげる")
        assertFinds("行ってくれました。", "てくれる")
        assertFinds("行ってもらいました。", "てもらう")
    }

    @Test
    fun recallForConditionalsVolitionalPotentialAndPoliteness() {
        assertFinds("行けばわかる。", "ば")
        assertFinds("高ければ買う。", "ば")
        assertFinds("読み方", "方")
        assertFinds("圧倒的に強い", "的")
        assertFinds("基本的な考え", "的")
        assertFinds("行こう。", "よう")
        assertFinds("頑張ろう。", "よう")
        assertFinds("食べよう。", "よう")
        assertFinds("行こうと思う。", "うと思う")
        assertFinds("しようと思う。", "うと思う")
        assertFinds("来ようと思う。", "うと思う")
        assertFinds("行こうが行くまいが。", "まいが")
        assertFinds("雨が降ろうが降るまいが。", "まいが")
        assertFinds("静かすぎない。", "すぎる")
        assertFinds("愛されたくねえ。", "たい")
        assertFinds("明日は晴れるだろう。", "だろう")
        assertFinds("彼は来ませんでした。", "ませんでした")
        assertFinds("行ってしまいました。", "てしまう")
        assertFinds("行っておきました。", "ておく")
        assertFinds("行ってみました。", "てみる")
        assertFinds("行ってきました。", "てくる")
        assertFinds("食べてください。", "てください")
        assertFinds("食べないでください。", "ないでください")
        assertFinds("食べないで。", "ないで")
        assertFinds("まだ何も食べていない。", "まだ〜ていない")
    }

    @Test
    fun corpusAuditRegressionsForBaRashiiTeIruAndExperience() {
        // 〜ば missed godan -u and -gu verbs (買えば, 急げば) because the
        // e-row class omitted え and げ. Synthetic short sentences stand in
        // for the public-domain Aozora corpus examples that exposed it.
        assertFinds("彼は買えば安いと言った。", "ば")
        assertFinds("急げばまだ間に合う。", "ば")
        // The widened えば class must not treat 例えば / たとえば as a verb
        // conditional.
        assertAvoids("例えばそうだ。", "ば")
        assertAvoids("たとえばそうだ。", "ば")
        assertFinds("雨が降るらしい。", "らしい")
        assertFinds("彼は一度も行ったことがない。", "たことがある")
        assertFinds("彼女は立っていて本を読んでいる。", "ている")
        assertFinds("子供が泣いていて困った。", "ている")
        assertFinds("食べてみたい。", "てみる")
    }

    @Test
    fun precisionAgainstUnrelatedWordsAndLookalikeEndings() {
        // 〜かな must not fire inside negatives, なきゃ, adjectives or かなり.
        assertAvoids("行かなきゃ。", "かな")
        assertAvoids("行かなかった。", "かな")
        assertAvoids("静かな部屋で本を読む。", "かな")
        assertAvoids("静かなんだ。", "かな")
        assertAvoids("かなり時間がかかる。", "かな")
        assertAvoids("行かなさすぎた。", "かな")
        assertAvoids("かなり時間がかかる。", "なり")
        assertAvoids("名前は何になりたいですか。", "なり")
        // Passive れる / potential える / short causative せる / がる / たる
        // must not fire inside lexical ichidan and godan verbs.
        assertAvoids("晴れる日は多い。", "passive")
        assertAvoids("忘れる。", "passive")
        assertAvoids("教えるのが上手だ。", "potential")
        assertAvoids("考える時間が必要だ。", "potential")
        assertAvoids("見せる必要はない。", "させる")
        assertAvoids("合わせるのが難しい。", "させる")
        assertAvoids("上がる値段におどろいた。", "がる")
        assertAvoids("当たるかどうかわからない。", "たる")
        assertAvoids("語るのはやめてくれ。", "たる")
        // Volitional よう / おう and optional よ in (よ)う patterns.
        assertAvoids("ようやく春が来た。", "おう / 〜よう")
        assertAvoids("このような本を読む。", "おう / 〜よう")
        assertAvoids("買うと思う。", "うと思う")
        assertAvoids("だろう。", "おう / 〜よう")
        assertAvoids("だろうか。", "おう / 〜よう")
        // てある must not fire on the written copula である.
        assertAvoids("彼は医者である。", "てある")
        assertAvoids("学生である以上、勉強するべきだ。", "てある")
        // Short contractions must not fire inside ordinary kana words.
        assertAvoids("とくべつな日", "ておく")
        assertAvoids("ほどく", "ておく")
        assertAvoids("てるてる坊主", "ている")
        assertAvoids("手首が痛い", "ていく")
        assertAvoids("毎日まいにち勉強する。", "まい")
        assertAvoids("しまい。", "まい")
        assertAvoids("つくえの上に、つくえがある。", "つ〜つ")
        assertAvoids("目的に使う", "的")
        assertAvoids("とてつもない話", "とて")
        // 〜てください is not a contracted ていく.
        assertAvoids("食べてください。", "ていく")
        assertAvoids("行ってください。", "ていく")
    }

    @Test
    fun commonLexicalWordsAndCopulaFormsDoNotFireGrammar() {
        assertAvoids("冷たい水を飲む。", "たい")
        assertAvoids("ありがたい話です。", "がたい")
        assertAvoids("ごはんができた。", "てくる")
        assertAvoids("日本語ができます。", "てくる")
        assertAvoids("それは本でない。", "ている")
        assertAvoids("彼は学生でなかった。", "ている")
        assertAvoids("新聞でみた。", "てみる")
        assertAvoids("弟といた。", "ておく")
        assertAvoids("ここがちがう。", "がち")
        assertAvoids("おなかがちくちくする。", "がち")
        assertAvoids("縄をほどく。", "ほど")
        assertAvoids("くだらない話だ。", "たら")
        assertAvoids("帽子をかぶりました。", "ぶり")
        assertFinds("冷たい水が飲みたいです。", "みたい")
    }

    @Test
    fun souPoliteFormsAreRecognized() {
        assertFinds("明日は雨が降るそうです。", "hearsay")
        assertFinds("雨が降りそうです。", "appearance")
        assertFinds("辛そうです。", "appearance")
    }

    @Test
    fun souAppearanceAndHearsayAreDisambiguated() {
        assertFinds("雨が降りそうだ。", "appearance")
        assertAvoids("雨が降りそうだ。", "hearsay")
        assertFinds("雨が降るそうだ。", "hearsay")
        assertAvoids("雨が降るそうだ。", "appearance")
        assertFinds("おいしそうだ。", "appearance")
        assertAvoids("おいしそうだ。", "hearsay")
        assertFinds("おいしいそうだ。", "hearsay")
        assertAvoids("おいしいそうだ。", "appearance")
        assertFinds("かわいそうだ。", "appearance")
        assertAvoids("かわいそうだ。", "hearsay")
        assertFinds("行きたそうだ。", "appearance")
        assertAvoids("行きたそうだ。", "hearsay")
    }

    @Test
    fun newlyMergedPointsMatchRealSentences() {
        assertFinds("この料理の作り方を教えてください。", "方（かた）")
        assertFinds("ここで遊んじゃいけないよ。", "ちゃいけない")
        assertFinds("傘を持ってきてよかった。", "てよかった")
        assertFinds("少々お待ちください。", "お〜ください")
        assertFinds("受付でご確認ください。", "お〜ください")
        assertFinds("申し訳ありませんが、もう少しお待ち願います。", "お〜願う")
        assertFinds("館内での写真撮影はご遠慮願います。", "お〜願う")
        assertFinds("電車を降りてから、かばんを忘れたことに気がついた。", "に気がつく")
        assertFinds("ベルが鳴ると同時に、学生たちは教室を出た。", "と同時に")
        assertFinds("船はゆっくりと島に向かって進んでいる。", "に向かって")
        assertFinds("この町にまつわる古い話を祖父から聞いた。", "にまつわる")
        assertFinds("彼は危険を顧みず、川に飛び込んで子どもを助けた。", "を顧みず")
        assertFinds("急に雨は降るわ、風は吹くわで、ピクニックは中止になった。", "わ〜わ")
        assertFinds("このレストランは食べ放題で、おなかいっぱいになるまで楽しめる。", "放題")
        assertFinds("新しいパソコンを買ったはいいが、まだ一度も使っていない。", "たはいいが")
        assertFinds("参加するか否かは、明日までに連絡してください。", "か否か")
        assertFinds("私としたことが、大切な書類を家に忘れてきてしまった。", "としたことが")
        assertFinds("そんな薄着をしていたら、風邪をひいても知らないからね。", "ても知らない")

        // The merged patterns must not fire on ordinary words that merely contain the kanji/kana.
        assertAvoids("お金を払ってください。", "お〜ください")
        assertAvoids("方法を教える。", "方（かた）")
        assertAvoids("とてつもない話", "とて")
        assertAvoids("申し訳ありません。", "訳あり")
    }

    @Test
    fun longGameLineStillReturnsCleanNonOverlappingHits() {
        val line =
            "彼女は王国の運命を背負い、どれほど困難な道であろうとしても二度と諦めないと誓ったにもかかわらず、" +
                "現実は想像を絶するほど残酷で、仲間たちの無事を案じてやまない夜が続き、" +
                "もはや遠くで待つことなどできず、自らの足で危険な森へ踏み込まざるを得なかった。" +
                "だが、そんな彼女の決意は仲間たちに限らず、国中の人々にも希望を与えてやまない。" +
                "扉が開くが早いか、奥から聞こえた声は味方のものに違いないと直感した。"
        val hits = GrammarDatabase.matchSentence(ctx, line, 8)
        val patterns = hits.map { it.pattern }
        assertTrue("expected several N1+ patterns, got $patterns", hits.size >= 3)
        assertTrue("max respected", hits.size <= 8)
        assertTrue("no duplicates", patterns.distinct().size == patterns.size)
        assertTrue(patterns.any { it.contains("ざるを得ない") })
        assertTrue(patterns.any { it.contains("やまない") })
        assertTrue(patterns.any { it.contains("に違いない") })
        assertTrue(GrammarDatabase.annotationsFor(ctx, "まだ食べていない。").any { it.contains("まだ〜ていない") && it.contains("(N5)") })
    }
}
