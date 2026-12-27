package com.huabi.lens.language

import com.huabi.lens.language.TatoebaClient.SentencePair
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins that [TatoebaClient] applies the same filter/ranking on a cache hit
 * as on a fresh fetch: raw pairs already in [TatoebaCache] are filtered,
 * deduplicated and ranked before they reach the word card.
 */
class TatoebaClientFilterTest {

    private fun cache(): TatoebaCache =
        TatoebaClient::class.java.getDeclaredField("cache")
            .apply { isAccessible = true }.get(TatoebaClient) as TatoebaCache

    @Test
    fun `cache hits are filtered, deduplicated and ranked before returning`() = runBlocking {
        val word = "弾く"
        val key = "$word\u0001jpn\u0001eng"
        cache().put(
            key,
            listOf(
                SentencePair("彼女はピアノを弾いた。", "She played the piano."),
                SentencePair("犬が好きだ。", "I like dogs."),
                SentencePair("彼女はピアノを弾く。", "She plays the piano."),
                SentencePair("彼女はピアノを弾く。", "She plays the piano."),
            ),
        )

        val result = TatoebaClient.fetch(word, "ja", "en")

        assertEquals(
            listOf(
                SentencePair("彼女はピアノを弾く。", "She plays the piano."),
                SentencePair("彼女はピアノを弾いた。", "She played the piano."),
            ),
            result,
        )
    }

    @Test
    fun `cache hits with only inappropriate pairs return an empty list`() = runBlocking {
        val word = "猫"
        val key = "$word\u0001jpn\u0001eng"
        cache().put(
            key,
            listOf(
                SentencePair("猫を殺した。", "I killed the cat."),
                SentencePair("猫とキスをした。", "I kissed the cat."),
            ),
        )

        val result = TatoebaClient.fetch(word, "ja", "en")

        assertTrue(result!!.isEmpty())
    }
}
