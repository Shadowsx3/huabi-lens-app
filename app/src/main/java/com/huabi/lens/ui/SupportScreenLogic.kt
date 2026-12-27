package com.huabi.lens.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.huabi.lens.R
import com.huabi.lens.ui.retro.RetroTone

/**
 * Pure copy and icon selection for the "Fix disappearing icon" page. Kept
 * out of [KeepRunningActivity] so the mapping can be unit-tested without an
 * Activity; the Activity only resolves the string resources.
 */
object KeepRunningCopy {

    @StringRes
    fun titleRes(id: KeepRunningItems.Id, accessibilityStuck: Boolean): Int = when (id) {
        KeepRunningItems.Id.XIAOMI_AUTOSTART -> R.string.keep_running_xiaomi_autostart_title
        KeepRunningItems.Id.XIAOMI_BATTERY -> R.string.keep_running_xiaomi_battery_title
        KeepRunningItems.Id.XIAOMI_LOCK_RECENTS -> R.string.keep_running_xiaomi_lock_title
        KeepRunningItems.Id.HUAWEI_APP_LAUNCH -> R.string.keep_running_huawei_app_launch_title
        KeepRunningItems.Id.OPPO_AUTO_LAUNCH -> R.string.keep_running_oppo_auto_launch_title
        KeepRunningItems.Id.VIVO_AUTOSTART -> R.string.keep_running_vivo_autostart_title
        KeepRunningItems.Id.SAMSUNG_NEVER_SLEEPING -> R.string.keep_running_samsung_never_sleeping_title
        KeepRunningItems.Id.BATTERY -> R.string.keep_running_battery_title
        KeepRunningItems.Id.ACCESSIBILITY ->
            if (accessibilityStuck) R.string.a11y_stuck_title
            else R.string.keep_running_accessibility_title
        KeepRunningItems.Id.QUICK_TILE -> R.string.keep_running_tile_title
    }

    /**
     * The line under the title. The accessibility card's plain line gets the
     * Android 13+ restricted-settings step appended by the Activity through
     * [AccessibilityHelp.withRestrictedSettingsStep]; a stuck service uses
     * the restart wording instead.
     */
    @StringRes
    fun lineRes(id: KeepRunningItems.Id, accessibilityStuck: Boolean): Int = when (id) {
        KeepRunningItems.Id.XIAOMI_AUTOSTART -> R.string.keep_running_xiaomi_autostart_line
        KeepRunningItems.Id.XIAOMI_BATTERY -> R.string.keep_running_xiaomi_battery_line
        KeepRunningItems.Id.XIAOMI_LOCK_RECENTS -> R.string.keep_running_xiaomi_lock_line
        KeepRunningItems.Id.HUAWEI_APP_LAUNCH -> R.string.keep_running_huawei_app_launch_line
        KeepRunningItems.Id.OPPO_AUTO_LAUNCH -> R.string.keep_running_oppo_auto_launch_line
        KeepRunningItems.Id.VIVO_AUTOSTART -> R.string.keep_running_vivo_autostart_line
        KeepRunningItems.Id.SAMSUNG_NEVER_SLEEPING -> R.string.keep_running_samsung_never_sleeping_line
        KeepRunningItems.Id.BATTERY -> R.string.keep_running_battery_line
        KeepRunningItems.Id.ACCESSIBILITY ->
            if (accessibilityStuck) R.string.keep_running_accessibility_restart_line
            else R.string.keep_running_accessibility_line
        KeepRunningItems.Id.QUICK_TILE -> R.string.keep_running_tile_line
    }

    /** Instruction-only rows have no screen to open (no chevron, no click). */
    fun hasAction(id: KeepRunningItems.Id): Boolean =
        id != KeepRunningItems.Id.XIAOMI_LOCK_RECENTS

    @DrawableRes
    fun iconRes(id: KeepRunningItems.Id): Int = when (id) {
        KeepRunningItems.Id.XIAOMI_AUTOSTART,
        KeepRunningItems.Id.HUAWEI_APP_LAUNCH,
        KeepRunningItems.Id.OPPO_AUTO_LAUNCH,
        KeepRunningItems.Id.VIVO_AUTOSTART,
        KeepRunningItems.Id.SAMSUNG_NEVER_SLEEPING -> R.drawable.ic_settings
        KeepRunningItems.Id.XIAOMI_BATTERY,
        KeepRunningItems.Id.BATTERY -> R.drawable.ic_sync
        KeepRunningItems.Id.XIAOMI_LOCK_RECENTS -> R.drawable.ic_lock
        KeepRunningItems.Id.ACCESSIBILITY -> R.drawable.ic_gesture_select
        KeepRunningItems.Id.QUICK_TILE -> R.drawable.ic_qs_tile
    }
}

/** Sections of the Thanks & credits page, in display order. */
object ThanksCreditsCopy {
    val groups: List<Pair<Int, Int>> = listOf(
        R.string.thanks_group_core_title to R.string.thanks_group_core_body,
        R.string.thanks_group_language_title to R.string.thanks_group_language_body,
        R.string.thanks_group_data_title to R.string.thanks_group_data_body,
        R.string.thanks_group_integrations_title to R.string.thanks_group_integrations_body,
    )
}

/** Pure text helpers shared by the support screens. */
object SupportText {
    private val URL_PATTERN = Regex("https?://[^\\s)]+")
    private val TRAILING_PUNCTUATION = charArrayOf('.', ',', ';', ':', '!', '?')

    /** URLs found in [text], in order, without trailing sentence punctuation. */
    fun urls(text: String): List<String> =
        URL_PATTERN.findAll(text)
            .map { it.value.trimEnd(*TRAILING_PUNCTUATION) }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()

    fun firstUrl(text: String): String? = urls(text).firstOrNull()

    /** Numeric key codes of a stored "A+B" hotkey combo, ignoring garbage. */
    fun hotkeyParts(stored: String): List<Int> =
        stored.split("+").mapNotNull { it.trim().toIntOrNull() }

    /** Formats a stored combo using [keyLabel] for each key code. */
    fun formatHotkey(stored: String, keyLabel: (Int) -> String): String =
        hotkeyParts(stored).joinToString(" + ") { keyLabel(it) }
}

/**
 * Status -> tone rules for Companion web. The Activity keeps the exact same
 * precedence as the old XML renderers; putting the rules here makes the
 * precedence testable without views.
 */
object CompanionUiLogic {

    fun serverTone(starting: Boolean, running: Boolean, hasError: Boolean): RetroTone = when {
        starting -> RetroTone.MUTED
        running -> RetroTone.ACTIVE
        hasError -> RetroTone.ERROR
        else -> RetroTone.IDLE
    }

    fun sendTone(
        preparing: Boolean,
        error: Boolean,
        running: Boolean,
        hasStatus: Boolean,
    ): RetroTone = when {
        preparing -> RetroTone.MUTED
        error -> RetroTone.ERROR
        running -> RetroTone.ACTIVE
        !hasStatus -> RetroTone.IDLE
        else -> RetroTone.MUTED
    }

    fun streamTone(enabled: Boolean, attached: Boolean): RetroTone = when {
        enabled && attached -> RetroTone.ACTIVE
        enabled -> RetroTone.MUTED
        else -> RetroTone.IDLE
    }
}
