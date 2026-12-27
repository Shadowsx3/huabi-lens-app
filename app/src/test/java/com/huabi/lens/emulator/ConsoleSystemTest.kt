package com.huabi.lens.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

/**
 * Pure JVM tests for [ConsoleSystem] extension mapping, the multi-system
 * [GbaRomInspector] overload and the shared import guidance messages.
 */
class ConsoleSystemTest {

    @get:Rule
    val temp = TemporaryFolder()

    // ------------------------------------------------------------ fixtures

    private fun gbaHeaderBytes(
        title: String = "POCKET QUEST",
        code: String = "AGBE",
        fixed: Int = 0x96,
        size: Int = 192,
    ): ByteArray {
        val bytes = ByteArray(size)
        val titleBytes = title.toByteArray(Charsets.US_ASCII)
        for (i in 0 until minOf(titleBytes.size, 12)) if (0xA0 + i < size) bytes[0xA0 + i] = titleBytes[i]
        val codeBytes = code.toByteArray(Charsets.US_ASCII)
        for (i in 0 until minOf(codeBytes.size, 4)) if (0xAC + i < size) bytes[0xAC + i] = codeBytes[i]
        if (0xB2 < size) bytes[0xB2] = fixed.toByte()
        return bytes
    }

    private fun gbBytes(title: String? = null, size: Int = 512, marker: Int = 0): ByteArray {
        val bytes = ByteArray(size)
        if (size > 400) bytes[400] = marker.toByte()
        if (title != null) {
            val titleBytes = title.toByteArray(Charsets.US_ASCII)
            for (i in 0 until minOf(titleBytes.size, 16)) {
                val offset = 0x134 + i
                if (offset < size) bytes[offset] = titleBytes[i]
            }
        }
        return bytes
    }

    private fun nesBytes(size: Int = 256, magic: ByteArray = byteArrayOf(0x4E, 0x45, 0x53, 0x1A)): ByteArray {
        val bytes = ByteArray(size)
        for (i in 0 until minOf(magic.size, size)) bytes[i] = magic[i]
        return bytes
    }

    private fun ndsBytes(title: String = "DRAGON", size: Int = 512, marker: Int = 0): ByteArray {
        val bytes = ByteArray(size)
        if (size > 400) bytes[400] = marker.toByte()
        val ascii = title.toByteArray(Charsets.US_ASCII)
        for (i in 0 until minOf(ascii.size, 6)) {
            val offset = i * 2
            if (offset + 1 < size) {
                bytes[offset] = ascii[i]
                bytes[offset + 1] = 0.toByte()
            }
        }
        return bytes
    }

    private fun baseBytes(system: ConsoleSystem): ByteArray = when (system) {
        ConsoleSystem.GBA -> gbaHeaderBytes(size = 512)
        ConsoleSystem.GB -> gbBytes(title = "POCKET", size = 512, marker = 0x11)
        ConsoleSystem.NDS -> ndsBytes(title = "DRAGON", size = 512, marker = 0x22)
        ConsoleSystem.NES -> nesBytes(size = 512)
        ConsoleSystem.SNES -> ByteArray(512) { i -> (i * 7 + 3).toByte() }
        ConsoleSystem.PS1 -> ByteArray(512) { 0x51.toByte() }
        ConsoleSystem.PSP -> ByteArray(512) { 0x52.toByte() }
        ConsoleSystem.N3DS -> ByteArray(512) { 0x53.toByte() }
    }

    private fun write(name: String, bytes: ByteArray): File =
        File(temp.root, name).also { it.writeBytes(bytes) }

    private fun assertSparseCap(system: ConsoleSystem) {
        val cap = GbaRomInspector.maxSizeBytes(system)
        val file = File(temp.root, "cap-${system.id}.rom")
        file.writeBytes(baseBytes(system))
        try {
            RandomAccessFile(file, "rw").use { it.setLength(cap) }
            assertNotNull("$system at cap $cap should be accepted", GbaRomInspector.inspect(file, system))
            RandomAccessFile(file, "rw").use { it.setLength(cap + 1L) }
            assertNull("$system above cap $cap should be rejected", GbaRomInspector.inspect(file, system))
        } finally {
            file.delete()
        }
    }

    // ------------------------------------------------------------- systems

