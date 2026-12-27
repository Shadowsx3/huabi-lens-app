package com.huabi.lens.emulator

/**
 * Minimal parser and rewriter for PlayStation `.cue` sheets.
 *
 * A cue sheet is a small text file listing the data/audio tracks of a disc,
 * one `FILE "name.bin" BINARY` line per track file followed by `TRACK` and
 * `INDEX` lines. The emulator library copies the referenced track files into
 * its own directory under generated names, so each `FILE` path has to be
 * rewritten while every other line is kept byte-for-byte as it was.
 */
object Ps1CueSheet {

    /** One `FILE` directive: the raw path as written in the sheet. */
    data class FileRef(val rawPath: String) {
        /** The track file's base name, accepting Windows or POSIX separators. */
        val baseName: String get() = baseNameOf(rawPath)
    }

    private val FILE_LINE = Regex(
        """(?im)^(\s*FILE\s+)(?:"([^"]+)"|(\S+))(\s+\S+.*)?$""",
    )

    private const val MAX_CUE_BYTES = 256 * 1024

    /** Largest cue text accepted; real sheets are a few kilobytes. */
    fun maxCueBytes(): Int = MAX_CUE_BYTES

    /** Every `FILE` reference in sheet order, duplicates included. */
    fun references(text: String): List<FileRef> =
        FILE_LINE.findAll(text).map { match ->
            val raw = match.groupValues[2].ifEmpty { match.groupValues[3] }
            FileRef(raw)
        }.toList()

    /**
     * Rewrites each `FILE` directive using [newName], which receives the raw
     * path and its zero-based order among all `FILE` lines. Quoting is
     * normalised to double quotes; `FILE`, `TRACK`, `INDEX`, `PREGAP` and every
     * other line keep their original text and line endings.
     */
    fun rewrite(text: String, newName: (rawPath: String, index: Int) -> String): String {
        var index = 0
        return FILE_LINE.replace(text) { match ->
            val raw = match.groupValues[2].ifEmpty { match.groupValues[3] }
            val prefix = match.groupValues[1]
            val suffix = match.groupValues[4]
            val renamed = newName(raw, index)
            index++
            "$prefix\"$renamed\"$suffix"
        }
    }

    /** The base name of a cue path, stripping either slash style. */
    fun baseNameOf(path: String): String {
        val trimmed = path.trim()
        val slash = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
        return trimmed.substring(slash + 1)
    }

    /** File extension of a track file, lower-case, or "bin" when none. */
    fun extensionOf(path: String): String {
        val base = baseNameOf(path)
        val dot = base.lastIndexOf('.')
        if (dot <= 0 || dot == base.length - 1) return "bin"
        val ext = base.substring(dot + 1).lowercase()
        return if (ext.matches(Regex("[a-z0-9]{1,5}"))) ext else "bin"
    }
}
