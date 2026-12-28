package com.huabi.lens.nativebridge

import java.io.File

/**
 * JNI bridge to the Rust `huabi_core` native library (crate `rust/huabi-core`).
 *
 * The library is the only implementation of [com.huabi.lens.grammar.GrammarDatabase.matchSentence]:
 * there is no Kotlin regex fallback. If loading fails, every call throws an
 * [IllegalStateException] that names the missing library.
 *
 * Where the library comes from:
 *  - Android APK: `lib/<abi>/libhuabi_core.so`, cross-compiled by
 *    `:app:cargoBuildHuabi<Abi>` and packaged through the generated jniLibs dir.
 *  - JVM unit tests: the host dylib built by `:app:cargoBuildHuabiHost`; Gradle
 *    passes its absolute path as the `huabi.core.lib` system property. Running
 *    tests from an IDE without Gradle works when the same property (or
 *    `java.library.path`) points at `rust/huabi-core/target/release`.
 */
object HuabiNative {

    /** System property holding an absolute path to the host library for JVM tests. */
    const val LIB_PROPERTY: String = "huabi.core.lib"

    private const val LIBRARY_NAME: String = "huabi_core"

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
     * classloader"), which broke the Korean grammar/romanization tests only
     * when the full suite ran together. Loading a per-classloader copy of the
     * host build sidesteps that restriction; production Android uses
     * System.loadLibrary and never takes this path.
     */
    private fun hostCopyForThisClassLoader(source: File): File {
        val loader = HuabiNative::class.java.classLoader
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

    private fun requireLoaded() {
        loadFailure?.let { cause ->
            throw IllegalStateException(
                "huabi_core native library failed to load. Android packages it as lib/$LIBRARY_NAME.so " +
                    "via :app:cargoBuildHuabi*; JVM unit tests load the host build through " +
                    "-D$LIB_PROPERTY=/absolute/path/to/lib$LIBRARY_NAME.(dylib|so) " +
                    "(Gradle wires :app:cargoBuildHuabiHost automatically).",
                cause,
            )
        }
    }

    /**
     * Compiles and caches one full matcher set (all grammar points and their
     * variant regexes) and returns its positive handle. The handle stays valid
     * until [releaseMatcher] or eviction of the oldest handle beyond the
     * native table bound.
     *
     * @param patterns Java/Kotlin regex source for each variant, in matcher order.
     * @param sources original pattern text per variant (validators inspect it).
     * @param variantMatcher index into the matcher metadata per variant.
     * @param variantLiteral literal-character count per variant (ranking key).
     * @param matcherIds grammar-point id per matcher (selects the context validator).
     * @param matcherPatternLen `GrammarPoint.pattern.length` per matcher.
     * @param matcherLevelRank `levelRank(level)` per matcher.
     * @param matcherSkip true for matchers made only of bare particles.
     * @throws IllegalStateException when the library is missing, a pattern is
     *   rejected, or metadata lengths disagree.
     */
    fun createMatcher(
        patterns: Array<String>,
        sources: Array<String>,
        variantMatcher: IntArray,
        variantLiteral: IntArray,
        matcherIds: Array<String>,
        matcherPatternLen: IntArray,
        matcherLevelRank: IntArray,
        matcherSkip: BooleanArray,
    ): Long {
        requireLoaded()
        val handle = nativeCreateMatcher(
            patterns,
            sources,
            variantMatcher,
            variantLiteral,
            matcherIds,
            matcherPatternLen,
            matcherLevelRank,
            matcherSkip,
        )
        check(handle > 0L) { "huabi_core returned an invalid matcher handle ($handle)" }
        return handle
    }

    /**
     * Scans [sentence] with the compiled matcher set and returns the accepted
     * matcher indices in specificity order (at most [max] entries, non-overlapping,
     * duplicates impossible because each matcher contributes one hit).
     */
    fun matchSentence(handle: Long, sentence: String, max: Int): IntArray {
        requireLoaded()
        return nativeMatchSentence(handle, sentence, max)
    }

    /** Releases a handle created by [createMatcher]. Returns true when it existed. */
    fun releaseMatcher(handle: Long): Boolean {
        requireLoaded()
        return nativeReleaseMatcher(handle)
    }

    /**
     * Korean pronunciation hint (Revised Romanization, "as it is said") from
     * the Rust core. Callers pass NFC text; non-Hangul characters pass through.
     */
    fun romanizeKorean(text: String): String {
        requireLoaded()
        return nativeRomanizeKorean(text)
    }

    /**
     * Ordered dictionary-form candidates for a Korean surface or lemma
     * (formal/polite endings, contractions, noun + particle forms).
     */
    fun koreanLookupCandidates(word: String): List<String> {
        requireLoaded()
        return nativeKoreanLookupCandidates(word).toList()
    }

    /**
     * End offsets (exclusive, UTF-16 string indices) of sentences that ended
     * at terminal punctuation, from the Rust sentence-boundary engine
     * (`rust/huabi-core/src/sentence.rs`). Trailing unterminated text is not
     * included. Backs [com.huabi.lens.language.SentenceBoundaries.ends].
     */
    fun sentenceEnds(
        text: String,
        start: Int,
        end: Int,
        breakOnNewline: Boolean,
        ellipsisAsBoundary: Boolean,
    ): IntArray {
        requireLoaded()
        return nativeSentenceEnds(text, start, end, breakOnNewline, ellipsisAsBoundary)
    }

    /**
     * Trimmed sentence ranges from the native Rust sentence engine as flat
     * `[start, end, ...]` pairs (end-exclusive UTF-16 indices). Backs
     * [com.huabi.lens.language.SentenceBoundaries.ranges].
     */
    fun sentenceRanges(
        text: String,
        start: Int,
        end: Int,
        breakOnNewline: Boolean,
        ellipsisAsBoundary: Boolean,
    ): IntArray {
        requireLoaded()
        return nativeSentenceRanges(text, start, end, breakOnNewline, ellipsisAsBoundary)
    }

    /**
     * Trimmed sentence slices from the native Rust sentence engine as flat
     * `[start, end, ...]` pairs (end-exclusive UTF-16 indices). Backs
     * [com.huabi.lens.language.JapaneseSentenceSplitter.split].
     */
    fun sentenceSlices(text: String): IntArray {
        requireLoaded()
        return nativeSentenceSlices(text)
    }

    /** Version/architecture string of the loaded native core, e.g. `0.1.0/aarch64`. */
    fun coreVersion(): String {
        requireLoaded()
        return nativeCoreVersion()
    }

    private external fun nativeCreateMatcher(
        patterns: Array<String>,
        sources: Array<String>,
        variantMatcher: IntArray,
        variantLiteral: IntArray,
        matcherIds: Array<String>,
        matcherPatternLen: IntArray,
        matcherLevelRank: IntArray,
        matcherSkip: BooleanArray,
    ): Long

    private external fun nativeMatchSentence(handle: Long, sentence: String, max: Int): IntArray

    private external fun nativeReleaseMatcher(handle: Long): Boolean

    private external fun nativeRomanizeKorean(text: String): String

    private external fun nativeKoreanLookupCandidates(word: String): Array<String>

    private external fun nativeSentenceEnds(
        text: String,
        start: Int,
        end: Int,
        breakOnNewline: Boolean,
        ellipsisAsBoundary: Boolean,
    ): IntArray

    private external fun nativeSentenceRanges(
        text: String,
        start: Int,
        end: Int,
        breakOnNewline: Boolean,
        ellipsisAsBoundary: Boolean,
    ): IntArray

    private external fun nativeSentenceSlices(text: String): IntArray

    private external fun nativeCoreVersion(): String
}