    @Test
    fun enumIdsExtensionsAndOrderAreStable() {
        assertEquals(
            listOf("gba", "gb", "nds", "nes", "snes", "ps1", "psp", "3ds"),
            ConsoleSystem.entries.map { it.id },
        )
        assertEquals(
            listOf("GBA", "GB", "NDS", "NES", "SNES", "PS1", "PSP", "N3DS"),
            ConsoleSystem.entries.map { it.name },
        )
        assertEquals(listOf("gba"), ConsoleSystem.GBA.extensions)
        assertEquals(listOf("gb", "gbc"), ConsoleSystem.GB.extensions)
        assertEquals(listOf("nds"), ConsoleSystem.NDS.extensions)
        assertEquals(listOf("nes"), ConsoleSystem.NES.extensions)
        assertEquals(listOf("sfc", "smc"), ConsoleSystem.SNES.extensions)
        assertEquals(listOf("chd", "pbp", "bin", "img", "cue"), ConsoleSystem.PS1.extensions)
        assertEquals(listOf("iso", "cso"), ConsoleSystem.PSP.extensions)
        assertEquals(listOf("3ds", "cci", "cxi", "cia"), ConsoleSystem.N3DS.extensions)
        assertEquals(ConsoleSystem.entries.flatMap { it.extensions }, ConsoleSystem.allExtensions)
        assertEquals(
            listOf("gba", "gb", "gbc", "nds", "nes", "sfc", "smc", "chd", "pbp", "bin", "img", "cue", "iso", "cso", "3ds", "cci", "cxi", "cia"),
            ConsoleSystem.allExtensions,
        )
        assertEquals(ConsoleSystem.allExtensions.size, ConsoleSystem.allExtensions.toSet().size)
    }

    @Test
    fun forExtensionHandlesEverySupportedExtensionAndRejectsUnknown() {
        val expected = mapOf(
            "gba" to ConsoleSystem.GBA,
            "gb" to ConsoleSystem.GB,
            "gbc" to ConsoleSystem.GB,
            "nds" to ConsoleSystem.NDS,
            "nes" to ConsoleSystem.NES,
            "sfc" to ConsoleSystem.SNES,
            "smc" to ConsoleSystem.SNES,
            "chd" to ConsoleSystem.PS1,
            "pbp" to ConsoleSystem.PS1,
            "bin" to ConsoleSystem.PS1,
            "img" to ConsoleSystem.PS1,
            "cue" to ConsoleSystem.PS1,
            "iso" to ConsoleSystem.PSP,
            "cso" to ConsoleSystem.PSP,
            "3ds" to ConsoleSystem.N3DS,
            "cci" to ConsoleSystem.N3DS,
            "cxi" to ConsoleSystem.N3DS,
            "cia" to ConsoleSystem.N3DS,
        )
        for ((ext, system) in expected) {
            assertEquals(system, ConsoleSystem.forExtension(ext))
            assertEquals(system, ConsoleSystem.forExtension(ext.uppercase()))
            assertEquals(system, ConsoleSystem.forExtension(".$ext"))
            assertEquals(system, ConsoleSystem.forExtension(".${ext.uppercase()}"))
        }
        assertNull(ConsoleSystem.forExtension(""))
        assertNull(ConsoleSystem.forExtension("   "))
        assertNull(ConsoleSystem.forExtension("."))
        assertNull(ConsoleSystem.forExtension("zip"))
        assertNull(ConsoleSystem.forExtension("gba2"))
        assertNull(ConsoleSystem.forExtension("txt"))
        assertNull(ConsoleSystem.forExtension("ps1"))
    }

