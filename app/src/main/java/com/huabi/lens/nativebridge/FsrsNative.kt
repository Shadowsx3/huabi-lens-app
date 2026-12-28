package com.huabi.lens.nativebridge

import com.huabi.lens.fsrs.CardState
import com.huabi.lens.fsrs.DesiredRetention
import com.huabi.lens.fsrs.FsrsSchedulerConfig
import com.huabi.lens.fsrs.FsrsState
import com.huabi.lens.fsrs.FsrsFuzz
import com.huabi.lens.fsrs.MemoryState
import com.huabi.lens.fsrs.Parameters
import com.huabi.lens.fsrs.Rating
import com.huabi.lens.fsrs.ReviewLog
import com.huabi.lens.fsrs.SchedulingInfo
import java.io.File

/**
 * JNI bridge to the Rust FSRS-7 engine in `libhuabi_core` (`rust/huabi-core/src/fsrs.rs`).
 *
 * **Rust is the only FSRS scheduler in the app.** There is no Kotlin/JVM
 * fallback and no alternate algorithm: if the native library cannot be loaded,
 * every method on this object throws an [IllegalStateException] naming the
 * missing library. The data classes under `com.huabi.lens.fsrs` are plain
 * models; [step] and [preview] adapt them to the native engine and back.
 *
 * Version and sources (retrieved 2026-12-28)
 * ------------------------------------------
 * Finalized FSRS-7, 34-parameter dual-stability model:
 *  - algorithm wiki: https://github.com/open-spaced-repetition/awesome-fsrs/wiki/The-Algorithm
 *  - fsrs-rs `src/model_v7.rs`, `src/inference_v7.rs`, `src/parameter_clipper_v7.rs`
 *    (@ `696e5d591aa001ef56926ee33ba28939fea9d0db`)
 *  - ts-fsrs packages under `packages/fsrs/src/models/fsrs-7/` and the
 *    default scheduler (@ `9f1fdf4675a2413c17c9a573d7d64ba6e08f2c21`)
 *  - srs-benchmark `models/fsrs_v7.py` (@ `57c0b0700c8a63cc7b68ffb9c8270271db8fd021`):
 *    official optimized default weights and L2 prior sigmas.
 *
 * Where the library comes from
 * ----------------------------
 *  - Android APK: `lib/<abi>/libhuabi_core.so`, cross-compiled by
 *    `:app:cargoBuildHuabi<Abi>` and packaged through the generated jniLibs dir.
 *  - JVM unit tests: the host dylib built by `:app:cargoBuildHuabiHost`; Gradle
 *    passes its absolute path as the `huabi.core.lib` system property (the same
 *    property [HuabiNative] uses).
 *
 * Result layout of the native step ABI
 * ------------------------------------
 * `nativeFsrsStep` and each of the four blocks returned by `nativeFsrsPreview`
 * use a 22-slot `DoubleArray` (shared with `fsrs::encode_step_outcome` in Rust):
 *
 * | slot | field |
 * |------|-------|
 * | 0  | `stateAfter` code (0 NEW, 1 LEARNING, 2 REVIEW, 3 RELEARNING) |
 * | 1  | `stabilityAfter` |
 * | 2  | `stabilityFastAfter` |
 * | 3  | `difficultyAfter` |
 * | 4  | `dueAtMs` |
 * | 5  | `lastReviewedAtMs` (NaN when absent) |
 * | 6  | `lastRating` (0 when absent, else 1..4) |
 * | 7  | `reps` |
 * | 8  | `lapses` |
 * | 9  | `learningStepAfter` |
 * | 10 | `scheduledDays` (fractional days) |
 * | 11 | `createdAtMs` |
 * | 12 | `fuzzed` (1.0 / 0.0) |
 * | 13 | `elapsedDays` |
 * | 14 | `retrievabilityBefore` (NaN when absent) |
 * | 15 | `stateBefore` code |
 * | 16 | `learningStepBefore` |
 * | 17 | `stabilityBefore` |
 * | 18 | `stabilityFastBefore` |
 * | 19 | `difficultyBefore` |
 * | 20 | `rating` (1..4) |
 * | 21 | `reviewedAtMs` |
 *
 * Epoch-millisecond values are exact in IEEE-754 doubles. Rust throws
 * `IllegalArgumentException` for invalid arguments (bad card state, NaN,
 * out-of-range weights/retention, malformed arrays) and `IllegalStateException`
 * for panics; no native call can abort the process.
 */
