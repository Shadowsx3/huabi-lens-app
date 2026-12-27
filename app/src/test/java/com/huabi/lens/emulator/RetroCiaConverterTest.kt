package com.huabi.lens.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Pure JVM tests for [RetroCiaConverter]. Every fixture is a synthetic CIA built in a
 * temporary folder: no real game dumps, keys, Android runtime or native code are used.
 */
class RetroCiaConverterTest {

    @get:Rule
    val temp = TemporaryFolder()

    // ---------------------------------------------------------------- fixtures

    private data class ChunkSpec(
        val index: Int,
        val data: ByteArray,
        val typeFlags: Int = 0,
        val active: Boolean = true,
        val recordSize: Long? = null,
    )

    /** TMD signature skip lengths (sig + padding) per the app/reference parser mapping. */
    private val sigSkipByType = mapOf(
        0x00010000 to 0x200 + 0x3C,
        0x00010001 to 0x100 + 0x3C,
        0x00010002 to 0x3C + 0x40,
        0x00010003 to 0x200 + 0x3C,
        0x00010004 to 0x100 + 0x3C,
        0x00010005 to 0x3C + 0x40,
    )

    private fun align64(value: Long): Long = (value + 0x3F) and 0x3FL.inv()

    private fun tmdSizeFor(sigSkip: Int, recordCount: Int = 1): Int =
        4 + sigSkip + 0xC4 + 0x900 + recordCount * 48

    private fun expectedContentOffset(
        tmdSize: Int,
        archiveHeaderSize: Int = 0x2020,
        certChainSize: Int = 0,
        ticketSize: Int = 0,
    ): Long {
        val certOffset = align64(archiveHeaderSize.toLong())
        val ticketOffset = align64(certOffset + certChainSize.toLong())
        val tmdOffset = align64(ticketOffset + ticketSize.toLong())
        return align64(tmdOffset + tmdSize.toLong())
    }

    /**
     * Builds a synthetic CIA: 0x20 header, content index bitmap from 0x20 to
     * `archiveHeaderSize`, then 0x40-aligned certificate chain, ticket, TMD, content and
     * metadata sections. Only active chunks are written to the content area, in TMD record
     * order, and both the bitmap and the TMD records reflect that.
     */
    private fun buildCia(
        chunks: List<ChunkSpec>,
        sigType: Int = 0x00010000,
        sigSkip: Int? = null,
        archiveHeaderSize: Int = 0x2020,
        certChainSize: Int = 0,
        ticketSize: Int = 0,
        metaSize: Int = 0,
        contentCountOverride: Int? = null,
        contentSizeOverride: Long? = null,
        trailingTruncate: Int = 0,
    ): ByteArray {
        val actualSigSkip = sigSkip ?: sigSkipByType[sigType] ?: (0x200 + 0x3C)
        val tmdBodyOffset = 4 + actualSigSkip
        val tmd = ByteArray(tmdBodyOffset + 0xC4 + 0x900 + chunks.size * 48)
        putU32BE(tmd, 0, sigType)
        // Non-zero signature bytes so an implementation reading the wrong offset cannot
        // accidentally see a clean zero-filled header.
        for (i in 4 until tmdBodyOffset) tmd[i] = 0x5A
        putU16BE(tmd, tmdBodyOffset + 0x9E, contentCountOverride ?: chunks.size)
        val chunkTable = tmdBodyOffset + 0xC4 + 0x900
        chunks.forEachIndexed { i, chunk ->
            val base = chunkTable + i * 48
            putU32BE(tmd, base, 0x1000 + chunk.index)
            putU16BE(tmd, base + 4, chunk.index)
            putU16BE(tmd, base + 6, chunk.typeFlags)
            putU64BE(tmd, base + 8, chunk.recordSize ?: chunk.data.size.toLong())
            for (j in 0 until 32) tmd[base + 16 + j] = (0xA0 + j).toByte()
        }

        val certOffset = align64(archiveHeaderSize.toLong()).toInt()
        val ticketOffset = align64(certOffset + certChainSize.toLong()).toInt()
        val tmdOffset = align64(ticketOffset + ticketSize.toLong()).toInt()
        val contentOffset = align64(tmdOffset + tmd.size.toLong()).toInt()

        val activeChunks = chunks.filter { it.active }
        val totalActiveDataSize = activeChunks.sumOf { it.data.size.toLong() }
        val contentSize = contentSizeOverride ?: totalActiveDataSize
        val metaOffset = contentOffset + align64(contentSize).toInt()
        val metaEnd = metaOffset + align64(metaSize.toLong()).toInt()
        val fileSize = maxOf(metaEnd, contentOffset + totalActiveDataSize.toInt())

        val out = ByteArray(fileSize)
        putU32LE(out, 0x00, archiveHeaderSize.toLong())
        putU16LE(out, 0x04, 0) // type
        putU16LE(out, 0x06, 0) // version
        putU32LE(out, 0x08, certChainSize.toLong())
        putU32LE(out, 0x0C, ticketSize.toLong())
        putU32LE(out, 0x10, tmd.size.toLong())
        putU32LE(out, 0x14, metaSize.toLong())
        putU64LE(out, 0x18, contentSize)

        val bitmapSize = archiveHeaderSize - 0x20
        for (chunk in chunks) {
            if (!chunk.active) continue
            val byteIndex = chunk.index ushr 3
            require(byteIndex < bitmapSize) { "content index ${chunk.index} does not fit the bitmap" }
            val bit = 1 shl (7 - (chunk.index and 7))
            out[0x20 + byteIndex] = (out[0x20 + byteIndex].toInt() or bit).toByte()
        }
        for (i in 0 until certChainSize) out[certOffset + i] = 0xAA.toByte()
        for (i in 0 until ticketSize) out[ticketOffset + i] = 0xBB.toByte()
        System.arraycopy(tmd, 0, out, tmdOffset, tmd.size)

        var cursor = contentOffset
        for (chunk in chunks) {
            if (!chunk.active) continue
            System.arraycopy(chunk.data, 0, out, cursor, chunk.data.size)
            cursor += chunk.data.size
        }
        for (i in 0 until metaSize) out[metaOffset + i] = 0xCC.toByte()
        return if (trailingTruncate > 0) out.copyOf(out.size - trailingTruncate) else out
    }

