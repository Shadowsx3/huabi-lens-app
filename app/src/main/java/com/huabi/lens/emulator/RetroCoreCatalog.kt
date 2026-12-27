package com.huabi.lens.emulator

import android.content.Context
import android.os.Build
import android.util.Log
import com.huabi.lens.BuildConfig
import com.swordfish.libretrodroid.Variable
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * Catalog metadata for one libretro core bundled with the app.
 *
 * @property system console handled by this core.
 * @property coreId short stable id, also the libretro buildbot name.
 * @property libraryName file name packaged under `jniLibs/<abi>/` and `lib/<abi>/` in the APK.
 * @property supportedAbis device ABIs that ship this core, most preferred first.
 * @property needsBios true when optional user-owned system files are commonly recommended for
 *   solid compatibility on this console (no BIOS, firmware, keys or ROMs are ever bundled).
 * @property biosHint friendly one-paragraph note for an optional console help sheet; null when
 *   there is nothing useful to say about system files.
 * @property license SPDX-style license identifier of the upstream core.
 * @property sourceUrl upstream project repository.
 * @property setupHint short friendly "how to start" line for the optional console help sheet.
 */
data class RetroCoreSpec(
    val system: ConsoleSystem,
    val coreId: String,
    val libraryName: String,
    val supportedAbis: List<String>,
    val needsBios: Boolean,
    val biosHint: String?,
    val license: String,
    val sourceUrl: String,
    val setupHint: String? = null,
)

/**
 * Single source of truth for the bundled libretro cores: which core serves each
 * [ConsoleSystem], where its native library lives, how it is resolved/extracted
 * for LibretroDroid, and which conservative core options are safe defaults.
 *
 * All cores are downloaded from the libretro nightly buildbot and shipped as
 * `jniLibs/<abi>/lib<core>_libretro_android.so`. Nothing is downloaded at
 * runtime: [coreFileFor] only reads the installed APK or its extracted native
 * libraries and falls back to extracting the packaged `.so` once into
 * `filesDir/cores/` using a temporary file and an atomic rename.
 */
object RetroCoreCatalog {

    private const val TAG = "RetroCoreCatalog"

    private val BOTH_ARM_ABIS = listOf("arm64-v8a", "armeabi-v7a")
    private val ARM64_ONLY = listOf("arm64-v8a")

