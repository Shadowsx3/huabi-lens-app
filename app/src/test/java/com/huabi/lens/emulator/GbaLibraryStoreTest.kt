package com.huabi.lens.emulator

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Robolectric tests for [GbaLibraryStore]: SAF import/dedupe/delete, SRAM and
 * backup, save-state slots/timestamps/screenshots, cheats, settings and
 * corrupt-metadata fallback. All ROMs are tiny synthetic byte arrays.
 */
@RunWith(RobolectricTestRunner::class)
class GbaLibraryStoreTest {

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

    private fun uriFor(name: String): Uri = Uri.parse("content://huabi.test.emulator/$name")

    private fun registerBytes(uri: Uri, bytes: ByteArray) {
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(uri) { bytes.inputStream() }
    }

    private suspend fun importRom(bytes: ByteArray, name: String): GbaRom {
        val uri = uriFor("${UUID.randomUUID()}/$name")
        registerBytes(uri, bytes)
        val result = GbaLibraryStore.importRom(ctx, uri, name)
        assertTrue("expected Success but was $result", result is GbaImportResult.Success)
        return (result as GbaImportResult.Success).rom
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    // -------------------------------------------------------------- import

    @Test
    fun importCopiesRomAndDedupesByContentSha256(): Unit = runBlocking {
        val bytes = headerBytes("POCKET QUEST", "AGBE")
        val uri = uriFor("pocket.gba")
        registerBytes(uri, bytes)

        val result = GbaLibraryStore.importRom(ctx, uri, "Pocket Quest.gba")
        assertTrue(result is GbaImportResult.Success)
        val rom = (result as GbaImportResult.Success).rom
        assertEquals(sha256Hex(bytes), rom.id)
        assertEquals("POCKET QUEST", rom.title)
        assertEquals("Pocket Quest.gba", rom.fileName)
        assertEquals(bytes.size.toLong(), rom.sizeBytes)
        assertEquals("en", rom.detectedLanguage)
        assertNull(rom.languageOverride)
        assertEquals(0L, rom.lastPlayedAtMs)
        assertEquals(0L, rom.playTimeMs)
        assertTrue(rom.importedAtMs > 0L)

        assertEquals(listOf(rom), GbaLibraryStore.snapshot(ctx))
        assertEquals(rom, GbaLibraryStore.rom(ctx, rom.id))

        val stored = GbaLibraryStore.romFile(ctx, rom.id)
        assertNotNull(stored)
        assertEquals(File(root, "roms/${rom.id}.gba").absolutePath, stored!!.absolutePath)
        assertArrayEquals(bytes, stored.readBytes())
        assertTrue(GbaLibraryStore.romFile(ctx, "../bad") == null)
        assertTrue(GbaLibraryStore.romFile(ctx, "missing") == null)

        // Same bytes through a different uri/name: Duplicate, original entry untouched.
        val duplicateUri = uriFor("again.gba")
        registerBytes(duplicateUri, bytes)
        val duplicate = GbaLibraryStore.importRom(ctx, duplicateUri, "Renamed Copy.gba")
        assertTrue(duplicate is GbaImportResult.Duplicate)
        assertEquals(rom, (duplicate as GbaImportResult.Duplicate).rom)
        assertEquals(1, GbaLibraryStore.snapshot(ctx).size)
        assertEquals("POCKET QUEST", GbaLibraryStore.rom(ctx, rom.id)?.title)

        // No temp part files left behind.
        val leftovers = File(root, "tmp").listFiles()?.toList().orEmpty()
        assertTrue("unexpected temp files: $leftovers", leftovers.isEmpty())
    }

    @Test
    fun importUsesFileNameWithoutGbaWhenHeaderTitleIsBlank(): Unit = runBlocking {
        val blankTitle = headerBytes(title = "            ", code = "AGBE")
        val uri = uriFor("BlankTitle.gba")
        registerBytes(uri, blankTitle)

        val result = GbaLibraryStore.importRom(ctx, uri) // no displayName: resolved from the Uri
        assertTrue(result is GbaImportResult.Success)
        val rom = (result as GbaImportResult.Success).rom
        assertEquals("BlankTitle", rom.title)
        assertEquals("BlankTitle.gba", rom.fileName)

        val explicit = headerBytes(title = "            ", code = "AXVJ")
        val rom2 = importRom(explicit, "Explicit Name.gba")
        assertEquals("Explicit Name", rom2.title)
        assertEquals("ja", rom2.detectedLanguage)
    }

    @Test
    fun importRejectsInvalidFilesAndLeavesNothingBehind(): Unit = runBlocking {
        // Too small.
        val smallUri = uriFor("small.gba")
        registerBytes(smallUri, headerBytes(size = 64))
        val small = GbaLibraryStore.importRom(ctx, smallUri, "small.gba")
        assertTrue(small is GbaImportResult.Invalid)
        assertTrue((small as GbaImportResult.Invalid).reason.isNotBlank())

        // Wrong fixed signature byte.
        val badUri = uriFor("bad.gba")
        registerBytes(badUri, headerBytes(fixed = 0x00))
        val bad = GbaLibraryStore.importRom(ctx, badUri, "bad.gba")
        assertTrue(bad is GbaImportResult.Invalid)

        // Zip extension rejected by name even if contents look like a header.
        val zipUri = uriFor("archive.gba")
        registerBytes(zipUri, headerBytes())
        assertTrue(GbaLibraryStore.importRom(ctx, zipUri, "Archive.ZIP") is GbaImportResult.Invalid)

        assertTrue(GbaLibraryStore.snapshot(ctx).isEmpty())
        val roms = File(root, "roms")
        assertTrue(!roms.exists() || roms.listFiles()?.isEmpty() == true)
        val leftovers = File(root, "tmp").listFiles()?.toList().orEmpty()
        assertTrue("unexpected temp files: $leftovers", leftovers.isEmpty())
    }

    @Test
    fun importRejectsOversizeStreamAtSixtyFourMegabytes(): Unit = runBlocking {
        val totalBytes = GbaRomInspector.MAX_ROM_BYTES + 1024L * 1024L
        val zeros = ByteArray(64 * 1024)
        val hugeUri = uriFor("huge.gba")
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(hugeUri) {
            object : InputStream() {
                private var served = 0L
                override fun read(): Int = throw UnsupportedOperationException("bulk only")
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (served >= totalBytes) return -1
                    val n = minOf(len.toLong(), totalBytes - served, zeros.size.toLong()).toInt()
                    System.arraycopy(zeros, 0, b, off, n)
                    served += n
                    return n
                }
            }
        }
        val result = GbaLibraryStore.importRom(ctx, hugeUri, "huge.gba")
        assertTrue("expected Invalid but was $result", result is GbaImportResult.Invalid)
        assertTrue((result as GbaImportResult.Invalid).reason.contains("64"))
        assertTrue(GbaLibraryStore.snapshot(ctx).isEmpty())
        val leftovers = File(root, "tmp").listFiles()?.toList().orEmpty()
        assertTrue("unexpected temp files: $leftovers", leftovers.isEmpty())
    }