    /** Deterministic plain NCCH fixture with "NCCH" at +0x100 and NoCrypto in flags[7]. */
    private fun ncch(
        size: Int = 0x200,
        noCrypto: Boolean = true,
        seed: Int = 0x11,
        magicOffset: Int = 0x100,
    ): ByteArray {
        require(size >= 0x190) { "NCCH fixture must hold the full header" }
        val data = ByteArray(size) { i -> ((i * 37 + seed * 13 + 7) and 0xFF).toByte() }
        writeAscii(data, magicOffset, "NCCH")
        // A deliberately misleading NCCH content_size field at +0x104 (0x77 media units):
        // extraction must use the TMD chunk-record size, never this field.
        putU32LE(data, 0x104, 0x77L)
        // Byte +0x18F is NCCH flags[7]: bit 0x04 = NoCrypto; 0x01 mirrors retail headers.
        data[0x18F] = (if (noCrypto) 0x05 else 0x01).toByte()
        return data
    }

    /** Deterministic scrambled bytes with no NCCH magic at +0x100, like encrypted content. */
    private fun scrambled(size: Int = 0x200, seed: Int = 3): ByteArray {
        val data = ByteArray(size) { i -> (((i * 73 + seed * 29 + 11) % 251) + 1).toByte() }
        if (size >= 0x104) for (i in 0 until 4) data[0x100 + i] = 0x00
        return data
    }

    private fun writeTemp(name: String, bytes: ByteArray): File =
        File(temp.root, name).also { it.writeBytes(bytes) }

    private fun writeAscii(target: ByteArray, offset: Int, text: String) {
        val bytes = text.toByteArray(Charsets.US_ASCII)
        for (i in bytes.indices) target[offset + i] = bytes[i]
    }

    private fun putU16LE(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun putU32LE(target: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    private fun putU64LE(target: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) target[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    private fun putU16BE(target: ByteArray, offset: Int, value: Int) {
        target[offset] = ((value ushr 8) and 0xFF).toByte()
        target[offset + 1] = (value and 0xFF).toByte()
    }

    private fun putU32BE(target: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * (3 - i))) and 0xFF).toByte()
    }

