package com.huabi.lens.ui.emulator

import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ui.reader.MediaSaveFiles

/**
 * Pure helpers deciding what text/language to save for the emulator and how
 * the saved files are named. No Android dependencies so tests stay on the JVM.
 */
internal object GbaMedia {
    /** Text to synthesize plus its captured language code (blank = unknown). */
    data class AudioTarget(val text: String, val languageCode: String)

    /**
     * Prefers the active captured sentence; when the dialogue log is open and
     * the lookup panel is hidden, falls back to the newest log line.
     */
    fun audioTarget(panel: GbaLookupPanelState, log: List<GbaDialogLogEntry>): AudioTarget? {
        val active = GbaSentenceSplitter.activeSentence(panel)
        val text = (active?.text ?: panel.studyText.ifBlank { panel.sourceText }).trim()
        if (text.isNotEmpty()) {
            return AudioTarget(text = text, languageCode = panel.languageCode.trim())
        }
        // A visible panel that is still loading has nothing captured yet;
        // never silently save an older dialogue-log line instead.
        if (panel.visible || panel.loading) return null
        val newest = log.firstOrNull() ?: return null
        val logText = newest.studyText.ifBlank { newest.sourceText }.trim()
        if (logText.isEmpty()) return null
        return AudioTarget(text = logText, languageCode = newest.languageCode.trim())
    }

    /** Resolves the voice language: captured line code first, then the game's resolved language. */
    fun languageFor(target: AudioTarget?, fallback: SourceLangId): SourceLangId {
        val code = target?.languageCode.orEmpty().trim()
        if (code.isEmpty()) return fallback
        return SourceLangId.fromCode(code) ?: fallback
    }

    fun screenshotDisplayPrefix(gameTitle: String): String =
        "huabi-${MediaSaveFiles.sanitizeNamePart(gameTitle, "game", 32)}"

    fun audioDisplayPrefix(gameTitle: String): String =
        "huabi-${MediaSaveFiles.sanitizeNamePart(gameTitle, "game", 32)}"
}
