package com.huabi.lens.emulator

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Outcome of inspecting or extracting the main application content of a 3DS `.cia` file.
 *
 * [Ready.contentOffset] is the absolute byte offset of the selected content inside the
 * source CIA and [Ready.contentSize] is its TMD chunk-record size (the number of bytes
 * that must be copied for the core).
 */
sealed interface CiaExtractResult {
    data class Ready(
        val contentIndex: Int,
        val contentOffset: Long,
        val contentSize: Long,
    ) : CiaExtractResult

    /** Content exists but is encrypted (or is not a plain NCCH image); no keys are handled here. */
    data class NeedsDecryption(
        val contentIndex: Int,
        val contentSize: Long,
    ) : CiaExtractResult

    data class Invalid(val reason: String) : CiaExtractResult
}

/**
 * Pure-JVM importer for decrypted Nintendo 3DS CTR Importable Archives (`.cia`).
 *
 * The Azahar libretro core loads NCCH images (`.cxi`, `.3ds`, `.cci`), not `.cia`
 * containers. The app keeps the user's original `.cia` untouched and uses this converter
 * to copy the plain main application content (content index 0) into a cached `.cxi` file.
 * No Android APIs and no native code are used, so the logic is unit-testable on the JVM.
 *
 * Layout notes (all multi-byte CIA fields are little-endian; TMD fields are big-endian):
 *  - CIA header (`<IHHIIIIQ` at 0x00): archive header size, type, version, certificate
 *    chain size, ticket size, TMD size, meta size, content size. The content index bitmap
 *    occupies `[0x20, archiveHeaderSize)`.
 *  - Section offsets are 0x40-aligned in order: certificate chain, ticket, TMD, content,
 *    metadata.
 *  - TMD signature type (u32 BE) selects how many bytes to skip after the 4-byte type
 *    before the TMD body: 0x00010000 -> 0x200+0x3C, 0x00010001 -> 0x100+0x3C,
 *    0x00010002 -> 0x3C+0x40, 0x00010003 -> 0x200+0x3C, 0x00010004 -> 0x100+0x3C,
 *    0x00010005 -> 0x3C+0x40. The TMD body is 0xC4 bytes (content count u16 BE at
 *    body+0x9E), followed by 0x900 bytes of content info and then `contentCount` 48-byte
 *    chunk records (id u32, index u16, type/flags u16, size u64, hash 32 bytes).
 *  - Content index bits are MSB-first per byte. Active chunk records occupy content bytes
 *    sequentially in TMD record order starting at `contentOffset`.
 *
 * Encryption: no Nintendo keys or decryption routines are implemented. Encrypted CIAs must
 * be decrypted beforehand by the user (for example with GodMode9 on a 3DS the user owns).
 * The TMD "encrypted" flag bit is not trusted on its own because some tools leave it set
 * on decrypted content; instead the converter checks for the `NCCH` magic at content
 * offset +0x100 and then the NCCH NoCrypto flag (bit 0x04 of the byte at +0x18F). Content
 * without the magic, or with NoCrypto clear, returns [CiaExtractResult.NeedsDecryption].
 *
 * Portions of the container/header logic are based on pyctr's CIA layout (MIT) and the
 * NCCH extraction approach in klark231/MH4U-Android `extract_ncch.py` (GPL-3.0). This
 * project is GPL-3.0 as well.
 */
object RetroCiaConverter {

    private const val CIA_HEADER_SIZE = 0x20
    private const val CONTENT_INDEX_OFFSET = 0x20
    private const val SECTION_ALIGNMENT = 0x40L
    private const val TMD_SIG_TYPE_SIZE = 4L
    private const val TMD_FIXED_HEADER_SIZE = 0xC4L
    private const val TMD_CONTENT_INFO_SIZE = 0x900L
    private const val TMD_CONTENT_COUNT_OFFSET = 0x9EL
    private const val TMD_CHUNK_RECORD_SIZE = 48
    private const val NCCH_MAGIC_OFFSET = 0x100L
    private const val NCCH_NO_CRYPTO_FLAG_OFFSET = 0x18FL
    private const val NCCH_NO_CRYPTO_FLAG = 0x04
    private const val NCCH_MIN_HEADER_SIZE = 0x190L

