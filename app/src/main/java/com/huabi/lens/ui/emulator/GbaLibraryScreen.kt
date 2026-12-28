/*
 * New string resources used by this screen. Add these keys to
 * app/src/main/res/values/strings.xml (English suggestions; no em dashes):
 *
 *  emulator_library_title = "GBA emulator"
 *  emulator_library_intro = "Play your own Game Boy Advance games. Tap the screen while playing to read, translate and look up words. No games are included."
 *  emulator_library_privacy_note = "Only add game files you own. Huabi Lens does not include any games or ROMs."
 *  emulator_library_loading = "Loading your games..."
 *  emulator_library_list_heading = "Your games (%1$d)"
 *  emulator_library_file_meta = "%1$s · %2$s"
 *  emulator_library_never_played = "Never played"
 *  emulator_library_last_played = "Last played: %1$s"
 *  emulator_library_played_just_now = "Just now"
 *  emulator_library_played_minutes_ago = "%1$d min ago"
 *  emulator_library_played_hours_ago = "%1$d h ago"
 *  emulator_library_played_days_ago = "%1$d d ago"
 *  emulator_library_play = "Play"
 *  emulator_library_continue = "Continue"
 *  emulator_library_lang_auto = "Auto: %1$s"
 *  emulator_library_lang_forced = "Forced: %1$s"
 *  emulator_library_lang_auto_unknown = "Language: Auto"
 *  emulator_library_empty_title = "No games yet"
 *  emulator_library_empty_body = "Add your own Game Boy Advance game file (.gba) from your device to start playing. Added games stay on this device, and you can remove them at any time."
 *  emulator_library_empty_add = "Add your first game"
 *  emulator_library_empty_note = "Huabi Lens does not include any games or ROMs."
 *  emulator_import_add = "Add a .gba game"
 *  emulator_import_busy = "Importing game..."
 *  emulator_import_success_toast = "Added %1$s"
 *  emulator_import_failed_title = "Couldn't add this game"
 *  emulator_import_invalid_message = "This file can't be used as a Game Boy Advance game. %1$s"
 *  emulator_import_error_message = "The file was not added. %1$s"
 *  emulator_import_error_generic = "The file was not added. Please try again."
 *  emulator_import_duplicate_title = "Already in your library"
 *  emulator_import_duplicate_message = "%1$s is already in your library."
 *  emulator_language_name_ja = "Japanese"
 *  emulator_language_name_zh_cn = "Chinese (Simplified)"
 *  emulator_language_name_zh_tw = "Chinese (Traditional)"
 *  emulator_polish_language_th (strings_emulator_polish) = "Thai"
 *  emulator_language_name_en = "English"
 *  emulator_language_auto = "Auto"
 *  emulator_language_ja = "日本語"
 *  emulator_language_zh_cn = "中文（简体）"
 *  emulator_language_zh_tw = "中文（繁體）"
 *  emulator_language_en = "English"
 *  emulator_settings_title = "Console style & display"
 *  emulator_settings_summary = "%1$s · %2$s"
 *  emulator_settings_done = "Done"
 *  emulator_settings_video_filter = "Video filter"
 *  emulator_settings_control_theme = "Control theme"
 *  emulator_settings_sound = "Sound"
 *  emulator_settings_sound_subtitle = "Play game audio"
 *  emulator_settings_haptics = "Haptics"
 *  emulator_settings_haptics_subtitle = "Vibrate when you press controls"
 *  emulator_filter_sharp = "Sharp pixels"
 *  emulator_filter_lcd = "LCD grid"
 *  emulator_filter_crt = "CRT scanlines"
 *  emulator_filter_smooth = "Smooth"
 *  emulator_theme_arcade = "Arcade purple"
 *  emulator_theme_dmg = "Classic grey-green"
 *  emulator_theme_famicom = "Famicom cream-red"
 *  emulator_theme_neon = "Night neon"
 *  emulator_options_title = "Game options"
 *  emulator_options_rename_label = "Rename"
 *  emulator_options_rename_placeholder = "Game title"
 *  emulator_options_language_label = "Game language"
 *  emulator_options_language_hint = "Auto follows the language detected in the game. Choose a language to force the lookup language."
 *  emulator_options_delete = "Delete game"
 *  emulator_delete_title = "Delete this game?"
 *  emulator_delete_message = "This removes the copy of %1$s, its saves, save states and cheats from this device. This cannot be undone."
 *  emulator_delete_confirm = "Delete"
 *  emulator_delete_done_toast = "Game deleted"
 *  emulator_delete_failed_toast = "Couldn't delete the game"
 *
 * Existing strings reused: R.string.btn_ok, R.string.btn_cancel, R.string.btn_save.
 */
