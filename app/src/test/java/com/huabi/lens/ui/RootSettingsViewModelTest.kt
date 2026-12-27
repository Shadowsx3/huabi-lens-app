package com.huabi.lens.ui

import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.AnkiApp
import com.huabi.lens.OverlayMode
import com.huabi.lens.Prefs
import com.huabi.lens.PtJson
import com.huabi.lens.R
import com.huabi.lens.audio.localaudio.LocalAudioFixture
import com.huabi.lens.audio.online.OnlineTtsChoice
import com.huabi.lens.audio.online.OnlineTtsConfig
import com.huabi.lens.audio.online.OnlineTtsService
import com.huabi.lens.language.HintTextKind
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.translation.CooldownState
import com.huabi.lens.translation.Cooldownable
import com.huabi.lens.translation.TranslationBackend
import com.huabi.lens.tts.VoiceChoice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * [RootSettingsViewModel] projects the root Settings drill-down cells. This
 * pins the Anki cell's two states (set-up while the chosen Anki app is not
 * ready, the deck and card type once it is) — the logic the renderer
 * consumes via render() instead of computing inline — plus the
 * language-name projection and the TTS Loading seed. The power card
 * and stale-pack card are deliberately not modelled here (live-system-state,
 * still renderer-owned). Construction seeds [RootSettingsViewModel.state]
 * synchronously, so each case sets the world up first, then asserts on
 * `state.value`.
 */