    /** 65,536 possible u16 content indices need at most 8,192 bitmap bytes. */
    private const val MAX_CONTENT_INDEX_BYTES = 8192
    private const val COPY_BUFFER_SIZE = 64 * 1024

    private val NCCH_MAGIC = byteArrayOf(0x4E, 0x43, 0x43, 0x48) // "NCCH"

    /**
     * Reads the CIA header/TMD and classifies the main application content (index 0).
     *
     * Never throws for malformed files: truncation, bad offsets, unsupported signatures
     * and invalid chunk tables produce [CiaExtractResult.Invalid] with a short reason.
     */
    fun inspect(file: File): CiaExtractResult {
        if (!file.isFile) return CiaExtractResult.Invalid("CIA file not found: ${file.path}")
        return try {
            RandomAccessFile(file, "r").use { raf -> inspectOpen(raf) }
        } catch (e: CiaFormatException) {
            CiaExtractResult.Invalid(e.message ?: "Malformed CIA file")
        } catch (e: IOException) {
            CiaExtractResult.Invalid("Could not read CIA file: ${e.message ?: "I/O error"}")
        } catch (e: SecurityException) {
            CiaExtractResult.Invalid("Could not read CIA file: ${e.message ?: "permission denied"}")
        } catch (e: Exception) {
            CiaExtractResult.Invalid("Malformed CIA file: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * Copies the selected plain NCCH content to [outFile] atomically (temporary
     * `outFile.path + ".tmp"` then rename, with a copy fallback), returning
     * [CiaExtractResult.Ready] on success.
     *
     * If [outFile] already exists with the expected content size and a valid `NCCH` magic
     * at +0x100, the copy is skipped and the existing file is left untouched. When
     * [expectedSize] is non-null it must also equal the actual content size for a cache
     * hit; otherwise the file is extracted again. On failure the temporary file is
     * deleted and [CiaExtractResult.Invalid] is returned.
     */
    fun extractToCxi(file: File, outFile: File, expectedSize: Long? = null): CiaExtractResult {
        val ready = when (val inspected = inspect(file)) {
            is CiaExtractResult.Ready -> inspected
            is CiaExtractResult.NeedsDecryption -> return inspected
            is CiaExtractResult.Invalid -> return inspected
        }
        if (outFile.exists() && outFile.isDirectory) {
            return CiaExtractResult.Invalid("Output path is a directory: ${outFile.path}")
        }
        val samePath = try {
            outFile.canonicalFile == file.canonicalFile
        } catch (e: IOException) {
            false
        }
        if (samePath) {
            return CiaExtractResult.Invalid("Output path must not overwrite the source CIA file")
        }

        val expectedMatches = expectedSize == null || expectedSize == ready.contentSize
        if (expectedMatches && isCachedValid(outFile, ready.contentSize) && hasNcchMagicAt(outFile, NCCH_MAGIC_OFFSET)) {
            return ready
        }

        val tmp = File(outFile.path + ".tmp")
        try {
            val parent = outFile.absoluteFile.parentFile
            if (parent != null && !parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                return CiaExtractResult.Invalid("Could not create output directory: ${parent.path}")
            }
            RandomAccessFile(file, "r").use { source ->
                RandomAccessFile(tmp, "rw").use { target ->
                    target.setLength(0L)
                    source.seek(ready.contentOffset)
                    val buffer = ByteArray(COPY_BUFFER_SIZE)
                    var remaining = ready.contentSize
                    while (remaining > 0L) {
                        val wanted = minOf(remaining, buffer.size.toLong()).toInt()
                        val read = source.read(buffer, 0, wanted)
                        if (read < 0) throw IOException("Unexpected end of CIA content")
                        target.write(buffer, 0, read)
                        remaining -= read.toLong()
                    }
                }
            }
            if (tmp.length() != ready.contentSize) {
                throw IOException("Extracted content has the wrong size")
            }
            if (!hasNcchMagicAt(tmp, NCCH_MAGIC_OFFSET)) {
                throw IOException("Extracted content is missing the NCCH header")
            }
            if (!tmp.renameTo(outFile)) {
                tmp.copyTo(outFile, overwrite = true)
                if (!tmp.delete()) {
                    // Best effort only; the destination is already complete.
                    tmp.deleteOnExit()
                }
            }
            if (!outFile.isFile || outFile.length() != ready.contentSize) {
                throw IOException("Output file is missing or incomplete after rename")
            }
            return ready
        } catch (e: Exception) {
            runCatching { if (tmp.exists()) tmp.delete() }
            return CiaExtractResult.Invalid("Could not extract CIA content: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * Size cache helper: the extracted file is considered fresh when it exists as a regular
     * file with exactly [expectedSize] bytes. [extractToCxi] additionally verifies the NCCH
     * magic before skipping a copy.
     */
    fun isCachedValid(outFile: File, expectedSize: Long): Boolean =
        expectedSize > 0L && outFile.isFile && outFile.length() == expectedSize

    // ------------------------------------------------------------ CIA parsing

    private fun inspectOpen(raf: RandomAccessFile): CiaExtractResult {
        val fileLength = raf.length()
        if (fileLength < CIA_HEADER_SIZE.toLong()) {
            throw CiaFormatException("File is too small to be a CIA ($fileLength bytes)")
        }
        val header = ByteArray(CIA_HEADER_SIZE)
        raf.seek(0L)
        raf.readFully(header)

        val archiveHeaderSize = readU32LE(header, 0x00)
        // type (u16 at 0x04) and version (u16 at 0x06) are not needed for extraction.
        val certChainSize = readU32LE(header, 0x08)
        val ticketSize = readU32LE(header, 0x0C)
        val tmdSize = readU32LE(header, 0x10)
        val metaSize = readU32LE(header, 0x14)
        val contentSize = readU64LE(header, 0x18)

        if (archiveHeaderSize < CONTENT_INDEX_OFFSET.toLong()) {
            throw CiaFormatException("Invalid CIA archive header size: $archiveHeaderSize")
        }
        if (archiveHeaderSize > fileLength) {
            throw CiaFormatException("CIA archive header size ($archiveHeaderSize) exceeds file length ($fileLength)")
        }
        if (contentSize <= 0L) {
            throw CiaFormatException("CIA declares no usable content size")
        }

        val certChainOffset = alignUp(archiveHeaderSize)
        val ticketOffset = alignUp(checkedAdd(certChainOffset, certChainSize, "ticket offset"))
        val tmdOffset = alignUp(checkedAdd(ticketOffset, ticketSize, "TMD offset"))
        val contentOffset = alignUp(checkedAdd(tmdOffset, tmdSize, "content offset"))
        val metaOffset = alignUp(checkedAdd(contentOffset, contentSize, "metadata offset"))

        validateSection("certificate chain", certChainOffset, certChainSize, fileLength)
        validateSection("ticket", ticketOffset, ticketSize, fileLength)
        validateSection("TMD", tmdOffset, tmdSize, fileLength)
        validateSection("content", contentOffset, contentSize, fileLength)
        validateSection("metadata", metaOffset, metaSize, fileLength)

        val bitmap = readContentIndex(raf, archiveHeaderSize)
        val chunks = readTmdChunks(raf, tmdOffset, tmdSize)
        val segments = layoutActiveContent(chunks, bitmap, contentOffset, contentSize)
        val main = segments.firstOrNull { it.contentIndex == 0 }
            ?: throw CiaFormatException("CIA has no active content with index 0")
        return classifyContent(raf, main)
    }

    private fun readContentIndex(raf: RandomAccessFile, archiveHeaderSize: Long): ByteArray {
        val regionSize = archiveHeaderSize - CONTENT_INDEX_OFFSET
        val length = minOf(regionSize, MAX_CONTENT_INDEX_BYTES.toLong()).toInt()
        val bitmap = ByteArray(length)
        raf.seek(CONTENT_INDEX_OFFSET.toLong())
        raf.readFully(bitmap)
        return bitmap
    }

    private data class TmdChunk(
        val contentIndex: Int,
        val typeFlags: Int,
        val size: Long,
    )

    private fun readTmdChunks(raf: RandomAccessFile, tmdOffset: Long, tmdSize: Long): List<TmdChunk> {
        if (tmdSize < TMD_SIG_TYPE_SIZE) {
            throw CiaFormatException("CIA TMD is too small ($tmdSize bytes)")
        }
        val tmdEnd = tmdOffset + tmdSize

        raf.seek(tmdOffset)
        val sigTypeBytes = ByteArray(4)
        raf.readFully(sigTypeBytes)
        val sigType = readU32BE(sigTypeBytes, 0)
        val sigSkip = tmdSignatureSkip(sigType)
            ?: throw CiaFormatException(
                "Unsupported TMD signature type 0x${Integer.toHexString(sigType).uppercase(Locale.ROOT)}",
            )

        val tmdBodyOffset = checkedAdd(
            checkedAdd(tmdOffset, TMD_SIG_TYPE_SIZE, "TMD body offset"),
            sigSkip,
            "TMD body offset",
        )
        val countOffset = checkedAdd(tmdBodyOffset, TMD_CONTENT_COUNT_OFFSET, "TMD content count offset")
        if (checkedAdd(countOffset, 2L, "TMD content count offset") > tmdEnd) {
            throw CiaFormatException("CIA TMD is too small for its signature layout ($tmdSize bytes)")
        }
        raf.seek(countOffset)
        val countBytes = ByteArray(2)
        raf.readFully(countBytes)
        val contentCount = readU16BE(countBytes, 0)
        if (contentCount == 0) {
            throw CiaFormatException("CIA TMD lists no content records")
        }

        val recordsOffset = checkedAdd(
            checkedAdd(tmdBodyOffset, TMD_FIXED_HEADER_SIZE, "TMD chunk record offset"),
            TMD_CONTENT_INFO_SIZE,
            "TMD chunk record offset",
        )
        val recordsBytes = contentCount.toLong() * TMD_CHUNK_RECORD_SIZE
        val recordsEnd = checkedAdd(recordsOffset, recordsBytes, "TMD chunk records end")
        if (recordsEnd > tmdEnd) {
            throw CiaFormatException(
                "CIA TMD content records ($contentCount) exceed TMD size ($tmdSize bytes)",
            )
        }

        val table = ByteArray(recordsBytes.toInt())
        raf.seek(recordsOffset)
        raf.readFully(table)

        val chunks = ArrayList<TmdChunk>(contentCount)
        for (i in 0 until contentCount) {
            val base = i * TMD_CHUNK_RECORD_SIZE
            // Record layout (big-endian): id u32 at +0, content index u16 at +4,
            // type/flags u16 at +6 (bit 0 = encrypted), size u64 at +8, hash 32 bytes at +16.
            val contentIndex = readU16BE(table, base + 4)
            val typeFlags = readU16BE(table, base + 6)
            val size = readU64BE(table, base + 8)
            chunks += TmdChunk(contentIndex, typeFlags, size)
        }
        return chunks
    }

    /** Bytes to skip after the 4-byte TMD signature type before the TMD body starts. */
    private fun tmdSignatureSkip(sigType: Int): Long? = when (sigType) {
        0x00010000 -> 0x200L + 0x3CL
        0x00010001 -> 0x100L + 0x3CL
        0x00010002 -> 0x3CL + 0x40L
        0x00010003 -> 0x200L + 0x3CL
        0x00010004 -> 0x100L + 0x3CL
        0x00010005 -> 0x3CL + 0x40L
        else -> null
    }

    private data class ContentSegment(
        val contentIndex: Int,
        val typeFlags: Int,
        val offset: Long,
        val size: Long,
    )

    /**
     * Assigns content-region offsets to active chunk records in TMD record order. Records
     * whose content-index bit is not set in the CIA bitmap do not occupy any content bytes.
     */
    private fun layoutActiveContent(
        chunks: List<TmdChunk>,
        bitmap: ByteArray,
        contentOffset: Long,
        contentSize: Long,
    ): List<ContentSegment> {
        val contentEnd = contentOffset + contentSize
        var cursor = contentOffset
        val segments = ArrayList<ContentSegment>()
        for (chunk in chunks) {
            if (!isContentActive(bitmap, chunk.contentIndex)) continue
            if (chunk.size <= 0L) {
                throw CiaFormatException("CIA content index ${chunk.contentIndex} has an invalid size")
            }
            if (chunk.size > contentEnd - cursor) {
                throw CiaFormatException("CIA content chunk sizes exceed the declared content size")
            }
            segments += ContentSegment(chunk.contentIndex, chunk.typeFlags, cursor, chunk.size)
            cursor += chunk.size
        }
        if (segments.isEmpty()) {
            throw CiaFormatException("CIA has no active content records")
        }
        return segments
    }

    private fun isContentActive(bitmap: ByteArray, contentIndex: Int): Boolean {
        val byteIndex = contentIndex ushr 3
        if (byteIndex >= bitmap.size) return false
        val mask = 1 shl (7 - (contentIndex and 7))
        return (bitmap[byteIndex].toInt() and mask) != 0
    }

    /**
     * Decides whether the selected content is plain NCCH that can be copied. The TMD
     * encrypted flag is deliberately ignored here: a plain NCCH header at +0x100 wins
     * even when that flag is set (some tools leave it set after decrypting).
     */
    private fun classifyContent(raf: RandomAccessFile, segment: ContentSegment): CiaExtractResult {
        val needsDecryption = CiaExtractResult.NeedsDecryption(segment.contentIndex, segment.size)
        if (segment.size < NCCH_MAGIC_OFFSET + 4L) return needsDecryption

        raf.seek(segment.offset + NCCH_MAGIC_OFFSET)
        val magic = ByteArray(4)
        raf.readFully(magic)
        if (!magic.contentEquals(NCCH_MAGIC)) return needsDecryption

        if (segment.size < NCCH_MIN_HEADER_SIZE) {
            return CiaExtractResult.Invalid("NCCH header is truncated (${segment.size} bytes)")
        }
        raf.seek(segment.offset + NCCH_NO_CRYPTO_FLAG_OFFSET)
        val flagsByte = raf.read()
        if (flagsByte < 0) return needsDecryption
        if ((flagsByte and NCCH_NO_CRYPTO_FLAG) == 0) return needsDecryption
        return CiaExtractResult.Ready(segment.contentIndex, segment.offset, segment.size)
    }

    // ------------------------------------------------------------ file helpers

    private fun hasNcchMagicAt(file: File, offset: Long): Boolean {
        if (!file.isFile || file.length() < offset + NCCH_MAGIC.size) return false
        return try {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(offset)
                val magic = ByteArray(4)
                raf.readFully(magic)
                magic.contentEquals(NCCH_MAGIC)
            }
        } catch (e: IOException) {
            false
        } catch (e: SecurityException) {
            false
        }
    }

    private class CiaFormatException(message: String) : Exception(message)

    private fun alignUp(value: Long): Long {
        val mask = SECTION_ALIGNMENT - 1L
        if (value < 0L || value > Long.MAX_VALUE - mask) throw CiaFormatException("CIA size is too large")
        return (value + mask) and mask.inv()
    }

    private fun checkedAdd(a: Long, b: Long, label: String): Long {
        if (a < 0L || b < 0L || a > Long.MAX_VALUE - b) throw CiaFormatException("CIA $label overflows")
        return a + b
    }

    private fun validateSection(name: String, offset: Long, size: Long, fileLength: Long) {
        if (offset < 0L || size < 0L || offset > fileLength || size > fileLength - offset) {
            throw CiaFormatException(
                "CIA $name section is out of bounds (offset=$offset, size=$size, file=$fileLength)",
            )
        }
    }

    // ------------------------------------------------------------ little/big endian reads

    private fun readU16BE(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or
            (bytes[offset + 1].toInt() and 0xFF)

    private fun readU32BE(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun readU64BE(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 8) {
            value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        return value
    }

    private fun readU32LE(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)

    /** Returns a negative value when bit 63 is set (unsigned value >= 2^63). */
    private fun readU64LE(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 7 downTo 0) {
            value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        return value
    }
}