@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.huabi.lens.ui.emulator

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.emulator.ConsoleSystem
import com.huabi.lens.emulator.GbaControlTheme
import com.huabi.lens.emulator.GbaImportResult
import com.huabi.lens.emulator.GbaLibraryStore
import com.huabi.lens.emulator.GbaRom
import com.huabi.lens.emulator.GbaSettings
import com.huabi.lens.emulator.GbaVideoFilter
import com.huabi.lens.emulator.RomImportMessages
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroStyle
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroAlertDialog
import com.huabi.lens.ui.retro.RetroDialogWindow
import com.huabi.lens.ui.retro.RetroFilterChip
import com.huabi.lens.ui.retro.RetroInputField
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroSupportCard
import com.huabi.lens.ui.retro.RetroSupportChevron
import com.huabi.lens.ui.retro.RetroSupportLabel
import com.huabi.lens.ui.retro.RetroSupportNote
import com.huabi.lens.ui.retro.RetroSupportRow
import com.huabi.lens.ui.retro.RetroSupportScaffold
import com.huabi.lens.ui.retro.RetroSupportSwitchRow
import com.huabi.lens.ui.retro.RetroSupportWindow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Canonical language tags accepted as a per-game override. */
internal const val GBA_LANG_JA = "ja"
internal const val GBA_LANG_ZH_CN = "zh-CN"
internal const val GBA_LANG_ZH_TW = "zh-TW"
internal const val GBA_LANG_KO = "ko"
internal const val GBA_LANG_TH = "th"
internal const val GBA_LANG_EN = "en"

/** Ordered game-language choices shown as chips; null is Auto. */
internal val GBA_LANGUAGE_CHOICES: List<String?> = listOf(
    null,
    GBA_LANG_JA,
    GBA_LANG_ZH_CN,
    GBA_LANG_ZH_TW,
    GBA_LANG_KO,
    GBA_LANG_TH,
    GBA_LANG_EN,
)

/**
 * OpenDocument takes MIME types, not file extensions, and ROM formats (.gba,
 * .gb, .gbc, .nds, .nes, .sfc, .smc, .chd, .pbp, .bin, .img, .iso, .cso, .3ds,
 * .cci, .cxi, .cue) have no registered MIME type. The wildcard MIME filter
 * lets the player pick any of them; the library store validates the extension
 * and surfaces a clear Invalid(reason) message for anything unsupported.
 */
private val GBA_ROM_PICKER_MIME_TYPES = arrayOf("*/*")

/** Maximum stored title length, matching the library store's rename limit. */
private const val GBA_TITLE_MAX_LENGTH = 80

/**
 * Distinct console systems present in [roms], in [ConsoleSystem] declaration
 * order. The library filter row only appears when this holds two or more
 * systems; a single-system library still badges each game card.
 */
internal fun gbaPresentSystems(roms: List<GbaRom>): List<ConsoleSystem> =
    ConsoleSystem.entries.filter { system -> roms.any { it.system == system } }

/**
 * Games shown for a filter chip: [systemFilterId] null or blank means All. A
 * filter that no longer matches anything (for example after deleting the last
 * game of that system) falls back to the full list instead of a blank screen.
 */
internal fun gbaFilterRoms(roms: List<GbaRom>, systemFilterId: String?): List<GbaRom> {
    if (systemFilterId.isNullOrBlank()) return roms
    val filtered = roms.filter { it.system.id == systemFilterId }
    return if (filtered.isEmpty()) roms else filtered
}

/** Coarse "last played" buckets rendered on a game card. */
internal enum class GbaPlayedUnit { NEVER, JUST_NOW, MINUTES, HOURS, DAYS }

internal data class GbaRelativePlayed(val unit: GbaPlayedUnit, val count: Long = 0L)

/**
 * Maps a last-played timestamp to a relative bucket. Zero (or negative) means
 * the game has never been launched; future timestamps clamp to "just now".
 */
internal fun gbaRelativeLastPlayed(lastPlayedAtMs: Long, nowMs: Long): GbaRelativePlayed {
    if (lastPlayedAtMs <= 0L) return GbaRelativePlayed(GbaPlayedUnit.NEVER)
    val elapsedMs = (nowMs - lastPlayedAtMs).coerceAtLeast(0L)
    val minutes = elapsedMs / 60_000L
    if (minutes < 1L) return GbaRelativePlayed(GbaPlayedUnit.JUST_NOW)
    if (minutes < 60L) return GbaRelativePlayed(GbaPlayedUnit.MINUTES, minutes)
    val hours = minutes / 60L
    if (hours < 24L) return GbaRelativePlayed(GbaPlayedUnit.HOURS, hours)
    return GbaRelativePlayed(GbaPlayedUnit.DAYS, hours / 24L)
}

/** Human-readable ROM size, e.g. "100 B", "512 KB", "16.0 MB". */
internal fun gbaFormatSize(sizeBytes: Long): String {
    val bytes = sizeBytes.coerceAtLeast(0L)
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L ->
            String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        else ->
            String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}

/**
 * Normalizes a BCP 47-ish language tag to one of the four supported lookup
 * languages, or null when the tag is unknown or blank.
 */
internal fun gbaNormalizeLanguage(code: String?): String? {
    val raw = code?.trim()?.replace('_', '-')?.lowercase(Locale.ROOT) ?: return null
    if (raw.isEmpty()) return null
    return when {
        raw == "ja" || raw == "jp" || raw.startsWith("ja-") -> GBA_LANG_JA
        raw == "zh" || raw == "zh-cn" || raw == "zh-sg" || raw == "zh-hans" ||
            raw.startsWith("zh-hans-") || raw.startsWith("zh-cmn") -> GBA_LANG_ZH_CN
        raw == "zh-tw" || raw == "zh-hk" || raw == "zh-mo" || raw == "zh-hant" ||
            raw.startsWith("zh-hant-") -> GBA_LANG_ZH_TW
        raw == "en" || raw.startsWith("en-") -> GBA_LANG_EN
        raw == "ko" || raw.startsWith("ko-") -> GBA_LANG_KO
        raw == "th" || raw.startsWith("th-") -> GBA_LANG_TH
        else -> null
    }
}