object FsrsNative {

    /** System property holding an absolute path to the host library for JVM tests. */
    const val LIB_PROPERTY: String = "huabi.core.lib"

    private const val LIBRARY_NAME: String = "huabi_core"
    private const val STEP_RESULT_LEN: Int = 22

    /** Default objective-evaluation budget for [optimizeWeights] (matches Rust `OptimizeOptions`). */
    const val DEFAULT_OPTIMIZER_EVALUATIONS: Int = 3000

    private val loadFailure: Throwable? = try {
        loadLibrary()
        null
    } catch (t: Throwable) {
        t
    }

    private fun loadLibrary() {
        val explicit = System.getProperty(LIB_PROPERTY)?.takeIf { it.isNotBlank() }
        if (explicit != null) {
            System.load(hostCopyForThisClassLoader(File(explicit)).absolutePath)
        } else {
            System.loadLibrary(LIBRARY_NAME)
        }
    }

    /**
     * JVM tests run plain JUnit classes and Robolectric sandboxes in separate
     * classloaders inside one worker. A JVM refuses to load the same native
     * library path into a second classloader ("already loaded in another
     * classloader"), so the explicit host build is copied per classloader just
     * like [HuabiNative] does. Production Android uses `System.loadLibrary`.
     */
    private fun hostCopyForThisClassLoader(source: File): File {
        val loader = FsrsNative::class.java.classLoader
        val stem = source.nameWithoutExtension
        val suffix = source.extension.takeIf { it.isNotEmpty() }?.let { ".$it" }.orEmpty()
        val dir = File(System.getProperty("java.io.tmpdir") ?: ".", "huabi-native")
        dir.mkdirs()
        val copy = File(dir, "${stem}_${System.identityHashCode(loader)}$suffix")
        if (!copy.isFile || copy.length() != source.length()) {
            val tmp = File(dir, "${copy.name}.${System.nanoTime()}.tmp")
            source.copyTo(tmp, overwrite = true)
            if (!tmp.renameTo(copy)) {
                tmp.copyTo(copy, overwrite = true)
                tmp.delete()
            }
        }
        copy.deleteOnExit()
        return copy
    }

    /** Throws when the native library failed to load; there is no fallback engine. */
    private fun requireLoaded() {
        loadFailure?.let { cause ->
            throw IllegalStateException(
                "huabi_core native library failed to load; FSRS-7 is implemented only in Rust " +
                    "(no JVM fallback). Android packages it as lib/$LIBRARY_NAME.so via " +
                    ":app:cargoBuildHuabi*; JVM unit tests load the host build through " +
                    "-D$LIB_PROPERTY=/absolute/path/to/lib$LIBRARY_NAME.(dylib|so) " +
                    "(Gradle wires :app:cargoBuildHuabiHost automatically).",
                cause,
            )
        }
    }

    // ------------------------------------------------------------ public API

    /**
     * Identity string of the native engine, e.g.
     * `"FSRS-7 (final, 34 weights, dual-stability); huabi-core 0.1.0"`.
     */
    fun version(): String {
        requireLoaded()
        return nativeFsrsVersion()
    }

    /**
     * Official optimized FSRS-7 parameter set (34 weights, `srs-benchmark`
     * `FSRS7.init_w`). This is the initial parameter set used by the engine
     * and by [optimizeWeights], not a fallback.
     */
    fun defaultWeights(): DoubleArray {
        requireLoaded()
        return nativeFsrsDefaultWeights()
    }