    @Test
    fun forFileNameUsesLastExtensionAndRejectsZipAndUnknown() {
        val expected = mapOf(
            "game.gba" to ConsoleSystem.GBA,
            "GAME.GBA" to ConsoleSystem.GBA,
            "pocket.gb" to ConsoleSystem.GB,
            "pocket.gbc" to ConsoleSystem.GB,
            "Pocket.GBc" to ConsoleSystem.GB,
            "dragon.nds" to ConsoleSystem.NDS,
            "contra.nes" to ConsoleSystem.NES,
            "chrono.sfc" to ConsoleSystem.SNES,
            "chrono.smc" to ConsoleSystem.SNES,
            "disc.chd" to ConsoleSystem.PS1,
            "eboot.pbp" to ConsoleSystem.PS1,
            "disc.bin" to ConsoleSystem.PS1,
            "disc.img" to ConsoleSystem.PS1,
            "portable.iso" to ConsoleSystem.PSP,
            "portable.cso" to ConsoleSystem.PSP,
            "game.3ds" to ConsoleSystem.N3DS,
            "game.cci" to ConsoleSystem.N3DS,
            "game.cxi" to ConsoleSystem.N3DS,
            "game.cia" to ConsoleSystem.N3DS,
            "My.Game.v2.gbc" to ConsoleSystem.GB,
            "folder.with.dots/game.gba" to ConsoleSystem.GBA,
            "C:\\roms\\game.nds" to ConsoleSystem.NDS,
        )
        for ((name, system) in expected) {
            assertEquals("forFileName($name)", system, ConsoleSystem.forFileName(name))
        }
        assertNull(ConsoleSystem.forFileName("archive.zip"))
        assertNull(ConsoleSystem.forFileName("ARCHIVE.ZIP"))
        assertNull(ConsoleSystem.forFileName("game.gba.zip"))
        assertNull(ConsoleSystem.forFileName("game.zip.gba.zip"))
        assertNull(ConsoleSystem.forFileName("game"))
        assertNull(ConsoleSystem.forFileName("game."))
        assertNull(ConsoleSystem.forFileName(""))
        assertNull(ConsoleSystem.forFileName("   "))
        assertNull(ConsoleSystem.forFileName("game.ps1"))
        assertNull(ConsoleSystem.forFileName("game.txt"))
        assertNull(ConsoleSystem.forFileName("game.gbax"))
    }

    @Test
    fun guidemessagesNameSupportedExtensionsWithoutEmDashes() {
        assertEquals(".gb, .gbc", RomImportMessages.supportedExtensionsLabel(ConsoleSystem.GB))
        assertEquals(".chd, .pbp, .bin, .img, .cue", RomImportMessages.supportedExtensionsLabel(ConsoleSystem.PS1))
        assertEquals(
            ConsoleSystem.allExtensions.joinToString(", ") { ".$it" },
            RomImportMessages.supportedExtensionsLabel(),
        )
        val all = RomImportMessages.unsupportedExtension()
        assertTrue(all.contains("Unsupported file extension"))
        assertTrue(all.contains(".gba"))
        assertTrue(all.contains(".gbc"))
        assertTrue(all.contains(".3ds"))
        assertTrue(all.contains(".cia"))
        val gb = RomImportMessages.unsupportedExtension(ConsoleSystem.GB)
        assertTrue(gb.contains("GB"))
        assertTrue(gb.contains(".gb, .gbc"))
        assertTrue(!gb.contains(".nes"))
        val messages = listOf(
            RomImportMessages.unsupportedExtension(),
            ConsoleSystem.entries.joinToString(" ") { RomImportMessages.unsupportedExtension(it) },
            RomImportMessages.zipArchive(),
            RomImportMessages.cueNeedsFolder(),
        )
        assertTrue(messages.none { it.contains('\u2014') || it.contains('\u2013') })
        assertEquals(
            "ZIP archives are not supported. Extract the game file and import it instead.",
            RomImportMessages.zipArchive(),
        )
    }

    // ----------------------------------------------------------- inspector

    @Test
    fun gbaInspectKeepsStrictHeaderForBothOverloads() {
        val valid = write("valid.gba", gbaHeaderBytes())
        val expected = GbaRomInspector.Info("POCKET QUEST", "AGBE", "en")
        assertEquals(expected, GbaRomInspector.inspect(valid))
        assertEquals(expected, GbaRomInspector.inspect(valid, ConsoleSystem.GBA))

        val zeroes = write("zeroes.gba", ByteArray(512))
        assertNull(GbaRomInspector.inspect(zeroes))
        assertNull(GbaRomInspector.inspect(zeroes, ConsoleSystem.GBA))

        val badFixed = write("bad-fixed.gba", gbaHeaderBytes(fixed = 0x00, size = 512))
        assertNull(GbaRomInspector.inspect(badFixed, ConsoleSystem.GBA))
        // The same bytes are fine for a system without strict header checks.
        assertNotNull(GbaRomInspector.inspect(badFixed, ConsoleSystem.PS1))
    }

