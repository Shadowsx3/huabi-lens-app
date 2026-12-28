package com.huabi.lens.emulator

import java.util.Locale

/**
 * Physical controller buttons that can be remapped to a study shortcut while
 * playing. The integer key codes are the Android `KeyEvent.KEYCODE_BUTTON_*`
 * values, kept as plain constants here so the keymap is pure JVM-testable
 * without importing the Android framework.
 *
 * Only buttons that no bundled console uses for regular gameplay are listed:
 * the two stick clicks (L3/R3), the two triggers (L2/R2, unbound by default so
 * SNES/PS1/3DS players keep their triggers) and the Guide/Mode button.
 */
enum class GbaControllerInput(val keyCode: Int) {
    L3(106),
    R3(107),
    L2(104),
    R2(105),
    GUIDE(110);

    companion object {
        fun fromKeyCode(keyCode: Int): GbaControllerInput? =
            entries.firstOrNull { it.keyCode == keyCode }

        fun fromName(raw: String?): GbaControllerInput? {
            val name = raw?.trim()?.uppercase(Locale.ROOT).orEmpty()
            if (name.isEmpty()) return null
            return entries.firstOrNull { it.name == name }
        }
    }
}

/** What a remappable controller shortcut does. */
enum class GbaControllerAction {
    /** Swallow the shortcut binding and let the button reach the game. */
    NONE,
    SCAN_SCREEN,
    READ_LINE,
    OPEN_LOG,
    OPEN_MENU,
    OPEN_SAVES,
    TOGGLE_FAST_FORWARD,
    FOLD_OR_RESUME,
    ;

    companion object {
        fun fromName(raw: String?): GbaControllerAction? {
            val name = raw?.trim()?.uppercase(Locale.ROOT).orEmpty()
            if (name.isEmpty()) return null
            return entries.firstOrNull { it.name == name }
        }
    }
}

/**
 * Pure remapping rules for the emulator's controller shortcuts.
 *
 * Persistence keeps only deviations from [DEFAULT_ACTIONS] as
 * `input.name -> action.name` strings in [GbaSettings.controllerBindings].
 * An absent entry means the default; an explicit `NONE` disables a shortcut
 * (for example to hand L3 back to a game that uses stick clicks). Unknown
 * inputs or actions are ignored on load, so a corrupt or older JSON document
 * always falls back to the original L3 scan / R3 read-line defaults.
 */
object GbaControllerKeymap {

    val DEFAULT_ACTIONS: Map<GbaControllerInput, GbaControllerAction> = mapOf(
        GbaControllerInput.L3 to GbaControllerAction.SCAN_SCREEN,
        GbaControllerInput.R3 to GbaControllerAction.READ_LINE,
    )

    fun defaultAction(input: GbaControllerInput): GbaControllerAction =
        DEFAULT_ACTIONS[input] ?: GbaControllerAction.NONE

    /** Effective action for [input] given the stored overrides. */
    fun actionFor(
        input: GbaControllerInput,
        stored: Map<String, String>,
    ): GbaControllerAction {
        val raw = stored[input.name] ?: return defaultAction(input)
        return GbaControllerAction.fromName(raw) ?: defaultAction(input)
    }

    /**
     * Action bound to a physical key code, or null when the key is not one of
     * the remappable shortcut inputs. A non-null [GbaControllerAction.NONE]
     * means the key is explicitly handed back to the game.
     */
    fun actionForKeyCode(
        keyCode: Int,
        stored: Map<String, String>,
    ): GbaControllerAction? {
        val input = GbaControllerInput.fromKeyCode(keyCode) ?: return null
        return actionFor(input, stored)
    }

    /** True when the key should be consumed by a shortcut instead of the core. */
    fun isCapturedKey(keyCode: Int, stored: Map<String, String>): Boolean {
        val action = actionForKeyCode(keyCode, stored) ?: return false
        return action != GbaControllerAction.NONE
    }

    /**
     * Returns a canonical copy of [current] with [input] bound to [action].
     * Binding an input back to its default removes the override, and invalid
     * keys/values are dropped, keeping the stored map stable and minimal.
     */
    fun withBinding(
        current: Map<String, String>,
        input: GbaControllerInput,
        action: GbaControllerAction,
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (entry in GbaControllerInput.entries) {
            val value = if (entry == input) action else actionFor(entry, current)
            if (value != defaultAction(entry)) out[entry.name] = value.name
        }
        return out
    }

    /** Cleans a stored map: valid input names, valid actions, no default duplicates. */
    fun sanitize(stored: Map<String, String>?): Map<String, String> {
        if (stored.isNullOrEmpty()) return emptyMap()
        val normalized = HashMap<String, String>()
        for ((key, value) in stored) {
            val input = GbaControllerInput.fromName(key) ?: continue
            val action = GbaControllerAction.fromName(value) ?: continue
            normalized[input.name] = action.name
        }
        val out = LinkedHashMap<String, String>()
        for (input in GbaControllerInput.entries) {
            val action = GbaControllerAction.fromName(normalized[input.name])
                ?: defaultAction(input)
            if (action != defaultAction(input)) out[input.name] = action.name
        }
        return out
    }

    /** Next action in declaration order, for a tap-to-cycle settings row. */
    fun nextAction(current: GbaControllerAction): GbaControllerAction {
        val values = GbaControllerAction.entries
        return values[(current.ordinal + 1) % values.size]
    }
}
