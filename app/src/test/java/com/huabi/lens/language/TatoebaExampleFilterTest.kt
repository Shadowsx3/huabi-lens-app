package com.huabi.lens.language

import com.huabi.lens.language.tatoeba.TatoebaExampleFilter
import com.huabi.lens.language.tatoeba.TatoebaExampleFilter.Example
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins [TatoebaExampleFilter]'s rules: target containment (including
 * conservative Japanese inflection and single-kanji compound boundaries),
 * length/completeness, inappropriate-content categories, name/noise
 * handling, neutral ranking, duplicate removal, capping and the empty
 * fallback.
 */
class TatoebaExampleFilterTest {

    private fun filter(
        vararg pairs: Pair<String, String>,
        word: String? = "猫",
        reading: String? = null,
        sourceLang: String = "ja",
        targetLang: String = "en",
        maxResults: Int = 5,
    ): List<Example> = TatoebaExampleFilter.filterAndRank(
        examples = pairs.map { Example(it.first, it.second) },
        word = word,
        reading = reading,
        sourceLang = sourceLang,
        targetLang = targetLang,
        maxResults = maxResults,
    )

    private fun kept(
        source: String,
        target: String,
        word: String? = "猫",
        reading: String? = null,
        sourceLang: String = "ja",
        targetLang: String = "en",
    ): Boolean = filter(
        source to target,
        word = word,
        reading = reading,
        sourceLang = sourceLang,
        targetLang = targetLang,
    ).size == 1

    @Test
    fun `keeps examples that contain the exact word, an inflection, or the reading`() {
        assertTrue(kept("猫が好きだ。", "I like cats."))
        assertTrue(kept("猫は寝ている。", "The cat is sleeping."))
        assertFalse(kept("犬が好きだ。", "I like dogs."))

        assertTrue(kept("彼女はピアノを弾く。", "She plays the piano.", word = "弾く"))
        assertTrue(kept("彼女はピアノを弾いた。", "She played the piano.", word = "弾く"))
        assertTrue(kept("彼女はピアノを弾いている。", "She is playing the piano.", word = "弾く"))
        assertFalse(kept("彼女はピアノを奏でる。", "She plays the piano.", word = "弾く"))

        assertTrue(kept("朝ごはんを食べた。", "I ate breakfast.", word = "食べる"))
        assertTrue(kept("この時計は高かった。", "This watch was expensive.", word = "高い"))
        assertTrue(kept("毎日勉強した。", "I studied every day.", word = "勉強する"))
        assertTrue(kept("友達が来た。", "My friend came.", word = "来る"))

        assertTrue(kept("ねこが好きだ。", "I like cats.", word = "猫", reading = "ねこ"))
        assertTrue(kept("ピアノをひく。", "I play the piano.", word = "弾く", reading = "ひく"))
    }

    @Test
    fun `a single-kanji target is not matched inside a longer kanji compound`() {
        assertTrue(kept("本を読む。", "I read a book.", word = "本"))
        assertTrue(kept("この本は面白い。", "This book is interesting.", word = "本"))
        assertFalse(kept("日本は島国だ。", "Japan is an island country.", word = "本"))
        assertFalse(kept("本屋に行く。", "I go to the bookstore.", word = "本"))

        assertTrue(kept("手が冷たい。", "My hands are cold.", word = "手"))
        assertFalse(kept("手紙を書く。", "I write a letter.", word = "手"))

        assertTrue(kept("愛が大切だ。", "Love is important.", word = "愛"))
        assertFalse(kept("可愛い猫がいる。", "There is a cute cat.", word = "愛"))
    }

    @Test
    fun `rejects fragments, trivial lines, multi-sentence text and overlong pairs`() {
        assertFalse(kept("猫。", "Cat."))
        assertFalse(kept("猫が好きだ", "I like cats."))
        assertFalse(kept("とても可愛い猫が。", "A very cute cat."))
        assertFalse(kept("東京大学。", "Tokyo University.", word = "東京"))
        assertFalse(kept("猫が好きだ。犬も好きだ。", "I like cats. I like dogs too."))
        assertTrue(kept("「猫が好きだ。」と彼は言った。", "He said, \"I like cats.\""))

        assertFalse(kept("猫が" + "あ".repeat(120) + "。", "I like cats."))
        assertFalse(kept("猫が好きだ。", "I " + "really ".repeat(22) + "like cats."))
        assertFalse(kept("猫が好きだ。", "Cats."))
        assertFalse(kept("猫が好きだ。", "I REALLY LIKE CATS."))
        assertFalse(kept("猫が好きだ。", "I like 猫."))
    }

    @Test
    fun `rejects profanity, sexual, violent, drug, self-harm, contact and romantic content`() {
        assertFalse(kept("猫が好きだ。", "I fucking like cats."))
        assertFalse(kept("この猫はバカだ。", "This cat is stupid."))
        assertFalse(kept("猫が好きだ。", "I like sexy cats."))
        assertFalse(kept("猫とセックスする。", "I have sex with cats."))
        assertFalse(kept("猫を殺した。", "I killed the cat."))
        assertFalse(kept("猫が大麻を吸った。", "The cat smoked marijuana."))
        assertFalse(kept("猫が死にたいと言った。", "The cat said it wants to die."))
        assertFalse(kept("猫の電話番号を教えて。", "Tell me the cat's phone number."))
        assertFalse(kept("猫とキスをした。", "I kissed the cat."))
        assertFalse(kept("猫と結婚したい。", "I want to marry the cat."))
        assertFalse(kept("猫が嫌いだ。", "I hate cats."))
    }

