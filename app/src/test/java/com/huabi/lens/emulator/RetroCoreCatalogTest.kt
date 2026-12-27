package com.huabi.lens.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pure JVM checks for the bundled libretro core catalog and the packaged
 * `jniLibs` payloads. No Android runtime and no native library is loaded:
 * [RetroCoreCatalog.coreVariables] only constructs plain Kotlin data objects.
 */
class RetroCoreCatalogTest {

    private val knownAbis = setOf("arm64-v8a", "armeabi-v7a")
    private val forbiddenPayloadExtensions = setOf("zip", "bin", "rom", "cue")

    /** Locates the `app` module from either `app/` or the repository root. */
    private fun moduleDir(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "src/main/jniLibs").isDirectory) return dir
            if (File(dir, "app/src/main/jniLibs").isDirectory) return File(dir, "app")
            dir = dir.parentFile
        }
        throw AssertionError("Could not locate module dir from ${File("").absolutePath}")
    }

    private fun jniLibsDir(): File = File(moduleDir(), "src/main/jniLibs")

    private fun emulatorAssetsDir(): File = File(moduleDir(), "src/main/assets/emulator")

    // ------------------------------------------------------------ catalog shape

    @Test
    fun everyConsoleSystemHasExactlyOneSpec() {
        val systems = ConsoleSystem.values().toList()
        assertEquals(systems.size, RetroCoreCatalog.specs.size)
        assertEquals(systems.toSet(), RetroCoreCatalog.specs.map { it.system }.toSet())

        for (system in systems) {
            val spec = requireNotNull(RetroCoreCatalog.specFor(system)) { "Missing spec for $system" }
            assertEquals(system, spec.system)
            assertEquals("lib${spec.coreId}_libretro_android.so", spec.libraryName)
            assertTrue("${spec.coreId} has blank license", spec.license.isNotBlank())
            assertTrue("${spec.coreId} has bad source url", spec.sourceUrl.startsWith("https://"))
            assertTrue("${spec.coreId} has no ABIs", spec.supportedAbis.isNotEmpty())
            assertTrue(
                "${spec.coreId} lists an ABI more than once",
                spec.supportedAbis.size == spec.supportedAbis.toSet().size,
            )
            assertTrue(
                "${spec.coreId} lists an unknown ABI: ${spec.supportedAbis}",
                knownAbis.containsAll(spec.supportedAbis),
            )
        }
    }

    @Test
    fun expectedCorePerSystemAndLicenses() {
        val expectedCores = mapOf(
            ConsoleSystem.GBA to "mgba",
            ConsoleSystem.GB to "mgba",
            ConsoleSystem.NDS to "melondsds",
            ConsoleSystem.NES to "nestopia",
            ConsoleSystem.SNES to "bsnes",
            ConsoleSystem.PS1 to "pcsx_rearmed",
            ConsoleSystem.PSP to "ppsspp",
            ConsoleSystem.N3DS to "azahar",
        )
        val expectedLicenses = mapOf(
            ConsoleSystem.GBA to "MPL-2.0",
            ConsoleSystem.GB to "MPL-2.0",
            ConsoleSystem.NDS to "GPL-3.0-or-later",
            ConsoleSystem.NES to "GPL-2.0-or-later",
            ConsoleSystem.SNES to "GPL-3.0-only",
            ConsoleSystem.PS1 to "GPL-2.0-or-later",
            ConsoleSystem.PSP to "GPL-2.0-or-later",
            ConsoleSystem.N3DS to "GPL-3.0-or-later",
        )
        assertEquals(expectedCores, RetroCoreCatalog.specs.associate { it.system to it.coreId })
        assertEquals(expectedLicenses, RetroCoreCatalog.specs.associate { it.system to it.license })

        // GBA and GB share the same mGBA library file.
        val gba = requireNotNull(RetroCoreCatalog.specFor(ConsoleSystem.GBA))
        val gb = requireNotNull(RetroCoreCatalog.specFor(ConsoleSystem.GB))
        assertEquals(gba.libraryName, gb.libraryName)
        assertEquals(gba.coreId, gb.coreId)
        assertEquals(gba.sourceUrl, gb.sourceUrl)
    }

    @Test
    fun azaharIsArm64OnlyAndEveryOtherCoreShipsBothAbis() {
        val specs = RetroCoreCatalog.specs
        val azaharSpecs = specs.filter { it.coreId == "azahar" }
        assertEquals(1, azaharSpecs.size)
        val azahar = azaharSpecs.single()
        assertEquals(ConsoleSystem.N3DS, azahar.system)
        assertEquals(listOf("arm64-v8a"), azahar.supportedAbis)

        for (spec in specs.filter { it.coreId != "azahar" }) {
            assertEquals(
                "${spec.coreId} should ship both 32-bit and 64-bit ARM",
                setOf("arm64-v8a", "armeabi-v7a"),
                spec.supportedAbis.toSet(),
            )
        }
        assertFalse(
            "32-bit Azahar build must not exist in jniLibs",
            File(jniLibsDir(), "armeabi-v7a/libazahar_libretro_android.so").exists(),
        )
    }

    @Test
    fun needsBiosFlagsAndFriendlyHints() {
        val emDash = '\u2014'
        for (spec in RetroCoreCatalog.specs) {
            spec.biosHint?.let { hint ->
                assertTrue("${spec.system} biosHint is blank", hint.isNotBlank())
                assertFalse("${spec.system} biosHint contains an em dash", hint.contains(emDash))
            }
            val setup = requireNotNull(spec.setupHint) { "${spec.system} setupHint missing" }
            assertTrue("${spec.system} setupHint is blank", setup.isNotBlank())
            assertFalse("${spec.system} setupHint contains an em dash", setup.contains(emDash))
            assertFalse("${spec.system} license contains an em dash", spec.license.contains(emDash))
            assertFalse("${spec.system} sourceUrl contains an em dash", spec.sourceUrl.contains(emDash))
        }

        val needsBios = RetroCoreCatalog.specs.filter { it.needsBios }.map { it.system }.toSet()
        assertEquals(setOf(ConsoleSystem.NDS, ConsoleSystem.PS1, ConsoleSystem.N3DS), needsBios)
        assertNull(requireNotNull(RetroCoreCatalog.specFor(ConsoleSystem.NES)).biosHint)
        for (system in listOf(ConsoleSystem.GBA, ConsoleSystem.GB, ConsoleSystem.SNES, ConsoleSystem.PSP)) {
            val hint = requireNotNull(RetroCoreCatalog.specFor(system)).biosHint
            assertNotNull("$system should carry a helpful optional-files hint", hint)
        }
    }

    // ------------------------------------------------------- packaged payloads

    @Test
    fun packagedCoreLibrariesExistForEverySupportedAbi() {
        val jniDir = jniLibsDir()
        assertTrue("jniLibs is missing: ${jniDir.path}", jniDir.isDirectory)

        for (spec in RetroCoreCatalog.specs) {
            for (abi in spec.supportedAbis) {
                val file = File(jniDir, "$abi/${spec.libraryName}")
                assertTrue("Missing packaged core ${file.path}", file.isFile)
                assertTrue("Empty packaged core ${file.path}", file.length() > 0L)

                val header = ByteArray(20)
                file.inputStream().use { input ->
                    var read = 0
                    while (read < header.size) {
                        val n = input.read(header, read, header.size - read)
                        if (n < 0) break
                        read += n
                    }
                    assertEquals("Short ELF header in ${file.path}", header.size, read)
                }
                assertEquals("Not an ELF file: ${file.path}", 0x7F, header[0].toInt() and 0xFF)
                assertEquals("Not an ELF file: ${file.path}", 'E'.code, header[1].toInt() and 0xFF)
                assertEquals("Not an ELF file: ${file.path}", 'L'.code, header[2].toInt() and 0xFF)
                assertEquals("Not an ELF file: ${file.path}", 'F'.code, header[3].toInt() and 0xFF)
                assertEquals("Expected little-endian ELF: ${file.path}", 1, header[5].toInt())
                val machine = (header[18].toInt() and 0xFF) or ((header[19].toInt() and 0xFF) shl 8)
                if (abi == "arm64-v8a") {
                    assertEquals("Expected AArch64 ELF for ${file.path}", 0xB7, machine)
                } else {
                    assertEquals("Expected ARM ELF for ${file.path}", 0x28, machine)
                }
            }
        }
    }

    @Test
    fun jniLibsContainsExactlyTheCataloguedCoreFiles() {
        val jniDir = jniLibsDir()
        val expected = RetroCoreCatalog.specs
            .flatMap { spec -> spec.supportedAbis.map { abi -> "$abi/${spec.libraryName}" } }
            .toSet()
        val actual = jniDir.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(jniDir).invariantSeparatorsPath }
            .toSet()
        assertEquals("Unexpected or missing files under jniLibs", expected, actual)
        assertEquals(13, actual.size)
    }

    @Test
    fun noRomOrArchivePayloadsUnderJniLibsOrEmulatorAssets() {
        for (root in listOf(jniLibsDir(), emulatorAssetsDir())) {
            assertTrue("Missing directory ${root.path}", root.isDirectory)
            val offending = root.walkTopDown()
                .filter { it.isFile }
                .filter { it.extension.lowercase() in forbiddenPayloadExtensions }
                .map { it.relativeTo(root).invariantSeparatorsPath }
                .toList()
            assertTrue("Forbidden payloads under ${root.path}: $offending", offending.isEmpty())
        }
    }

    // ----------------------------------------------------- notices & licenses

    @Test
    fun noticeMentionsEveryCoreLibraryLicenseAndSource() {
        val noticeFile = File(emulatorAssetsDir(), "NOTICE.txt")
        assertTrue("NOTICE.txt is missing", noticeFile.isFile)
        val notice = noticeFile.readText()
        val flat = notice.replace(Regex("\\s+"), " ")

        for (spec in RetroCoreCatalog.specs.distinctBy { it.coreId }) {
            assertTrue("NOTICE.txt does not mention core ${spec.coreId}", notice.contains(spec.coreId))
            assertTrue(
                "NOTICE.txt does not mention library ${spec.libraryName}",
                notice.contains(spec.libraryName),
            )
            assertTrue("NOTICE.txt does not mention license ${spec.license}", notice.contains(spec.license))
            assertTrue(
                "NOTICE.txt does not mention source ${spec.sourceUrl}",
                notice.contains(spec.sourceUrl),
            )
        }
        assertTrue(
            "NOTICE.txt must state that no ROMs/BIOS/firmware are bundled",
            flat.contains("No game ROMs, BIOS files, firmware, encryption keys or system files are included"),
        )
        assertTrue("NOTICE.txt must mention ROMs", notice.contains("ROMs"))
        assertTrue("NOTICE.txt must mention BIOS", notice.contains("BIOS"))
        assertTrue("NOTICE.txt must mention LibretroDroid", notice.contains("LibretroDroid"))
        assertFalse("NOTICE.txt contains an em dash", notice.contains('\u2014'))
    }

    @Test
    fun requiredLicenseTextsAreBundled() {
        val assets = emulatorAssetsDir()
        val required = listOf(
            "LICENSE-MPL-2.0.txt",
            "LICENSE-GPL-2.0.txt",
            "LICENSE-GPL-3.0.txt",
            "LICENSE-LGPL-2.1.txt",
            "LICENSE-BSD-3-Clause.txt",
        )
        for (name in required) {
            val file = File(assets, name)
            assertTrue("Missing license text $name", file.isFile)
            assertTrue("Empty license text $name", file.length() > 100L)
        }
    }

    // ----------------------------------------------------------- core options

    @Test
    fun coreVariablesUseVerifiedKeysAndSafeDefaults() {
        for (system in listOf(ConsoleSystem.GBA, ConsoleSystem.GB, ConsoleSystem.NDS, ConsoleSystem.NES, ConsoleSystem.SNES, ConsoleSystem.PSP)) {
            assertEquals("$system should keep its core defaults", 0, RetroCoreCatalog.coreVariables(system).size)
        }

        assertEquals("NDS keeps the melonDS DS defaults", 0, RetroCoreCatalog.coreVariables(ConsoleSystem.NDS).size)

        val ps1 = RetroCoreCatalog.coreVariables(ConsoleSystem.PS1).associate { it.key to it.value }
        assertEquals("auto", ps1["pcsx_rearmed_bios"])
        assertEquals("auto", ps1["pcsx_rearmed_region"])

        val n3ds = RetroCoreCatalog.coreVariables(ConsoleSystem.N3DS).associate { it.key to it.value }
        // The bundled Azahar core is built with the CPU software renderer so
        // 3DS games render on OpenGL ES 3.1 devices without ES 3.2 shaders.
        assertEquals("Software", n3ds["citra_graphics_api"])
        assertEquals("Default Top-Bottom", n3ds["citra_layout_option"])
        assertEquals("100", n3ds["citra_cpu_clock_percentage"])

        // Every returned option carries a non-blank key, value and description.
        for (system in ConsoleSystem.values()) {
            for (variable in RetroCoreCatalog.coreVariables(system)) {
                assertTrue("${system}: blank variable key", !variable.key.isNullOrBlank())
                assertTrue("${system}: blank variable value", !variable.value.isNullOrBlank())
                assertTrue("${system}: blank variable description", !variable.description.isNullOrBlank())
            }
        }
    }
}
