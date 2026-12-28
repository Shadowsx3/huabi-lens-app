package com.huabi.lens.fsrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Round-trip and strictness tests for the dependency-free [FsrsJson] codec.
 */
class FsrsJsonTest {

    private val t0 = 1_700_000_000_000L

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message?.isNotBlank() == true)
        }
    }

    @Test
    fun cardStateRoundTripsAllFieldsIncludingSpecialCharacters() {
        val card = CardState(
            cardId = "ja|猫 \"quoted\" \\ slash\nnewline\ttab \u0001 control 😀",
            state = FsrsState.RELEARNING,
            stability = 12.34567891,
            stabilityFast = 0.98765432,
            difficulty = 8.12345678,
            dueAtMs = t0 + 123456789L,
            lastReviewedAtMs = t0,
            lastRating = Rating.AGAIN,
            reps = 42,
            lapses = 3,
            learningStep = 1,
            scheduledDays = 1.1913663925686655,
            createdAtMs = t0 - 999L,
        )
        val json = FsrsJson.encodeCardState(card)
        assertTrue(json.startsWith("{\"cardId\":"))
        assertTrue(json.contains("\"state\":\"RELEARNING\""))
        assertTrue(json.contains("\"lastRating\":\"AGAIN\""))
        assertTrue(json.contains("\\\"quoted\\\""))
        assertTrue(json.contains("\\nnewline\\ttab \\u0001 control"))
        // Emoji passes through as UTF-16 text (valid JSON) and survives the round trip.
        assertTrue(json.contains("😀"))
        assertEquals(card, FsrsJson.decodeCardState(json))
    }

    @Test
    fun cardStateRoundTripsNullFieldsAndDefaults() {
        val newCard = CardState.new("ja|犬", t0)
        val json = FsrsJson.encodeCardState(newCard)
        assertTrue(json.contains("\"lastReviewedAtMs\":null"))
        assertTrue(json.contains("\"lastRating\":null"))
        assertTrue(json.contains("\"state\":\"NEW\""))
        assertEquals(newCard, FsrsJson.decodeCardState(json))

        // Missing optional keys fall back to CardState defaults; unknown keys are ignored.
        val decoded = FsrsJson.decodeCardState(
            "{\"cardId\":\"minimal\",\"state\":\"REVIEW\",\"stability\":5.0,\"stabilityFast\":4.0,\"difficulty\":5.0,\"extra\":{\"nested\":[1,2,3]}}",
        )
        assertEquals("minimal", decoded.cardId)
        assertEquals(FsrsState.REVIEW, decoded.state)
        assertEquals(5.0, decoded.stability, 0.0)
        assertEquals(4.0, decoded.stabilityFast, 0.0)
        assertEquals(5.0, decoded.difficulty, 0.0)
        assertEquals(0L, decoded.dueAtMs)
        assertNull(decoded.lastReviewedAtMs)
        assertNull(decoded.lastRating)
        assertEquals(0, decoded.reps)
        assertEquals(0, decoded.lapses)
        assertEquals(0, decoded.learningStep)
        assertEquals(0.0, decoded.scheduledDays, 0.0)
        assertEquals(0L, decoded.createdAtMs)
    }

    @Test
    fun reviewLogRoundTripsFirstReviewAndLaterReview() {
        val scheduler = FsrsScheduler(FsrsSchedulerConfig(enableFuzz = true), FsrsClock.fixed(t0))
        val base = scheduler.newCard("ja|猫")
        val first = scheduler.review(base, Rating.GOOD, t0)
        val firstJson = FsrsJson.encodeReviewLog(first.reviewLog!!)
        assertTrue(firstJson.contains("\"rating\":\"GOOD\""))
        assertTrue(firstJson.contains("\"retrievabilityBefore\":null"))
        assertTrue(firstJson.contains("\"stateBefore\":\"NEW\""))
        assertTrue(firstJson.contains("\"fuzzed\":true"))
        assertEquals(first.reviewLog, FsrsJson.decodeReviewLog(firstJson))

        // Take a later review with a non-null retrievabilityBefore and replay the round trip on a fuzzed card.
        var card = base
        var now = t0
        var lastLog: ReviewLog? = null
        for (rating in listOf(Rating.GOOD, Rating.GOOD, Rating.AGAIN, Rating.GOOD, Rating.EASY)) {
            val info = scheduler.review(card, rating, now)
            card = info.card
            now = card.dueAtMs
            lastLog = info.reviewLog
        }
        val log = lastLog!!
        assertTrue(log.retrievabilityBefore != null)
        val json = FsrsJson.encodeReviewLog(log)
        assertEquals(log, FsrsJson.decodeReviewLog(json))
        assertEquals(log.dueAtMs, FsrsJson.decodeReviewLog(json).dueAtMs)
    }

    @Test
    fun parametersRoundTripIncludingBareArrayAndClippingOption() {
        val defaultJson = FsrsJson.encodeParameters(Parameters.DEFAULT)
        assertTrue(defaultJson.startsWith("{\"weights\":["))
        assertEquals(Parameters.DEFAULT, FsrsJson.decodeParameters(defaultJson))

        val customList = Parameters.DEFAULT_WEIGHTS.toMutableList().also {
            it[2] = 5.0
            it[27] = 0.2
        }
        val custom = Parameters.of(customList)
        assertEquals(custom, FsrsJson.decodeParameters(FsrsJson.encodeParameters(custom)))

        // Bare array form is accepted too.
        val bare = "[${Parameters.DEFAULT_WEIGHTS.joinToString(",")}]"
        assertEquals(Parameters.DEFAULT, FsrsJson.decodeParameters(bare))

        // Out-of-bounds stored vectors fail by default but can be clipped on request.
        val outOfBounds = Parameters.DEFAULT_WEIGHTS.toMutableList().also {
            it[0] = -5.0
            it[4] = 99.0
        }
        val outJson = "{\"weights\":[${outOfBounds.joinToString(",")}]}"
        assertThrowsIllegalArgument { FsrsJson.decodeParameters(outJson) }
        val clipped = FsrsJson.decodeParameters(outJson, clip = true)
        assertEquals(Parameters.of(outOfBounds, clip = true), clipped)
        assertEquals(0.0001, clipped[0], 0.0)
        assertEquals(10.0, clipped[4], 0.0)

        // Malformed parameters payloads.
        assertThrowsIllegalArgument { FsrsJson.decodeParameters("{\"weights\":[1,2,3]}") }
        assertThrowsIllegalArgument { FsrsJson.decodeParameters("{\"other\":[]}") }
        assertThrowsIllegalArgument { FsrsJson.decodeParameters("[1, \"x\"]") }
        assertThrowsIllegalArgument { FsrsJson.decodeParameters("42") }
    }

    @Test
    fun schedulingInfoRoundTripsPreviewAndCompletedReview() {
        val scheduler = FsrsScheduler(FsrsSchedulerConfig(enableFuzz = true), FsrsClock.fixed(t0))
        val base = scheduler.newCard("ja|鳥")
        val preview = scheduler.preview(base, t0).getValue(Rating.GOOD)
        val previewJson = FsrsJson.encodeSchedulingInfo(preview)
        assertTrue(previewJson.contains("\"reviewLog\":null"))
        val decodedPreview = FsrsJson.decodeSchedulingInfo(previewJson)
        assertEquals(preview, decodedPreview)
        assertTrue(decodedPreview.isPreview)

        val review = scheduler.review(base, Rating.GOOD, t0)
        val reviewJson = FsrsJson.encodeSchedulingInfo(review)
        val decodedReview = FsrsJson.decodeSchedulingInfo(reviewJson)
        assertEquals(review, decodedReview)
        assertTrue(!decodedReview.isPreview)
        assertEquals(Rating.GOOD, decodedReview.rating)
    }

    @Test
    fun unicodeEscapesAreDecodedAndControlCharactersEncoded() {
        val escaped = "{\"cardId\":\"ja|\\u732b\\ud83d\\ude00\",\"state\":\"NEW\",\"dueAtMs\":0}"
        val card = FsrsJson.decodeCardState(escaped)
        assertEquals("ja|猫😀", card.cardId)
        assertEquals(FsrsState.NEW, card.state)
        // Escaped quote, backslash and solidus decode correctly.
        val slash = FsrsJson.decodeCardState("{\"cardId\":\"a\\\"b\\\\c\\/d\\b\\f\\r\"}")
        assertEquals("a\"b\\c/d\b\u000C\r", slash.cardId)
        // Encoding then decoding control characters and unicode preserves equality.
        val tricky = CardState.new("tab\there\r\nline\u0000end 日本語", t0)
        assertEquals(tricky, FsrsJson.decodeCardState(FsrsJson.encodeCardState(tricky)))
    }

    @Test
    fun malformedJsonAndWrongTypesAreRejected() {
        val badInputs = listOf(
            "",
            "   ",
            "{",
            "}",
            "{\"cardId\":}",
            "{\"cardId\":\"a\",}",
            "{\"cardId\":\"unterminated}",
            "{\"cardId\":\"a\"} trailing",
            "{\"cardId\":\"a\"} {}",
            "{\"cardId\":01}",
            "{\"cardId\":\"a\",\"stability\":\"high\"}",
            "{\"cardId\":\"a\",\"stability\":NaN}",
            "{\"cardId\":\"a\",\"stability\":Infinity}",
            "{\"cardId\":\"a\",\"stability\":1e999}",
            "{\"cardId\":\"a\",\"state\":\"BOGUS\"}",
            "{\"cardId\":\"a\",\"lastRating\":\"MEH\"}",
            "{\"cardId\":\"a\",\"reps\":true}",
            "{\"cardId\":\"a\",\"reps\":-1}",
            "{\"cardId\":\"a\",\"dueAtMs\":[1]}",
            "{\"cardId\":\"a\",\"stability\":5.0,\"stabilityFast\":4.0,\"difficulty\":5.0,\"lastReviewedAtMs\":\"yesterday\"}",
            "\"just a string\"",
            "[1,2,3]",
            "{\"cardId\":\"a\\q\"}",
            "{\"cardId\":\"a\\u12\"}",
            "{\"cardId\":\"line\nbreak\"}",
        )
        for (bad in badInputs) {
            assertThrowsIllegalArgument { FsrsJson.decodeCardState(bad) }
        }
        assertThrowsIllegalArgument { FsrsJson.decodeReviewLog("{}") } // rating missing
        assertThrowsIllegalArgument { FsrsJson.decodeReviewLog("{\"rating\":\"NOPE\"}") }
        assertThrowsIllegalArgument { FsrsJson.decodeReviewLog("{\"rating\":\"GOOD\",\"elapsedDays\":-1}") }
        assertThrowsIllegalArgument { FsrsJson.decodeSchedulingInfo("{\"reviewLog\":null}") } // card missing
        assertThrowsIllegalArgument { FsrsJson.decodeSchedulingInfo("{\"card\":\"nope\"}") }
        assertThrowsIllegalArgument { FsrsJson.encodeReviewLog(validLog().copy(retrievabilityBefore = Double.NaN)) }
    }

    @Test
    fun decoderAcceptsDeeplyNestedUnknownObjectsWithinLimit() {
        val nested = "[".repeat(40) + "1" + "]".repeat(40)
        val json = "{\"cardId\":\"nested\",\"ignored\":$nested}"
        assertEquals("nested", FsrsJson.decodeCardState(json).cardId)
        // Beyond the depth limit, parsing fails cleanly rather than overflowing the stack.
        val tooDeep = "{\"cardId\":\"deep\",\"ignored\":" + "[".repeat(100) + "1" + "]".repeat(100) + "}"
        assertThrowsIllegalArgument { FsrsJson.decodeCardState(tooDeep) }
    }

    private fun validLog(): ReviewLog = ReviewLog(
        cardId = "x",
        rating = Rating.GOOD,
        reviewedAtMs = t0,
        elapsedDays = 1.0,
        scheduledDays = 2.0,
        stateBefore = FsrsState.REVIEW,
        stateAfter = FsrsState.REVIEW,
        learningStepBefore = 0,
        learningStepAfter = 0,
        stabilityBefore = 5.0,
        stabilityFastBefore = 4.0,
        difficultyBefore = 5.0,
        stabilityAfter = 8.0,
        stabilityFastAfter = 9.0,
        difficultyAfter = 4.9,
        retrievabilityBefore = 0.9,
        fuzzed = false,
    )
}