    /**
     * Clamps [weights] to the FSRS-7 bounds and cross-parameter rules
     * (`w0 <= w1 <= w2 <= w3`, `w26 >= max(w25, 0.5)`).
     *
     * @throws IllegalArgumentException when the array does not have exactly
     *   34 finite values.
     */
    fun clipWeights(weights: DoubleArray): DoubleArray {
        requireLoaded()
        return nativeFsrsClipWeights(weights)
    }

    /** True when [weights] has 34 finite values satisfying all FSRS-7 bounds. */
    fun isValidWeights(weights: DoubleArray): Boolean {
        requireLoaded()
        return nativeFsrsValidateWeights(weights)
    }

    /**
     * Initial memory state for the first rating of a new card, with explicit
     * parameters (official defaults by default).
     */
    fun initialMemory(rating: Rating, parameters: Parameters = Parameters.DEFAULT): MemoryState {
        requireLoaded()
        val raw = nativeFsrsInitialMemory(rating.value, parameters.toDoubleArray())
        check(raw.size == 3) { "huabi_core fsrsInitialMemory returned ${raw.size} values (expected 3)" }
        return MemoryState(stability = raw[0], stabilityFast = raw[1], difficulty = raw[2])
    }

    /**
     * Symmetric-state recall prediction `(S, S_f = S, D = 5)` with the official
     * default weights after [elapsedDays] fractional days. Negative elapsed
     * time counts as zero. For a real memory state use
     * `predictRetrievability(memory, elapsedDays, parameters)`.
     *
     * @throws IllegalArgumentException for non-finite arguments.
     */
    fun predictRetrievability(stability: Double, elapsedDays: Double): Double {
        requireLoaded()
        return nativeFsrsPredictRetrievability(stability, elapsedDays)
    }

    /**
     * Full-state recall prediction with explicit slow/fast stability,
     * difficulty and parameters (the FSRS-7 dual-trace forgetting curve).
     */
    fun predictRetrievability(
        stability: Double,
        stabilityFast: Double,
        difficulty: Double,
        elapsedDays: Double,
        parameters: Parameters = Parameters.DEFAULT,
    ): Double {
        requireLoaded()
        return nativeFsrsRetrievability(
            stability,
            stabilityFast,
            difficulty,
            elapsedDays,
            parameters.toDoubleArray(),
        )
    }

    /** Recall prediction for a validated [MemoryState] at [elapsedDays] fractional days. */
    fun predictRetrievability(
        memory: MemoryState,
        elapsedDays: Double,
        parameters: Parameters = Parameters.DEFAULT,
    ): Double = predictRetrievability(
        memory.stability,
        memory.stabilityFast,
        memory.difficulty,
        elapsedDays,
        parameters,
    )

    /**
     * Whole-day interval for a single stability: `floor(fractionalDays)` of
     * the symmetric-state solve at [desiredRetention] (e.g. `0.90`) with the
     * official default weights. Sub-day intervals return `0`; use
     * [nextIntervalDays] or the [MemoryState] overload for fractional days.
     */
    fun nextInterval(stability: Double, desiredRetention: Double = 0.90): Int {
        requireLoaded()
        return nativeFsrsNextInterval(stability, desiredRetention)
    }

    /**
     * Fractional interval in days for a single stability using the symmetric
     * state `(S, S, 5)` at [desiredRetention] in `(0, 1)`.
     */
    fun nextIntervalDays(
        stability: Double,
        desiredRetention: Double = 0.90,
        parameters: Parameters = Parameters.DEFAULT,
    ): Double {
        requireLoaded()
        return nativeFsrsNextIntervalDays(stability, desiredRetention, parameters.toDoubleArray())
    }

    /**
     * Fractional interval in days at which [memory] reaches [desiredRetention]
     * under [parameters].
     */
    fun nextInterval(
        memory: MemoryState,
        desiredRetention: DesiredRetention = DesiredRetention.DEFAULT,
        parameters: Parameters = Parameters.DEFAULT,
    ): Double {
        requireLoaded()
        return nativeFsrsNextIntervalForMemory(
            memory.stability,
            memory.stabilityFast,
            memory.difficulty,
            desiredRetention.value,
            parameters.toDoubleArray(),
        )
    }