/**
 * The override value that should be highlighted among the language chips:
 * null for Auto (empty or missing override), a canonical tag when recognized,
 * or the raw stored value when it is not one of the supported tags (so no
 * chip is highlighted rather than misleadingly showing Auto).
 */
internal fun gbaSelectedLanguageOverride(languageOverride: String?): String? {
    val raw = languageOverride?.trim().orEmpty()
    if (raw.isEmpty()) return null
    return gbaNormalizeLanguage(raw) ?: raw
}

internal sealed interface GbaLanguageStatus {
    /** No override and nothing detected yet: "Language: Auto". */
    data object AutoUnknown : GbaLanguageStatus

    /** No override; [code] is a canonical language tag. */
    data class Auto(val code: String) : GbaLanguageStatus

    /** Forced by the user; [label] is a canonical tag or the raw stored value. */
    data class Forced(val label: String) : GbaLanguageStatus
}

internal fun gbaLanguageStatus(languageOverride: String?, detectedLanguage: String?): GbaLanguageStatus {
    val override = languageOverride?.trim().orEmpty()
    if (override.isNotEmpty()) {
        return GbaLanguageStatus.Forced(gbaNormalizeLanguage(override) ?: override)
    }
    val detected = gbaNormalizeLanguage(detectedLanguage) ?: return GbaLanguageStatus.AutoUnknown
    return GbaLanguageStatus.Auto(detected)
}

/** Dialog currently shown over the library screen. */
private sealed interface GbaLibraryDialog {
    data class ImportFailed(val message: String) : GbaLibraryDialog
    data class Duplicate(val title: String) : GbaLibraryDialog
    data class Options(val romId: String) : GbaLibraryDialog
    data class DeleteConfirm(val romId: String) : GbaLibraryDialog
}

/**
 * GBA game library: import your own .gba files, tune the console look, and
 * open a game in the built-in emulator. Every store and file call runs on
 * [Dispatchers.IO]; the screen reloads from [GbaLibraryStore] whenever
 * [refreshKey] changes (the host Activity bumps it in onResume) so saves and
 * detected languages written by the emulator show up on return.
 */
