package com.huabi.lens.ui.emulator

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.huabi.lens.ui.SettingsSubPageActivity

/**
 * Hosts [GbaLibraryScreen] inside the shared retro Settings sub-page chrome.
 * Bumps a resume tick in onResume so the library reloads when the user comes
 * back from [GbaEmulatorActivity]: play time, detected language and save
 * state availability may all have changed while the game was open.
 */
class GbaLibraryActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    private var resumeTick by mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        resumeTick++
    }

    @Composable
    override fun ComposeContent() {
        GbaLibraryScreen(
            refreshKey = resumeTick,
            onBack = { finish() },
            onOpenRom = { rom -> openEmulator(rom.id) },
        )
    }

    private fun openEmulator(romId: String) {
        startActivity(
            Intent(this, GbaEmulatorActivity::class.java).putExtra(EXTRA_ROM_ID, romId),
        )
    }

    companion object {
        /** Intent extra understood by [GbaEmulatorActivity]: the library ROM id to launch. */
        const val EXTRA_ROM_ID = "rom_id"
    }
}