    @Test
    fun importReportsStreamErrorsGracefully(): Unit = runBlocking {
        val failingUri = uriFor("io-fail.gba")
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(failingUri) { throw IOException("boom") }
        val failed = GbaLibraryStore.importRom(ctx, failingUri, "io-fail.gba")
        assertTrue("expected Error but was $failed", failed is GbaImportResult.Error)
        assertEquals("boom", (failed as GbaImportResult.Error).message)

        // Unregistered content uri: Robolectric fails on read, which maps to Error too.
        val unregistered = GbaLibraryStore.importRom(ctx, uriFor("missing.gba"), "missing.gba")
        assertTrue("expected Error but was $unregistered", unregistered is GbaImportResult.Error)

        assertTrue(GbaLibraryStore.snapshot(ctx).isEmpty())
        val leftovers = File(root, "tmp").listFiles()?.toList().orEmpty()
        assertTrue("unexpected temp files: $leftovers", leftovers.isEmpty())
    }

    // ----------------------------------------------------- metadata & delete

    @Test
    fun metadataMutationsPersistAndSnapshotOrdersByActivity(): Unit = runBlocking {
        val first = importRom(headerBytes("FIRST", "AGBE"), "first.gba")
        val second = importRom(headerBytes("SECOND", "AXVJ"), "second.gba")
        assertEquals("ja", second.detectedLanguage)

        // Newest imported first; imports within the same millisecond tie-break by id deterministically.
        val afterImport = GbaLibraryStore.snapshot(ctx).map { it.id }
        assertEquals(setOf(first.id, second.id), afterImport.toSet())
        assertEquals(2, afterImport.size)

        val touched = GbaLibraryStore.touchPlayed(ctx, first.id, 5_000L)
        assertNotNull(touched)
        assertTrue(touched!!.lastPlayedAtMs > 0L)
        assertEquals(5_000L, touched.playTimeMs)
        assertEquals(listOf(first.id, second.id), GbaLibraryStore.snapshot(ctx).map { it.id })

        // Negative play time is ignored; positive accumulates.
        assertEquals(5_000L, GbaLibraryStore.touchPlayed(ctx, first.id, -100L)!!.playTimeMs)
        val accumulated = GbaLibraryStore.touchPlayed(ctx, first.id, 2_000L)!!
        assertEquals(7_000L, accumulated.playTimeMs)

        val renamed = GbaLibraryStore.renameRom(ctx, first.id, "  New Title  ")
        assertEquals("New Title", renamed?.title)
        assertNull(GbaLibraryStore.renameRom(ctx, first.id, "   "))
        assertEquals("New Title", GbaLibraryStore.rom(ctx, first.id)?.title)

        val override = GbaLibraryStore.setLanguageOverride(ctx, first.id, " zh-Hant ")
        assertEquals("zh-Hant", override?.languageOverride)
        assertNull(GbaLibraryStore.setLanguageOverride(ctx, first.id, "  ")!!.languageOverride)

        val detected = GbaLibraryStore.markDetectedLanguage(ctx, second.id, "ko")
        assertEquals("ko", detected?.detectedLanguage)
        assertNull(GbaLibraryStore.markDetectedLanguage(ctx, second.id, null)!!.detectedLanguage)

        // updateRom applies a transform but keeps the content-hash id fixed.
        val updated = GbaLibraryStore.updateRom(ctx, second.id) { it.copy(title = "Custom", id = "hack") }
        assertEquals(second.id, updated?.id)
        assertEquals("Custom", updated?.title)
        assertEquals("Custom", GbaLibraryStore.rom(ctx, second.id)?.title)

        assertNull(GbaLibraryStore.updateRom(ctx, "missing") { it })
        assertNull(GbaLibraryStore.touchPlayed(ctx, "missing"))
        assertNull(GbaLibraryStore.renameRom(ctx, "missing", "X"))
        assertNull(GbaLibraryStore.setLanguageOverride(ctx, "missing", "ja"))
    }

