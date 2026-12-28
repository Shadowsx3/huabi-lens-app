package com.huabi.lens.nativebridge

import java.io.File

/**
 * JNI bridge to the Rust Thai grammar matcher in `libhuabi_core`
 * (`rust/huabi-core/src/thai_grammar.rs`).
 *
 * **Rust is the only Thai tokenizer/grammar matcher in the app.** There is no
 * Kotlin/JVM fallback: if the native library cannot be loaded, every method on
 * this object throws an [IllegalStateException] naming the missing library.
 * [com.huabi.lens.grammar.ThaiGrammarDatabase] keeps the grammar guide data
 * and maps the typed rows returned here back to `GrammarPoint` /
 * `ThaiGrammarMatch`.
 *
 * Where the library comes from
 * ----------------------------
 *  - Android APK: `lib/<abi>/libhuabi_core.so`, cross-compiled by
 *    `:app:cargoBuildHuabi<Abi>` and packaged through the generated jniLibs
 *    dir (the same library [HuabiNative] and [FsrsNative] load).
 *  - JVM unit tests: the host dylib built by `:app:cargoBuildHuabiHost`; Gradle
 *    passes its absolute path as the `huabi.core.lib` system property.
 *
 * Native ABI (`rust/huabi-core/src/thai_grammar.rs`)
 * -------------------------------------------------
 * * `nativeMatchThaiGrammar(text, max): Array<String>`
 *   One row per accepted match, already ordered (priority descending, then
 *   start token, end token, catalog order) and capped at `max`:
 *   `entryId \t priority \t startToken \t endToken \t charStart \t charEnd`.
 *   `charStart`/`charEnd` are UTF-16 (Kotlin `String`) indices into the
 *   original text, so `text.substring(charStart, charEnd)` is the exact
 *   matched anchor, including for multi-line text (each physical line is
 *   analyzed independently; offsets stay global).
 * * `nativeThaiGrammarTokenize(text): Array<String>`
 *   Diagnostic tokenizer export backing
 *   [com.huabi.lens.grammar.ThaiGrammarLexicon.tokenize]:
 *   `kind \t start \t end \t surface` with `kind` code
 *   `0=WORD, 1=CLUSTER, 2=NUMBER, 3=PUNCT, 4=OTHER`.
 *
 * Rust reads the Java String as raw UTF-16 (`GetStringRegion`), wraps every
 * call in `catch_unwind`, and throws `IllegalStateException` for JNI errors or
 * panics; it never aborts the process.
 */
object ThaiGrammarNative {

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
     * classloader"), so the host build is loaded through a per-classloader
     * copy, exactly like [HuabiNative]. Production Android uses
     * `System.loadLibrary` and never takes this path.
     */
    private fun hostCopyForThisClassLoader(source: File): File {
        val loader = ThaiGrammarNative::class.java.classLoader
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

    /** One accepted Thai grammar match returned by the Rust core. */
    internal data class Match(
        val entryId: String,
        val priority: Int,
        val startToken: Int,
        val endToken: Int,
        val charStart: Int,
        val charEnd: Int,
    )

    /** One token returned by the Rust tokenizer. */
    internal data class Token(
        val surface: String,
        val start: Int,
        val end: Int,
        val kindCode: Int,
    )

    /**
     * Runs the full Rust Thai pipeline (line isolation, TCC boundaries,
     * lexicon tokenization, 70 rule entries with their validators, ranking and
     * truncation) in one JNI call. Returns at most [max] typed matches.
     *
     * @throws IllegalStateException when the native library is unavailable or
     *   returns a malformed row.
     */
    internal fun matchSentence(text: String, max: Int): List<Match> {
        requireLoaded()
        if (max <= 0) return emptyList()
        val rows = nativeMatchThaiGrammar(text, max)
        val out = ArrayList<Match>(rows.size)
        for (row in rows) {
            val parts = row.split('\t', limit = 6)
            if (parts.size != 6) {
                throw IllegalStateException("huabi_core matchThaiGrammar returned malformed row: '$row'")
            }
            val priority = parts[1].toIntOrNull()
                ?: throw IllegalStateException("huabi_core matchThaiGrammar returned bad priority: '$row'")
            val startToken = parts[2].toIntOrNull()
                ?: throw IllegalStateException("huabi_core matchThaiGrammar returned bad startToken: '$row'")
            val endToken = parts[3].toIntOrNull()
                ?: throw IllegalStateException("huabi_core matchThaiGrammar returned bad endToken: '$row'")
            val charStart = parts[4].toIntOrNull()
                ?: throw IllegalStateException("huabi_core matchThaiGrammar returned bad charStart: '$row'")
            val charEnd = parts[5].toIntOrNull()
                ?: throw IllegalStateException("huabi_core matchThaiGrammar returned bad charEnd: '$row'")
            out.add(Match(parts[0], priority, startToken, endToken, charStart, charEnd))
        }
        return out
    }

    /**
     * Tokenizes [text] with the Rust lexicon/TCC tokenizer. Backs
     * [com.huabi.lens.grammar.ThaiGrammarLexicon.tokenize].
     */
    internal fun tokenize(text: String): List<Token> {
        requireLoaded()
        if (text.isEmpty()) return emptyList()
        val rows = nativeThaiGrammarTokenize(text)
        val out = ArrayList<Token>(rows.size)
        for (row in rows) {
            val parts = row.split('\t', limit = 4)
            if (parts.size != 4) {
                throw IllegalStateException("huabi_core thaiGrammarTokenize returned malformed row: '$row'")
            }
            val kind = parts[0].toIntOrNull()
                ?: throw IllegalStateException("huabi_core thaiGrammarTokenize returned bad kind: '$row'")
            val start = parts[1].toIntOrNull()
                ?: throw IllegalStateException("huabi_core thaiGrammarTokenize returned bad start: '$row'")
            val end = parts[2].toIntOrNull()
                ?: throw IllegalStateException("huabi_core thaiGrammarTokenize returned bad end: '$row'")
            if (start < 0 || end < start || end > text.length) {
                throw IllegalStateException(
                    "huabi_core thaiGrammarTokenize returned invalid span $start..$end " +
                        "for text of length ${text.length}",
                )
            }
            // Offsets are authoritative and every token is a verbatim substring
            // of the input, so slice the original text directly (this also keeps
            // lone UTF-16 surrogate halves in non-BMP symbols byte-identical to
            // Kotlin's String.substring, instead of the U+FFFD the Rust String
            // diagnostic field carries for them).
            val surface = text.substring(start, end)
            val nativeSurface = parts[3]
            if (nativeSurface != surface && '\uFFFD' !in nativeSurface) {
                throw IllegalStateException(
                    "huabi_core thaiGrammarTokenize surface mismatch at $start..$end: '$nativeSurface'",
                )
            }
            out.add(Token(surface = surface, start = start, end = end, kindCode = kind))
        }
        return out
    }

    private external fun nativeMatchThaiGrammar(text: String, max: Int): Array<String>

    private external fun nativeThaiGrammarTokenize(text: String): Array<String>
}