@RunWith(RobolectricTestRunner::class)
class RootSettingsViewModelTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val ctx: Context = app

    @Before fun clearPrefs() {
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        LocalAudioFixture.clear(ctx)
    }

    @After fun tearDown() {
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        LocalAudioFixture.clear(ctx)
    }

    @Test fun `target name projects from prefs`() {
        Prefs(ctx).setTarget("en")
        val vm = RootSettingsViewModel(app)
        assertEquals("English", vm.state.value.targetName)
    }

    @Test fun `source name is populated`() {
        Prefs(ctx).sourceLang = "ja"
        val vm = RootSettingsViewModel(app)
        assertTrue(vm.state.value.sourceName.isNotBlank())
    }

    @Test fun `anki cell — not installed → Setup`() {
        val vm = RootSettingsViewModel(app)
        assertEquals(RootSettingsViewModel.AnkiCell.Setup, vm.state.value.anki)
    }

    @Test fun `anki cell — installed without permission → Setup`() {
        installAnkiAppForTest(app)
        val vm = RootSettingsViewModel(app)
        assertEquals(RootSettingsViewModel.AnkiCell.Setup, vm.state.value.anki)
    }

    @Test fun `anki cell — installed + granted → Navigate, with the saved deck and card type`() {
        makeAnkiReadyForTest(app)
        Prefs(ctx).apply {
            ankiDeckName = "Mining"
            ankiModelName = "Lapis"
        }
        val vm = RootSettingsViewModel(app)
        assertEquals(RootSettingsViewModel.AnkiCell.Navigate("Mining", "Lapis"), vm.state.value.anki)
    }

    // Mutation: the cell asks about AnkiDroid whatever app is chosen.
    @Test fun `anki cell — follows the chosen Anki app, not whichever one is ready`() {
        makeAnkiReadyForTest(app, AnkiApp.ANKIDROID)
        Prefs(ctx).saveAnkiApp(AnkiApp.KUMA3)
        assertEquals(RootSettingsViewModel.AnkiCell.Setup, RootSettingsViewModel(app).state.value.anki)

        makeAnkiReadyForTest(app, AnkiApp.KUMA3)
        assertTrue(RootSettingsViewModel(app).state.value.anki is RootSettingsViewModel.AnkiCell.Navigate)
    }

    @Test fun `tts cell seeds as Loading`() {
        val vm = RootSettingsViewModel(app)
        assertEquals(RootSettingsViewModel.TtsCell.Loading, vm.state.value.tts)
    }

    @Test fun `tts cell — the language's voice is a voice service's → the service's host and the voice's name`() {
        val prefs = Prefs(ctx)
        prefs.sourceLang = "ja"
        // A keyless service: an empty key needs no keystore to store.
        assertTrue(
            OnlineTtsService.save(
                prefs,
                OnlineTtsConfig(
                    url = "http://192.168.1.5:8880/v1/audio/speech", model = OnlineTtsChoice("kokoro"),
                ),
                key = "",
            ),
        )
        prefs.setVoiceChoice(SourceLangId.JA, VoiceChoice.Online(OnlineTtsChoice("jf_alpha", "Alpha")))
        val vm = RootSettingsViewModel(app)
        vm.refresh()
        // No engine is asked: the cell names the service's voice whether or
        // not the device has one.
        assertEquals(
            RootSettingsViewModel.TtsCell.Available("192.168.1.5", "Alpha"),
            vm.state.value.tts,
        )
    }

    // ── The loaded android.db file in the TTS cell's digest ──────────────

    private val noEngine = "No speech engine is available. Tap to add one."
    private val loaded = "android.db file loaded"

    @Test fun `the tts digest is the engine and the voice, or the service and the voice, or that nothing can speak`() {
        val device = RootSettingsViewModel.TtsCell.Available("Google", "Voice II")
        assertEquals("Google · Voice II", ttsCellSummary(device, noEngine, recordingsLoaded = null))
        assertEquals(
            "Voice II",
            ttsCellSummary(RootSettingsViewModel.TtsCell.Available(null, "Voice II"), noEngine, recordingsLoaded = null),
        )
        assertEquals(noEngine, ttsCellSummary(RootSettingsViewModel.TtsCell.NoEngine, noEngine, recordingsLoaded = null))
        assertNull(ttsCellSummary(RootSettingsViewModel.TtsCell.Loading, noEngine, recordingsLoaded = null))
    }

    @Test fun `with an android db file loaded the tts digest says so first, whatever follows`() {
        val device = RootSettingsViewModel.TtsCell.Available("Google", "Voice II")
        assertEquals("android.db file loaded · Google · Voice II", ttsCellSummary(device, noEngine, loaded))
        assertEquals(
            "android.db file loaded · Voice II",
            ttsCellSummary(RootSettingsViewModel.TtsCell.Available(null, "Voice II"), noEngine, loaded),
        )
        assertEquals(
            "android.db file loaded · $noEngine",
            ttsCellSummary(RootSettingsViewModel.TtsCell.NoEngine, noEngine, loaded),
        )
        assertEquals(
            "a loaded file is known before the engine is",
            "android.db file loaded",
            ttsCellSummary(RootSettingsViewModel.TtsCell.Loading, noEngine, loaded),
        )
        assertEquals("the words the digest is given are the app's own", loaded, ctx.getString(R.string.local_audio_loaded_digest))
    }

    @Test fun `the state says whether an android db file is loaded, at the start and on each return to the page`() {
        val vm = RootSettingsViewModel(app)
        assertFalse(vm.state.value.recordingsLoaded)
        // Loaded on the voice page; the settings page refreshes on its return.
        LocalAudioFixture.install(ctx)
        vm.refresh()
        assertTrue(vm.state.value.recordingsLoaded)
        assertTrue("a page opened with a file there starts with it", RootSettingsViewModel(app).state.value.recordingsLoaded)
        // And removed there.
        LocalAudioFixture.clear(ctx)
        vm.refresh()
        assertFalse(vm.state.value.recordingsLoaded)
    }

    @Test fun `tts cell — another language's service voice does not name this language's cell`() {
        val prefs = Prefs(ctx)
        prefs.sourceLang = "ja"
        assertTrue(OnlineTtsService.save(prefs, OnlineTtsConfig(model = OnlineTtsChoice("m")), key = ""))
        prefs.setVoiceChoice(SourceLangId.ZH, VoiceChoice.Online(OnlineTtsChoice("coral")))
        val vm = RootSettingsViewModel(app)
        vm.refresh()
        assertFalse(
            (vm.state.value.tts as? RootSettingsViewModel.TtsCell.Available)?.voiceLabel == "coral",
        )
    }

    @Test fun `refresh re-resolves the anki cell after the grant lands`() {
        installAnkiAppForTest(app)
        val vm = RootSettingsViewModel(app)
        assertEquals(RootSettingsViewModel.AnkiCell.Setup, vm.state.value.anki)
        // Grant arrives while Settings is backgrounded (on the Anki page) —
        // refresh() (called on resume) must re-poll and flip the cell to
        // Navigate.
        shadowOf(app).grantPermissions(AnkiApp.ANKIDROID.permission)
        vm.refresh()
        assertTrue(vm.state.value.anki is RootSettingsViewModel.AnkiCell.Navigate)
    }

    // ── Translation digest ────────────────────────────────────────────────

    // The digest gates on isUsable (the waterfall's own gate), NOT the enable
    // pref — so the fake's usability is controlled directly.
    private open class FakeBackend(
        override val id: String,
        override val displayName: String,
        override val priority: Int,
        override val requiresInternet: Boolean,
        override val isDegradedFallback: Boolean = false,
        private val usable: Boolean = true,
    ) : TranslationBackend {
        override fun isUsable(source: String, target: String) = usable
        override suspend fun translate(text: String, source: String, target: String) = text
    }

    @Test fun `online digest is highest-priority usable + a plus per extra`() {
        val (online, _) = translationDigest(
            listOf(
                FakeBackend("gemini", "Gemini", 7, requiresInternet = true, usable = true),
                FakeBackend("deepl", "DeepL", 10, requiresInternet = true, usable = true),
                FakeBackend("lingva", "Lingva", 20, requiresInternet = true, usable = false),
            ),
            "ja", "en", "None", 0L,
        )
        assertEquals("Gemini+", online)
    }

    @Test fun `single usable online backend has no plus`() {
        val (online, _) = translationDigest(
            listOf(
                FakeBackend("gemini", "Gemini", 7, requiresInternet = true, usable = true),
                FakeBackend("deepl", "DeepL", 10, requiresInternet = true, usable = false),
            ),
            "ja", "en", "None", 0L,
        )
        assertEquals("Gemini", online)
    }

    @Test fun `no usable online backend reads None`() {
        val (online, _) = translationDigest(
            listOf(FakeBackend("gemini", "Gemini", 7, requiresInternet = true, usable = false)),
            "ja", "en", "None", 0L,
        )
        assertEquals("None", online)
    }

    @Test fun `enabled-but-unusable backend is not advertised`() {
        // Bergamot-style: present + toggled on, but no usable model for the pair
        // (isUsable false). Must not be advertised; ML Kit is the excluded
        // fallback, so the offline side reads None.
        val (_, offline) = translationDigest(
            listOf(
                FakeBackend("bergamot", "Bergamot", 28, requiresInternet = false, usable = false),
                FakeBackend("mlkit", "ML Kit", 30, requiresInternet = false, isDegradedFallback = true, usable = true),
            ),
            "ja", "en", "None", 0L,
        )
        assertEquals("None", offline)
    }

    @Test fun `offline digest excludes the ML Kit fallback even when usable`() {
        val (_, offline) = translationDigest(
            listOf(
                FakeBackend("bergamot", "Bergamot", 28, requiresInternet = false, usable = true),
                FakeBackend("mlkit", "ML Kit", 30, requiresInternet = false, isDegradedFallback = true, usable = true),
            ),
            "ja", "en", "None", 0L,
        )
        assertEquals("Bergamot", offline)
    }

    @Test fun `digest evaluates usability for the given pair`() {
        val seen = mutableListOf<Pair<String, String>>()
        translationDigest(
            listOf(
                object : FakeBackend("gemini", "Gemini", 7, requiresInternet = true) {
                    override fun isUsable(source: String, target: String): Boolean {
                        seen += source to target
                        return true
                    }
                },
            ),
            "ja", "en", "None", 0L,
        )
        assertEquals(listOf("ja" to "en"), seen)
    }

    private class CoolingFakeBackend(
        id: String,
        displayName: String,
        priority: Int,
        requiresInternet: Boolean,
        private val until: Long,
    ) : FakeBackend(id, displayName, priority, requiresInternet, usable = true), Cooldownable {
        override fun unavailableUntil(): Long? = until
        override fun unavailableDescription(): String? = "test cooldown"
        override fun recordSuccess(attemptStartedAtMs: Long) {}
        override fun onConnectivityRestored(): Boolean = false
        override fun resetCooldown() {}
    }

    @Test fun `a cooling-down backend is excluded from the digest`() {
        val now = 1_000L
        // Gemini cools down until now+1 (skipped, like the waterfall) → DeepL wins.
        val (online, _) = translationDigest(
            listOf(
                CoolingFakeBackend("gemini", "Gemini", 7, requiresInternet = true, until = now + 1),
                FakeBackend("deepl", "DeepL", 10, requiresInternet = true, usable = true),
            ),
            "ja", "en", "None", now,
        )
        assertEquals("DeepL", online)
    }

    @Test fun `an elapsed cooldown does not exclude the backend`() {
        val now = 1_000L
        // unavailableUntil <= now → ready (the waterfall's `> now` gate).
        val (online, _) = translationDigest(
            listOf(CoolingFakeBackend("gemini", "Gemini", 7, requiresInternet = true, until = now)),
            "ja", "en", "None", now,
        )
        assertEquals("Gemini", online)
    }

    @Test fun `overlay mode label falls back to Translation without a hint layer`() {
        assertEquals(
            R.string.overlay_mode_option_translation,
            overlayModeLabelRes(OverlayMode.FURIGANA, HintTextKind.NONE),
        )
        assertEquals(
            R.string.overlay_mode_option_furigana,
            overlayModeLabelRes(OverlayMode.FURIGANA, HintTextKind.FURIGANA),
        )
        assertEquals(
            R.string.overlay_mode_option_pinyin,
            overlayModeLabelRes(OverlayMode.FURIGANA, HintTextKind.PINYIN),
        )
        assertEquals(
            R.string.overlay_mode_option_translation,
            overlayModeLabelRes(OverlayMode.TRANSLATION, HintTextKind.FURIGANA),
        )
    }

    // ── Hotkeys / Appearance digests ──────────────────────────────────────

    @Test @Config(sdk = [34])
    fun `hotkeys digest shows the Add tile CTA when unadded on api 33+`() {
        Prefs(ctx).apply { quickTileAdded = false; hotkeyTranslation = ""; hotkeyFurigana = "" }
        val s = RootSettingsViewModel(app).state.value.hotkeysSummary
        assertTrue(s.startsWith("Add tile"))
        assertTrue(s.endsWith("No hotkeys set"))
    }

    @Test @Config(sdk = [34])
    fun `hotkeys digest drops the tile mention once the tile is added`() {
        Prefs(ctx).apply { quickTileAdded = true; hotkeyTranslation = "ctrl+t"; hotkeyFurigana = "" }
        // Tile added → not mentioned; just the hotkey state remains.
        assertEquals("Translation", RootSettingsViewModel(app).state.value.hotkeysSummary)
    }

    @Test @Config(sdk = [31])
    fun `hotkeys digest omits the tile CTA below api 33`() {
        Prefs(ctx).apply { quickTileAdded = false; hotkeyTranslation = ""; hotkeyFurigana = "" }
        assertEquals("No hotkeys set", RootSettingsViewModel(app).state.value.hotkeysSummary)
    }

    @Test @Config(sdk = [34])
    fun `hint hotkey is labeled Furigana for a Japanese source`() {
        Prefs(ctx).apply { quickTileAdded = true; hotkeyTranslation = ""; hotkeyFurigana = "ctrl+f" }
        // Default source is Japanese → hint layer present; tile added so dropped.
        assertEquals("Furigana", RootSettingsViewModel(app).state.value.hotkeysSummary)
    }

    @Test @Config(sdk = [34])
    fun `stale hint hotkey is not advertised when the source has no hint layer`() {
        Prefs(ctx).apply {
            sourceLang = "ko"; quickTileAdded = true; hotkeyTranslation = ""; hotkeyFurigana = "ctrl+f"
        }
        // Korean → HintTextKind.NONE → the leftover furigana hotkey must not show.
        assertEquals("No hotkeys set", RootSettingsViewModel(app).state.value.hotkeysSummary)
    }

    @Test @Config(sdk = [34])
    fun `tap-only hotkeys count toward the digest category`() {
        // Only the tap (auto-toggle) variants are bound — the category names
        // still surface, since the digest names the category not the trigger.
        Prefs(ctx).apply {
            quickTileAdded = true
            hotkeyTranslation = ""; hotkeyFurigana = ""
            hotkeyTranslationTap = "ctrl+t"; hotkeyFuriganaTap = "ctrl+f"
        }
        assertEquals("Translation, Furigana", RootSettingsViewModel(app).state.value.hotkeysSummary)
    }

    @Test @Config(sdk = [34])
    fun `stale tap hint hotkey is not advertised without a hint layer`() {
        Prefs(ctx).apply {
            sourceLang = "ko"; quickTileAdded = true
            hotkeyTranslation = ""; hotkeyFurigana = ""
            hotkeyTranslationTap = ""; hotkeyFuriganaTap = "ctrl+f"
        }
        // Korean → HintTextKind.NONE → the leftover tap furigana hotkey is hidden.
        assertEquals("No hotkeys set", RootSettingsViewModel(app).state.value.hotkeysSummary)
    }

    @Test @Config(sdk = [34])
    fun `hotkeys summary reacts to a tap-hotkey edit after construction`() {
        // Reactive, not just seeded: the VM is already alive when a tap-only
        // hotkey is added from the Hotkeys page. The summary only refreshes if
        // the tap-hotkey prefs are in observe()'s key list. (Codex review:
        // the digest counted the tap keys but didn't observe them.)
        Prefs(ctx).quickTileAdded = true // drop the Add-tile prefix from the digest
        val vm = RootSettingsViewModel(app)
        assertEquals("No hotkeys set", vm.state.value.hotkeysSummary)

        Prefs(ctx).hotkeyTranslationTap = "ctrl+t"
        shadowOf(Looper.getMainLooper()).idle() // flush the observe → recompute

        assertEquals("Translation", vm.state.value.hotkeysSummary)
    }

    @Test @Config(sdk = [34])
    fun `the game-language hotkey counts toward Translation, bound after construction`() {
        // It lives in the Hotkeys page's Translations section, so it names that
        // category; bound while the VM is alive, so its key must be observed.
        Prefs(ctx).quickTileAdded = true // drop the Add-tile prefix from the digest
        val vm = RootSettingsViewModel(app)
        assertEquals("No hotkeys set", vm.state.value.hotkeysSummary)

        Prefs(ctx).hotkeyChangeGameLanguageTap = "100"
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("Translation", vm.state.value.hotkeysSummary)
    }

    @Test @Config(sdk = [34])
    fun `the tap-to-lookup hotkey counts toward Translation, bound after construction`() {
        // It lives in the Hotkeys page's Translations section too; bound
        // while the VM is alive, so its key must be observed.
        Prefs(ctx).quickTileAdded = true // drop the Add-tile prefix from the digest
        val vm = RootSettingsViewModel(app)
        assertEquals("No hotkeys set", vm.state.value.hotkeysSummary)

        Prefs(ctx).hotkeyTapToLookupTap = "102"
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("Translation", vm.state.value.hotkeysSummary)
    }

    @Test fun `appearance digest is theme mode + accent name`() {
        val s = RootSettingsViewModel(app).state.value.appearanceSummary
        assertTrue(s.startsWith("System")) // default theme mode
        assertTrue(s.endsWith("Aqua"))     // default accent
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