    private fun putU64BE(target: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) target[offset + i] = ((value ushr (8 * (7 - i))) and 0xFF).toByte()
    }

    // ------------------------------------------------------------ inspect happy paths

    @Test
    fun inspectFindsContentIndexZeroWithExpectedOffsetAndSize() {
        val data = ncch(0x200)
        val cia = writeTemp("main.cia", buildCia(listOf(ChunkSpec(0, data))))
        // archive header 0x2020 -> cert offset 0x2040; TMD 0xC34 bytes -> padded 0xC40;
        // content offset = 0x2040 + 0xC40 = 0x2C80.
        assertEquals(0x2C80L, expectedContentOffset(tmdSizeFor(0x200 + 0x3C)))
        assertEquals(
            CiaExtractResult.Ready(0, 0x2C80L, 0x200L),
            RetroCiaConverter.inspect(cia),
        )
    }

    @Test
    fun inspectHandlesCertificateTicketAndMetadataPadding() {
        val data = ncch(0x200, seed = 2)
        val bytes = buildCia(
            chunks = listOf(ChunkSpec(0, data)),
            sigType = 0x00010004,
            certChainSize = 0x100,
            ticketSize = 0x80,
            metaSize = 0x200,
        )
        val expectedOffset = expectedContentOffset(
            tmdSize = tmdSizeFor(0x100 + 0x3C),
            archiveHeaderSize = 0x2020,
            certChainSize = 0x100,
            ticketSize = 0x80,
        )
        assertEquals(0x2D00L, expectedOffset)
        val cia = writeTemp("sections.cia", bytes)
        assertEquals(
            CiaExtractResult.Ready(0, expectedOffset, data.size.toLong()),
            RetroCiaConverter.inspect(cia),
        )
    }

    @Test
    fun allTmdSignatureTypesUseExpectedSkipLengths() {
        for ((sigType, sigSkip) in sigSkipByType) {
            val data = ncch(0x200, seed = sigType and 0xFF)
            val bytes = buildCia(listOf(ChunkSpec(0, data)), sigType = sigType)
            val expectedOffset = expectedContentOffset(tmdSizeFor(sigSkip))
            val start = expectedOffset.toInt()
            assertTrue(
                "fixture layout for sig type 0x${sigType.toString(16)}",
                bytes.copyOfRange(start, start + data.size).contentEquals(data),
            )
            val cia = writeTemp("sig-${sigType.toString(16)}.cia", bytes)
            assertEquals(
                "sig type 0x${sigType.toString(16)}",
                CiaExtractResult.Ready(0, expectedOffset, data.size.toLong()),
                RetroCiaConverter.inspect(cia),
            )
        }
    }

    // ------------------------------------------------------------ extraction & cache

    @Test
    fun extractToCxiWritesIdenticalContentAtomically() {
        val data = ncch(0x240, seed = 5)
        val cia = writeTemp("game.cia", buildCia(listOf(ChunkSpec(0, data))))
        val expected = RetroCiaConverter.inspect(cia) as CiaExtractResult.Ready
        assertEquals(CiaExtractResult.Ready(0, 0x2C80L, data.size.toLong()), expected)

        val out = File(temp.root, "nested/cache/game.cxi")
        val result = RetroCiaConverter.extractToCxi(cia, out)

        assertEquals(expected, result)
        assertTrue(out.isFile)
        assertEquals(data.size.toLong(), out.length())
        assertTrue(out.readBytes().contentEquals(data))
        assertFalse(File(out.path + ".tmp").exists())
    }

    @Test
    fun extractToCxiUsesTmdRecordSizeNotNcchHeaderField() {
        val data = ncch(0x340, seed = 6)
        // The NCCH header field at +0x104 says 0x77 media units = 0xEE00 bytes.
        assertEquals(0xEE00, 0x77 * 0x200)
        val cia = writeTemp("game.cia", buildCia(listOf(ChunkSpec(0, data))))
        val out = File(temp.root, "game.cxi")

        val result = RetroCiaConverter.extractToCxi(cia, out)

        assertEquals(CiaExtractResult.Ready(0, 0x2C80L, 0x340L), result)
        assertEquals(0x340L, out.length())
        assertTrue(out.readBytes().contentEquals(data))
    }

    @Test
    fun extractToCxiSkipsCopyWhenCacheHasExpectedSizeAndNcchMagic() {
        val data = ncch(0x240, seed = 9)
        val cia = writeTemp("game.cia", buildCia(listOf(ChunkSpec(0, data))))
        val out = File(temp.root, "cache/game.cxi")
        val first = RetroCiaConverter.extractToCxi(cia, out)
        assertTrue(first is CiaExtractResult.Ready)

        // Change a non-header byte so a copy would be visible, and stamp a known mtime.
        val marker = out.readBytes()
        marker[0x1F0] = (marker[0x1F0].toInt() xor 0x5A).toByte()
        out.writeBytes(marker)
        out.setLastModified(1_234_567_890_000L)
        val stampBefore = out.lastModified()

        val cached = RetroCiaConverter.extractToCxi(cia, out, expectedSize = data.size.toLong())
        assertEquals(first, cached)
        assertTrue(out.readBytes().contentEquals(marker))
        assertEquals(stampBefore, out.lastModified())

        // Also skips without an explicit expectedSize hint.
        val cachedNoHint = RetroCiaConverter.extractToCxi(cia, out)
        assertEquals(first, cachedNoHint)
        assertTrue(out.readBytes().contentEquals(marker))
    }

    @Test
    fun extractToCxiRewritesCacheMissingNcchMagic() {
        val data = ncch(0x200, seed = 2)
        val cia = writeTemp("game.cia", buildCia(listOf(ChunkSpec(0, data))))
        val expected = RetroCiaConverter.inspect(cia)
        val out = File(temp.root, "game.cxi")
        out.writeBytes(ByteArray(data.size)) // same size, no NCCH magic
        assertTrue(RetroCiaConverter.isCachedValid(out, data.size.toLong()))

        val result = RetroCiaConverter.extractToCxi(cia, out, expectedSize = data.size.toLong())

        assertEquals(expected, result)
        assertTrue(out.readBytes().contentEquals(data))
        assertFalse(File(out.path + ".tmp").exists())
    }

    @Test
    fun extractToCxiRewritesTruncatedCache() {
        val data = ncch(0x200, seed = 3)
        val cia = writeTemp("game.cia", buildCia(listOf(ChunkSpec(0, data))))
        val out = File(temp.root, "game.cxi")
        out.writeBytes(data.copyOf(data.size / 2))

        val result = RetroCiaConverter.extractToCxi(cia, out, expectedSize = data.size.toLong())

        assertEquals(CiaExtractResult.Ready(0, 0x2C80L, data.size.toLong()), result)
        assertTrue(out.readBytes().contentEquals(data))
    }

    @Test
    fun extractToCxiRewritesWhenExpectedSizeDoesNotMatch() {
        val data = ncch(0x200, seed = 4)
        val cia = writeTemp("game.cia", buildCia(listOf(ChunkSpec(0, data))))
        val out = File(temp.root, "game.cxi")
        assertTrue(RetroCiaConverter.extractToCxi(cia, out, expectedSize = data.size.toLong()) is CiaExtractResult.Ready)
        val modified = out.readBytes()
        modified[0x1F0] = (modified[0x1F0].toInt() xor 0x33).toByte()
        out.writeBytes(modified)

        val result = RetroCiaConverter.extractToCxi(cia, out, expectedSize = data.size.toLong() + 1L)

        assertTrue(result is CiaExtractResult.Ready)
        assertTrue(out.readBytes().contentEquals(data))
    }

    @Test
    fun isCachedValidRequiresExactFileLength() {
        val out = File(temp.root, "cached.cxi")
        out.writeBytes(ByteArray(128))

        assertTrue(RetroCiaConverter.isCachedValid(out, 128L))
        assertFalse(RetroCiaConverter.isCachedValid(out, 127L))
        assertFalse(RetroCiaConverter.isCachedValid(out, 129L))
        assertFalse(RetroCiaConverter.isCachedValid(File(temp.root, "missing.cxi"), 128L))
        val dir = File(temp.root, "dir.cxi").apply { mkdirs() }
        assertFalse(RetroCiaConverter.isCachedValid(dir, 128L))
        assertFalse(RetroCiaConverter.isCachedValid(out, -1L))
        assertFalse(RetroCiaConverter.isCachedValid(out, 0L))
    }

    // ------------------------------------------------------------ encryption detection

    @Test
    fun inspectReturnsNeedsDecryptionWhenContentHasNoNcchMagic() {
        val data = scrambled(0x200)
        for (typeFlags in listOf(0x0000, 0x0001)) {
            val cia = writeTemp("scrambled-$typeFlags.cia", buildCia(listOf(ChunkSpec(0, data, typeFlags = typeFlags))))
            val expected = CiaExtractResult.NeedsDecryption(0, data.size.toLong())
            assertEquals("typeFlags=$typeFlags", expected, RetroCiaConverter.inspect(cia))

            val out = File(temp.root, "scrambled-$typeFlags.cxi")
            assertEquals(expected, RetroCiaConverter.extractToCxi(cia, out))
            assertFalse(out.exists())
            assertFalse(File(out.path + ".tmp").exists())
        }
    }

    @Test
    fun inspectRequiresNcchMagicAtStandardOffset() {
        val data = ncch(0x200, magicOffset = 0x120, seed = 12)
        for (i in 0 until 4) data[0x100 + i] = 0
        val cia = writeTemp("wrong-offset.cia", buildCia(listOf(ChunkSpec(0, data))))

        assertEquals(
            CiaExtractResult.NeedsDecryption(0, data.size.toLong()),
            RetroCiaConverter.inspect(cia),
        )
    }

    @Test
    fun inspectTrustsPlainNcchMagicOverTmdEncryptedFlag() {
        val data = ncch(0x200, noCrypto = true, seed = 7)
        val cia = writeTemp("flag-set-plain.cia", buildCia(listOf(ChunkSpec(0, data, typeFlags = 0x0001))))
        val expected = CiaExtractResult.Ready(0, expectedContentOffset(tmdSizeFor(0x200 + 0x3C)), data.size.toLong())

        assertEquals(expected, RetroCiaConverter.inspect(cia))

        val out = File(temp.root, "flag-set-plain.cxi")
        assertEquals(expected, RetroCiaConverter.extractToCxi(cia, out))
        assertTrue(out.readBytes().contentEquals(data))
    }

    @Test
    fun inspectNeedsDecryptionWhenNcchNoCryptoFlagIsClear() {
        val data = ncch(0x200, noCrypto = false, seed = 8)
        assertEquals(0x01, data[0x18F].toInt() and 0xFF)
        for (typeFlags in listOf(0x0000, 0x0001)) {
            val cia = writeTemp("ncch-encrypted-$typeFlags.cia", buildCia(listOf(ChunkSpec(0, data, typeFlags = typeFlags))))
            val expected = CiaExtractResult.NeedsDecryption(0, data.size.toLong())
            assertEquals("typeFlags=$typeFlags", expected, RetroCiaConverter.inspect(cia))

            val out = File(temp.root, "ncch-encrypted-$typeFlags.cxi")
            assertEquals(expected, RetroCiaConverter.extractToCxi(cia, out))
            assertFalse(out.exists())
        }
    }

    @Test
    fun inspectChecksNoCryptoFlagByteAt0x18FOnly() {
        val data = ncch(0x200, noCrypto = false, seed = 13)
        data[0x18E] = 0x04 // same bit in the previous byte must not count
        val cia = writeTemp("flag-byte-wrong.cia", buildCia(listOf(ChunkSpec(0, data))))
        assertEquals(
            CiaExtractResult.NeedsDecryption(0, data.size.toLong()),
            RetroCiaConverter.inspect(cia),
        )

        val plain = ncch(0x200, noCrypto = false, seed = 14)
        plain[0x18F] = 0x04 // only the NoCrypto bit
        val plainCia = writeTemp("flag-byte-plain.cia", buildCia(listOf(ChunkSpec(0, plain))))
        assertTrue(RetroCiaConverter.inspect(plainCia) is CiaExtractResult.Ready)
    }

    // ------------------------------------------------------------ content selection & bitmap

    @Test
    fun contentIndexZeroOffsetAccumulatesPriorRecordSizes() {
        val before = ncch(0x300, seed = 21)
        val main = ncch(0x280, seed = 22)
        val after = ncch(0x240, seed = 23)
        // Index 0 is neither the first TMD record nor the first content bytes.
        val bytes = buildCia(
            listOf(
                ChunkSpec(2, before),
                ChunkSpec(0, main),
                ChunkSpec(5, after),
            ),
        )
        val baseOffset = expectedContentOffset(tmdSizeFor(0x200 + 0x3C, recordCount = 3))
        val expectedOffset = baseOffset + before.size
        assertTrue(
            bytes.copyOfRange(expectedOffset.toInt(), expectedOffset.toInt() + main.size).contentEquals(main),
        )
        val cia = writeTemp("multi.cia", bytes)
        val expected = CiaExtractResult.Ready(0, expectedOffset, main.size.toLong())

        assertEquals(expected, RetroCiaConverter.inspect(cia))

        val out = File(temp.root, "multi.cxi")
        assertEquals(expected, RetroCiaConverter.extractToCxi(cia, out))
        assertTrue(out.readBytes().contentEquals(main))
    }

    @Test
    fun inactiveBitmapRecordsDoNotOccupyContentBytes() {
        val skipped = ncch(0x300, seed = 31)
        val main = ncch(0x200, seed = 32)
        val other = ncch(0x280, seed = 33)
        val bytes = buildCia(
            listOf(
                ChunkSpec(1, skipped, active = false),
                ChunkSpec(0, main, active = true),
                ChunkSpec(2, other, active = true),
            ),
        )
        val baseOffset = expectedContentOffset(tmdSizeFor(0x200 + 0x3C, recordCount = 3))
        // The inactive record has no bytes in the content area, so index 0 starts at baseOffset.
        assertTrue(bytes.copyOfRange(baseOffset.toInt(), baseOffset.toInt() + main.size).contentEquals(main))
        val cia = writeTemp("inactive-before.cia", bytes)
        val expected = CiaExtractResult.Ready(0, baseOffset, main.size.toLong())

        assertEquals(expected, RetroCiaConverter.inspect(cia))

        val out = File(temp.root, "inactive-before.cxi")
        assertEquals(expected, RetroCiaConverter.extractToCxi(cia, out))
        assertTrue(out.readBytes().contentEquals(main))
    }

    @Test
    fun inactiveContentIndexZeroIsRejected() {
        val main = ncch(0x200, seed = 42)
        val other = ncch(0x200, seed = 41)
        val cia = writeTemp(
            "inactive-zero.cia",
            buildCia(
                listOf(
                    ChunkSpec(0, main, active = false),
                    ChunkSpec(1, other, active = true),
                ),
            ),
        )

        val result = RetroCiaConverter.inspect(cia)
        assertTrue(result is CiaExtractResult.Invalid)
        assertTrue((result as CiaExtractResult.Invalid).reason.contains("index 0"))
        val out = File(temp.root, "inactive-zero.cxi")
        assertTrue(RetroCiaConverter.extractToCxi(cia, out) is CiaExtractResult.Invalid)
        assertFalse(out.exists())
    }

    @Test
    fun missingContentIndexZeroIsInvalid() {
        val first = ncch(0x200, seed = 43)
        val second = ncch(0x280, seed = 44)
        val cia = writeTemp(
            "no-zero.cia",
            buildCia(listOf(ChunkSpec(2, first), ChunkSpec(3, second))),
        )

        val result = RetroCiaConverter.inspect(cia)
        assertTrue(result is CiaExtractResult.Invalid)
        assertTrue((result as CiaExtractResult.Invalid).reason.contains("index 0"))
    }

    // ------------------------------------------------------------ malformed inputs

    @Test
    fun contentChunksExceedingDeclaredContentSizeAreInvalid() {
        val data = ncch(0x200, seed = 51)
        val cia = writeTemp(
            "too-small-content.cia",
            buildCia(listOf(ChunkSpec(0, data)), contentSizeOverride = (data.size - 0x40).toLong()),
        )

        val result = RetroCiaConverter.inspect(cia)
        assertTrue(result is CiaExtractResult.Invalid)
        assertTrue((result as CiaExtractResult.Invalid).reason.contains("content size"))
        val out = File(temp.root, "too-small-content.cxi")
        assertTrue(RetroCiaConverter.extractToCxi(cia, out) is CiaExtractResult.Invalid)
        assertFalse(out.exists())
    }

    @Test
    fun activeRecordWithZeroOrHighBitSizeIsInvalid() {
        val data = ncch(0x200, seed = 52)
        val zeroSize = buildCia(
            listOf(ChunkSpec(0, data, recordSize = 0L)),
            contentSizeOverride = data.size.toLong(),
        )
        assertTrue(RetroCiaConverter.inspect(writeTemp("zero-size.cia", zeroSize)) is CiaExtractResult.Invalid)

        val hugeSize = buildCia(
            listOf(ChunkSpec(0, data, recordSize = -1L)), // 0xFFFF_FFFF_FFFF_FFFF in the record
            contentSizeOverride = data.size.toLong(),
        )
        assertTrue(RetroCiaConverter.inspect(writeTemp("huge-size.cia", hugeSize)) is CiaExtractResult.Invalid)
    }

    @Test
    fun ncchWithMagicButTruncatedHeaderIsInvalid() {
        val short = ByteArray(0x150) { 0x11 }
        writeAscii(short, 0x100, "NCCH")
        val cia = writeTemp("short-ncch.cia", buildCia(listOf(ChunkSpec(0, short))))

        val result = RetroCiaConverter.inspect(cia)
        assertTrue(result is CiaExtractResult.Invalid)
        assertTrue((result as CiaExtractResult.Invalid).reason.contains("truncated"))
    }

    @Test
    fun ciaWithoutActiveRecordsIsInvalid() {
        val data = ncch(0x200, seed = 73)
        val bytes = buildCia(
            listOf(ChunkSpec(0, data, active = false)),
            contentSizeOverride = data.size.toLong(),
        )
        val result = RetroCiaConverter.inspect(writeTemp("none-active.cia", bytes))
        assertTrue(result is CiaExtractResult.Invalid)
        assertTrue((result as CiaExtractResult.Invalid).reason.contains("no active"))
    }

    @Test
    fun malformedHeadersAreInvalid() {
        val data = ncch(0x200, seed = 61)
        val valid = buildCia(listOf(ChunkSpec(0, data)))

        assertTrue(RetroCiaConverter.inspect(File(temp.root, "missing.cia")) is CiaExtractResult.Invalid)
        assertTrue(RetroCiaConverter.inspect(File(temp.root, "folder.cia").apply { mkdirs() }) is CiaExtractResult.Invalid)
        assertTrue(RetroCiaConverter.inspect(writeTemp("empty.cia", ByteArray(0))) is CiaExtractResult.Invalid)
        assertTrue(RetroCiaConverter.inspect(writeTemp("tiny.cia", ByteArray(0x10))) is CiaExtractResult.Invalid)

        // Archive header smaller than the fixed 0x20-byte CIA header.
        val smallArchive = valid.copyOf().also { putU32LE(it, 0x00, 0x18L) }
        assertTrue(RetroCiaConverter.inspect(writeTemp("small-archive.cia", smallArchive)) is CiaExtractResult.Invalid)

        // Archive header claims more bytes than the file holds.
        val bigArchive = valid.copyOf().also { putU32LE(it, 0x00, valid.size.toLong() + 0x40L) }
        assertTrue(RetroCiaConverter.inspect(writeTemp("big-archive.cia", bigArchive)) is CiaExtractResult.Invalid)

        // Content size field is zero.
        val zeroContent = valid.copyOf().also { putU64LE(it, 0x18, 0L) }
        assertTrue(RetroCiaConverter.inspect(writeTemp("zero-content.cia", zeroContent)) is CiaExtractResult.Invalid)

        // File is one byte shorter than the declared content section.
        val truncated = buildCia(listOf(ChunkSpec(0, data)), trailingTruncate = 1)
        assertTrue(RetroCiaConverter.inspect(writeTemp("truncated.cia", truncated)) is CiaExtractResult.Invalid)

        // Ticket size pushes later sections beyond the file.
        val bigTicket = valid.copyOf().also { putU32LE(it, 0x0C, 0x100000L) }
        assertTrue(RetroCiaConverter.inspect(writeTemp("big-ticket.cia", bigTicket)) is CiaExtractResult.Invalid)
    }

    @Test
    fun malformedTmdIsInvalid() {
        val data = ncch(0x200, seed = 62)
        val valid = buildCia(listOf(ChunkSpec(0, data)))

        val unknownSig = buildCia(listOf(ChunkSpec(0, data)), sigType = 0x00010006)
        val unknownResult = RetroCiaConverter.inspect(writeTemp("unknown-sig.cia", unknownSig))
        assertTrue(unknownResult is CiaExtractResult.Invalid)
        assertTrue((unknownResult as CiaExtractResult.Invalid).reason.contains("signature"))

        val noRecords = buildCia(listOf(ChunkSpec(0, data)), contentCountOverride = 0)
        assertTrue(RetroCiaConverter.inspect(writeTemp("no-records.cia", noRecords)) is CiaExtractResult.Invalid)

        val tooManyRecords = buildCia(listOf(ChunkSpec(0, data)), contentCountOverride = 5)
        val tooManyResult = RetroCiaConverter.inspect(writeTemp("too-many-records.cia", tooManyRecords))
        assertTrue(tooManyResult is CiaExtractResult.Invalid)
        assertTrue((tooManyResult as CiaExtractResult.Invalid).reason.contains("exceed"))

        // Header TMD size too small to even hold the fixed TMD header.
        val tinyTmd = valid.copyOf().also { putU32LE(it, 0x10, 0x40L) }
        assertTrue(RetroCiaConverter.inspect(writeTemp("tiny-tmd.cia", tinyTmd)) is CiaExtractResult.Invalid)
    }

    // ------------------------------------------------------------ extraction failures

    @Test
    fun extractToCxiRejectsDirectoryAndSamePath() {
        val data = ncch(0x200, seed = 71)
        val original = buildCia(listOf(ChunkSpec(0, data)))
        val cia = writeTemp("game.cia", original)
        val dirOut = File(temp.root, "outdir.cxi").apply { mkdirs() }

        val dirResult = RetroCiaConverter.extractToCxi(cia, dirOut)
        assertTrue(dirResult is CiaExtractResult.Invalid)
        assertTrue(dirOut.isDirectory)

        val sameResult = RetroCiaConverter.extractToCxi(cia, cia)
        assertTrue(sameResult is CiaExtractResult.Invalid)
        assertTrue(cia.readBytes().contentEquals(original))
    }

    @Test
    fun extractToCxiDeletesTempFileWhenWriteFails() {
        val data = ncch(0x200, seed = 72)
        val cia = writeTemp("game.cia", buildCia(listOf(ChunkSpec(0, data))))
        val out = File(temp.root, "blocked.cxi")
        val tmpDir = File(out.path + ".tmp").apply { mkdirs() }
        assertTrue(tmpDir.isDirectory)

        val result = RetroCiaConverter.extractToCxi(cia, out)

        assertTrue(result is CiaExtractResult.Invalid)
        assertFalse(tmpDir.exists())
        assertFalse(out.exists())
    }

    @Test
    fun extractToCxiFailsWhenParentPathIsAFile() {
        val data = ncch(0x200, seed = 74)
        val cia = writeTemp("game.cia", buildCia(listOf(ChunkSpec(0, data))))
        val blocker = File(temp.root, "not-a-directory").apply { writeText("x") }
        val out = File(blocker, "game.cxi")

        val result = RetroCiaConverter.extractToCxi(cia, out)

        assertTrue(result is CiaExtractResult.Invalid)
        assertTrue(blocker.isFile)
        assertFalse(File(out.path + ".tmp").exists())
    }
}
