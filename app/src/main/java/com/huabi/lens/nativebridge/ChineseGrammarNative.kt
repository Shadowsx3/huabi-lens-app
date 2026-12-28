package com.huabi.lens.nativebridge

import java.io.File

/**
 * JNI bridge to the Rust Chinese grammar matcher in `libhuabi_core`
 * (`rust/huabi-core/src/chinese_grammar.rs`).
 *
 * **Rust is the only Chinese grammar matcher in the app.** There is no
 * Kotlin/JVM regex fallback: if the native library cannot be loaded, every
 * method on this object throws an [IllegalStateException] naming the missing
 * library. [com.huabi.lens.grammar.ChineseGrammarDatabase] keeps the grammar
 * catalog (`all()`, `search()`), normalizes Traditional input to Simplified
 * with OpenCC, and maps the typed rows returned here back to `GrammarPoint`
 * with the exact source anchor.
 *
 * Where the library comes from
 * ----------------------------
 *  - Android APK: `lib/<abi>/libhuabi_core.so`, cross-compiled by
 *    `:app:cargoBuildHuabi<Abi>` and packaged through the generated jniLibs
 *    dir (the same library [HuabiNative] and [FsrsNative] load).
 *  - JVM unit tests: the host dylib built by `:app:cargoBuildHuabiHost`; Gradle
 *    passes its absolute path as the `huabi.core.lib` system property.
 *
 * Native ABI (`rust/huabi-core/src/chinese_grammar.rs`)
 * ----------------------------------------------------
 * * `nativeMatchChineseGrammar(normalizedText: String, max: Int): Array<String>`
 *   One row per accepted match, already ordered (priority descending, anchor
 *   start, anchor end, catalog order) and capped at `max`:
 *   `entryId \t priority \t charStart \t charEnd`.
 *   `charStart`/`charEnd` are UTF-16 (Kotlin `String`) indices into
 *   `normalizedText`, `charEnd` exclusive, so
 *   `normalizedText.substring(charStart, charEnd)` is the exact matched
 *   anchor (already resolved through `anchorGroup`, e.g. 让/叫/使/令 anchors
 *   only the trigger). A blank text or `max <= 0` yields no rows.
 *
 * Rust reads the Java String as raw UTF-16 (`GetStringRegion`), wraps every
 * call in `catch_unwind`, and throws `IllegalStateException` for JNI errors,
 * regex runtime errors or panics; it never aborts the process.
 */
object ChineseGrammarNative {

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
        val loader = ChineseGrammarNative::class.java.classLoader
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

    /** One accepted Chinese grammar match returned by the Rust core. */
    internal data class Match(
        val entryId: String,
        val priority: Int,
        val charStart: Int,
        val charEnd: Int,
    )

    /**
     * Runs the Rust Chinese grammar matcher (all 81 catalog entries, 104
     * rules with their accept predicates, anchor-group resolution, ranking
     * and truncation) in one JNI call on Simplified-normalized [normalizedText].
     * Returns at most [max] typed matches in native order.
     *
     * @throws IllegalStateException when the native library is unavailable or
     *   returns a malformed row or an out-of-range span.
     */
    internal fun matchSentence(normalizedText: String, max: Int): List<Match> {
        requireLoaded()
        if (max <= 0) return emptyList()
        val rows = nativeMatchChineseGrammar(normalizedText, max)
        val out = ArrayList<Match>(rows.size)
        for (row in rows) {
            val parts = row.split('\t', limit = 4)
            if (parts.size != 4) {
                throw IllegalStateException("huabi_core matchChineseGrammar returned malformed row: '$row'")
            }
            val priority = parts[1].toIntOrNull()
                ?: throw IllegalStateException("huabi_core matchChineseGrammar returned bad priority: '$row'")
            val charStart = parts[2].toIntOrNull()
                ?: throw IllegalStateException("huabi_core matchChineseGrammar returned bad charStart: '$row'")
            val charEnd = parts[3].toIntOrNull()
                ?: throw IllegalStateException("huabi_core matchChineseGrammar returned bad charEnd: '$row'")
            if (charStart < 0 || charEnd < charStart || charEnd > normalizedText.length) {
                throw IllegalStateException(
                    "huabi_core matchChineseGrammar returned invalid span $charStart..$charEnd " +
                        "for normalized text of length ${normalizedText.length}",
                )
            }
            out.add(Match(parts[0], priority, charStart, charEnd))
        }
        return out
    }

    private external fun nativeMatchChineseGrammar(text: String, max: Int): Array<String>
}
