package com.huabi.lens.news

/** Decision for one karaoke follow tick. */
enum class FollowDecision {
    /** Highlight is outside the comfortable zone and the learner is hands-on: scroll to it. */
    FOLLOW,

    /** Outside the zone, but the learner scrolled recently: keep the highlight, stay put. */
    STAY_HANDS_OFF,

    /** Highlight is already inside the comfortable reading zone. */
    STAY_IN_ZONE,

    /** No measured highlight or viewport box yet. */
    NO_BOX,
}

/**
 * Sluka-style follow / HANDS_OFF state for read-aloud auto-scroll.
 *
 * Mirrors the reader behavior of Huabi's news reader reference:
 *  - the page is only brought to the highlight when the highlighted sentence
 *    or word is outside the comfortable middle of the viewport;
 *  - a manual scroll wins for [handsOffMs] (5 seconds): the word highlight
 *    keeps updating, but auto-scroll waits;
 *  - play, pause, resume, seek (play from a sentence) or stop call
 *    [onPlaybackControl] / [onReset], handing control back to the follower at
 *    once; otherwise the timeout returns it.
 *
 * Pure state with an injectable clock, so the 5-second window is tested with a
 * fake clock. Coordinates are pixels in any consistent space (the reader uses
 * window coordinates for both the list viewport and sentence boxes).
 */
class KaraokeFollowState(
    private val handsOffMs: Long = HANDS_OFF_MS,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val comfortableTopFraction: Float = COMFORTABLE_TOP_FRACTION,
    private val comfortableBottomFraction: Float = COMFORTABLE_BOTTOM_FRACTION,
    private val centerFraction: Float = CENTER_FRACTION,
) {
    private var handsOffUntil: Long = 0L

    /** The learner dragged or scrolled the list. */
    fun onUserScroll() {
        handsOffUntil = clock() + handsOffMs.coerceAtLeast(0L)
    }

    /** Play, pause, resume or seek: follow again immediately. */
    fun onPlaybackControl() {
        handsOffUntil = 0L
    }

    /** Stop reading: clear hands-off; highlight itself is cleared by the reader. */
    fun onReset() {
        handsOffUntil = 0L
    }

    fun isHandsOff(): Boolean = clock() < handsOffUntil

    fun handsOffRemainingMs(): Long = (handsOffUntil - clock()).coerceAtLeast(0L)

    fun comfortableTop(viewportTop: Float, viewportBottom: Float): Float =
        viewportTop + (viewportBottom - viewportTop) * comfortableTopFraction

    fun comfortableBottom(viewportTop: Float, viewportBottom: Float): Float =
        viewportTop + (viewportBottom - viewportTop) * comfortableBottomFraction

    /**
     * Decide whether the follower should scroll for a highlight whose measured
     * box is `[highlightTop, highlightBottom]` inside the viewport
     * `[viewportTop, viewportBottom]`. Inside the comfortable zone (top
     * [comfortableTopFraction], bottom [comfortableBottomFraction]) counts as
     * inside; equal boundaries are inside. A highlight taller than the zone
     * (a long sentence wrapped over many lines) cannot fit inside it; it
     * counts as inside when its center is in the zone, so the follower never
     * nudges a tall sentence forever.
     */
    fun decide(
        highlightTop: Float,
        highlightBottom: Float,
        viewportTop: Float,
        viewportBottom: Float,
    ): FollowDecision {
        if (highlightBottom <= highlightTop || viewportBottom <= viewportTop) return FollowDecision.NO_BOX
        val zoneTop = comfortableTop(viewportTop, viewportBottom)
        val zoneBottom = comfortableBottom(viewportTop, viewportBottom)
        val highlightHeight = highlightBottom - highlightTop
        val zoneHeight = zoneBottom - zoneTop
        val center = (highlightTop + highlightBottom) / 2f
        val inside = if (highlightHeight >= zoneHeight) {
            center >= zoneTop && center <= zoneBottom
        } else {
            highlightTop >= zoneTop && highlightBottom <= zoneBottom
        }
        if (inside) return FollowDecision.STAY_IN_ZONE
        if (isHandsOff()) return FollowDecision.STAY_HANDS_OFF
        return FollowDecision.FOLLOW
    }

    /**
     * Pixels to scroll the list so the highlight's center sits at
     * [centerFraction] of the viewport height, or null when no scroll should
     * happen (inside the zone, hands-off, or no measured box). Positive values
     * scroll forward (content moves up), matching LazyListState scrollBy /
     * animateScrollBy, so the caller can pass the result straight through.
     */
    fun followScrollDelta(
        highlightTop: Float,
        highlightBottom: Float,
        viewportTop: Float,
        viewportBottom: Float,
    ): Float? {
        return when (decide(highlightTop, highlightBottom, viewportTop, viewportBottom)) {
            FollowDecision.FOLLOW -> {
                val height = viewportBottom - viewportTop
                val highlightCenter = (highlightTop + highlightBottom) / 2f
                val targetCenter = viewportTop + height * centerFraction
                highlightCenter - targetCenter
            }
            else -> null
        }
    }

    companion object {
        /** After a manual scroll the page is left where the learner put it this long. */
        const val HANDS_OFF_MS: Long = 5_000L
        const val COMFORTABLE_TOP_FRACTION: Float = 0.12f
        const val COMFORTABLE_BOTTOM_FRACTION: Float = 0.72f
        const val CENTER_FRACTION: Float = 0.40f
    }
}
