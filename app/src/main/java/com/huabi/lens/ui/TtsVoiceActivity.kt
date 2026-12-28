package com.huabi.lens.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.tts.Voice
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.audio.AudioRequest
import com.huabi.lens.audio.PlayOutcome
import com.huabi.lens.audio.PronunciationPlayer
import com.huabi.lens.audio.RecordingPlayer
import com.huabi.lens.audio.online.OnlineTtsChoice
import com.huabi.lens.audio.online.OnlineTtsException
import com.huabi.lens.audio.online.OnlineTtsService
import com.huabi.lens.audio.sources.OnlineTtsAudioSource
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.tts.TtsEngine
import com.huabi.lens.tts.TtsVoiceLabels
import com.huabi.lens.tts.VoiceChoice
import com.huabi.lens.tts.voiceSampleText
import com.huabi.lens.ui.retro.TtsVoiceRow
import com.huabi.lens.ui.retro.TtsVoiceRowKind
import com.huabi.lens.ui.retro.TtsVoiceScreen
import com.huabi.lens.ui.retro.TtsVoiceUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The voice page: the one choice of the voice that speaks a game language
 * ([VoiceChoice]), made from two lists with one checkmark across them. The
 * connected voice service's voices come first, or the row that connects a
 * service; the device engine's voices second, or the row that says the
 * device has no engine.
 *
 * Tapping a voice selects it and speaks a short sample in it. Save writes the
 * choice for [lang] ([Prefs.setVoiceChoice]) and closes; Back and the retro
 * back button leave the stored choice alone. The page reads the stored choice
 * and writes its own Save, so nothing depends on a result reaching whoever
 * opened it: the user leaves this page for the service's settings and, from
 * there, often for a browser and an API key, which is when a backgrounded
 * app is killed.
 *
 * The speed section at the top persists without Save: the global speech rate
 * has no per-page variant, so releasing the slider stores it (see
 * [TtsSpeedSection]). So do the two "Play automatically" switches under it
 * ([Prefs.autoPlayWords], [Prefs.autoPlayOriginal]): each is one setting for
 * every game language, saved when it is flipped.
 *
 * Under both lists is the Imported recordings group
 * ([ImportedRecordingsSection]): an `android.db` file of human recordings
 * the user loads and removes here. It is no choice of this page and has no
 * tick: a word with a recording is played from it whichever voice is
 * ticked, in whichever language. Like the speed, it does not wait for
 * Save: a file is loaded or removed when the user says so.
 *
 * Drawn by the retro Compose [TtsVoiceScreen]. All engine, service, sample
 * and preference logic stays here.
 */
class TtsVoiceActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    private lateinit var prefs: Prefs
    private lateinit var lang: SourceLangId

    /** The Imported recordings group, and the picker that hands it the
     *  document to load. Any type is offered: the file is `android.db`,
     *  which no provider has a type for, and what decides whether the
     *  pick was one is the load's own check. */
    @VisibleForTesting
    internal lateinit var recordings: ImportedRecordingsSection
    private val pickRecordings = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) recordings.startImport(uri)
    }

    /** What the voice service's group has to show. */
    private sealed interface ServiceState {
        object NotConnected : ServiceState
        object Loading : ServiceState
        class Loaded(val voices: List<OnlineTtsChoice>) : ServiceState
        class Failed(val failure: OnlineTtsException) : ServiceState
    }

    private var deviceVoices by mutableStateOf<List<Voice>>(emptyList())
    private var deviceHeader by mutableStateOf("")

    /** False once the engine check has answered that there is none. */
    private var engineAvailable by mutableStateOf(true)

    /** Device rows are drawn immediately with the default choice while the
     *  engine check resolves; they update in place when it answers. */
    private var deviceReady by mutableStateOf(true)
    private var serviceState by mutableStateOf<ServiceState>(ServiceState.NotConnected)

    /** The voice currently ticked. Stored only by Save. */
    private var selected by mutableStateOf<VoiceChoice>(VoiceChoice.Device(null))

    /** Slider position -1..1, restored from the stored rate. */
    private var speedPosition by mutableStateOf(0f)
    private var autoPlayWords by mutableStateOf(false)
    private var autoPlayOriginal by mutableStateOf(false)
    private var readSentenceOnTap by mutableStateOf(true)
    private var recordingsState by mutableStateOf(RecordingsUiState())

    /** The one sample in flight: a row tap's or the speed slider's. A new
     *  one cancels it, so a slow service sample never lands over a later
     *  pick. */
    private var sampleJob: Job? = null
    private var serviceJob: Job? = null

    /** Set when the service's settings page was opened from here, with the
     *  service it was opened on, so the return can tell whether the ticked
     *  service voice still belongs to the connected service. */
    private var awaitingServicePage = false
    private var serviceIdentityAtLaunch: String? = null

    /** The full page state the retro Compose screen draws. */
    @VisibleForTesting
    internal val uiState: TtsVoiceUiState
        get() = TtsVoiceUiState(
            title = getString(R.string.settings_cell_tts),
            speedPosition = speedPosition,
            autoPlayWords = autoPlayWords,
            autoPlayOriginal = autoPlayOriginal,
            readSentenceOnTap = readSentenceOnTap,
            serviceHeader = getString(R.string.audio_source_voice_service_name),
            serviceRows = buildServiceRows(),
            deviceHeader = deviceHeader.ifEmpty { getString(R.string.audio_source_tts_name) },
            deviceRows = buildDeviceRows(),
            recordingsHeader = getString(R.string.tts_recordings_section_header),
            recordings = recordingsState,
        )

    @Composable
    override fun ComposeContent() {
        TtsVoiceScreen(
            state = uiState,
            onBack = { finish() },
            onSave = ::saveChoice,
            onSpeedChange = { value ->
                speedPosition = TtsSpeedSection.snapPosition(value)
            },
            onSpeedChangeFinished = ::commitSpeed,
            onAutoPlayWordsChange = ::setAutoPlayWords,
            onAutoPlayOriginalChange = ::setAutoPlayOriginal,
            onReadSentenceOnTapChange = ::setReadSentenceOnTap,
            onLoadRecording = ::pickRecordingFile,
            onRemoveRecording = { recordings.confirmRemove() },
        )
    }

    override fun onContentCreated(savedInstanceState: Bundle?) {
        prefs = OnlineTtsService.prefs(this)
        lang = intent.getStringExtra(EXTRA_LANG)
            ?.let { SourceLangId.fromCode(it) }
            ?: prefs.sourceLangId
        selected = savedInstanceState?.let(::restoredChoice) ?: prefs.voiceChoice(lang)
        awaitingServicePage = savedInstanceState?.getBoolean(STATE_AWAITING_SERVICE) ?: false
        serviceIdentityAtLaunch = savedInstanceState?.getString(STATE_SERVICE_IDENTITY)
        deviceHeader = getString(R.string.audio_source_tts_name)
        speedPosition = TtsSpeedSection.rateToPosition(prefs.ttsSpeechRate ?: 1f)
        autoPlayWords = prefs.autoPlayWords
        autoPlayOriginal = prefs.autoPlayOriginal
        readSentenceOnTap = prefs.readSentenceOnTap

        recordings = ImportedRecordingsSection(this) { recordingsState = it }

        loadDeviceVoices()
        loadService()
    }

    /** Save writes the ticked voice for this page's language and closes. */
    @VisibleForTesting
    internal fun saveChoice() {
        prefs.setVoiceChoice(lang, selected)
        setResult(RESULT_OK)
        finish()
    }

    /** Opening the system document picker for the recordings group. */
    internal fun pickRecordingFile() {
        pickRecordings.launch(arrayOf("*/*"))
    }

    /** "Play automatically: words", saved as soon as it is flipped. */
    internal fun setAutoPlayWords(checked: Boolean) {
        autoPlayWords = checked
        prefs.autoPlayWords = checked
    }

    /** "Play automatically: original text", saved as soon as it is flipped. */
    internal fun setAutoPlayOriginal(checked: Boolean) {
        autoPlayOriginal = checked
        prefs.autoPlayOriginal = checked
    }

    /** "Read sentence on tap", saved as soon as it is flipped. */
    internal fun setReadSentenceOnTap(checked: Boolean) {
        readSentenceOnTap = checked
        prefs.readSentenceOnTap = checked
    }

    /** Persist the speech rate at slider release and audition it in the
     *  transiently ticked voice. */
    private fun commitSpeed() {
        prefs.setTtsSpeechRate(TtsSpeedSection.positionToRate(speedPosition))
        sample(selected)
    }

    override fun onResume() {
        super.onResume()
        // On every return to the page, the first showing included: what is
        // known to be wrong with a loaded file is learnt while it is read,
        // which is while the page is not in front.
        recordings.render()
        if (!awaitingServicePage) return
        awaitingServicePage = false
        // Back from the service's settings. A ticked service voice belongs
        // to the service it was listed by: if that service was removed or
        // became another, the tick goes back to what is stored (which the
        // service page has already cleared), so Save cannot write a voice
        // of a service that is gone. The same for a voice the service's
        // model, as now saved, is known to refuse: the service page has
        // sent the stored one back to the device's voice, and this page's
        // Save must not write it in again.
        val connected = OnlineTtsService.config(prefs)
        val ticked = (selected as? VoiceChoice.Online)?.voice
        if (ticked != null &&
            (connected?.serviceIdentity != serviceIdentityAtLaunch || connected?.doesNotTake(ticked.id) == true)
        ) {
            selected = prefs.voiceChoice(lang)
        }
        loadService()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        when (val choice = selected) {
            is VoiceChoice.Device -> outState.putString(STATE_DEVICE_VOICE, choice.name)
            is VoiceChoice.Online -> {
                outState.putString(STATE_ONLINE_ID, choice.voice.id)
                outState.putString(STATE_ONLINE_NAME, choice.voice.name)
            }
        }
        outState.putBoolean(STATE_AWAITING_SERVICE, awaitingServicePage)
        outState.putString(STATE_SERVICE_IDENTITY, serviceIdentityAtLaunch)
    }

    /** The tick a recreated page had. A service voice is taken back only
     *  while a service is still connected. */
    private fun restoredChoice(state: Bundle): VoiceChoice {
        val onlineId = state.getString(STATE_ONLINE_ID)
        return if (onlineId != null) {
            if (OnlineTtsService.config(prefs) == null) prefs.voiceChoice(lang)
            else VoiceChoice.Online(OnlineTtsChoice(onlineId, state.getString(STATE_ONLINE_NAME) ?: onlineId))
        } else {
            VoiceChoice.Device(state.getString(STATE_DEVICE_VOICE))
        }
    }

    /**
     * A sample lives while its page is in front. Leaving, for the service's
     * settings or out of the app, ends the one being fetched and the one
     * playing: a slow answer would otherwise play over the page the user
     * went to, and a failure's alert, which shows over whatever page is in
     * front, would land there. On pause, which is when this app's alerts
     * leave too, and is before the next page is shown; a page is paused
     * before it is destroyed, so this is the one place.
     *
     * Both players: a service voice's sample plays through the recording
     * player, whose playback outlives this page's scope.
     */
    override fun onPause() {
        sampleJob?.cancel()
        PronunciationPlayer.stop()
        super.onPause()
    }

    // ── Loading ──────────────────────────────────────────────────────────

    private fun loadDeviceVoices() {
        lifecycleScope.launch {
            engineAvailable = TtsEngine.isEngineAvailable(this@TtsVoiceActivity)
            deviceVoices = TtsEngine.voicesFor(this@TtsVoiceActivity, lang)
            TtsEngine.activeEngineLabel(this@TtsVoiceActivity)?.let { deviceHeader = it }
            deviceReady = true
        }
    }

    private fun loadService() {
        serviceJob?.cancel()
        if (OnlineTtsService.config(prefs) == null) {
            serviceState = ServiceState.NotConnected
            return
        }
        serviceState = ServiceState.Loading
        serviceJob = lifecycleScope.launch {
            serviceState = try {
                ServiceState.Loaded(OnlineTtsService.voices(this@TtsVoiceActivity))
            } catch (e: CancellationException) {
                throw e
            } catch (e: OnlineTtsException) {
                ServiceState.Failed(e)
            }
        }
    }

    // ── The groups ───────────────────────────────────────────────────────

    private fun buildServiceRows(): List<TtsVoiceRow> {
        val rows = ArrayList<TtsVoiceRow>()
        val state = serviceState
        if (state is ServiceState.NotConnected) {
            rows += TtsVoiceRow(
                title = getString(R.string.voice_service_connect_title),
                subtitle = getString(R.string.voice_service_connect_subtitle),
                kind = TtsVoiceRowKind.NAV,
                onClick = { openServicePage() },
            )
            return rows
        }
        // The ticked service voice is always drawn, from the name it was
        // picked under: while the list loads, when it fails, and when the
        // list no longer holds it. A tick nobody can see is still what Save
        // stores.
        val ticked = (selected as? VoiceChoice.Online)?.voice
        val listed = (state as? ServiceState.Loaded)?.voices.orEmpty()
        val voices = if (ticked != null && listed.none { it.id == ticked.id }) listOf(ticked) + listed else listed
        voices.forEach { voice ->
            rows += TtsVoiceRow(
                title = voice.name,
                subtitle = null,
                selected = ticked?.id == voice.id,
                kind = TtsVoiceRowKind.CHOICE,
                onClick = { select(VoiceChoice.Online(voice)) },
            )
        }
        when (state) {
            ServiceState.Loading -> rows += TtsVoiceRow(
                title = getString(R.string.audio_loading),
                kind = TtsVoiceRowKind.STATUS,
                loading = true,
                onClick = null,
            )
            // The failure in full, the service's own words included: they
            // are the only evidence of what the list call got back.
            is ServiceState.Failed -> rows += TtsVoiceRow(
                title = getString(R.string.audio_error_loading),
                subtitle = voiceServiceFailureMessage(this, state.failure, ofList = true),
                kind = TtsVoiceRowKind.STATUS,
                onClick = { loadService() },
            )
            is ServiceState.Loaded -> if (voices.isEmpty()) {
                // A service that lists only an account's own voices
                // lists none to a new account: say where they come from.
                rows += TtsVoiceRow(
                    title = getString(R.string.voice_service_no_voices),
                    subtitle = getString(R.string.voice_service_no_voices_subtitle),
                    kind = TtsVoiceRowKind.STATUS,
                    onClick = null,
                )
            }
            ServiceState.NotConnected -> Unit
        }
        // Where the requests go and which model speaks: the model may have
        // been picked for the user at Save, and this is where they see it.
        val connected = OnlineTtsService.config(prefs)
        rows += TtsVoiceRow(
            title = getString(R.string.voice_service_settings_row),
            subtitle = listOfNotNull(connected?.host, connected?.model?.name)
                .joinToString(" · ")
                .ifBlank { null },
            kind = TtsVoiceRowKind.NAV,
            onClick = { openServicePage() },
        )
        return rows
    }

    private fun buildDeviceRows(): List<TtsVoiceRow> {
        val rows = ArrayList<TtsVoiceRow>()
        if (!deviceReady) return rows
        if (!engineAvailable) {
            rows += TtsVoiceRow(
                title = getString(R.string.tts_no_engine_row_title),
                subtitle = getString(R.string.tts_no_engine_row_subtitle),
                kind = TtsVoiceRowKind.NAV,
                onClick = { showTtsNoEngineDialog(TtsAlertTarget.InActivity(this)) { } },
            )
            return rows
        }
        val tickedDevice = selected as? VoiceChoice.Device
        rows += TtsVoiceRow(
            title = getString(R.string.tts_voice_default),
            subtitle = getString(R.string.tts_voice_default_subtitle),
            selected = tickedDevice != null && tickedDevice.name == null,
            kind = TtsVoiceRowKind.CHOICE,
            onClick = { select(VoiceChoice.Device(null)) },
        )
        deviceVoices.forEachIndexed { index, voice ->
            val label = TtsVoiceLabels.forVoice(this, deviceVoices, index)
            rows += TtsVoiceRow(
                title = label.title,
                subtitle = label.subtitle,
                selected = tickedDevice?.name == voice.name,
                kind = TtsVoiceRowKind.CHOICE,
                onClick = { select(VoiceChoice.Device(voice.name)) },
            )
        }
        return rows
    }

    // ── Choosing and hearing ─────────────────────────────────────────────

    /** Tick [choice] across both lists and speak the sample in it. */
    private fun select(choice: VoiceChoice) {
        selected = choice
        sample(choice)
    }

    /**
     * Speak the sample (the language's own name) in [choice]. A service
     * voice is asked of the service here, on the one path to a clip, so a
     * failure is shown with the service's own words: hearing a voice is
     * this feature's test of the service's key, model and request.
     *
     * A sample the service did send and that then would not play is said
     * too. There are no words of the service's for it, and silence would
     * pass for a voice that works: the tick is already on its row, and Save
     * would store it. A sample a newer tap replaced says nothing: its job
     * was cancelled before the newer one began.
     *
     * So is every other failure between the service's answer and the
     * speaker: a clip the cache could not write (no room left), a player
     * that could not be set up for it. The speaker buttons and the Anki
     * picker take any failure of a source as a play that failed, and a
     * sample does the same. Not caught here it would end the app, since
     * nothing stands above this job.
     */
    private fun sample(choice: VoiceChoice) {
        sampleJob?.cancel()
        PronunciationPlayer.stop()
        sampleJob = lifecycleScope.launch {
            when (choice) {
                is VoiceChoice.Device -> {
                    val voice = choice.name?.let { n -> deviceVoices.firstOrNull { it.name == n } }
                    TtsEngine.previewVoice(this@TtsVoiceActivity, voice, lang)
                }
                is VoiceChoice.Online -> try {
                    val clip = OnlineTtsAudioSource.clipFor(
                        this@TtsVoiceActivity,
                        choice.voice.id,
                        sampleRequest(),
                    )
                    val outcome = RecordingPlayer.playCached(
                        this@TtsVoiceActivity, clip, awaitCompletion = false, onStart = null,
                    )
                    if (outcome is PlayOutcome.Failed) sayNotPlayed()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: OnlineTtsException) {
                    showVoiceServiceFailure(
                        this@TtsVoiceActivity,
                        e,
                        asked = SpeechAsked(choice.voice.name, OnlineTtsService.config(prefs)?.model?.name),
                    )
                } catch (_: Exception) {
                    sayNotPlayed()
                }
            }
        }
    }

    private fun sayNotPlayed() =
        Toast.makeText(this, R.string.audio_error_playing, Toast.LENGTH_SHORT).show()

    /**
     * The sample as a request: the language's sample sentence
     * ([voiceSampleText]), sent as it is written. A word request, not a
     * sentence one, on purpose: a sentence request is first rewritten into
     * its reading by the language's engine, and the sample is already
     * written to be read as it stands.
     */
    private fun sampleRequest(): AudioRequest = AudioRequest.word(voiceSampleText(lang), null, lang)

    private fun openServicePage() {
        awaitingServicePage = true
        serviceIdentityAtLaunch = OnlineTtsService.config(prefs)?.serviceIdentity
        startActivity(OnlineTtsServiceActivity.intent(this))
    }

    companion object {
        private const val EXTRA_LANG = "lang"
        private const val STATE_DEVICE_VOICE = "selected_device_voice"
        private const val STATE_ONLINE_ID = "selected_online_id"
        private const val STATE_ONLINE_NAME = "selected_online_name"
        private const val STATE_AWAITING_SERVICE = "awaiting_service_page"
        private const val STATE_SERVICE_IDENTITY = "service_identity_at_launch"

        /** Intent that opens the page for [lang]. */
        fun intent(context: Context, lang: SourceLangId): Intent =
            Intent(context, TtsVoiceActivity::class.java).putExtra(EXTRA_LANG, lang.code)
    }
}
