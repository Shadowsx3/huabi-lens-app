package com.huabi.lens.fsrs

/**
 * Deterministic clock injection point for the scheduler.
 *
 * Every scheduling function also accepts an explicit `nowMs` parameter that
 * overrides the clock, so production code can inject [System] while tests and
 * callers can inject [fixed] or a [MutableFsrsClock] and advance it manually.
 */
fun interface FsrsClock {
    /** Current instant in epoch milliseconds. */
    fun nowMs(): Long

    companion object {
        /** Wall-clock epoch milliseconds (`System.currentTimeMillis()`). */
        val System: FsrsClock = FsrsClock { java.lang.System.currentTimeMillis() }

        /** A clock frozen at [nowMs]. */
        fun fixed(nowMs: Long): FsrsClock = FsrsClock { nowMs }
    }
}

/**
 * Manually advanced clock for tests, simulations, and replaying review history.
 * Not thread-safe; create one per test or simulation.
 */
class MutableFsrsClock(startMs: Long) : FsrsClock {
    var currentMs: Long = startMs
        private set

    override fun nowMs(): Long = currentMs

    /** Sets the clock to [ms]. */
    fun setTo(ms: Long) {
        currentMs = ms
    }

    /** Advances the clock by [deltaMs] (must be >= 0). */
    fun advanceBy(deltaMs: Long) {
        require(deltaMs >= 0L) { "deltaMs must be >= 0; got $deltaMs" }
        currentMs += deltaMs
    }

    /** Advances the clock by [deltaDays] fractional days, rounded down to whole milliseconds. */
    fun advanceByDays(deltaDays: Double) {
        require(deltaDays.isFinite() && deltaDays >= 0.0) { "deltaDays must be finite and >= 0; got $deltaDays" }
        currentMs += kotlin.math.floor(deltaDays * FsrsTime.DAY_MS.toDouble()).toLong()
    }
}
