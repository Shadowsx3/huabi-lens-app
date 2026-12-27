package com.huabi.lens.grammar

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Parity oracle test for the Rust grammar matcher.
 *
 * [GrammarReference] is the former Kotlin `GrammarDatabase.matchSentence`
 * implementation kept verbatim in test sources. This test runs both
 * implementations over:
 *  - every example sentence bundled in the 588 grammar points,
 *  - the precision/recall corpus from [GrammarMatcherPrecisionTest],
 *  - long game lines, paragraphs and whitespace/non-BMP edge cases,
 * and requires the exact same grammar points in the exact same order for
 * multiple `max` values. If this fails, fix `rust/huabi-core/src/engine.rs`.
 */
@RunWith(RobolectricTestRunner::class)
class GrammarNativeParityTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun check(reference: GrammarReference, sentence: String, max: Int) {
        val expected = reference.matchSentence(sentence, max)
        val actual = GrammarDatabase.matchSentence(ctx, sentence, max)
        assertEquals(
            "max=$max ids for <$sentence>",
            expected.map { it.id },
            actual.map { it.id },
        )
        assertEquals(
            "max=$max patterns for <$sentence>",
            expected.map { it.pattern },
            actual.map { it.pattern },
        )
    }

    @Test
    fun matchesReferenceOnEveryBundledExampleSentence() {
        val points = GrammarDatabase.all(ctx)
        val reference = GrammarReference(points)
        val examples = points.flatMap { p -> p.examples.map { it.ja } }.distinct()
        assertTrue("expected a substantial example corpus, got ${examples.size}", examples.size >= 1200)
        val started = System.nanoTime()
        for (sentence in examples) check(reference, sentence, 8)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("parity: ${examples.size} bundled example sentences matched exactly (reference+native, ${elapsedMs}ms)")
    }

    @Test
    fun matchesReferenceOnPrecisionCorpusForEveryMax() {
        val points = GrammarDatabase.all(ctx)
        val reference = GrammarReference(points)
        val corpus = precisionCorpus()
        assertTrue(corpus.size >= 140)
        val started = System.nanoTime()
        for (sentence in corpus) {
            for (max in intArrayOf(1, 2, 3, 4, 5, 6, 8, 12)) {
                check(reference, sentence, max)
            }
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("parity: ${corpus.size} precision sentences x 8 max values matched exactly (${elapsedMs}ms)")
    }

    @Test
    fun matchesReferenceOnLongLinesWhitespaceAndUnicodeEdges() {
        val points = GrammarDatabase.all(ctx)
        val reference = GrammarReference(points)
        val longLine =
            "彼女は王国の運命を背負い、どれほど困難な道であろうとしても二度と諦めないと誓ったにもかかわらず、" +
                "現実は想像を絶するほど残酷で、仲間たちの無事を案じてやまない夜が続き、" +
                "もはや遠くで待つことなどできず、自らの足で危険な森へ踏み込まざるを得なかった。" +
                "だが、そんな彼女の決意は仲間たちに限らず、国中の人々にも希望を与えてやまない。" +
                "扉が開くが早いか、奥から聞こえた声は味方のものに違いないと直感した。"
        val huge = buildString { repeat(40) { append(longLine).append(' ') } }
        val edges = listOf(
            "",
            " ",
            "\t\n\u3000",
            "hello world",
            "これはtestです。",
            "  食べてください。  ",
            "食べて\tください。",
            "食べて\nください。",
            "食べて\u3000ください。",
            "\u3000少々\u3000お待ちください。",
            "😀食べてください。",
            "食べてください😀",
            "😀彼は来ざるを得なかった。",
            "行かなきゃ😀",
            "日本語を勉強することができます。　行ったことがあります。",
            "まだ食べていない。まだ何も食べていない。",
            "読んでもいいですか。行ってもいいです。",
            "少々お待ちください。受付でご確認ください。",
            longLine,
            longLine.replace("、", "、\n"),
            huge,
            longLine + longLine + longLine,
            "「そんなの知らない」と言われたが、実際には訳ありの品だった。",
            "申し訳ありません。申し訳ない。",
        )
        val started = System.nanoTime()
        for (sentence in edges) {
            for (max in intArrayOf(1, 3, 6, 8, 20)) check(reference, sentence, max)
        }
        // max == 0 follows the Kotlin loop: first accepted hit is still returned.
        // (Negative max is rejected by nobody in production; the native API
        // treats it like 0 and is covered by HuabiNativeTest.)
        for (sentence in listOf(longLine, "食べてください。", "hello")) {
            check(reference, sentence, 0)
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("parity: ${edges.size} long/edge sentences matched exactly (${elapsedMs}ms)")
    }

    @Test
    fun matchesReferenceOnCompoundMultiPatternSentences() {
        val points = GrammarDatabase.all(ctx)
        val reference = GrammarReference(points)
        val examples = points.flatMap { p -> p.examples.map { it.ja } }.distinct()
        // Glue unrelated example sentences together to exercise ranking across
        // many simultaneous pattern matches in one line.
        val compounds = ArrayList<String>()
        var i = 0
        while (i + 3 < examples.size) {
            compounds.add(examples[i] + examples[i + 1] + examples[i + 2])
            i += 7
        }
        val started = System.nanoTime()
        for (sentence in compounds) {
            for (max in intArrayOf(3, 6, 8)) check(reference, sentence, max)
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("parity: ${compounds.size} compound multi-pattern sentences matched exactly (${elapsedMs}ms)")
    }

    /** All sentences from GrammarMatcherPrecisionTest plus a few variants. */
    private fun precisionCorpus(): List<String> = listOf(
        "彼は来ざるを得なかった。",
        "彼を愛してやまない。",
        "それは間違いに違いない。",
        "家に着くが早いか、電話が鳴った。",
        "彼女は来てからというもの、ずっと元気だ。",
        "部長ともなると、責任も重い。",
        "これは京都ならではの景色だ。",
        "早く行くべく、支度した。",
        "行かずにはいられない。",
        "見ないではいられない。",
        "やらずにはおかない。",
        "やらないではおかない。",
        "やらずにはすまない。",
        "やらないではすまない。",
        "それは彼に違いなかった。",
        "食べるべきではなかった。",
        "やらざるべからず。",
        "知らざるべからず。",
        "行かなくてはならない。",
        "行かなくてはいけない。",
        "行かなくちゃいけない。",
        "行かなきゃいけない。",
        "行かなければ。",
        "行かなけりゃ。",
        "行かねばならない。",
        "行かないといけない。",
        "食べなければいけない。",
        "食べてはいけない。",
        "食べちゃいけない。",
        "食べじゃいけない。",
        "食べちゃった。",
        "読んじゃった。",
        "食べちまった。",
        "行っとく。",
        "読んどく。",
        "食べてる。",
        "見てる。",
        "読んでる。",
        "知ってて。",
        "食べてた。",
        "食べてない。",
        "まだ食べてない。",
        "行ってく。",
        "食べてく。",
        "持って帰る。",
        "食べてくれた。",
        "食べてくださった。",
        "教えていただいた。",
        "教えていただけませんか。",
        "行っていただけますか。",
        "読んでもらえますか。",
        "読んでもらえませんか。",
        "食べてあげました。",
        "行ってくれました。",
        "行ってもらいました。",
        "行けばわかる。",
        "高ければ買う。",
        "読み方",
        "圧倒的に強い",
        "基本的な考え",
        "行こう。",
        "頑張ろう。",
        "食べよう。",
        "行こうと思う。",
        "しようと思う。",
        "来ようと思う。",
        "行こうが行くまいが。",
        "雨が降ろうが降るまいが。",
        "静かすぎない。",
        "愛されたくねえ。",
        "明日は晴れるだろう。",
        "彼は来ませんでした。",
        "行ってしまいました。",
        "行っておきました。",
        "行ってみました。",
        "行ってきました。",
        "食べてください。",
        "食べないでください。",
        "食べないで。",
        "まだ何も食べていない。",
        "行かなきゃ。",
        "行かなかった。",
        "静かな部屋で本を読む。",
        "静かなんだ。",
        "かなり時間がかかる。",
        "行かなさすぎた。",
        "名前は何になりたいですか。",
        "晴れる日は多い。",
        "忘れる。",
        "教えるのが上手だ。",
        "考える時間が必要だ。",
        "見せる必要はない。",
        "合わせるのが難しい。",
        "上がる値段におどろいた。",
        "当たるかどうかわからない。",
        "語るのはやめてくれ。",
        "ようやく春が来た。",
        "このような本を読む。",
        "買うと思う。",
        "だろう。",
        "だろうか。",
        "彼は医者である。",
        "学生である以上、勉強するべきだ。",
        "とくべつな日",
        "ほどく",
        "てるてる坊主",
        "手首が痛い",
        "毎日まいにち勉強する。",
        "しまい。",
        "つくえの上に、つくえがある。",
        "目的に使う",
        "とてつもない話",
        "行ってください。",
        "雨が降りそうだ。",
        "雨が降るそうだ。",
        "おいしそうだ。",
        "おいしいそうだ。",
        "かわいそうだ。",
        "行きたそうだ。",
        "この料理の作り方を教えてください。",
        "ここで遊んじゃいけないよ。",
        "傘を持ってきてよかった。",
        "少々お待ちください。",
        "受付でご確認ください。",
        "申し訳ありませんが、もう少しお待ち願います。",
        "館内での写真撮影はご遠慮願います。",
        "電車を降りてから、かばんを忘れたことに気がついた。",
        "ベルが鳴ると同時に、学生たちは教室を出た。",
        "船はゆっくりと島に向かって進んでいる。",
        "この町にまつわる古い話を祖父から聞いた。",
        "彼は危険を顧みず、川に飛び込んで子どもを助けた。",
        "急に雨は降るわ、風は吹くわで、ピクニックは中止になった。",
        "このレストランは食べ放題で、おなかいっぱいになるまで楽しめる。",
        "新しいパソコンを買ったはいいが、まだ一度も使っていない。",
        "参加するか否かは、明日までに連絡してください。",
        "私としたことが、大切な書類を家に忘れてきてしまった。",
        "そんな薄着をしていたら、風邪をひいても知らないからね。",
        "お金を払ってください。",
        "方法を教える。",
        "申し訳ありません。",
        "この中古車は訳ありで、新車よりずっと安く売られている。",
        "二人が急に結婚したのには、きっと訳あってのことだろう。",
        "彼女が会社を辞めたのは訳ありのようで、誰も詳しい事情を知らない。",
        "受付でご確認くださいますようお願いいたします。",
        "少々お待ち願えますでしょうか。",
        "行ってらっしゃい。",
        "食べてしまいなさい。",
        "読んでおきなさい。",
        "見ていらっしゃる。",
    )
}
