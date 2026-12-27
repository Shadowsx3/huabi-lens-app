package com.huabi.lens.ui

import androidx.compose.runtime.Composable

/**
 * "Thanks & credits": a big thank-you to Huabi Lens (the upstream project
 * this fork is based on) and to the open source libraries, models and data
 * sets Huabi Lens builds on. Linked from Settings -> Support. Rendered as a
 * retro Compose page via [SettingsSubPageActivity]'s Compose host.
 */
class ThanksCreditsActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    @Composable
    override fun ComposeContent() {
        ThanksCreditsScreen(onBack = { finish() })
    }
}