    /** Fractional interval for a single stability using symmetric state `(S, S, 5)`. */
    fun nextIntervalForStability(
        stability: Double,
        desiredRetention: DesiredRetention = DesiredRetention.DEFAULT,
        parameters: Parameters = Parameters.DEFAULT,
    ): Double = nextIntervalDays(stability, desiredRetention.value, parameters)

    /**
     * Scales a neutral stability shape to reach [targetRetention] at
     * [intervalDays] (SM-2 migration helper; `fsrs-rs`
     * `scale_memory_state_to_interval`). [targetRetention] must be in `(0, 1)`.
     */
    fun scaleMemoryToInterval(
        intervalDays: Double,
        targetRetention: Double,
        difficulty: Double = 5.0,
        shapeStability: Double = 1.0,
        shapeStabilityFast: Double = 0.8,
        parameters: Parameters = Parameters.DEFAULT,
    ): MemoryState {
        requireLoaded()
        val raw = nativeFsrsScaleMemoryToInterval(
            intervalDays,
            targetRetention,
            difficulty,
            shapeStability,
            shapeStabilityFast,
            parameters.toDoubleArray(),
        )
        check(raw.size == 3) { "huabi_core fsrsScaleMemoryToInterval returned ${raw.size} values (expected 3)" }
        return MemoryState(stability = raw[0], stabilityFast = raw[1], difficulty = raw[2])
    }

    /**
     * Fits FSRS-7 weights to flattened review history in the Rust engine.
     *
     * @param elapsedDays fractional days since the previous review for each
     *   event; the first event of each sequence must be present and its value
     *   is ignored (pass `0.0`).
     * @param ratings FSRS grades `1..=4` for each event.
     * @param sequenceLens number of events per card, concatenated in order;
     *   every length must be positive and the sum must equal the array sizes.
     * @param maxEvaluations positive objective-evaluation budget.
     * @return 34 fitted weights, or `null` when there is not enough history to
     *   optimize (too few trainable events, successes or lapses). The returned
     *   vector can equal [defaultWeights] when no move improved the
     *   regularized objective; insufficient history is never turned into a
     *   weight set.
     * @throws IllegalArgumentException for malformed arrays or a non-positive
     *   [maxEvaluations].
     */
    fun optimizeWeights(
        elapsedDays: DoubleArray,
        ratings: IntArray,
        sequenceLens: IntArray,
        maxEvaluations: Int = DEFAULT_OPTIMIZER_EVALUATIONS,
    ): DoubleArray? {
        requireLoaded()
        return nativeFsrsOptimizeWeights(elapsedDays, ratings, sequenceLens, maxEvaluations)
    }

    /**
     * Convenience overload for in-memory sequences of
     * `(elapsedDays, rating)` pairs. Each inner list is one card's
     * chronological history and must be non-empty.
     */
    fun optimizeWeights(
        sequences: List<List<Pair<Double, Rating>>>,
        maxEvaluations: Int = DEFAULT_OPTIMIZER_EVALUATIONS,
    ): DoubleArray? {
        requireLoaded()
        val elapsed = ArrayList<Double>()
        val ratings = ArrayList<Int>()
        val lens = IntArray(sequences.size)
        sequences.forEachIndexed { index, sequence ->
            require(sequence.isNotEmpty()) { "sequences[$index] must not be empty" }
            lens[index] = sequence.size
            for ((days, rating) in sequence) {
                elapsed.add(days)
                ratings.add(rating.value)
            }
        }
        return optimizeWeights(
            elapsed.toDoubleArray(),
            ratings.toIntArray(),
            lens,
            maxEvaluations,
        )
    }

