package com.huabi.lens.emulator

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * Robolectric tests for multi-system imports, storage paths, metadata
 * round-trips and version-1 GBA library compatibility in [GbaLibraryStore].
 * All ROMs are tiny synthetic byte arrays; no native emulator code runs.
 */
@RunWith(RobolectricTestRunner::class)
class GbaLibraryMultiSystemTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val root: File get() = File(ctx.filesDir, "emulator")

    @Before
    fun setUp() {
        root.deleteRecursively()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    // ------------------------------------------------------------ fixtures

    private fun gbaHeaderBytes(
        title: String = "POCKET QUEST",
        code: String = "AGBE",
        fixed: Int = 0x96,
        size: Int = 512,
    ): ByteArray {
        val bytes = ByteArray(size)
        val titleBytes = title.toByteArray(Charsets.US_ASCII)
        for (i in 0 until minOf(titleBytes.size, 12)) if (0xA0 + i < size) bytes[0xA0 + i] = titleBytes[i]
        val codeBytes = code.toByteArray(Charsets.US_ASCII)
        for (i in 0 until minOf(codeBytes.size, 4)) if (0xAC + i < size) bytes[0xAC + i] = codeBytes[i]
        if (0xB2 < size) bytes[0xB2] = fixed.toByte()
        return bytes
    }

    private fun gbBytes(title: String?, size: Int = 512, marker: Int = 0x11): ByteArray {
        val bytes = ByteArray(size)
        bytes[400] = marker.toByte()
        if (title != null) {
            val titleBytes = title.toByteArray(Charsets.US_ASCII)
            for (i in 0 until minOf(titleBytes.size, 16)) bytes[0x134 + i] = titleBytes[i]
        }
        return bytes
    }

    private fun nesBytes(size: Int = 512): ByteArray = ByteArray(size).also {
        it[0] = 0x4E.toByte()
        it[1] = 0x45.toByte()
        it[2] = 0x53.toByte()
        it[3] = 0x1A.toByte()
    }

    private fun ndsBytes(title: String, size: Int = 512, marker: Int = 0x22): ByteArray {
        val bytes = ByteArray(size)
        bytes[400] = marker.toByte()
        val ascii = title.toByteArray(Charsets.US_ASCII)
        for (i in 0 until minOf(ascii.size, 6)) {
            bytes[i * 2] = ascii[i]
            bytes[i * 2 + 1] = 0.toByte()
        }
        return bytes
    }

    private fun markerBytes(marker: Int, size: Int = 512, offset: Int = 100): ByteArray =
        ByteArray(size).also { it[offset] = marker.toByte() }

    private fun uriFor(name: String): Uri = Uri.parse("content://huabi.test.multisystem/$name")

    private fun registerBytes(uri: Uri, bytes: ByteArray) {
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(uri) { bytes.inputStream() }
    }

    private suspend fun importResult(bytes: ByteArray, name: String): GbaImportResult {
        val uri = uriFor("${UUID.randomUUID()}/$name")
        registerBytes(uri, bytes)
        return GbaLibraryStore.importRom(ctx, uri, name)
    }

    private suspend fun importRom(bytes: ByteArray, name: String): GbaRom {
        val result = importResult(bytes, name)
        assertTrue("expected Success for $name but was $result", result is GbaImportResult.Success)
        return (result as GbaImportResult.Success).rom
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    private fun assertNoTempLeftovers() {
        val leftovers = File(root, "tmp").listFiles()?.toList().orEmpty()
        assertTrue("unexpected temp files: $leftovers", leftovers.isEmpty())
    }

    private data class ImportCase(
        val system: ConsoleSystem,
        val displayName: String,
        val bytes: ByteArray,
        val expectedExtension: String,
        val expectedTitle: String,
        val expectedLanguage: String? = null,
    )

    private fun allSystemCases(): List<ImportCase> = listOf(
        ImportCase(
            ConsoleSystem.GBA,
            "Pocket Quest.gba",
            gbaHeaderBytes("POCKET QUEST", "AGBE"),
            "gba",
            "POCKET QUEST",
            "en",
        ),
        ImportCase(ConsoleSystem.GB, "Tetris.GBC", gbBytes("TETRIS", marker = 0x11), "gbc", "TETRIS"),
        ImportCase(ConsoleSystem.GB, "Pocket.gb", gbBytes(null, marker = 0x12), "gb", "Pocket"),
        ImportCase(ConsoleSystem.NDS, "Dragon.nds", ndsBytes("DRAGON"), "nds", "DRAGON"),
        ImportCase(ConsoleSystem.NES, "Contra.nes", nesBytes(), "nes", "Contra"),
        ImportCase(ConsoleSystem.SNES, "Dragon.SMC", markerBytes(0x71, offset = 300), "smc", "Dragon"),
        ImportCase(ConsoleSystem.PS1, "Disc One.BIN", markerBytes(0x72), "bin", "Disc One"),
        ImportCase(ConsoleSystem.PSP, "Portable.CSO", markerBytes(0x73, offset = 120), "cso", "Portable"),
        ImportCase(ConsoleSystem.N3DS, "Pocket.3DS", markerBytes(0x74, offset = 140), "3ds", "Pocket"),
    )

    // -------------------------------------------------------------- import

    @Test
    fun importsEverySystemStoresExtensionAndRoundTripsMetadata(): Unit = runBlocking {
        val cases = allSystemCases()
        val imported = ArrayList<Pair<ImportCase, GbaRom>>()
        for (case in cases) {
            val rom = importRom(case.bytes, case.displayName)
            imported += case to rom

            assertEquals(case.system, rom.system)
            assertEquals(case.expectedTitle, rom.title)
            assertEquals(case.displayName, rom.fileName)
            assertEquals(case.bytes.size.toLong(), rom.sizeBytes)
            assertEquals(sha256Hex(case.bytes), rom.id)
            assertEquals(case.expectedLanguage, rom.detectedLanguage)
            assertNull(rom.languageOverride)
            assertEquals(0L, rom.lastPlayedAtMs)
            assertEquals(0L, rom.playTimeMs)

            val stored = GbaLibraryStore.romFile(ctx, rom.id)
            assertNotNull("romFile missing for ${case.system}", stored)
            assertEquals(
                File(root, "roms/${rom.id}.${case.expectedExtension}").absolutePath,
                stored!!.absolutePath,
            )
            assertArrayEquals(case.bytes, stored.readBytes())
            assertEquals(rom, GbaLibraryStore.rom(ctx, rom.id))
            assertEquals(case.system, GbaLibraryStore.snapshot(ctx).first { it.id == rom.id }.system)
        }
        assertEquals(cases.size, GbaLibraryStore.snapshot(ctx).size)
        assertNoTempLeftovers()

        // Metadata on disk carries the system id and stored extension for every entry.
        val rootJson = JSONObject(File(root, "library.json").readText())
        assertEquals(GbaLibraryStore.LIBRARY_VERSION, rootJson.getInt("version"))
        val encoded = HashMap<String, JSONObject>()
        val romsArray = rootJson.getJSONArray("roms")
        for (i in 0 until romsArray.length()) {
            val obj = romsArray.getJSONObject(i)
            encoded[obj.getString("id")] = obj
        }
        for ((case, rom) in imported) {
            val obj = encoded[rom.id]
            assertNotNull("encoded metadata missing for ${case.system}", obj)
            val meta = obj!!
            assertEquals(case.system.id, meta.getString("system"))
            assertEquals(case.expectedExtension, meta.getString("romExtension"))
            assertEquals(case.displayName, meta.getString("fileName"))
        }

        // Re-importing the same bytes through another URI/name returns Duplicate and keeps the original.
        val gbcCase = imported.first { it.first.system == ConsoleSystem.GB && it.first.expectedExtension == "gbc" }
        val duplicate = importResult(gbcCase.first.bytes, "Renamed Copy.GBC")
        assertTrue("expected Duplicate but was $duplicate", duplicate is GbaImportResult.Duplicate)
        val duplicateRom = (duplicate as GbaImportResult.Duplicate).rom
        assertEquals(gbcCase.second, duplicateRom)
        assertEquals(ConsoleSystem.GB, duplicateRom.system)
        assertEquals(cases.size, GbaLibraryStore.snapshot(ctx).size)
        assertNoTempLeftovers()
    }

    @Test
    fun deletingNonGbaRomRemovesOnlyItsStoredFile(): Unit = runBlocking {
        val nes = importRom(nesBytes(), "Contra.nes")
        val ps1 = importRom(markerBytes(0x72), "Disc One.bin")
        val ps1File = GbaLibraryStore.romFile(ctx, ps1.id)!!
        assertTrue(ps1File.isFile)
        assertEquals(File(root, "roms/${ps1.id}.bin").absolutePath, ps1File.absolutePath)

        assertTrue(GbaLibraryStore.deleteRom(ctx, ps1.id))
        assertFalse(ps1File.exists())
        assertNull(GbaLibraryStore.romFile(ctx, ps1.id))
        assertNull(GbaLibraryStore.rom(ctx, ps1.id))

        assertEquals(listOf(nes.id), GbaLibraryStore.snapshot(ctx).map { it.id })
        val nesFile = GbaLibraryStore.romFile(ctx, nes.id)
        assertNotNull(nesFile)
        assertEquals(File(root, "roms/${nes.id}.nes").absolutePath, nesFile!!.absolutePath)
        assertArrayEquals(nesBytes(), nesFile.readBytes())

        // Second delete and malformed ids are rejected as before.
        assertFalse(GbaLibraryStore.deleteRom(ctx, ps1.id))
        assertFalse(GbaLibraryStore.deleteRom(ctx, "../evil"))
    }

    @Test
    fun duplicateAcrossSystemsKeepsOriginalGbaEntry(): Unit = runBlocking {
        // A real GBA header is also a size-valid PS1 disc image (no strict PS1 header checks).
        val sharedBytes = gbaHeaderBytes("POCKET QUEST", "AGBE")
        val original = importRom(sharedBytes, "dual.gba")
        assertEquals(ConsoleSystem.GBA, original.system)
        assertEquals(File(root, "roms/${original.id}.gba").absolutePath, GbaLibraryStore.romFile(ctx, original.id)!!.absolutePath)

        val duplicate = importResult(sharedBytes, "dual.chd")
        assertTrue("expected Duplicate but was $duplicate", duplicate is GbaImportResult.Duplicate)
        val dupRom = (duplicate as GbaImportResult.Duplicate).rom
        assertEquals(original, dupRom)
        assertEquals(ConsoleSystem.GBA, dupRom.system)
        assertEquals(1, GbaLibraryStore.snapshot(ctx).size)
        assertEquals(File(root, "roms/${original.id}.gba").absolutePath, GbaLibraryStore.romFile(ctx, original.id)!!.absolutePath)
        assertFalse(File(root, "roms/${original.id}.chd").exists())
        assertNoTempLeftovers()
    }

    // ------------------------------------------------------------- invalid

    @Test
    fun importRejectsUnknownExtensionsWithGuidanceAndInvalidNonGbaFiles(): Unit = runBlocking {
        val validHeader = gbaHeaderBytes()

        val unknown = importResult(validHeader, "readme.txt") as GbaImportResult.Invalid
        assertTrue(unknown.reason.contains("extension", ignoreCase = true))
        assertTrue(unknown.reason.contains(".gba"))
        assertTrue(unknown.reason.contains(".gbc"))
        assertTrue(unknown.reason.contains(".nds"))
        assertTrue(unknown.reason.contains(".3ds"))
        assertTrue(unknown.reason.contains(".cia"))

        val noExtension = importResult(validHeader, "romfile") as GbaImportResult.Invalid
        assertTrue(noExtension.reason.contains("extension", ignoreCase = true))

        val zip = importResult(validHeader, "Archive.ZIP") as GbaImportResult.Invalid
        assertEquals(
            "ZIP archives are not supported. Extract the game file and import it instead.",
            zip.reason,
        )

        val badNes = importResult(ByteArray(512), "bad.nes") as GbaImportResult.Invalid
        assertTrue(badNes.reason.contains("NES"))
        assertTrue(badNes.reason.contains("header"))

        val shortGb = importResult(ByteArray(100), "tiny.gb") as GbaImportResult.Invalid
        assertTrue(shortGb.reason.contains("too small", ignoreCase = true))

        val shortDisc = importResult(ByteArray(64), "tiny.chd") as GbaImportResult.Invalid
        assertTrue(shortDisc.reason.contains("too small", ignoreCase = true))

        // Non-GBA header validation is not accidentally strict: GB/SNES/PS1 bytes pass.
        assertTrue(GbaLibraryStore.snapshot(ctx).isEmpty())
        val roms = File(root, "roms")
        assertTrue(!roms.exists() || roms.listFiles()?.isEmpty() == true)
        assertNoTempLeftovers()
    }

    @Test
    fun invalidGbaReasonsStayExactAndReadable(): Unit = runBlocking {
        val small = importResult(gbaHeaderBytes(size = 64), "small.gba") as GbaImportResult.Invalid
        assertEquals("File is too small to be a GBA ROM.", small.reason)

        val badHeader = importResult(gbaHeaderBytes(fixed = 0x00), "bad.gba") as GbaImportResult.Invalid
        assertEquals("Not a valid GBA ROM: the cartridge header is missing or damaged.", badHeader.reason)

        assertTrue(GbaLibraryStore.snapshot(ctx).isEmpty())
        assertNoTempLeftovers()
    }

    // ------------------------------------------------------- legacy / JSON

    @Test
    fun legacyVersionOneLibraryLoadsAsGbaAndDeletesCleanly(): Unit = runBlocking {
        val romsDir = File(root, "roms").apply { mkdirs() }
        val legacyBytes = gbaHeaderBytes(title = "OLD SAVE", code = "AGBE")
        val legacyId = sha256Hex(legacyBytes)
        File(romsDir, "$legacyId.gba").writeBytes(legacyBytes)
        val lib = File(root, "library.json")
        lib.writeText(
            """
            {
              "version": 1,
              "settings": {"controlTheme": "DMG", "videoFilter": "SHARP", "haptics": true, "sound": true},
              "roms": [
                {"id": "$legacyId", "title": "Old Save", "fileName": "Old Save.gba",
                 "sizeBytes": ${legacyBytes.size}, "importedAtMs": 100, "lastPlayedAtMs": 200,
                 "playTimeMs": 300, "detectedLanguage": "en"}
              ]
            }
            """.trimIndent(),
        )

        val listed = GbaLibraryStore.snapshot(ctx)
        assertEquals(1, listed.size)
        val rom = listed[0]
        assertEquals(legacyId, rom.id)
        assertEquals("Old Save", rom.title)
        assertEquals("Old Save.gba", rom.fileName)
        assertEquals(ConsoleSystem.GBA, rom.system)
        assertEquals("en", rom.detectedLanguage)
        assertNull(rom.languageOverride)

        val file = GbaLibraryStore.romFile(ctx, legacyId)
        assertNotNull(file)
        assertEquals(File(romsDir, "$legacyId.gba").absolutePath, file!!.absolutePath)
        assertArrayEquals(legacyBytes, file.readBytes())

        // Duplicate detection sees the legacy content.
        val duplicate = importResult(legacyBytes, "Reimport.gba")
        assertTrue("expected Duplicate but was $duplicate", duplicate is GbaImportResult.Duplicate)
        assertEquals(legacyId, (duplicate as GbaImportResult.Duplicate).rom.id)
        assertEquals(1, GbaLibraryStore.snapshot(ctx).size)

        // Any metadata write migrates the entry to explicit system/romExtension fields.
        assertNotNull(GbaLibraryStore.renameRom(ctx, legacyId, "Renamed Legacy"))
        val migrated = JSONObject(lib.readText())
        val obj = migrated.getJSONArray("roms").getJSONObject(0)
        assertEquals("gba", obj.getString("system"))
        assertEquals("gba", obj.getString("romExtension"))
        assertEquals(GbaLibraryStore.LIBRARY_VERSION, migrated.getInt("version"))
        assertEquals("Renamed Legacy", GbaLibraryStore.rom(ctx, legacyId)?.title)
        assertEquals(ConsoleSystem.GBA, GbaLibraryStore.rom(ctx, legacyId)?.system)
        assertArrayEquals(legacyBytes, GbaLibraryStore.romFile(ctx, legacyId)!!.readBytes())

        assertTrue(GbaLibraryStore.deleteRom(ctx, legacyId))
        assertFalse(File(romsDir, "$legacyId.gba").exists())
        assertNull(GbaLibraryStore.romFile(ctx, legacyId))
        assertTrue(GbaLibraryStore.snapshot(ctx).isEmpty())
    }

    @Test
    fun libraryJsonDecodeHandlesSystemsExtensionsAndUnknownFallbacks(): Unit = runBlocking {
        val romsDir = File(root, "roms").apply { mkdirs() }
        val payloads = mapOf(
            "ndsone" to byteArrayOf(1, 2, 3),
            "gbcone" to byteArrayOf(4, 5, 6),
            "unknownsys" to byteArrayOf(7, 8, 9),
            "psxone" to byteArrayOf(10, 11, 12),
            "legacyid" to byteArrayOf(13, 14, 15),
            "badext" to byteArrayOf(16, 17, 18),
        )
        File(romsDir, "ndsone.nds").writeBytes(payloads.getValue("ndsone"))
        File(romsDir, "gbcone.gbc").writeBytes(payloads.getValue("gbcone"))
        File(romsDir, "unknownsys.gba").writeBytes(payloads.getValue("unknownsys"))
        File(romsDir, "psxone.pbp").writeBytes(payloads.getValue("psxone"))
        File(romsDir, "legacyid.gba").writeBytes(payloads.getValue("legacyid"))
        File(romsDir, "badext.gb").writeBytes(payloads.getValue("badext"))

        File(root, "library.json").writeText(
            """
            {
              "version": 2,
              "roms": [
                {"id": "ndsone", "title": "Nds", "fileName": "Nds.nds", "system": "nds"},
                {"id": "gbcone", "title": "Gbc", "fileName": "Gbc.gbc", "system": "gb", "romExtension": "GBC"},
                {"id": "unknownsys", "title": "Unknown", "fileName": "Unknown.bin", "system": "dreamcast", "romExtension": "bin"},
                {"id": "psxone", "title": "Psx", "fileName": "Psx.pbp", "system": "PS1", "romExtension": "pbp"},
                {"id": "legacyid", "title": "Legacy", "fileName": "Legacy.gba"},
                {"id": "badext", "title": "Bad Ext", "fileName": "Bad.gb", "system": "gb", "romExtension": "../evil"}
              ]
            }
            """.trimIndent(),
        )

        val byId = GbaLibraryStore.snapshot(ctx).associateBy { it.id }
        assertEquals(6, byId.size)
        assertEquals(ConsoleSystem.NDS, byId.getValue("ndsone").system)
        assertEquals(ConsoleSystem.GB, byId.getValue("gbcone").system)
        assertEquals(ConsoleSystem.GBA, byId.getValue("unknownsys").system)
        assertEquals(ConsoleSystem.PS1, byId.getValue("psxone").system)
        assertEquals(ConsoleSystem.GBA, byId.getValue("legacyid").system)
        assertEquals(ConsoleSystem.GB, byId.getValue("badext").system)

        val expectedFiles = mapOf(
            "ndsone" to "ndsone.nds",
            "gbcone" to "gbcone.gbc",
            "unknownsys" to "unknownsys.gba",
            "psxone" to "psxone.pbp",
            "legacyid" to "legacyid.gba",
            "badext" to "badext.gb",
        )
        for ((id, fileName) in expectedFiles) {
            val file = GbaLibraryStore.romFile(ctx, id)
            assertNotNull("romFile missing for $id", file)
            assertEquals(File(romsDir, fileName).absolutePath, file!!.absolutePath)
            assertArrayEquals(payloads.getValue(id), file.readBytes())
        }

        // Invalid/missing ids behave exactly as before.
        assertNull(GbaLibraryStore.romFile(ctx, "../bad"))
        assertNull(GbaLibraryStore.romFile(ctx, "missing"))

        // Deleting an entry with a defaulted/normalized extension removes the right file.
        assertTrue(GbaLibraryStore.deleteRom(ctx, "gbcone"))
        assertFalse(File(romsDir, "gbcone.gbc").exists())
        assertNull(GbaLibraryStore.romFile(ctx, "gbcone"))
        assertArrayEquals(payloads.getValue("ndsone"), GbaLibraryStore.romFile(ctx, "ndsone")!!.readBytes())
    }
}