    /**
     * One spec per [ConsoleSystem]. GBA and GB share the mGBA core and library
     * file, but each console keeps its own entry (and its own hints/options).
     */
    val specs: List<RetroCoreSpec> = listOf(
        RetroCoreSpec(
            system = ConsoleSystem.GBA,
            coreId = "mgba",
            libraryName = "libmgba_libretro_android.so",
            supportedAbis = BOTH_ARM_ABIS,
            needsBios = false,
            biosHint = "Optional: a real Game Boy Advance BIOS (gba_bios.bin) in the GBA system folder. " +
                "Games run fine without it using the built-in BIOS; the real file can improve accuracy " +
                "in a few titles. No BIOS files are bundled.",
            license = "MPL-2.0",
            sourceUrl = "https://github.com/mgba-emu/mgba",
            setupHint = "No setup needed. Open a .gba game you own and start playing; saves and save " +
                "states stay on this device.",
        ),
        RetroCoreSpec(
            system = ConsoleSystem.GB,
            coreId = "mgba",
            libraryName = "libmgba_libretro_android.so",
            supportedAbis = BOTH_ARM_ABIS,
            needsBios = false,
            biosHint = "Optional: real Game Boy BIOS files (gb_bios.bin for Game Boy, gbc_bios.bin for " +
                "Game Boy Color) in the Game Boy system folder. Games run fine without them using the " +
                "built-in BIOS; real files can improve accuracy in a few titles. No BIOS files are bundled.",
            license = "MPL-2.0",
            sourceUrl = "https://github.com/mgba-emu/mgba",
            setupHint = "No setup needed. Open a .gb or .gbc game you own and start playing; the Game Boy " +
                "model is detected automatically.",
        ),
        RetroCoreSpec(
            system = ConsoleSystem.NDS,
            coreId = "melondsds",
            libraryName = "libmelondsds_libretro_android.so",
            supportedAbis = BOTH_ARM_ABIS,
            needsBios = true,
            biosHint = "Optional: real DS BIOS and firmware files (bios7.bin, bios9.bin, firmware.bin) in " +
                "the DS system folder. Most games run without them on the built-in free BIOS, and adding " +
                "real files can fix compatibility problems in some titles. No BIOS files are bundled.",
            license = "GPL-3.0-or-later",
            sourceUrl = "https://github.com/JesseTG/melonds-ds",
            setupHint = "No setup needed to start. Open a .nds game you own; both screens are stacked " +
                "top to bottom so the layout feels natural on a phone.",
        ),
        RetroCoreSpec(
            system = ConsoleSystem.NES,
            coreId = "nestopia",
            libraryName = "libnestopia_libretro_android.so",
            supportedAbis = BOTH_ARM_ABIS,
            needsBios = false,
            biosHint = null,
            license = "GPL-2.0-or-later",
            sourceUrl = "https://github.com/libretro/nestopia",
            setupHint = "No setup needed. Open a .nes game you own and start playing.",
        ),
        RetroCoreSpec(
            system = ConsoleSystem.SNES,
            coreId = "bsnes",
            libraryName = "libbsnes_libretro_android.so",
            supportedAbis = BOTH_ARM_ABIS,
            needsBios = false,
            biosHint = "No BIOS needed. Optional coprocessor firmware files in the SNES system folder can " +
                "improve accuracy for a few special-chip titles; most games run fine on the built-in " +
                "emulation.",
            license = "GPL-3.0-only",
            sourceUrl = "https://github.com/libretro/bsnes",
            setupHint = "No setup needed. Open a .sfc or .smc game you own and start playing.",
        ),
        RetroCoreSpec(
            system = ConsoleSystem.PS1,
            coreId = "pcsx_rearmed",
            libraryName = "libpcsx_rearmed_libretro_android.so",
            supportedAbis = BOTH_ARM_ABIS,
            needsBios = true,
            biosHint = "Optional but recommended: a real PlayStation BIOS (scph5501.bin, scph5500.bin or " +
                "scph5502.bin, matched to the game's region) in the PS1 system folder. Built-in HLE " +
                "emulation runs many games without it, but a real BIOS improves compatibility and avoids " +
                "black screens in some titles. No BIOS files are bundled.",
            license = "GPL-2.0-or-later",
            sourceUrl = "https://github.com/libretro/pcsx_rearmed",
            setupHint = "Open a .chd, .pbp, .bin, .img or .cue game you own. For .cue + .bin games, " +
                "use Add PS1 folder and pick the folder that holds them. If a game stays on a black " +
                "screen, add a PlayStation BIOS file to the PS1 system folder and start it again.",
        ),
        RetroCoreSpec(
            system = ConsoleSystem.PSP,
            coreId = "ppsspp",
            libraryName = "libppsspp_libretro_android.so",
            supportedAbis = BOTH_ARM_ABIS,
            needsBios = false,
            biosHint = "No BIOS needed. Optional helper files (fonts and per-game compatibility settings) " +
                "go in a folder named PPSSPP inside the PSP system folder. Most games start without them, " +
                "but some menus and text display better with them. No helper files are bundled.",
            license = "GPL-2.0-or-later",
            sourceUrl = "https://github.com/hrydgard/ppsspp",
            setupHint = "Open an .iso or .cso game you own. If text or menus look wrong, add the optional " +
                "PSP helper files to the PPSSPP folder in the PSP system folder.",
        ),
        RetroCoreSpec(
            system = ConsoleSystem.N3DS,
            coreId = "azahar",
            libraryName = "libazahar_libretro_android.so",
            supportedAbis = ARM64_ONLY,
            needsBios = true,
            biosHint = "Most decrypted 3DS games start with no extra files. Some titles need system files " +
                "dumped from your own 3DS (such as Mii data and keys) in the Azahar folder inside the 3DS " +
                "save folder. No Nintendo system files or keys are bundled.",
            license = "GPL-3.0-or-later",
            sourceUrl = "https://github.com/azahar-emu/azahar",
            setupHint = "Open a decrypted 3DS game you own (.cia, .3ds, .cci or .cxi). .cia files are unpacked on first launch. Both screens are stacked " +
                "top to bottom; 3DS emulation is demanding, so expect lower speed on older phones.",
        ),
    )

    private val specsBySystem: Map<ConsoleSystem, RetroCoreSpec> =
        specs.associateBy { it.system }

    /** In-memory cache of resolved core files so relaunches skip disk checks. */
    private val resolvedCorePaths = ConcurrentHashMap<ConsoleSystem, String>()

    /** In-memory cache of device ABI support per console. */
    private val deviceSupportCache = ConcurrentHashMap<ConsoleSystem, Boolean>()

    /** Returns the catalog entry for [system], or null if it is not catalogued. */
    fun specFor(system: ConsoleSystem): RetroCoreSpec? = specsBySystem[system]

    /**
     * True when this device advertises an ABI for which [system]'s core is
     * packaged (for example Azahar is arm64-v8a only). Pure in-memory check,
     * cached per system.
     */
    @Suppress("UNUSED_PARAMETER")
    fun isSupportedOnDevice(context: Context, system: ConsoleSystem): Boolean {
        val spec = specFor(system) ?: return false
        deviceSupportCache[system]?.let { return it }
        val supported = pickAbi(spec) != null
        deviceSupportCache[system] = supported
        return supported
    }