@Composable
fun GbaLibraryScreen(
    refreshKey: Int,
    onBack: () -> Unit,
    onOpenRom: (GbaRom) -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()

    var roms by remember { mutableStateOf<List<GbaRom>>(emptyList()) }
    var autoSaves by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var loaded by remember { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    var settings by remember { mutableStateOf(GbaSettings()) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showSetup by rememberSaveable { mutableStateOf(false) }
    // Selected filter chip stored as the stable ConsoleSystem id (null = All).
    var systemFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<GbaLibraryDialog?>(null) }
    var languageJob by remember { mutableStateOf<Job?>(null) }

    val nowMs = remember(roms, refreshKey) { System.currentTimeMillis() }
    val presentSystems = remember(roms) { gbaPresentSystems(roms) }
    val activeFilter = remember(systemFilter, presentSystems) {
        systemFilter?.takeIf { id -> presentSystems.any { it.id == id } }
    }
    val visibleRoms = remember(roms, activeFilter) { gbaFilterRoms(roms, activeFilter) }

    LaunchedEffect(refreshKey, reloadNonce) {
        val snapshot = withContext(Dispatchers.IO) {
            // Reload settings on return too: changing theme/filter/sound in a
            // game must update the library's settings summary row.
            settings = gbaIoOr(GbaSettings()) { GbaLibraryStore.settings(ctx) }
            val list = gbaIoOr(emptyList<GbaRom>()) { GbaLibraryStore.snapshot(ctx) }
            val flags = list.associate { rom ->
                rom.id to gbaIoOr(false) {
                    GbaLibraryStore.stateSlots(ctx, rom.id)
                        .firstOrNull { it.key == GbaLibraryStore.SLOT_AUTO }
                        ?.hasState == true
                }
            }
            list to flags
        }
        roms = snapshot.first
        autoSaves = snapshot.second
        loaded = true
    }

    fun applySettings(updated: GbaSettings) {
        settings = updated
        scope.launch {
            withContext(Dispatchers.IO) {
                gbaIoOr(Unit) { GbaLibraryStore.saveSettings(ctx, updated) }
            }
        }
    }

    fun finishImport(result: GbaImportResult) {
        when (result) {
            is GbaImportResult.Success -> {
                Toast.makeText(
                    ctx,
                    ctx.getString(R.string.emulator_import_success_toast, result.rom.title),
                    Toast.LENGTH_SHORT,
                ).show()
                reloadNonce++
            }
            is GbaImportResult.Duplicate -> {
                dialog = GbaLibraryDialog.Duplicate(result.rom.title)
                reloadNonce++
            }
            is GbaImportResult.Invalid -> {
                val reason = result.reason.trim()
                val message = if (reason.isEmpty()) {
                    ctx.getString(R.string.emulator_import_error_generic)
                } else {
                    ctx.getString(R.string.emulator_import_invalid_message, reason)
                }
                dialog = GbaLibraryDialog.ImportFailed(message)
            }
            is GbaImportResult.Error -> {
                val detail = result.message.trim()
                val message = if (detail.isEmpty()) {
                    ctx.getString(R.string.emulator_import_error_generic)
                } else {
                    ctx.getString(R.string.emulator_import_error_message, detail)
                }
                dialog = GbaLibraryDialog.ImportFailed(message)
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val displayName = gbaQueryDisplayName(ctx, uri)
                gbaIoOr<GbaImportResult>(GbaImportResult.Error("")) {
                    GbaLibraryStore.importRom(ctx, uri, displayName)
                }
            }
            busy = false
            finishImport(result)
        }
    }

    // PlayStation .cue sheets point at sibling track files, so they are
    // imported from a folder picked through the system tree picker; the store
    // copies the .cue plus its tracks and rewrites the stored cue paths.
    val cueFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri: Uri? ->
        if (treeUri == null || busy) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                gbaIoOr<GbaImportResult>(GbaImportResult.Error("")) {
                    GbaLibraryStore.importCueFolder(ctx, treeUri)
                }
            }
            busy = false
            finishImport(result)
        }
    }

    RetroSupportScaffold(
        title = stringResource(R.string.emulator_library_title),
        titleBarColor = retro.titleTeal,
        iconRes = R.drawable.ic_game_controller,
        onBack = onBack,
        modifier = modifier,
    ) {
        // Intro, primary import action and the settings row.
        RetroSupportCard {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.emulator_library_intro),
                    color = retro.text,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                )
                // Gentle reminder of every console the built-in engine accepts.
                val supportedShape = RoundedCornerShape(10.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(supportedShape)
                        .background(retro.soft(retro.titleTeal, 0.26f, 0.16f))
                        .border(1.5.dp, retro.ink.copy(alpha = 0.5f), supportedShape)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        stringResource(R.string.emulator_library_supported_label).uppercase(),
                        color = retro.textMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp,
                        lineHeight = 13.sp,
                    )
                    Text(
                        stringResource(R.string.emulator_library_supported_systems),
                        color = retro.text,
                        fontSize = 12.sp,
                        lineHeight = 16.5.sp,
                    )
                }
                // The empty-state card below carries the only primary Add
                // button when the library is empty; avoid two competing CTAs.
                if (loaded && roms.isNotEmpty()) {
                    RetroSupportButton(
                        text = stringResource(
                            if (busy) R.string.emulator_import_busy else R.string.emulator_import_add,
                        ),
                        onClick = { if (!busy) picker.launch(GBA_ROM_PICKER_MIME_TYPES) },
                        enabled = !busy,
                        primary = true,
                        iconRes = R.drawable.ic_add,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    RetroSupportButton(
                        text = stringResource(R.string.emulator_import_add_folder),
                        onClick = { if (!busy) cueFolderPicker.launch(null) },
                        enabled = !busy,
                        iconRes = R.drawable.ic_folder,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(R.string.emulator_import_folder_hint),
                        color = retro.textMuted,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                }
                val rowShape = RoundedCornerShape(12.dp)
                RetroSupportRow(
                    title = stringResource(R.string.emulator_settings_title),
                    subtitle = stringResource(
                        R.string.emulator_settings_summary,
                        gbaVideoFilterLabel(settings.videoFilter),
                        gbaControlThemeLabel(settings.controlTheme),
                    ),
                    iconRes = R.drawable.ic_settings,
                    onClick = { showSettings = true },
                    trailing = { RetroSupportChevron() },
                    modifier = Modifier
                        .clip(rowShape)
                        .background(retro.panelSoft)
                        .border(2.dp, retro.ink, rowShape),
                )
                // Console setup: one compact sheet explains all 8 systems, the
                // file types each one accepts, optional BIOS notes and how
                // tap-to-look-up works, so no console needs manual setup.
                RetroSupportRow(
                    title = stringResource(R.string.emulator_setup_title),
                    subtitle = stringResource(R.string.emulator_setup_summary),
                    iconRes = R.drawable.ic_game_controller,
                    onClick = { showSetup = true },
                    trailing = { RetroSupportChevron() },
                    modifier = Modifier
                        .clip(rowShape)
                        .background(retro.panelSoft)
                        .border(2.dp, retro.ink, rowShape),
                )
            }
        }
        RetroSupportNote(stringResource(R.string.emulator_library_privacy_note))

        when {
            !loaded -> {
                Text(
                    stringResource(R.string.emulator_library_loading),
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
            roms.isEmpty() -> {
                GbaEmptyState(
                    onAdd = { if (!busy) picker.launch(GBA_ROM_PICKER_MIME_TYPES) },
                    onAddFolder = { if (!busy) cueFolderPicker.launch(null) },
                    enabled = !busy,
                )
            }
            else -> {
                // Filter row only when more than one system is in the library;
                // even a single-system library badges each game card.
                if (presentSystems.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RetroFilterChip(
                            label = stringResource(R.string.emulator_library_filter_all),
                            selected = activeFilter == null,
                            onClick = { systemFilter = null },
                        )
                        presentSystems.forEach { system ->
                            RetroFilterChip(
                                label = stringResource(consoleSystemBadgeRes(system)),
                                selected = activeFilter == system.id,
                                onClick = { systemFilter = system.id },
                            )
                        }
                    }
                }
                RetroSupportLabel(
                    stringResource(R.string.emulator_library_list_heading, visibleRoms.size),
                    modifier = Modifier.padding(top = 2.dp),
                )
                val titleColors = listOf(
                    retro.titlePink,
                    retro.titleTeal,
                    retro.titleYellow,
                    retro.titleOrange,
                )
                visibleRoms.forEachIndexed { index, rom ->
                    key(rom.id) {
                        GbaGameCard(
                            rom = rom,
                            titleBarColor = titleColors[index % titleColors.size],
                            hasAutoSave = autoSaves[rom.id] == true,
                            nowMs = nowMs,
                            onPlay = { onOpenRom(rom) },
                            onOptions = { dialog = GbaLibraryDialog.Options(rom.id) },
                        )
                    }
                }
            }
        }
    }

    if (showSettings) {
        GbaSettingsDialog(
            settings = settings,
            onChange = { applySettings(it) },
            onDismiss = { showSettings = false },
        )
    }

    if (showSetup) {
        ConsoleSetupDialog(onDismiss = { showSetup = false })
    }

    when (val current = dialog) {
        is GbaLibraryDialog.ImportFailed -> {
            RetroAlertDialog(
                title = stringResource(R.string.emulator_import_failed_title),
                message = current.message,
                confirmLabel = stringResource(R.string.btn_ok),
                onConfirm = { dialog = null },
                onDismiss = { dialog = null },
                iconRes = R.drawable.ic_warning_triangle,
                titleBarColor = retro.titleBerry,
            )
        }
        is GbaLibraryDialog.Duplicate -> {
            RetroAlertDialog(
                title = stringResource(R.string.emulator_import_duplicate_title),
                message = stringResource(R.string.emulator_import_duplicate_message, current.title),
                confirmLabel = stringResource(R.string.btn_ok),
                onConfirm = { dialog = null },
                onDismiss = { dialog = null },
                iconRes = R.drawable.ic_card_stack,
                titleBarColor = retro.titleYellow,
            )
        }
        is GbaLibraryDialog.DeleteConfirm -> {
            val rom = roms.firstOrNull { it.id == current.romId }
            if (rom != null) {
                RetroAlertDialog(
                    title = stringResource(R.string.emulator_delete_title),
                    message = stringResource(R.string.emulator_delete_message, rom.title),
                    confirmLabel = stringResource(R.string.emulator_delete_confirm),
                    dismissLabel = stringResource(R.string.btn_cancel),
                    onConfirm = {
                        dialog = null
                        scope.launch {
                            val deleted = withContext(Dispatchers.IO) {
                                gbaIoOr(false) { GbaLibraryStore.deleteRom(ctx, rom.id) }
                            }
                            if (deleted) {
                                roms = roms.filterNot { it.id == rom.id }
                                autoSaves = autoSaves - rom.id
                                Toast.makeText(
                                    ctx,
                                    R.string.emulator_delete_done_toast,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                Toast.makeText(
                                    ctx,
                                    R.string.emulator_delete_failed_toast,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    },
                    onDismiss = { dialog = null },
                    iconRes = R.drawable.ic_warning_triangle,
                    titleBarColor = retro.titleBerry,
                    confirmFill = retro.danger,
                    confirmTextColor = com.huabi.lens.ui.retro.onFillInk(retro.danger),
                )
            }
        }
        is GbaLibraryDialog.Options -> {
            val rom = roms.firstOrNull { it.id == current.romId }
            if (rom != null) {
                GbaOptionsDialog(
                    rom = rom,
                    onDismiss = { dialog = null },
                    onRename = { newTitle ->
                        scope.launch {
                            val updated = withContext(Dispatchers.IO) {
                                gbaIoOr<GbaRom?>(null) {
                                    GbaLibraryStore.renameRom(ctx, rom.id, newTitle)
                                }
                            }
                            if (updated != null) {
                                roms = roms.map { if (it.id == updated.id) updated else it }
                            }
                            dialog = null
                        }
                    },
                    onLanguageOverride = { code ->
                        val previous = languageJob
                        languageJob = scope.launch {
                            // Chain writes so rapid chip taps persist in the
                            // order tapped and the final highlight wins.
                            previous?.join()
                            val updated = withContext(Dispatchers.IO) {
                                gbaIoOr<GbaRom?>(null) {
                                    GbaLibraryStore.setLanguageOverride(ctx, rom.id, code)
                                }
                            }
                            if (updated != null) {
                                roms = roms.map { if (it.id == updated.id) updated else it }
                            }
                        }
                    },
                    onDelete = { dialog = GbaLibraryDialog.DeleteConfirm(rom.id) },
                )
            }
        }
        null -> Unit
    }
}

@Composable
private fun GbaEmptyState(
    onAdd: () -> Unit,
    onAddFolder: () -> Unit,
    enabled: Boolean,
) {
    val retro = LocalRetroStyle.current
    RetroSupportCard {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val badgeShape = RoundedCornerShape(16.dp)
            Box(
                Modifier
                    .size(64.dp)
                    .clip(badgeShape)
                    .background(retro.soft(retro.titleTeal, 0.45f, 0.26f))
                    .border(2.dp, retro.ink, badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_game_controller),
                    contentDescription = null,
                    tint = retro.onSoft(retro.titleTeal),
                    modifier = Modifier.size(32.dp),
                )
            }
            Text(
                stringResource(R.string.emulator_library_empty_title),
                color = retro.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 22.sp,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(R.string.emulator_library_empty_body),
                color = retro.textMuted,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center,
            )
            RetroSupportButton(
                text = stringResource(
                    if (enabled) R.string.emulator_library_empty_add else R.string.emulator_import_busy,
                ),
                onClick = onAdd,
                enabled = enabled,
                primary = true,
                iconRes = R.drawable.ic_add,
                modifier = Modifier.fillMaxWidth(),
            )
            RetroSupportButton(
                text = stringResource(R.string.emulator_import_add_folder),
                onClick = onAddFolder,
                enabled = enabled,
                iconRes = R.drawable.ic_folder,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(R.string.emulator_import_folder_hint),
                color = retro.textMuted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(R.string.emulator_library_empty_note),
                color = retro.textMuted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun GbaGameCard(
    rom: GbaRom,
    titleBarColor: Color,
    hasAutoSave: Boolean,
    nowMs: Long,
    onPlay: () -> Unit,
    onOptions: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroSupportWindow(
        title = rom.title,
        titleBarColor = titleBarColor,
        iconRes = R.drawable.ic_game_controller,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(14.dp),
        ) {
            Text(
                rom.fileName,
                color = retro.text,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                stringResource(
                    R.string.emulator_library_file_meta,
                    gbaFormatSize(rom.sizeBytes),
                    gbaLastPlayedLabel(rom.lastPlayedAtMs, nowMs),
                ),
                color = retro.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
            Spacer(Modifier.height(8.dp))
            // System badge first, then the language chip: the console is the
            // first thing to recognise when a library holds several systems.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GbaSystemBadge(system = rom.system)
                GbaLanguageChip(text = gbaLanguageStatusLabel(rom))
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RetroSupportButton(
                    text = stringResource(
                        if (hasAutoSave) R.string.emulator_library_continue else R.string.emulator_library_play,
                    ),
                    onClick = onPlay,
                    primary = true,
                    iconRes = R.drawable.ic_play,
                    modifier = Modifier.weight(1f),
                )
                GbaOverflowButton(onClick = onOptions)
            }
        }
    }
}

/** Accent token (from the retro theme) used for a console's badge tiles. */
private fun gbaSystemAccent(system: ConsoleSystem, retro: RetroStyle): Color = when (system) {
    ConsoleSystem.GBA -> retro.titleTeal
    ConsoleSystem.GB -> retro.titleYellow
    ConsoleSystem.NDS -> retro.titlePink
    ConsoleSystem.NES -> retro.titleOrange
    ConsoleSystem.SNES -> retro.titleBerry
    ConsoleSystem.PS1 -> retro.titleTeal
    ConsoleSystem.PSP -> retro.titleYellow
    ConsoleSystem.N3DS -> retro.titlePink
}

/** Compact console badge shown beside a game's language chip. */
@Composable
private fun GbaSystemBadge(
    system: ConsoleSystem,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(8.dp)
    val tint = gbaSystemAccent(system, retro)
    val label = stringResource(consoleSystemBadgeRes(system))
    val description = stringResource(R.string.emulator_library_system_badge_cd, label)
    Box(
        modifier = modifier
            .clip(shape)
            .background(retro.soft(tint, 0.46f, 0.26f))
            .border(1.5.dp, retro.ink, shape)
            .semantics { contentDescription = description }
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = retro.onSoft(tint),
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            lineHeight = 15.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun GbaLanguageChip(text: String) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .clip(shape)
            .background(retro.soft(retro.titleTeal, 0.4f, 0.24f))
            .border(1.5.dp, retro.ink, shape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = retro.text,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            lineHeight = 15.sp,
        )
    }
}

@Composable
private fun GbaOverflowButton(onClick: () -> Unit) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    val label = stringResource(R.string.emulator_options_title)
    Box(
        Modifier
            .size(48.dp)
            .clip(shape)
            .background(retro.panelSoft)
            .border(2.dp, retro.ink, shape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_more_horiz),
            contentDescription = label,
            tint = retro.text,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun GbaOptionsDialog(
    rom: GbaRom,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
    onLanguageOverride: (String?) -> Unit,
    onDelete: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    var name by rememberSaveable(rom.id) { mutableStateOf(rom.title) }
    var renameSubmitted by remember(rom.id) { mutableStateOf(false) }
    val trimmed = name.trim()
    val selectedLanguage = gbaSelectedLanguageOverride(rom.languageOverride)

    RetroDialogWindow(
        title = stringResource(R.string.emulator_options_title),
        onDismiss = onDismiss,
        titleBarColor = retro.titleOrange,
        iconRes = R.drawable.ic_game_controller,
    ) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RetroSupportLabel(stringResource(R.string.emulator_options_rename_label))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RetroInputField(
                    value = name,
                    onValueChange = { if (it.length <= GBA_TITLE_MAX_LENGTH) name = it },
                    placeholder = stringResource(R.string.emulator_options_rename_placeholder),
                    imeAction = ImeAction.Done,
                    onImeAction = {
                        if (!renameSubmitted && trimmed.isNotEmpty() && trimmed != rom.title) {
                            renameSubmitted = true
                            onRename(trimmed)
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                RetroSupportButton(
                    text = stringResource(R.string.btn_save),
                    onClick = {
                        if (!renameSubmitted) {
                            renameSubmitted = true
                            onRename(trimmed)
                        }
                    },
                    enabled = !renameSubmitted && trimmed.isNotEmpty() && trimmed != rom.title,
                    primary = true,
                )
            }
            PixelRule(color = retro.divider)
            RetroSupportLabel(stringResource(R.string.emulator_options_language_label))
            Text(
                stringResource(R.string.emulator_options_language_hint),
                color = retro.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GBA_LANGUAGE_CHOICES.forEach { choice ->
                    RetroFilterChip(
                        label = gbaLanguageChipLabel(choice),
                        selected = selectedLanguage == choice,
                        onClick = { onLanguageOverride(choice) },
                    )
                }
            }
            PixelRule(color = retro.divider)
            RetroSupportButton(
                text = stringResource(R.string.emulator_options_delete),
                onClick = onDelete,
                iconRes = R.drawable.ic_delete,
                fill = retro.soft(retro.danger, 0.28f, 0.22f),
                textColor = retro.dangerInk,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun GbaSettingsDialog(
    settings: GbaSettings,
    onChange: (GbaSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroDialogWindow(
        title = stringResource(R.string.emulator_settings_title),
        onDismiss = onDismiss,
        titleBarColor = retro.titleTeal,
        iconRes = R.drawable.ic_settings,
        footer = {
            RetroSupportButton(
                text = stringResource(R.string.emulator_settings_done),
                onClick = onDismiss,
                primary = true,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RetroSupportLabel(stringResource(R.string.emulator_settings_video_filter))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GbaVideoFilter.entries.forEach { filter ->
                    RetroFilterChip(
                        label = gbaVideoFilterLabel(filter),
                        selected = settings.videoFilter == filter,
                        onClick = { onChange(settings.copy(videoFilter = filter)) },
                    )
                }
            }
            RetroSupportLabel(stringResource(R.string.emulator_settings_control_theme))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GbaControlTheme.entries.forEach { theme ->
                    RetroFilterChip(
                        label = gbaControlThemeLabel(theme),
                        selected = settings.controlTheme == theme,
                        onClick = { onChange(settings.copy(controlTheme = theme)) },
                    )
                }
            }
            PixelRule(color = retro.divider)
            RetroSupportSwitchRow(
                title = stringResource(R.string.emulator_settings_sound),
                subtitle = stringResource(R.string.emulator_settings_sound_subtitle),
                checked = settings.sound,
                onCheckedChange = { onChange(settings.copy(sound = it)) },
            )
            RetroSupportSwitchRow(
                title = stringResource(R.string.emulator_settings_haptics),
                subtitle = stringResource(R.string.emulator_settings_haptics_subtitle),
                checked = settings.haptics,
                onCheckedChange = { onChange(settings.copy(haptics = it)) },
            )
        }
    }
}

@Composable
private fun gbaVideoFilterLabel(filter: GbaVideoFilter): String = stringResource(
    when (filter) {
        GbaVideoFilter.SHARP -> R.string.emulator_filter_sharp
        GbaVideoFilter.LCD -> R.string.emulator_filter_lcd
        GbaVideoFilter.CRT -> R.string.emulator_filter_crt
        GbaVideoFilter.SMOOTH -> R.string.emulator_filter_smooth
    },
)

@Composable
private fun gbaControlThemeLabel(theme: GbaControlTheme): String = stringResource(
    when (theme) {
        GbaControlTheme.ARCADE -> R.string.emulator_theme_arcade
        GbaControlTheme.DMG -> R.string.emulator_theme_dmg
        GbaControlTheme.FAMICOM -> R.string.emulator_theme_famicom
        GbaControlTheme.NEON -> R.string.emulator_theme_neon
    },
)

@Composable
private fun gbaLanguageName(code: String): String = when (code) {
    GBA_LANG_JA -> stringResource(R.string.emulator_language_name_ja)
    GBA_LANG_ZH_CN -> stringResource(R.string.emulator_language_name_zh_cn)
    GBA_LANG_ZH_TW -> stringResource(R.string.emulator_language_name_zh_tw)
    GBA_LANG_KO -> stringResource(R.string.emulator_language_name_ko)
    GBA_LANG_TH -> stringResource(R.string.emulator_polish_language_th)
    GBA_LANG_EN -> stringResource(R.string.emulator_language_name_en)
    else -> code
}

@Composable
private fun gbaLanguageChipLabel(code: String?): String = when (code) {
    null -> stringResource(R.string.emulator_language_auto)
    GBA_LANG_JA -> stringResource(R.string.emulator_language_ja)
    GBA_LANG_ZH_CN -> stringResource(R.string.emulator_language_zh_cn)
    GBA_LANG_ZH_TW -> stringResource(R.string.emulator_language_zh_tw)
    GBA_LANG_KO -> stringResource(R.string.emulator_language_ko)
    GBA_LANG_TH -> stringResource(R.string.emulator_polish_language_th)
    GBA_LANG_EN -> stringResource(R.string.emulator_language_en)
    else -> code
}

@Composable
private fun gbaLanguageStatusLabel(rom: GbaRom): String = when (
    val status = gbaLanguageStatus(rom.languageOverride, rom.detectedLanguage)
) {
    GbaLanguageStatus.AutoUnknown ->
        stringResource(R.string.emulator_library_lang_auto_unknown)
    is GbaLanguageStatus.Auto ->
        stringResource(R.string.emulator_library_lang_auto, gbaLanguageName(status.code))
    is GbaLanguageStatus.Forced ->
        stringResource(R.string.emulator_library_lang_forced, gbaLanguageName(status.label))
}

@Composable
private fun gbaLastPlayedLabel(lastPlayedAtMs: Long, nowMs: Long): String {
    val relative = gbaRelativeLastPlayed(lastPlayedAtMs, nowMs)
    return when (relative.unit) {
        GbaPlayedUnit.NEVER -> stringResource(R.string.emulator_library_never_played)
        GbaPlayedUnit.JUST_NOW -> stringResource(
            R.string.emulator_library_last_played,
            stringResource(R.string.emulator_library_played_just_now),
        )
        GbaPlayedUnit.MINUTES -> stringResource(
            R.string.emulator_library_last_played,
            stringResource(R.string.emulator_library_played_minutes_ago, relative.count),
        )
        GbaPlayedUnit.HOURS -> stringResource(
            R.string.emulator_library_last_played,
            stringResource(R.string.emulator_library_played_hours_ago, relative.count),
        )
        GbaPlayedUnit.DAYS -> stringResource(
            R.string.emulator_library_last_played,
            stringResource(R.string.emulator_library_played_days_ago, relative.count),
        )
    }
}

/**
 * "Console setup" help sheet: how tap-to-look-up works, every supported system
 * with its file types, and optional BIOS hints when the engine catalog exposes
 * one. Purely informational, easy to dismiss, no configuration required.
 */
@Composable
private fun ConsoleSetupDialog(onDismiss: () -> Unit) {
    val retro = LocalRetroStyle.current
    val ctx = LocalContext.current
    // Short, localized setup notes only for consoles that benefit from them;
    // everything else is truly plug-and-play.
    val biosHints = remember(ctx) {
        ConsoleSystem.entries.associateWith { system ->
            val res = when (system) {
                ConsoleSystem.NDS -> R.string.emulator_setup_hint_nds
                ConsoleSystem.PS1 -> R.string.emulator_setup_hint_ps1
                ConsoleSystem.PSP -> R.string.emulator_setup_hint_psp
                ConsoleSystem.N3DS -> R.string.emulator_setup_hint_3ds
                else -> null
            }
            res?.let { ctx.getString(it) }
        }
    }
    RetroDialogWindow(
        title = stringResource(R.string.emulator_setup_title),
        onDismiss = onDismiss,
        titleBarColor = retro.titleTeal,
        iconRes = R.drawable.ic_game_controller,
        footer = {
            RetroSupportButton(
                text = stringResource(R.string.emulator_setup_done),
                onClick = onDismiss,
                primary = true,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RetroSupportLabel(stringResource(R.string.emulator_setup_how_title))
            ConsoleSetupStepRow(1, stringResource(R.string.emulator_setup_how_1))
            ConsoleSetupStepRow(2, stringResource(R.string.emulator_setup_how_2))
            ConsoleSetupStepRow(3, stringResource(R.string.emulator_setup_how_3))
            PixelRule(color = retro.divider)
            RetroSupportLabel(stringResource(R.string.emulator_setup_systems_title))
            ConsoleSystem.entries.forEach { system ->
                ConsoleSetupSystemRow(system = system, biosHint = biosHints[system])
            }
            Text(
                stringResource(R.string.emulator_setup_touch_note),
                color = retro.textMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Text(
                stringResource(R.string.emulator_setup_controller_note),
                color = retro.textMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            RetroSupportNote(stringResource(R.string.emulator_library_privacy_note))
        }
    }
}

@Composable
private fun ConsoleSetupStepRow(number: Int, text: String) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(shape)
                .background(retro.soft(retro.titleTeal, 0.45f, 0.26f))
                .border(1.5.dp, retro.ink, shape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                number.toString(),
                color = retro.onSoft(retro.titleTeal),
                fontSize = 12.sp,
                fontWeight = FontWeight.Black,
                lineHeight = 14.sp,
            )
        }
        Text(
            text,
            color = retro.text,
            fontSize = 13.sp,
            lineHeight = 18.5.sp,
            modifier = Modifier
                .weight(1f)
                .padding(top = 1.5.dp),
        )
    }
}

@Composable
private fun ConsoleSetupSystemRow(system: ConsoleSystem, biosHint: String?) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    val tint = gbaSystemAccent(system, retro)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panelSoft)
            .border(1.5.dp, retro.ink.copy(alpha = 0.55f), shape)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val badgeShape = RoundedCornerShape(8.dp)
        Box(
            modifier = Modifier
                .widthIn(min = 46.dp)
                .heightIn(min = 30.dp)
                .clip(badgeShape)
                .background(retro.soft(tint, 0.48f, 0.28f))
                .border(1.5.dp, retro.ink, badgeShape)
                .padding(horizontal = 7.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(consoleSystemBadgeRes(system)),
                color = retro.onSoft(tint),
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                lineHeight = 14.sp,
                maxLines = 1,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                stringResource(consoleSystemNameRes(system)),
                color = retro.text,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 17.sp,
            )
            Text(
                stringResource(
                    R.string.emulator_setup_formats,
                    RomImportMessages.supportedExtensionsLabel(system),
                ),
                color = retro.textMuted,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
            )
            if (biosHint != null) {
                Text(
                    biosHint,
                    color = retro.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
    }
}

/** Runs a store call on an IO dispatcher, rethrowing cancellation, defaulting on failure. */
private inline fun <T> gbaIoOr(default: T, block: () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    default
}

/** Resolves a picked document's display name for the store; null when unavailable. */
private fun gbaQueryDisplayName(ctx: Context, uri: Uri): String? = try {
    ctx.contentResolver
        .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
} catch (e: Exception) {
    null
}
