package com.huabi.lens.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

/** Pure JVM tests for the emulator data models and the GBA header inspector. */
class GbaModelsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun headerBytes(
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

    @Test
    fun modelsHaveExpectedDefaults() {
        val settings = GbaSettings()
        assertEquals(GbaControlTheme.DMG, settings.controlTheme)
        assertEquals(GbaVideoFilter.SHARP, settings.videoFilter)
        assertTrue(settings.haptics)
        assertTrue(settings.sound)

        val rom = GbaRom(
            id = "abc",
            title = "Title",
            fileName = "title.gba",
            sizeBytes = 192L,
            importedAtMs = 10L,
        )
        assertEquals(0L, rom.lastPlayedAtMs)
        assertNull(rom.languageOverride)
        assertNull(rom.detectedLanguage)
        assertEquals(0L, rom.playTimeMs)
        assertEquals(ConsoleSystem.GBA, rom.system)

        // Positional construction with the original fields still defaults to GBA.
        val positional = GbaRom("abc", "Title", "title.gba", 192L, 10L)
        assertEquals(rom, positional)
        assertEquals(ConsoleSystem.GBA, positional.system)

        assertTrue(GbaCheat("c1", "Name", "code").enabled)
        val slot = GbaSaveSlotInfo("auto", 0L, hasState = false, hasScreenshot = false)
        assertEquals("auto", slot.key)
        assertFalse(slot.hasState)

        val results: List<GbaImportResult> = listOf(
            GbaImportResult.Success(rom),
            GbaImportResult.Duplicate(rom),
            GbaImportResult.Invalid("bad"),
            GbaImportResult.Error("io"),
        )
        assertEquals(4, results.size)
        assertTrue(results[0] is GbaImportResult.Success)
        assertTrue(results[1] is GbaImportResult.Duplicate)
        assertTrue(results[2] is GbaImportResult.Invalid)
        assertTrue(results[3] is GbaImportResult.Error)
        assertEquals(listOf("ARCADE", "DMG", "FAMICOM", "NEON"), GbaControlTheme.entries.map { it.name })
        assertEquals(listOf("SHARP", "LCD", "CRT", "SMOOTH"), GbaVideoFilter.entries.map { it.name })
    }

    @Test
    fun validHeaderIsAcceptedWithTitleCodeAndSize() {
        val info = GbaRomInspector.inspectHeader(headerBytes())
        assertNotNull(info)
        info!!
        assertEquals("POCKET QUEST", info.title)
        assertEquals("AGBE", info.gameCode)
        assertEquals("en", info.suggestedLanguage)

        // inspectHeader accepts a full-size ROM buffer too, not only the 192-byte header.
        val full = headerBytes(size = 4096)
        assertEquals(info, GbaRomInspector.inspectHeader(full))
    }

    @Test
    fun titleIsTrimmedAtNullAndSpacesWithBlankFallbackToEmpty() {
        val padded = headerBytes(title = "DEMO\u0000\u0000EXTRA")
        assertEquals("DEMO", GbaRomInspector.inspectHeader(padded)?.title)
        val spaced = headerBytes(title = "  SPACED    ")
        assertEquals("SPACED", GbaRomInspector.inspectHeader(spaced)?.title)
        val blank = headerBytes(title = "            ")
        val info = GbaRomInspector.inspectHeader(blank)
        assertNotNull(info)
        assertEquals("", info!!.title)
    }

    @Test
    fun missingSignatureMagicOrBadSizeIsRejected() {
        assertNull(GbaRomInspector.inspectHeader(ByteArray(191)))
        assertNull(GbaRomInspector.inspectHeader(headerBytes(fixed = 0x00)))
        assertNull(GbaRomInspector.inspectHeader(headerBytes(fixed = 0x95)))
        assertNull(GbaRomInspector.inspectHeader(headerBytes(fixed = 0xFF)))
        assertNull(GbaRomInspector.inspectHeader(headerBytes(code = "\u0001\u0002\u0003\u0004")))
        val blankCode = GbaRomInspector.inspectHeader(headerBytes(code = ""))
        assertNotNull(blankCode)
        assertEquals("", blankCode!!.gameCode)
        assertNull(blankCode.suggestedLanguage)
        assertEquals(192, GbaRomInspector.HEADER_SIZE)
        assertEquals(64L * 1024L * 1024L, GbaRomInspector.MAX_ROM_BYTES)
    }

    @Test
    fun gameCodeLastCharacterSuggestsLanguage() {
        assertEquals("ja", GbaRomInspector.inspectHeader(headerBytes(code = "AXVJ"))?.suggestedLanguage)
        assertEquals("zh", GbaRomInspector.inspectHeader(headerBytes(title = "HANZI QUEST", code = "AXVC"))?.suggestedLanguage)
        assertEquals(
            "zh-Hant",
            GbaRomInspector.inspectHeader(headerBytes(title = "DRAGON CHT", code = "AXVC"))?.suggestedLanguage,
        )
        assertEquals("ko", GbaRomInspector.inspectHeader(headerBytes(code = "AXVK"))?.suggestedLanguage)
        for (region in listOf('E', 'P', 'U', 'X')) {
            val info = GbaRomInspector.inspectHeader(headerBytes(code = "AGB$region"))
            assertEquals("en", info?.suggestedLanguage)
        }
    }

    @Test
    fun inspectFileRequiresRegularValidNonZipFileWithinSizeCap() {
        val valid = File(temp.root, "valid.gba")
        valid.writeBytes(headerBytes())
        val info = GbaRomInspector.inspect(valid)
        assertNotNull(info)
        assertEquals("POCKET QUEST", info!!.title)
        assertEquals("AGBE", info.gameCode)

        assertNull(GbaRomInspector.inspect(File(temp.root, "missing.gba")))

        val zipByName = File(temp.root, "renamed.zip")
        zipByName.writeBytes(headerBytes())
        assertNull("zip extension is rejected even with a valid header", GbaRomInspector.inspect(zipByName))
        val upperZip = File(temp.root, "ARCHIVE.ZIP")
        upperZip.writeBytes(headerBytes())
        assertNull(GbaRomInspector.inspect(upperZip))

        val tooSmall = File(temp.root, "short.gba")
        tooSmall.writeBytes(headerBytes(size = 100))
        assertNull(GbaRomInspector.inspect(tooSmall))

        val badMagic = File(temp.root, "bad.gba")
        badMagic.writeBytes(headerBytes(fixed = 0x00))
        assertNull(GbaRomInspector.inspect(badMagic))

        val directory = File(temp.root, "folder.gba").apply { mkdirs() }
        assertNull(GbaRomInspector.inspect(directory))

        val tooBig = File(temp.root, "huge.gba")
        tooBig.writeBytes(headerBytes())
        RandomAccessFile(tooBig, "rw").use { raf ->
            raf.setLength(GbaRomInspector.MAX_ROM_BYTES + 1L)
        }
        assertNull("ROM larger than 64 MB is rejected", GbaRomInspector.inspect(tooBig))

        val atCap = File(temp.root, "atcap.gba")
        atCap.writeBytes(headerBytes())
        RandomAccessFile(atCap, "rw").use { raf ->
            raf.setLength(GbaRomInspector.MAX_ROM_BYTES)
        }
        assertNotNull("64 MB exactly is allowed", GbaRomInspector.inspect(atCap))
    }
}