    /**
     * Convenience overload that fits weights from recorded [ReviewLog]
     * sequences (one inner list per card, chronological, non-empty).
     */
    fun optimizeWeightsFromLogs(
        logSequences: List<List<ReviewLog>>,
        maxEvaluations: Int = DEFAULT_OPTIMIZER_EVALUATIONS,
    ): DoubleArray? {
        requireLoaded()
        val elapsed = ArrayList<Double>()
        val ratings = ArrayList<Int>()
        val lens = IntArray(logSequences.size)
        logSequences.forEachIndexed { index, sequence ->
            require(sequence.isNotEmpty()) { "logSequences[$index] must not be empty" }
            lens[index] = sequence.size
            for (log in sequence) {
                elapsed.add(log.elapsedDays)
                ratings.add(log.rating.value)
            }
        }
        return optimizeWeights(
            elapsed.toDoubleArray(),
            ratings.toIntArray(),
            lens,
            maxEvaluations,
        )
    }

    // ------------------------------------------- typed adapters (model <-> native)

    /**
     * Grades [card] with [rating] at [nowMs] using the native FSRS-7 engine
     * and returns the next card state plus a complete [ReviewLog]. The input
     * card is never mutated. Equivalent to [com.huabi.lens.fsrs.FsrsScheduler.review]
     * but computed exclusively in Rust.
     *
     * [config]'s parameters, desired retention, learning/relearning steps,
     * graduating interval, model-override flag, fuzz flag and maximum interval
     * are forwarded. Custom [FsrsSchedulerConfig.fuzzRanges] are rejected
     * explicitly (the native engine implements the ts-fsrs default bands).
     */
    fun step(
        card: CardState,
        rating: Rating,
        nowMs: Long,
        config: FsrsSchedulerConfig = FsrsSchedulerConfig(),
    ): SchedulingInfo {
        requireLoaded()
        requireDefaultFuzzRanges(config)
        val raw = nativeFsrsStep(
            cardId = card.cardId,
            state = stateCode(card.state),
            stability = card.stability,
            stabilityFast = card.stabilityFast,
            difficulty = card.difficulty,
            dueAtMs = card.dueAtMs,
            lastReviewedAtMs = card.lastReviewedAtMs ?: NO_TIMESTAMP,
            lastRating = card.lastRating?.value ?: 0,
            reps = card.reps,
            lapses = card.lapses,
            learningStep = card.learningStep,
            scheduledDays = card.scheduledDays,
            createdAtMs = card.createdAtMs,
            rating = rating.value,
            nowMs = nowMs,
            weights = config.parameters.toDoubleArray(),
            desiredRetention = config.desiredRetention.value,
            learningStepsMinutes = config.learningSteps.map { it.minutes }.toDoubleArray(),
            relearningStepsMinutes = config.relearningSteps.map { it.minutes }.toDoubleArray(),
            graduatingIntervalDays = config.graduatingIntervalDays,
            allowModelOverride = config.allowModelOverride,
            enableFuzz = config.enableFuzz,
            maximumIntervalDays = config.maximumIntervalDays,
        )
        check(raw.size == STEP_RESULT_LEN) {
            "huabi_core fsrsStep returned ${raw.size} values (expected $STEP_RESULT_LEN)"
        }
        val nextCard = cardFromResult(raw, 0, card)
        val fuzzed = raw[12] != 0.0
        val retrievabilityBefore = raw[14].let { if (it.isNaN()) null else it }
        val log = ReviewLog(
            cardId = card.cardId,
            rating = rating,
            reviewedAtMs = raw[21].toLong(),
            elapsedDays = raw[13],
            scheduledDays = nextCard.scheduledDays,
            stateBefore = stateFromCode(raw[15].toInt()),
            stateAfter = nextCard.state,
            learningStepBefore = raw[16].toInt(),
            learningStepAfter = nextCard.learningStep,
            stabilityBefore = raw[17],
            stabilityFastBefore = raw[18],
            difficultyBefore = raw[19],
            stabilityAfter = nextCard.stability,
            stabilityFastAfter = nextCard.stabilityFast,
            difficultyAfter = nextCard.difficulty,
            retrievabilityBefore = retrievabilityBefore,
            fuzzed = fuzzed,
        )
        return SchedulingInfo(card = nextCard, reviewLog = log, fuzzed = fuzzed)
    }