    /**
     * Resolves the packaged native core file for [system], or null when the
     * core is not available for this device/APK. Lookup order:
     *
     * 1. in-memory cache (fast path for repeated launches),
     * 2. `applicationInfo.nativeLibraryDir/<libraryName>` (installed lib),
     * 3. `filesDir/cores/<abi>_v<versionCode>_<libraryName>` (earlier extract),
     * 4. extraction of APK entry `lib/<abi>/<libraryName>` to a `.tmp` file in
     *    `filesDir/cores/` followed by an atomic rename.
     *
     * Never throws: any failure is logged and returns null.
     */
    fun coreFileFor(context: Context, system: ConsoleSystem): File? {
        val spec = specFor(system) ?: return null
        resolvedCorePaths[system]?.let { return File(it) }
        return try {
            val abi = pickAbi(spec) ?: return null
            val name = spec.libraryName
            val appContext = context.applicationContext ?: context
            val appInfo = appContext.applicationInfo ?: return null

            val nativeDir = appInfo.nativeLibraryDir
            if (!nativeDir.isNullOrEmpty()) {
                val packaged = File(nativeDir, name)
                if (packaged.isFile && packaged.length() > 0L) {
                    resolvedCorePaths[system] = packaged.absolutePath
                    return packaged
                }
            }

            val filesDir = appContext.filesDir ?: return null
            val coresDir = File(filesDir, "cores").apply { mkdirs() }
            val dest = File(coresDir, "${abi}_v${BuildConfig.VERSION_CODE}_$name")
            if (dest.isFile && dest.length() > 0L) {
                resolvedCorePaths[system] = dest.absolutePath
                return dest
            }

            val apkPath = appInfo.sourceDir
            if (apkPath.isNullOrEmpty()) return null
            val tmp = File(coresDir, "${dest.name}.tmp")
            ZipFile(apkPath).use { zip ->
                val entry = zip.getEntry("lib/$abi/$name") ?: return null
                zip.getInputStream(entry).use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
            }
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            if (dest.isFile && dest.length() > 0L) {
                resolvedCorePaths[system] = dest.absolutePath
                dest
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not resolve core for ${system.id}", e)
            null
        }
    }

    /**
     * Per-console folder where the core looks for user-supplied BIOS, firmware
     * or helper files: `filesDir/emulator/system/<system.id>`. The directory is
     * created if needed and nothing is ever bundled or downloaded into it.
     */
    fun systemDirectory(context: Context, system: ConsoleSystem): File {
        val dir = File(context.filesDir, "emulator/system/${system.id}")
        dir.mkdirs()
        return dir
    }

    /**
     * Conservative default libretro core option variables for [system].
     *
     * Every key and value below was verified against the strings inside the
     * downloaded binaries and the upstream option tables (see
     * `docs/EMULATOR_CORES.md`). Cores that already ship good defaults return
     * an empty array so they keep their own behavior.
     */
    fun coreVariables(system: ConsoleSystem): Array<Variable> = when (system) {
        // melonDS DS defaults to stacked Top/Bottom screens, direct boot and
        // its built-in BIOS/firmware on phones; no override needed.
        ConsoleSystem.NDS -> emptyArray()
        // Auto region and auto BIOS: uses a user BIOS in the system folder when
        // present and falls back to HLE when none was added.
        ConsoleSystem.PS1 -> arrayOf(
            Variable(
                "pcsx_rearmed_region",
                "auto",
                "Detect the game region automatically",
            ),
            Variable(
                "pcsx_rearmed_bios",
                "auto",
                "Use a PlayStation BIOS from the system folder when present, otherwise built-in HLE",
            ),
        )
        // Azahar defaults that keep the console fast and phone friendly:
        // stacked screens, standard CPU clock.
        ConsoleSystem.N3DS -> arrayOf(
            // The bundled Azahar core is built with its CPU software
            // renderer enabled: it needs no OpenGL ES 3.2 shaders, so 3DS
            // games render on every device (including GLES 3.1 hardware).
            Variable(
                "citra_graphics_api",
                "Software",
                "Use the built-in software renderer (works without OpenGL ES 3.2)",
            ),
            Variable(
                "citra_layout_option",
                "Default Top-Bottom",
                "Stack both screens vertically",
            ),
            Variable(
                "citra_cpu_clock_percentage",
                "100",
                "Run the 3DS CPU at normal speed",
            ),
        )
        // mGBA, Nestopia, bsnes and PPSSPP defaults are already balanced.
        ConsoleSystem.GBA,
        ConsoleSystem.GB,
        ConsoleSystem.NES,
        ConsoleSystem.SNES,
        ConsoleSystem.PSP -> emptyArray<Variable>()
    }

    /** First device ABI (in Android preference order) supported by [spec]. */
    private fun pickAbi(spec: RetroCoreSpec): String? {
        val abis: Array<String> = try {
            Build.SUPPORTED_ABIS ?: return null
        } catch (e: Exception) {
            return null
        }
        return abis.firstOrNull { spec.supportedAbis.contains(it) }
    }
}