    @Test
    fun gbAcceptsHomebrewAndParsesPrintableTitle() {
        val untitled = write("homebrew.gb", ByteArray(256))
        val untitledInfo = GbaRomInspector.inspect(untitled, ConsoleSystem.GB)
        assertNotNull(untitledInfo)
        val acceptedUntitled = untitledInfo!!
        assertEquals("", acceptedUntitled.title)
        assertEquals("", acceptedUntitled.gameCode)
        assertNull(acceptedUntitled.suggestedLanguage)

        val titled = write("tetris.gbc", gbBytes(title = "TETRIS", size = 512))
        val titledInfo = GbaRomInspector.inspect(titled, ConsoleSystem.GB)
        assertEquals(GbaRomInspector.Info("TETRIS", "", null), titledInfo)

        val nonPrintable = gbBytes(title = "POCKET", size = 512)
        nonPrintable[0x136] = 0x01.toByte()
        val garbled = write("garbled.gbc", nonPrintable)
        val garbledInfo = GbaRomInspector.inspect(garbled, ConsoleSystem.GB)
        assertNotNull(garbledInfo)
        val acceptedGarbled = garbledInfo!!
        assertEquals("", acceptedGarbled.title)
        assertNull(acceptedGarbled.suggestedLanguage)

        val shortTitle = gbBytes(title = "SHORT", size = 300)
        val shortInfo = GbaRomInspector.inspect(write("short-title.gb", shortTitle), ConsoleSystem.GB)
        assertNotNull(shortInfo)
        assertEquals("", shortInfo!!.title)
    }

    @Test
    fun nesRequiresMagicAndOtherSystemsAcceptSyntheticHeaders() {
        val nes = write("contra.nes", nesBytes())
        assertEquals(GbaRomInspector.Info("", "", null), GbaRomInspector.inspect(nes, ConsoleSystem.NES))
        val minimalNes = write("minimal.nes", nesBytes(size = 16))
        assertNotNull(GbaRomInspector.inspect(minimalNes, ConsoleSystem.NES))

        assertNull(GbaRomInspector.inspect(write("bad-magic.nes", nesBytes(magic = byteArrayOf(0x4E, 0x45, 0x53, 0x00))), ConsoleSystem.NES))
        assertNull(GbaRomInspector.inspect(write("bad-magic2.nes", ByteArray(256)), ConsoleSystem.NES))
        assertNull(GbaRomInspector.inspect(write("short.nes", nesBytes(size = 15)), ConsoleSystem.NES))

        val nds = write("dragon.nds", ndsBytes(title = "DRAGON"))
        assertEquals(GbaRomInspector.Info("DRAGON", "", null), GbaRomInspector.inspect(nds, ConsoleSystem.NDS))
        val nonAsciiNds = ndsBytes(title = "DRAGON")
        nonAsciiNds[0] = 0x00.toByte()
        nonAsciiNds[1] = 0x30.toByte() // U+3000 ideographic space is not printable ASCII
        val garbledNds = GbaRomInspector.inspect(write("garbled.nds", nonAsciiNds), ConsoleSystem.NDS)
        assertNotNull(garbledNds)
        assertEquals("", garbledNds!!.title)

        for (system in listOf(ConsoleSystem.SNES, ConsoleSystem.PS1, ConsoleSystem.PSP, ConsoleSystem.N3DS)) {
            val zeros = write("zeros-${system.id}.rom", ByteArray(256))
            val info = GbaRomInspector.inspect(zeros, system)
            assertNotNull("$system 256-byte synthetic file should be accepted", info)
            val accepted = info!!
            assertEquals("", accepted.title)
            assertEquals("", accepted.gameCode)
            assertNull(accepted.suggestedLanguage)
        }
    }