    /**
     * Previews all four grades (Again, Hard, Good, Easy) at [nowMs] in one
     * native call. Each entry equals the [step] result for that grade, but
     * carries `reviewLog == null`.
     */
    fun preview(
        card: CardState,
        nowMs: Long,
        config: FsrsSchedulerConfig = FsrsSchedulerConfig(),
    ): Map<Rating, SchedulingInfo> {
        requireLoaded()
        requireDefaultFuzzRanges(config)
        val raw = nativeFsrsPreview(
            cardId = card.cardId,
            state = stateCode(card.state),
            stability = card.stability,
            stabilityFast = card.stabilityFast,
            difficulty = card.difficulty,
            dueAtMs = card.dueAtMs,
            lastReviewedAtMs = card.lastReviewedAtMs ?: NO_TIMESTAMP,
            lastRating = card.lastRating?.value ?: 0,
            reps = card.reps,
            lapses = card.lapses,
            learningStep = card.learningStep,
            scheduledDays = card.scheduledDays,
            createdAtMs = card.createdAtMs,
            nowMs = nowMs,
            weights = config.parameters.toDoubleArray(),
            desiredRetention = config.desiredRetention.value,
            learningStepsMinutes = config.learningSteps.map { it.minutes }.toDoubleArray(),
            relearningStepsMinutes = config.relearningSteps.map { it.minutes }.toDoubleArray(),
            graduatingIntervalDays = config.graduatingIntervalDays,
            allowModelOverride = config.allowModelOverride,
            enableFuzz = config.enableFuzz,
            maximumIntervalDays = config.maximumIntervalDays,
        )
        check(raw.size == 4 * STEP_RESULT_LEN) {
            "huabi_core fsrsPreview returned ${raw.size} values (expected ${4 * STEP_RESULT_LEN})"
        }
        val result = LinkedHashMap<Rating, SchedulingInfo>(Rating.entries.size)
        for (rating in Rating.entries) {
            val offset = (rating.value - 1) * STEP_RESULT_LEN
            val nextCard = cardFromResult(raw, offset, card)
            result[rating] = SchedulingInfo(
                card = nextCard,
                reviewLog = null,
                fuzzed = raw[offset + 12] != 0.0,
            )
        }
        return result
    }

    // ------------------------------------------------------------- internals

    private const val NO_TIMESTAMP: Long = -1L

    private fun requireDefaultFuzzRanges(config: FsrsSchedulerConfig) {
        require(config.fuzzRanges == FsrsFuzz.DEFAULT_RANGES) {
            "FsrsNative uses the fixed ts-fsrs default fuzz ranges; custom fuzzRanges are not supported by the native engine"
        }
    }

    private fun stateCode(state: FsrsState): Int = when (state) {
        FsrsState.NEW -> 0
        FsrsState.LEARNING -> 1
        FsrsState.REVIEW -> 2
        FsrsState.RELEARNING -> 3
    }

    private fun stateFromCode(code: Int): FsrsState = when (code) {
        0 -> FsrsState.NEW
        1 -> FsrsState.LEARNING
        2 -> FsrsState.REVIEW
        3 -> FsrsState.RELEARNING
        else -> throw IllegalStateException("huabi_core fsrs returned unknown state code $code")
    }

