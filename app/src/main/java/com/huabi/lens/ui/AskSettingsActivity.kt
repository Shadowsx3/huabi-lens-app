package com.huabi.lens.ui

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.huabi.lens.Prefs
import com.huabi.lens.ask.AskPreset
import com.huabi.lens.ask.AskPresetEdit
import com.huabi.lens.ask.AskPresets
import com.huabi.lens.translation.llm.PromptKind
import com.huabi.lens.ui.retro.AskSettingsScreen

/**
 * Ask settings sub-page. Saved questions: the questions the results' Ask
 * section offers as buttons, each row opening its editor
 * ([AskPresetEditorActivity]), under a row that adds one. Advanced: the
 * two prompts behind Ask, the system prompt that goes with every question
 * and then a word's question, each row opening the prompt editor the
 * translation prompts use ([LlmPromptEditorActivity]).
 *
 * The list is [AskPresets]' and in its order, the Ask section's own, read
 * afresh at every resume: its editor is another activity, so a save or a
 * delete there is on show when this page is seen again. The UI is the retro
 * Compose [AskSettingsScreen].
 */
class AskSettingsActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    private var savedQuestions by mutableStateOf<List<AskPreset>>(emptyList())

    @Composable
    override fun ComposeContent() {
        AskSettingsScreen(
            presets = savedQuestions,
            onBack = { finish() },
            onAddQuestion = { openEditor(AskPresetEdit()) },
            onEditQuestion = { id -> openEditor(AskPresetEdit(presetId = id)) },
            onOpenSystemPrompt = {
                startActivity(LlmPromptEditorActivity.intent(this, PromptKind.ASK_SYSTEM))
            },
            onOpenWordPrompt = {
                startActivity(LlmPromptEditorActivity.intent(this, PromptKind.ASK_WORD))
            },
        )
    }

    override fun onContentCreated(savedInstanceState: Bundle?) {}

    override fun onResume() {
        super.onResume()
        savedQuestions = AskPresets.ordered(this, Prefs(this))
    }

    private fun openEditor(request: AskPresetEdit) {
        startActivity(AskPresetEditorActivity.intent(this, request))
    }
}