    @Test
    fun emptyShortMissingDirectoryAndZipAreRejectedForEverySystem() {
        val empty = write("empty.rom", ByteArray(0))
        val short = write("short.rom", ByteArray(255))
        val shortNes = write("short.nes", nesBytes(size = 15))
        val directory = File(temp.root, "folder.gba").apply { mkdirs() }
        val missing = File(temp.root, "missing.gba")
        val zipNamed = write("archive.zip", gbaHeaderBytes(size = 512))
        val zipUpper = write("ARCHIVE.ZIP", nesBytes(size = 512))
        for (system in ConsoleSystem.entries) {
            val minimum = GbaRomInspector.minSizeBytes(system)
            assertEquals(
                "$system minimum size",
                when (system) {
                    ConsoleSystem.GBA -> 192L
                    ConsoleSystem.NES -> 16L
                    else -> 256L
                },
                minimum,
            )
            assertNull("$system empty", GbaRomInspector.inspect(empty, system))
            assertNull("$system short", GbaRomInspector.inspect(short, system))
            assertNull("$system directory", GbaRomInspector.inspect(directory, system))
            assertNull("$system missing", GbaRomInspector.inspect(missing, system))
            assertNull("$system .zip", GbaRomInspector.inspect(zipNamed, system))
            assertNull("$system .ZIP", GbaRomInspector.inspect(zipUpper, system))
        }
        assertNull("NES 15 bytes", GbaRomInspector.inspect(shortNes, ConsoleSystem.NES))

        // One byte below each minimum is rejected, at the minimum accepted.
        val gb255 = write("min-1.gb", ByteArray(255))
        val gb256 = write("min.gb", ByteArray(256))
        assertNull(GbaRomInspector.inspect(gb255, ConsoleSystem.GB))
        assertNotNull(GbaRomInspector.inspect(gb256, ConsoleSystem.GB))

        val snes255 = write("min-1.sfc", ByteArray(255))
        val snes256 = write("min.sfc", ByteArray(256))
        assertNull(GbaRomInspector.inspect(snes255, ConsoleSystem.SNES))
        assertNotNull(GbaRomInspector.inspect(snes256, ConsoleSystem.SNES))

        val nds255 = write("min-1.nds", ByteArray(255))
        val nds256 = write("min.nds", ByteArray(256))
        assertNull(GbaRomInspector.inspect(nds255, ConsoleSystem.NDS))
        assertNotNull(GbaRomInspector.inspect(nds256, ConsoleSystem.NDS))

        val disc255 = write("min-1.chd", ByteArray(255))
        val disc256 = write("min.chd", ByteArray(256))
        assertNull(GbaRomInspector.inspect(disc255, ConsoleSystem.PS1))
        assertNotNull(GbaRomInspector.inspect(disc256, ConsoleSystem.PS1))
        assertNotNull(GbaRomInspector.inspect(disc256, ConsoleSystem.PSP))
        assertNotNull(GbaRomInspector.inspect(disc256, ConsoleSystem.N3DS))
    }

    @Test
    fun sizeCapsMatchEachSystemAndOversizeIsRejected() {
        assertEquals(64L * 1024L * 1024L, GbaRomInspector.MAX_ROM_BYTES)
        assertEquals(64L * 1024L * 1024L, GbaRomInspector.maxSizeBytes(ConsoleSystem.GBA))
        assertEquals(64L * 1024L * 1024L, GbaRomInspector.maxSizeBytes(ConsoleSystem.GB))
        assertEquals(64L * 1024L * 1024L, GbaRomInspector.maxSizeBytes(ConsoleSystem.NES))
        assertEquals(64L * 1024L * 1024L, GbaRomInspector.maxSizeBytes(ConsoleSystem.SNES))
        assertEquals(512L * 1024L * 1024L, GbaRomInspector.maxSizeBytes(ConsoleSystem.NDS))
        assertEquals(4L * 1024L * 1024L * 1024L, GbaRomInspector.maxSizeBytes(ConsoleSystem.PS1))
        assertEquals(4L * 1024L * 1024L * 1024L, GbaRomInspector.maxSizeBytes(ConsoleSystem.PSP))
        assertEquals(8L * 1024L * 1024L * 1024L, GbaRomInspector.maxSizeBytes(ConsoleSystem.N3DS))
        assertEquals("64 MB", GbaRomInspector.maxSizeLabel(ConsoleSystem.GBA))
        assertEquals("64 MB", GbaRomInspector.maxSizeLabel(ConsoleSystem.GB))
        assertEquals("64 MB", GbaRomInspector.maxSizeLabel(ConsoleSystem.NES))
        assertEquals("64 MB", GbaRomInspector.maxSizeLabel(ConsoleSystem.SNES))
        assertEquals("512 MB", GbaRomInspector.maxSizeLabel(ConsoleSystem.NDS))
        assertEquals("4 GB", GbaRomInspector.maxSizeLabel(ConsoleSystem.PS1))
        assertEquals("4 GB", GbaRomInspector.maxSizeLabel(ConsoleSystem.PSP))
        assertEquals("8 GB", GbaRomInspector.maxSizeLabel(ConsoleSystem.N3DS))

        for (system in ConsoleSystem.entries) assertSparseCap(system)

        // Legacy inspect(file) still enforces the 64 MB GBA cap.
        val huge = write("huge.gba", gbaHeaderBytes(size = 256))
        RandomAccessFile(huge, "rw").use { it.setLength(GbaRomInspector.MAX_ROM_BYTES + 1L) }
        assertNull(GbaRomInspector.inspect(huge))
        assertNull(GbaRomInspector.inspect(huge, ConsoleSystem.GBA))
    }
}