    /** Decodes one 22-slot result block into a [CardState] based on [base]. */
    private fun cardFromResult(raw: DoubleArray, offset: Int, base: CardState): CardState {
        val lastReviewedRaw = raw[offset + 5]
        val lastRatingRaw = raw[offset + 6].toInt()
        return base.copy(
            state = stateFromCode(raw[offset].toInt()),
            stability = raw[offset + 1],
            stabilityFast = raw[offset + 2],
            difficulty = raw[offset + 3],
            dueAtMs = raw[offset + 4].toLong(),
            lastReviewedAtMs = if (lastReviewedRaw.isNaN()) null else lastReviewedRaw.toLong(),
            lastRating = if (lastRatingRaw == 0) null else Rating.requireFromValue(lastRatingRaw),
            reps = raw[offset + 7].toInt(),
            lapses = raw[offset + 8].toInt(),
            learningStep = raw[offset + 9].toInt(),
            scheduledDays = raw[offset + 10],
            createdAtMs = raw[offset + 11].toLong(),
        )
    }

    // ---------------------------------------------------- native declarations
    // Symbol names are resolved by the JVM from this exact package/class/object
    // name: Java_com_huabi_lens_nativebridge_FsrsNative_<method>.

    private external fun nativeFsrsVersion(): String

    private external fun nativeFsrsDefaultWeights(): DoubleArray

    private external fun nativeFsrsClipWeights(weights: DoubleArray): DoubleArray

    private external fun nativeFsrsValidateWeights(weights: DoubleArray): Boolean

    private external fun nativeFsrsInitialMemory(rating: Int, weights: DoubleArray): DoubleArray

    private external fun nativeFsrsPredictRetrievability(stability: Double, elapsedDays: Double): Double

    private external fun nativeFsrsRetrievability(
        stability: Double,
        stabilityFast: Double,
        difficulty: Double,
        elapsedDays: Double,
        weights: DoubleArray,
    ): Double

    private external fun nativeFsrsNextInterval(stability: Double, desiredRetention: Double): Int

    private external fun nativeFsrsNextIntervalDays(
        stability: Double,
        desiredRetention: Double,
        weights: DoubleArray,
    ): Double

    private external fun nativeFsrsNextIntervalForMemory(
        stability: Double,
        stabilityFast: Double,
        difficulty: Double,
        desiredRetention: Double,
        weights: DoubleArray,
    ): Double

    private external fun nativeFsrsScaleMemoryToInterval(
        intervalDays: Double,
        targetRetention: Double,
        difficulty: Double,
        shapeStability: Double,
        shapeStabilityFast: Double,
        weights: DoubleArray,
    ): DoubleArray

    private external fun nativeFsrsStep(
        cardId: String,
        state: Int,
        stability: Double,
        stabilityFast: Double,
        difficulty: Double,
        dueAtMs: Long,
        lastReviewedAtMs: Long,
        lastRating: Int,
        reps: Int,
        lapses: Int,
        learningStep: Int,
        scheduledDays: Double,
        createdAtMs: Long,
        rating: Int,
        nowMs: Long,
        weights: DoubleArray,
        desiredRetention: Double,
        learningStepsMinutes: DoubleArray,
        relearningStepsMinutes: DoubleArray,
        graduatingIntervalDays: Double,
        allowModelOverride: Boolean,
        enableFuzz: Boolean,
        maximumIntervalDays: Double,
    ): DoubleArray

    private external fun nativeFsrsPreview(
        cardId: String,
        state: Int,
        stability: Double,
        stabilityFast: Double,
        difficulty: Double,
        dueAtMs: Long,
        lastReviewedAtMs: Long,
        lastRating: Int,
        reps: Int,
        lapses: Int,
        learningStep: Int,
        scheduledDays: Double,
        createdAtMs: Long,
        nowMs: Long,
        weights: DoubleArray,
        desiredRetention: Double,
        learningStepsMinutes: DoubleArray,
        relearningStepsMinutes: DoubleArray,
        graduatingIntervalDays: Double,
        allowModelOverride: Boolean,
        enableFuzz: Boolean,
        maximumIntervalDays: Double,
    ): DoubleArray

    private external fun nativeFsrsOptimizeWeights(
        elapsedDays: DoubleArray,
        ratings: IntArray,
        sequenceLens: IntArray,
        maxEvaluations: Int,
    ): DoubleArray?
}