    @Test
    fun deleteRomRemovesFilesSavesStatesScreenshotsCheatsAndMetadata(): Unit = runBlocking {
        val rom = importRom(headerBytes(), "delete-me.gba")
        val id = rom.id
        assertTrue(GbaLibraryStore.writeSram(ctx, id, byteArrayOf(1, 2)))
        assertTrue(GbaLibraryStore.writeSram(ctx, id, byteArrayOf(3, 4)))
        assertTrue(GbaLibraryStore.writeState(ctx, id, GbaLibraryStore.SLOT_AUTO, byteArrayOf(5)))
        assertTrue(GbaLibraryStore.writeState(ctx, id, "1", byteArrayOf(6)))
        GbaLibraryStore.stateScreenshotFile(ctx, id, GbaLibraryStore.SLOT_AUTO)
            .writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))
        assertNotNull(GbaLibraryStore.addCheat(ctx, id, "Speed", "82000000 0001"))

        val romFile = GbaLibraryStore.romFile(ctx, id)!!
        assertTrue(romFile.isFile)
        assertTrue(File(root, "saves/$id.sav").isFile)
        assertTrue(File(root, "saves/$id.sav.bak").isFile)

        assertTrue(GbaLibraryStore.deleteRom(ctx, id))

        assertFalse(romFile.exists())
        assertNull(GbaLibraryStore.romFile(ctx, id))
        assertFalse(File(root, "saves/$id.sav").exists())
        assertFalse(File(root, "saves/$id.sav.bak").exists())
        assertFalse(File(root, "states/${id}_auto.state").exists())
        assertFalse(File(root, "states/${id}_1.state").exists())
        assertFalse(File(root, "states/${id}_auto.png").exists())
        assertTrue(GbaLibraryStore.snapshot(ctx).isEmpty())
        assertNull(GbaLibraryStore.rom(ctx, id))
        assertTrue(GbaLibraryStore.cheats(ctx, id).isEmpty())
        assertNull(GbaLibraryStore.readSram(ctx, id))
        assertTrue(GbaLibraryStore.stateSlots(ctx, id).none { it.hasState || it.hasScreenshot })

        // Second delete and malformed ids are false.
        assertFalse(GbaLibraryStore.deleteRom(ctx, id))
        assertFalse(GbaLibraryStore.deleteRom(ctx, "../evil"))
        assertFalse(GbaLibraryStore.deleteRom(ctx, ""))
    }

    @Test
    fun deletingOneRomLeavesOthersIntact(): Unit = runBlocking {
        val keep = importRom(headerBytes("KEEP", "AGBE"), "keep.gba")
        val drop = importRom(headerBytes("DROP", "AXVJ"), "drop.gba")
        GbaLibraryStore.writeSram(ctx, keep.id, byteArrayOf(9))
        GbaLibraryStore.writeSram(ctx, drop.id, byteArrayOf(8))
        GbaLibraryStore.writeState(ctx, keep.id, "1", byteArrayOf(1))
        GbaLibraryStore.writeState(ctx, drop.id, "1", byteArrayOf(2))

        assertTrue(GbaLibraryStore.deleteRom(ctx, drop.id))
        assertEquals(listOf(keep.id), GbaLibraryStore.snapshot(ctx).map { it.id })
        assertArrayEquals(byteArrayOf(9), GbaLibraryStore.readSram(ctx, keep.id))
        assertArrayEquals(byteArrayOf(1), GbaLibraryStore.readState(ctx, keep.id, "1"))
        assertTrue(GbaLibraryStore.romFile(ctx, keep.id)!!.isFile)
    }

    // ---------------------------------------------------------------- SRAM

    @Test
    fun sramWriteKeepsPreviousSaveAsBackupAndReadsBack(): Unit = runBlocking {
        val rom = importRom(headerBytes(), "sram.gba")
        val id = rom.id
        assertNull(GbaLibraryStore.readSram(ctx, id))

        val first = byteArrayOf(1, 2, 3, 4)
        assertTrue(GbaLibraryStore.writeSram(ctx, id, first))
        assertArrayEquals(first, GbaLibraryStore.readSram(ctx, id))
        val sav = File(root, "saves/$id.sav")
        val bak = File(root, "saves/$id.sav.bak")
        assertTrue(sav.isFile)
        assertArrayEquals(first, sav.readBytes())
        assertFalse(".bak is only created once there is a previous save", bak.exists())

        val second = byteArrayOf(9, 8, 7)
        assertTrue(GbaLibraryStore.writeSram(ctx, id, second))
        assertArrayEquals(second, GbaLibraryStore.readSram(ctx, id))
        assertTrue(bak.isFile)
        assertArrayEquals(first, bak.readBytes())

        val third = byteArrayOf(4)
        assertTrue(GbaLibraryStore.writeSram(ctx, id, third))
        assertArrayEquals(third, GbaLibraryStore.readSram(ctx, id))
        assertArrayEquals("backup holds the save replaced by the latest write", second, bak.readBytes())

        // Empty save is a valid payload.
        assertTrue(GbaLibraryStore.writeSram(ctx, id, ByteArray(0)))
        assertArrayEquals(ByteArray(0), GbaLibraryStore.readSram(ctx, id))

        assertFalse(GbaLibraryStore.writeSram(ctx, "../evil", byteArrayOf(1)))
        assertNull(GbaLibraryStore.readSram(ctx, "../evil"))
    }

    // -------------------------------------------------------------- states

    @Test
    fun stateSlotsAlwaysFiveInOrderAndTrackTimestampsAndScreenshots(): Unit = runBlocking {
        val rom = importRom(headerBytes(), "states.gba")
        val id = rom.id
        assertEquals(listOf("auto", "1", "2", "3", "4"), GbaLibraryStore.MANUAL_SLOTS.let { listOf(GbaLibraryStore.SLOT_AUTO) + it })
        assertEquals("auto", GbaLibraryStore.SLOT_AUTO)

        val empty = GbaLibraryStore.stateSlots(ctx, id)
        assertEquals(listOf("auto", "1", "2", "3", "4"), empty.map { it.key })
        assertTrue(empty.none { it.hasState || it.hasScreenshot || it.savedAtMs != 0L })

        val payload = byteArrayOf(0x11, 0x22, 0x33)
        val before = System.currentTimeMillis()
        assertTrue(GbaLibraryStore.writeState(ctx, id, GbaLibraryStore.SLOT_AUTO, payload))
        val after = System.currentTimeMillis()
        assertArrayEquals(payload, GbaLibraryStore.readState(ctx, id, "auto"))
        val statePath = File(root, "states/${id}_auto.state")
        assertTrue(statePath.isFile)

        val shot = GbaLibraryStore.stateScreenshotFile(ctx, id, "auto")
        assertEquals(File(root, "states/${id}_auto.png").absolutePath, shot.absolutePath)
        shot.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))

        assertTrue(GbaLibraryStore.writeState(ctx, id, "2", byteArrayOf(7)))

        val slots = GbaLibraryStore.stateSlots(ctx, id)
        assertEquals(5, slots.size)
        val auto = slots.first { it.key == "auto" }
        assertTrue(auto.hasState)
        assertTrue(auto.hasScreenshot)
        assertTrue("timestamp ${auto.savedAtMs} should be within $before..$after", auto.savedAtMs in before..after)
        val two = slots.first { it.key == "2" }
        assertTrue(two.hasState)
        assertFalse(two.hasScreenshot)
        assertTrue(two.savedAtMs > 0L)
        val one = slots.first { it.key == "1" }
        assertFalse(one.hasState)
        assertFalse(one.hasScreenshot)
        assertEquals(0L, one.savedAtMs)
        assertFalse(slots.first { it.key == "3" }.hasState)
        assertFalse(slots.first { it.key == "4" }.hasState)

        // Metadata timestamp wins over the file's modified time and survives a reload.
        statePath.setLastModified(1_000L)
        val reloaded = GbaLibraryStore.stateSlots(ctx, id).first { it.key == "auto" }
        assertEquals(auto.savedAtMs, reloaded.savedAtMs)

        // The library metadata really carries the slot timestamp.
        val libraryText = File(root, "library.json").readText()
        assertTrue(libraryText.contains("\"auto\""))
        assertTrue(libraryText.contains("\"version\""))

        // Invalid slots are rejected.
        assertFalse(GbaLibraryStore.writeState(ctx, id, "9", byteArrayOf(1)))
        assertFalse(GbaLibraryStore.writeState(ctx, id, "../auto", byteArrayOf(1)))
        assertNull(GbaLibraryStore.readState(ctx, id, "9"))
        assertNull(GbaLibraryStore.readState(ctx, id, "auto2"))
        assertFalse(GbaLibraryStore.deleteState(ctx, id, "9"))

        // Deleting a slot removes the state, screenshot and timestamp.
        assertTrue(GbaLibraryStore.deleteState(ctx, id, "auto"))
        assertNull(GbaLibraryStore.readState(ctx, id, "auto"))
        assertFalse(statePath.exists())
        assertFalse(shot.exists())
        val autoAfterDelete = GbaLibraryStore.stateSlots(ctx, id).first { it.key == "auto" }
        assertFalse(autoAfterDelete.hasState)
        assertFalse(autoAfterDelete.hasScreenshot)
        assertEquals(0L, autoAfterDelete.savedAtMs)
        assertFalse("second delete has nothing left to remove", GbaLibraryStore.deleteState(ctx, id, "auto"))
    }

    @Test
    fun clearAllStatesRemovesEverySlotAndTimestamp(): Unit = runBlocking {
        val rom = importRom(headerBytes(), "clear.gba")
        val id = rom.id
        assertTrue(GbaLibraryStore.writeState(ctx, id, GbaLibraryStore.SLOT_AUTO, byteArrayOf(1)))
        assertTrue(GbaLibraryStore.writeState(ctx, id, "1", byteArrayOf(2)))
        assertTrue(GbaLibraryStore.writeState(ctx, id, "4", byteArrayOf(3)))
        GbaLibraryStore.stateScreenshotFile(ctx, id, "4").writeBytes(byteArrayOf(9))
        GbaLibraryStore.stateScreenshotFile(ctx, id, "auto").writeBytes(byteArrayOf(8))

        GbaLibraryStore.clearAllStates(ctx, id)

        assertTrue(GbaLibraryStore.stateSlots(ctx, id).none { it.hasState || it.hasScreenshot || it.savedAtMs != 0L })
        assertNull(GbaLibraryStore.readState(ctx, id, "auto"))
        assertNull(GbaLibraryStore.readState(ctx, id, "1"))
        assertNull(GbaLibraryStore.readState(ctx, id, "4"))
        assertFalse(GbaLibraryStore.stateScreenshotFile(ctx, id, "auto").exists())
        assertTrue(File(root, "states").listFiles()?.isEmpty() ?: true)

        // The ROM itself is untouched and new states still work.
        assertNotNull(GbaLibraryStore.rom(ctx, id))
        assertNotNull(GbaLibraryStore.romFile(ctx, id))
        assertTrue(GbaLibraryStore.writeState(ctx, id, "1", byteArrayOf(5)))
        assertEquals(1, GbaLibraryStore.stateSlots(ctx, id).count { it.hasState })
    }

    // -------------------------------------------------------------- cheats

    @Test
    fun cheatsAddSaveAndToggleRoundTrip(): Unit = runBlocking {
        val rom = importRom(headerBytes(), "cheats.gba")
        val id = rom.id
        assertTrue(GbaLibraryStore.cheats(ctx, id).isEmpty())
        assertNull(GbaLibraryStore.addCheat(ctx, id, "Empty", "   "))
        assertNull(GbaLibraryStore.addCheat(ctx, "missing", "Unknown rom", "82000000 0001"))
        assertTrue(GbaLibraryStore.cheats(ctx, "missing").isEmpty())

        val added = GbaLibraryStore.addCheat(ctx, id, "  Infinite HP  ", " 82000000 1234 ")
        assertNotNull(added)
        added!!
        assertTrue(added.id.isNotBlank())
        assertEquals("Infinite HP", added.name)
        assertEquals("82000000 1234", added.code)
        assertTrue(added.enabled)
        assertEquals(listOf(added), GbaLibraryStore.cheats(ctx, id))

        val second = GbaLibraryStore.addCheat(ctx, id, "Max Coins", "82000001 9999")
        assertNotNull(second)
        second!!
        assertNotEquals(added.id, second.id)
        assertEquals(listOf(added, second), GbaLibraryStore.cheats(ctx, id))

        GbaLibraryStore.saveCheats(ctx, id, listOf(added.copy(enabled = false), second))
        val saved = GbaLibraryStore.cheats(ctx, id)
        assertEquals(2, saved.size)
        assertFalse(saved[0].enabled)
        assertEquals(added.code, saved[0].code)
        assertEquals("Max Coins", saved[1].name)

        // Blank-code entries are dropped and blank ids are generated.
        GbaLibraryStore.saveCheats(
            ctx,
            id,
            listOf(GbaCheat("", "  Padded  ", "  code  "), GbaCheat("bad", "No Code", "   ")),
        )
        val normalized = GbaLibraryStore.cheats(ctx, id)
        assertEquals(1, normalized.size)
        assertTrue(normalized[0].id.isNotBlank())
        assertEquals("Padded", normalized[0].name)
        assertEquals("code", normalized[0].code)
        assertTrue(normalized[0].enabled)
    }

    // ------------------------------------------------------------ settings

    @Test
    fun settingsRoundTripToDiskWithDefaults(): Unit = runBlocking {
        assertEquals(GbaSettings(), GbaLibraryStore.settings(ctx))

        val custom = GbaSettings(
            controlTheme = GbaControlTheme.NEON,
            videoFilter = GbaVideoFilter.CRT,
            haptics = false,
            sound = false,
        )
        GbaLibraryStore.saveSettings(ctx, custom)
        assertEquals(custom, GbaLibraryStore.settings(ctx))

        // Other mutations keep the saved settings.
        val rom = importRom(headerBytes(), "settings.gba")
        GbaLibraryStore.addCheat(ctx, rom.id, "HP", "82000000 0001")
        assertEquals(custom, GbaLibraryStore.settings(ctx))

        val second = GbaSettings(GbaControlTheme.FAMICOM, GbaVideoFilter.SMOOTH)
        GbaLibraryStore.saveSettings(ctx, second)
        assertEquals(second, GbaLibraryStore.settings(ctx))
        assertTrue(second.haptics)
        assertTrue(second.sound)
    }

    @Test
    fun controllerBindingsRoundTripAndInvalidOverridesAreDropped(): Unit = runBlocking {
        // Defaults carry no overrides, preserving the original L3/R3 shortcuts.
        assertTrue(GbaLibraryStore.settings(ctx).controllerBindings.isEmpty())

        val raw = mapOf(
            "L3" to "OPEN_LOG",
            "R3" to "NONE",
            "L2" to "TOGGLE_FAST_FORWARD",
            "R2" to "NOT_AN_ACTION",
            "GUIDE" to "OPEN_MENU",
            "BOGUS" to "SCAN_SCREEN",
        )
        GbaLibraryStore.saveSettings(ctx, GbaSettings(controllerBindings = raw))
        val expected = mapOf(
            "L3" to "OPEN_LOG",
            "R3" to "NONE",
            "L2" to "TOGGLE_FAST_FORWARD",
            "GUIDE" to "OPEN_MENU",
        )
        assertEquals(expected, GbaLibraryStore.settings(ctx).controllerBindings)
        // Persisted JSON carries only valid, non-default overrides.
        val lib = File(root, "library.json").readText()
        assertTrue(lib.contains("\"controllerBindings\""))
        assertTrue(lib.contains("\"OPEN_LOG\""))
        assertFalse(lib.contains("NOT_AN_ACTION"))
        assertFalse(lib.contains("BOGUS"))
        // Defaults for the untouched fields stay intact.
        assertEquals(GbaControlTheme.DMG, GbaLibraryStore.settings(ctx).controlTheme)
        assertTrue(GbaLibraryStore.settings(ctx).sound)
    }

    // ---------------------------------------------------- corrupt metadata

    @Test
    fun corruptLibraryJsonFallsBackToDefaultsAndIsRepairedOnNextWrite(): Unit = runBlocking {
        val rom = importRom(headerBytes(), "corrupt.gba")
        assertNotNull(GbaLibraryStore.addCheat(ctx, rom.id, "HP", "82000000 0001"))
        GbaLibraryStore.saveSettings(ctx, GbaSettings(GbaControlTheme.ARCADE, GbaVideoFilter.LCD, false, false))
        val lib = File(root, "library.json")
        assertTrue(lib.isFile)

        lib.writeText("{ this is not valid json !!!")
        assertTrue(GbaLibraryStore.snapshot(ctx).isEmpty())
        assertNull(GbaLibraryStore.rom(ctx, rom.id))
        assertTrue(GbaLibraryStore.cheats(ctx, rom.id).isEmpty())
        assertEquals(GbaSettings(), GbaLibraryStore.settings(ctx))
        assertEquals(5, GbaLibraryStore.stateSlots(ctx, rom.id).size)

        // Next write replaces the corrupt document with valid metadata.
        GbaLibraryStore.saveSettings(ctx, GbaSettings(GbaControlTheme.FAMICOM))
        assertEquals(GbaControlTheme.FAMICOM, GbaLibraryStore.settings(ctx).controlTheme)
        val repaired = lib.readText()
        assertTrue(repaired.contains("\"FAMICOM\""))
        assertTrue(GbaLibraryStore.snapshot(ctx).isEmpty())

        // Truncated / empty files are also safe.
        lib.writeText("")
        assertEquals(GbaSettings(), GbaLibraryStore.settings(ctx))
        assertTrue(GbaLibraryStore.snapshot(ctx).isEmpty())
    }

    @Test
    fun partiallyInvalidLibraryJsonKeepsValidEntriesAndDefaultsBadFields(): Unit = runBlocking {
        val lib = File(root, "library.json")
        lib.parentFile?.mkdirs()
        lib.writeText(
            """
            {
              "version": 1,
              "settings": {"controlTheme": "BOGUS", "videoFilter": "CRT", "haptics": false},
              "roms": [
                {"id": "../escape", "title": "Bad id"},
                {"id": "abc123", "title": "Partial", "fileName": "p.gba", "sizeBytes": 192,
                 "importedAtMs": 50, "lastPlayedAtMs": 10, "playTimeMs": 250,
                 "states": {"auto": 1234, "9": 999},
                 "cheats": [{"id": "c1", "name": "HP", "code": "82000000 0001", "enabled": false},
                            {"id": "c2", "name": "Blank", "code": "  "}]}
              ]
            }
            """.trimIndent(),
        )
        val settings = GbaLibraryStore.settings(ctx)
        assertEquals(GbaControlTheme.DMG, settings.controlTheme)
        assertEquals(GbaVideoFilter.CRT, settings.videoFilter)
        assertFalse(settings.haptics)
        assertTrue(settings.sound)

        val roms = GbaLibraryStore.snapshot(ctx)
        assertEquals(1, roms.size)
        val rom = roms[0]
        assertEquals("abc123", rom.id)
        assertEquals("Partial", rom.title)
        assertEquals("p.gba", rom.fileName)
        assertEquals(192L, rom.sizeBytes)
        assertEquals(50L, rom.importedAtMs)
        assertEquals(10L, rom.lastPlayedAtMs)
        assertEquals(250L, rom.playTimeMs)
        assertNull(rom.detectedLanguage)
        assertNull(rom.languageOverride)

        val cheats = GbaLibraryStore.cheats(ctx, "abc123")
        assertEquals(1, cheats.size)
        assertEquals("c1", cheats[0].id)
        assertFalse(cheats[0].enabled)

        assertFalse(GbaLibraryStore.deleteRom(ctx, "../escape"))
    }
}