    @Test
    fun `rejects name-heavy, noisy and Latin-heavy examples`() {
        assertFalse(kept("トムとメアリーは猫が好きだ。", "Tom and Mary like cats."))
        assertTrue(kept("トムは猫が好きだ。", "Tom likes cats."))
        assertFalse(kept("猫が好きだ。", "I like cats. Visit https://example.com."))
        assertFalse(kept("猫が好きだ。", "Call 090-1234-5678 about cats."))
        assertFalse(kept("猫が好きだ。", "I <b>like</b> cats."))
        assertFalse(kept("猫が好きだ。", "I like cats 😀"))
        assertFalse(kept("猫が好きだ！！！", "I like cats!!!"))
        assertFalse(kept("猫はThis is a very long English sentenceという言葉が好きだ。", "I like cats."))
        assertFalse(kept("猫が12345匹いる。", "There are 12345 cats."))
    }

    @Test
    fun `neutral everyday examples rank above soft-flagged ones`() {
        val ranked = filter(
            "トムは猫が好きだ。" to "Tom likes cats.",
            "猫が好きだ。" to "I like cats.",
            maxResults = 2,
        )
        assertEquals(listOf("猫が好きだ。", "トムは猫が好きだ。"), ranked.map { it.source })

        val top = filter(
            "猫が太っている。" to "The cat is fat.",
            "猫が好きだ。" to "I like cats.",
            maxResults = 1,
        )
        assertEquals(listOf("猫が好きだ。"), top.map { it.source })

        assertFalse(kept("猫が大好きで、ビールを飲んだ。", "I love cats and drank beer."))
    }

    @Test
    fun `removes exact and near duplicates and caps the result count`() {
        assertEquals(
            1,
            filter(
                "猫が好きだ。" to "I like cats.",
                "猫が好きだ。" to "I like cats.",
            ).size,
        )
        assertEquals(
            1,
            filter(
                "猫が好きだ。" to "I like cats.",
                "猫が好きだ！" to "I like cats!",
            ).size,
        )
        assertEquals(
            1,
            filter(
                "猫が好きだ。" to "I like cats.",
                "猫は好きだ。" to "I like the cats.",
            ).size,
        )
        assertEquals(
            1,
            filter(
                "猫が好きだ。" to "I like cats.",
                "猫は好きだ。" to "I liked cats.",
            ).size,
        )

        val many = filter(
            "猫が好きだ。" to "I like cats.",
            "猫は寝ている。" to "The cat is sleeping.",
            "猫が窓のそばに座っている。" to "The cat is sitting by the window.",
            "猫に餌をあげた。" to "I fed the cat.",
            "猫が庭を走り回っている。" to "The cat is running around the garden.",
            "猫が木の下で眠っている。" to "The cat is sleeping under the tree.",
            maxResults = 5,
        )
        assertEquals(5, many.size)
    }

    @Test
    fun `returns an empty list when everything is filtered out`() {
        assertTrue(filter("犬が好きだ。" to "I like dogs.").isEmpty())
        assertTrue(filter("猫を殺した。" to "I killed the cat.").isEmpty())
        assertTrue(filter().isEmpty())
    }

    @Test
    fun `sensitive target words still get examples while other bad content is filtered`() {
        assertTrue(kept("彼は彼女にキスをした。", "He kissed her.", word = "キス"))
        assertFalse(
            kept(
                "彼は彼女にキスをしてセックスした。",
                "He kissed her and had sex.",
                word = "キス",
            )
        )
        assertTrue(kept("彼は人を殺した。", "He killed a man.", word = "殺す"))
        assertTrue(kept("彼女と結婚したい。", "I want to marry her.", word = "結婚"))
        assertTrue(kept("愛してる。", "I love you.", word = "愛"))
        assertTrue(kept("猫が大好きだ。", "I love cats.", word = "大好き"))
    }

    @Test
    fun `is deterministic and works for non-Japanese pairs with generic containment`() {
        val pairs = arrayOf(
            "猫が好きだ。" to "I like cats.",
            "猫は寝ている。" to "The cat is sleeping.",
        )
        assertEquals(filter(*pairs), filter(*pairs))

        assertTrue(
            kept(
                "The cat is sleeping.",
                "El gato está durmiendo.",
                word = "cat",
                sourceLang = "en",
                targetLang = "es",
            )
        )
        assertFalse(
            kept(
                "The category is big.",
                "La categoría es grande.",
                word = "cat",
                sourceLang = "en",
                targetLang = "es",
            )
        )
    }

    @Test
    fun `no target word skips containment but keeps quality checks`() {
        assertTrue(kept("猫が好きだ。", "I like cats.", word = null))
        assertFalse(kept("猫。", "Cat.", word = null))
    }
}
