package com.huabi.lens.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.google.android.material.materialswitch.MaterialSwitch
import com.huabi.lens.AnkiApp
import com.huabi.lens.AnkiManager
import com.huabi.lens.AnkiReadiness
import com.huabi.lens.CaptureService
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.anki.AnkiDictionarySelection
import com.huabi.lens.themeColor
import com.huabi.lens.yomitan.YomitanDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Anki Flashcards page, as a host-agnostic content view: ONE
 * implementation for [AnkiSettingsActivity] (Settings, and an add-to-Anki
 * action inside the app) and [AnkiSettingsPage] (the same action over a
 * game, in the floating workspace). It is the one place that tells the
 * user what stands between them and a card, so no other surface shows an
 * alert for it ([showAnkiSetup]).
 *
 * Top to bottom, in every state: a paragraph saying what Anki is, then one
 * card whose first row is the Anki app. What the chosen app's
 * [AnkiReadiness] adds:
 *
 * | chosen app | the card | under the card |
 * |---|---|---|
 * | not installed | Anki App | accent button: Download <app> |
 * | installed, not allowed | Anki App | accent button: Allow access |
 * | ready | Anki App, Deck, Card Type, Edit field mapping, Record game audio, the hold tip | nothing |
 *
 * Record game audio is a card setting, so it comes with the ready rows.
 * One case brings it to a page that is not ready: recording is on. The
 * main settings screen's "Recording audio" row opens this page for its off
 * switch, which must then be here whatever Anki's state is. Having shown
 * for that, the row stays for as long as the page is up: the switch is not
 * taken from under the finger that turned it off.
 *
 * Allowing an app's access is also when the page offers recording, if it
 * is off: an alert that says what it is for, whose button is a tap on the
 * switch ([offerRecording]). Every approval that finds recording off
 * offers it, a second app's and a repeated one included; nothing is kept
 * of an offer that was declined.
 *
 * State is read, never kept: [render] asks [AnkiManager.readiness] and
 * [Prefs] each time. It runs on every change of a key in
 * [Prefs.ankiSelectionKeys] (a pick in the app row, a picker writing the
 * deck or card type) and on [refresh], which a host calls when the page
 * comes back in front: an install or a permission changed elsewhere writes
 * no key.
 *
 * All rows are plain views ([PtGroupCard] + the shared row layouts) with
 * any `app:` tint applied in code: the workspace's plain inflater drops
 * AppCompat attributes.
 */
class AnkiSettingsContent(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val host: Host,
) {

    /** What the page asks of the surface it is on. */
    interface Host {
        /** Show [alert] the way this surface shows one. */
        fun present(alert: OverlayAlert.Builder)

        fun openDeckPicker()

        fun openCardTypePicker()

        fun openFieldMapping(model: AnkiManager.ModelInfo)

        /** Ask Android for [permission]. The answer comes back through
         *  [onPermissionResult], on whichever content is the page's then:
         *  an Activity recreated while the system prompt is up answers a
         *  new one. */
        fun requestPermission(permission: String)

        /** Leave for [url]: an Anki app's store or release page. */
        fun openLink(url: String)

        /** Opens the deck-profile editor for [profileId] (null = new).
         *  Returns false when this host cannot present dialogs (the
         *  workspace page over a game), so the page can show a short hint
         *  instead. */
        fun openDeckProfileEditor(profileId: String?): Boolean = false

        /** Opens the portable deck export screen (`.apkg`). Returns false
         *  when this host cannot start that screen, so the page shows where
         *  to find it instead. */
        fun openDeckExport(): Boolean = false
    }

    private val prefs = Prefs(ctx)
    private var alive = false
    private var observing: Job? = null

    private lateinit var appValue: TextView
    private lateinit var deckValue: TextView
    private lateinit var cardTypeValue: TextView
    /** The first card's rows below the app row, shown only when ready. */
    private val readyViews = ArrayList<View>()
    private lateinit var mappingRow: View
    private lateinit var mappingDivider: View
    /** Dictionaries-on-cards section, shown only when the app is ready. */
    private var dictionarySection: View? = null
    private var dictionaryCard: PtGroupCard? = null
    /** (key, label) rows: built-in first, then imported term dictionaries. */
    private val dictionaryEntries = ArrayList<Pair<String, String>>()
    private var dictionariesLoaded = false
    /** Deck-profiles section (Automatic, saved profiles, Add). */
    private var profileSection: View? = null
    private var profileCard: PtGroupCard? = null

    private data class ProfileRow(
        val title: String,
        val subtitle: String?,
        val selected: Boolean,
        val profileId: String?,
        val onClick: () -> Unit,
    )
    private lateinit var actionButton: PtAccentButton
    private lateinit var notReadyHint: TextView
    private lateinit var audioRow: View
    private lateinit var audioDivider: View
    private lateinit var gameAudioSwitch: MaterialSwitch
    /** Recording was on at some draw of this page: its row stays up on a
     *  page that is not ready, also once it is turned off. */
    private var recordingSeenOn = false
    /** The audio switch is being put where the pref is, not tapped. */
    private var settingAudioSwitch = false

    /** Builds the page's column (the host adds it to its scroller). */
    fun build(parent: ViewGroup): View {
        alive = true
        val density = ctx.resources.displayMetrics.density
        val inflater = LayoutInflater.from(ctx)
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        // The Yomitan page's opening paragraph, value for value.
        column.addView(TextView(ctx).apply {
            text = ctx.getString(R.string.anki_page_description)
            setTextColor(ctx.themeColor(R.attr.ptTextMuted))
            textSize = 13f
            setLineSpacing(2 * density, 1f)
            setPadding(
                (4 * density).toInt(), (12 * density).toInt(),
                (4 * density).toInt(), (16 * density).toInt(),
            )
        })

        val card = ankiGroupCard(column)

        val appRow = valueRow(inflater, card, R.string.anki_app_row_label)
        appValue = appRow.findViewById(R.id.tvRowValue)
        appRow.setOnClickListener { pickApp() }
        card.addView(appRow)

        readyViews += divider(inflater, card)
        val deckRow = valueRow(inflater, card, R.string.anki_deck_row_label)
        deckValue = deckRow.findViewById(R.id.tvRowValue)
        deckRow.setOnClickListener { host.openDeckPicker() }
        card.addView(deckRow)
        readyViews += deckRow

        readyViews += divider(inflater, card)
        val cardTypeRow = valueRow(inflater, card, R.string.anki_card_type_row_label)
        cardTypeValue = cardTypeRow.findViewById(R.id.tvRowValue)
        cardTypeRow.setOnClickListener { host.openCardTypePicker() }
        card.addView(cardTypeRow)
        readyViews += cardTypeRow

        // Shown for a card type that has a mapping (not the default one),
        // so these two follow that as well as the readiness.
        mappingDivider = divider(inflater, card)
        mappingRow = valueRow(inflater, card, R.string.anki_card_type_edit_mapping_row_label)
        mappingRow.setOnClickListener { editFieldMapping() }
        card.addView(mappingRow)

        // With the ready rows, and on its own under the app row where
        // recording is on while the app is not ready ([render]).
        audioDivider = divider(inflater, card)
        audioRow = buildAudioRow(inflater, card)
        card.addView(audioRow)

        val tip = TextView(ctx).apply {
            text = ctx.getString(R.string.anki_long_press_footer)
            setBackgroundResource(R.drawable.bg_word_tatoeba_attribution)
            setTextColor(ctx.themeColor(R.attr.ptTextHint))
            textSize = 11f
            setPadding(
                (16 * density).toInt(), (10 * density).toInt(),
                (16 * density).toInt(), (10 * density).toInt(),
            )
        }
        card.addView(tip)
        readyViews += tip

        // Dictionaries on cards: a second section under the main card so
        // the main card's row order (pinned by tests) is unchanged. Rows
        // toggle which dictionaries' definitions ride into card fields.
        val dictColumn = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val dictHeader = inflater.inflate(R.layout.settings_group_header, column, false)
        dictHeader.findViewById<TextView>(R.id.tvGroupTitle).text =
            ctx.getString(R.string.anki_dictionaries_section_title)
        dictColumn.addView(dictHeader)
        dictColumn.addView(TextView(ctx).apply {
            text = ctx.getString(R.string.anki_dictionaries_hint)
            setTextColor(ctx.themeColor(R.attr.ptTextMuted))
            textSize = 12f
            setLineSpacing(2 * density, 1f)
            setPadding(
                (4 * density).toInt(), (0 * density).toInt(),
                (4 * density).toInt(), (8 * density).toInt(),
            )
        })
        val dictCard = PtGroupCard(ctx)
        dictColumn.addView(dictCard)
        dictionaryCard = dictCard
        dictionarySection = dictColumn
        column.addView(dictColumn)

        // Deck profiles: route cards by foreground app, active profile or
        // language pair, with optional tags and card-type override.
        val profColumn = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val profHeader = inflater.inflate(R.layout.settings_group_header, column, false)
        profHeader.findViewById<TextView>(R.id.tvGroupTitle).text =
            ctx.getString(R.string.anki_deck_profiles_section_title)
        profColumn.addView(profHeader)
        val profCard = PtGroupCard(ctx)
        profColumn.addView(profCard)
        profileCard = profCard
        profileSection = profColumn
        column.addView(profColumn)

        // Portable deck export: a card file built on this device, so the row
        // is offered whatever the chosen Anki app's install state is.
        val exportColumn = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val exportHeader = inflater.inflate(R.layout.settings_group_header, column, false)
        exportHeader.findViewById<TextView>(R.id.tvGroupTitle).text =
            ctx.getString(R.string.anki_export_section_title)
        exportColumn.addView(exportHeader)
        val exportCard = PtGroupCard(ctx)
        val exportRow = valueRow(inflater, exportCard, R.string.anki_export_row_label)
        exportRow.findViewById<TextView>(R.id.tvRowValue).text = ""
        exportRow.setOnClickListener { openDeckExport() }
        exportCard.addView(exportRow)
        exportColumn.addView(exportCard)
        exportColumn.addView(TextView(ctx).apply {
            text = ctx.getString(R.string.anki_export_section_hint)
            setTextColor(ctx.themeColor(R.attr.ptTextMuted))
            textSize = 12f
            setLineSpacing(2 * density, 1f)
            setPadding(
                (4 * density).toInt(), (8 * density).toInt(),
                (4 * density).toInt(), (4 * density).toInt(),
            )
        })
        column.addView(exportColumn)

        actionButton = PtAccentButton(ctx, minHeightDp = 52, labelStyle = Typeface.NORMAL)
        actionButton.setOnClickListener { act() }
        column.addView(
            actionButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (16 * density).toInt() },
        )
        // Explicit next-step sentence under the action button: a missing app
        // or permission leaves the settings card almost empty, and the button
        // alone did not say what to do after installing or why rows are gone.
        notReadyHint = TextView(ctx).apply {
            setTextColor(ctx.themeColor(R.attr.ptTextMuted))
            textSize = 12f
            setLineSpacing(2 * density, 1f)
            setPadding(
                (4 * density).toInt(), (10 * density).toInt(),
                (4 * density).toInt(), (4 * density).toInt(),
            )
        }
        column.addView(notReadyHint)

        observing = scope.launch {
            // Seeds once, so the first render is here.
            prefs.observe(*prefs.ankiSelectionKeys()).collect { render() }
        }
        return column
    }

    /** The page is in front again, or something outside [Prefs] may have
     *  changed (an app installed, a permission answered): show the state
     *  as it is now, and with the app ready check the saved deck and card
     *  type against it. */
    fun refresh() {
        if (!alive) return
        render()
        scope.launch {
            // Its writes reach [render] through the observed keys.
            healSavedAnkiSelection(ctx)
        }
    }

    /** The page's view is going away: stop following [Prefs]. */
    fun release() {
        alive = false
        observing?.cancel()
        observing = null
    }

    /** The answer to a [Host.requestPermission]. */
    fun onPermissionResult(permission: String, granted: Boolean) {
        if (permission == Manifest.permission.RECORD_AUDIO) {
            onRecordAudioResult(granted)
            return
        }
        val app = AnkiApp.entries.firstOrNull { it.permission == permission } ?: return
        // Allowing an app's access settles it as the user's app, also when
        // the page is gone by now: until then it was only the default.
        if (granted) prefs.saveAnkiApp(app)
        if (!alive) return
        if (granted) {
            refresh()
            if (!prefs.recordGameAudio) offerRecording()
        } else {
            Toast.makeText(ctx, R.string.anki_permission_denied, Toast.LENGTH_LONG).show()
        }
    }

    /** The offer an approval ends with while recording is off: what Record
     *  game audio does, and a button that is a tap on this page's own
     *  switch, so it turns recording on, or asks for the microphone first,
     *  exactly as the switch does, and the switch shows it. Shown over the
     *  ready page [refresh] has just drawn, which has that switch's row.
     *  Leaving the alert any other way changes nothing. */
    private fun offerRecording() {
        host.present(
            OverlayAlert.Builder(ctx)
                .setTitle(ctx.getString(R.string.anki_audio_offer_title))
                .setMessage(ctx.getString(R.string.anki_audio_offer_message))
                .addButton(
                    ctx.getString(R.string.record_audio_action),
                    ctx.themeColor(R.attr.ptAccent),
                    ctx.themeColor(R.attr.ptAccentOn),
                    R.drawable.ic_record_circle,
                    iconWithLabel = true,
                ) { gameAudioSwitch.isChecked = true }
                .addCancelButton(ctx.getString(R.string.btn_cancel)),
        )
    }

    private fun render() {
        if (!alive) return
        val anki = AnkiManager(ctx)
        val readiness = anki.readiness()
        val ready = readiness == AnkiReadiness.READY

        appValue.text = anki.app.label
        for (v in readyViews) v.isVisible = ready
        val hasMapping = ready && prefs.ankiModelId != -1L &&
            prefs.ankiModelId != AnkiListeningCard.MODEL_ID
        mappingRow.isVisible = hasMapping
        mappingDivider.isVisible = hasMapping
        dictionarySection?.visibility = if (ready) View.VISIBLE else View.GONE
        profileSection?.visibility = if (ready) View.VISIBLE else View.GONE
        if (ready && !dictionariesLoaded) loadDictionaryEntries()
        if (ready) renderDeckProfiles()
        if (prefs.recordGameAudio) recordingSeenOn = true
        val audioShown = ready || recordingSeenOn
        audioRow.isVisible = audioShown
        audioDivider.isVisible = audioShown
        if (ready) {
            val route = AnkiDeckRouter.resolve(prefs)
            val resolvedDeck = AnkiDeckRouter.displayDeckName(prefs, route)
            deckValue.text = when {
                resolvedDeck.isEmpty() -> ctx.getString(R.string.anki_deck_not_selected_subtitle)
                route.profileName != null -> "${route.deckName} · ${route.profileName}"
                else -> resolvedDeck
            }
            cardTypeValue.text = prefs.ankiModelName
                .ifBlank { ctx.getString(R.string.anki_card_type_row_empty) }
        }

        actionButton.isVisible = !ready
        notReadyHint.isVisible = !ready
        when (readiness) {
            AnkiReadiness.NOT_INSTALLED -> {
                actionButton.label = ctx.getString(R.string.anki_download_button, anki.app.label)
                notReadyHint.text = ctx.getString(R.string.anki_not_ready_hint_not_installed, anki.app.label)
            }
            AnkiReadiness.NEEDS_PERMISSION -> {
                actionButton.label = ctx.getString(R.string.anki_allow_access_button)
                notReadyHint.text = ctx.getString(R.string.anki_not_ready_hint_permission, anki.app.label)
            }
            AnkiReadiness.READY -> notReadyHint.text = ""
        }
    }

    /** The accent button's tap. The state is asked again here: the button
     *  may have been drawn before an install finished. */
    private fun act() {
        val anki = AnkiManager(ctx)
        when (anki.readiness()) {
            AnkiReadiness.NOT_INSTALLED -> host.openLink(anki.app.downloadUrl)
            AnkiReadiness.NEEDS_PERMISSION -> host.requestPermission(anki.app.permission)
            AnkiReadiness.READY -> refresh()
        }
    }

    private fun pickApp() {
        host.present(
            AnkiAppPicker.populate(OverlayAlert.Builder(ctx), ctx, chosen = prefs.ankiApp) { picked ->
                prefs.saveAnkiApp(picked)
                refresh()
            },
        )
    }

    /** The mapping page for the saved card type, after asking the app that
     *  the type is still there and has fields to map. */
    private fun editFieldMapping() {
        val pickedId = prefs.ankiModelId
        // The row is hidden for both Huabi Lens presets (Default and
        // Listening); neither is a stored AnkiDroid model to map.
        if (pickedId == -1L || pickedId == AnkiListeningCard.MODEL_ID) return
        scope.launch {
            val anki = AnkiManager(ctx)
            val models = withContext(Dispatchers.IO) { anki.getModels() }
            // Another app chosen while the app answered: its row shows that
            // app's card type now, and these are not its card types.
            if (!alive || prefs.ankiApp != anki.app) return@launch
            if (models.isEmpty()) {
                // Transient query / permission failure — a working Anki app
                // always has built-in Basic + Cloze. Don't reset prefs.
                Toast.makeText(ctx, R.string.anki_models_unavailable, Toast.LENGTH_LONG).show()
                return@launch
            }
            val picked = models.firstOrNull { it.id == pickedId }
            if (picked == null) {
                // Model genuinely disappeared — fall back to default.
                prefs.ankiModelId = -1L
                prefs.ankiModelName = ""
                Toast.makeText(ctx, R.string.anki_card_type_stale_fallback, Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (AnkiCardTypeMapper.isBasicShape(picked.fieldNames)) {
                // Basic-shape templates bypass mapping (Front/Back derived
                // from the send mode); explain instead of opening the page.
                Toast.makeText(ctx, R.string.anki_card_type_basic_no_mapping, Toast.LENGTH_LONG).show()
                return@launch
            }
            host.openFieldMapping(picked)
        }
    }

    // ── Deck profiles ────────────────────────────────────────────────────

    /** Rebuilds the profiles card: Automatic, each saved profile, Add. */
    private fun renderDeckProfiles() {
        val card = profileCard ?: return
        card.removeAllViews()
        val inflater = LayoutInflater.from(ctx)
        val active = AnkiDeckRouter.activeProfileId(prefs)
        val profiles = AnkiDeckRouter.profiles(prefs)
        val autoRoute = AnkiDeckRouter.resolve(prefs, foregroundPackage = null)
        val autoDeck = autoRoute.deckName.ifBlank { ctx.getString(R.string.anki_deck_row_empty) }
        val rows = ArrayList<ProfileRow>()
        rows += ProfileRow(
            title = ctx.getString(R.string.anki_deck_profiles_automatic),
            subtitle = ctx.getString(R.string.anki_deck_label_format, autoDeck),
            selected = active.isEmpty(),
            profileId = null,
            onClick = {
                AnkiDeckRouter.setActiveProfile(prefs, "")
                render()
            },
        )
        for (p in profiles) {
            rows += ProfileRow(
                title = p.name,
                subtitle = AnkiDeckRouter.summary(p),
                selected = active == p.id,
                profileId = p.id,
                onClick = {
                    AnkiDeckRouter.setActiveProfile(prefs, p.id)
                    render()
                },
            )
        }
        rows.forEachIndexed { idx, row ->
            if (idx > 0) card.addView(inflater.inflate(R.layout.settings_row_divider, card, false))
            val view = inflater.inflate(R.layout.anki_card_type_picker_row, card, false)
            view.findViewById<TextView>(R.id.tvRowTitle).text = row.title
            val sub = view.findViewById<TextView>(R.id.tvRowSubtitle)
            if (row.subtitle.isNullOrBlank()) sub.visibility = View.GONE else sub.text = row.subtitle
            val check = view.findViewById<ImageView>(R.id.ivSelectedCheck)
            check.visibility = if (row.selected) View.VISIBLE else View.GONE
            if (row.selected) {
                check.imageTintList = ColorStateList.valueOf(ctx.themeColor(R.attr.ptAccent))
            }
            view.setOnClickListener { row.onClick() }
            row.profileId?.let { id ->
                view.setOnLongClickListener {
                    openProfileEditor(id)
                    true
                }
            }
            card.addView(view)
        }
        if (profiles.isNotEmpty()) {
            card.addView(inflater.inflate(R.layout.settings_row_divider, card, false))
        } else {
            card.addView(TextView(ctx).apply {
                text = ctx.getString(R.string.anki_deck_profiles_empty)
                setTextColor(ctx.themeColor(R.attr.ptTextMuted))
                textSize = 12f
                setPadding(
                    (16 * resources.displayMetrics.density).toInt(),
                    (10 * resources.displayMetrics.density).toInt(),
                    (16 * resources.displayMetrics.density).toInt(),
                    (6 * resources.displayMetrics.density).toInt(),
                )
            })
        }
        val add = inflater.inflate(R.layout.anki_card_type_picker_row, card, false)
        add.findViewById<TextView>(R.id.tvRowTitle).text = ctx.getString(R.string.anki_deck_profiles_add)
        add.findViewById<TextView>(R.id.tvRowSubtitle).visibility = View.GONE
        add.findViewById<ImageView>(R.id.ivSelectedCheck).visibility = View.GONE
        add.setOnClickListener { openProfileEditor(null) }
        card.addView(add)
    }

    private fun openProfileEditor(profileId: String?) {
        if (host.openDeckProfileEditor(profileId)) return
        host.present(
            OverlayAlert.Builder(ctx)
                .setTitle(ctx.getString(R.string.anki_deck_profiles_section_title))
                .setMessage(ctx.getString(R.string.anki_deck_profiles_workspace_hint))
                .addCancelButton(ctx.getString(R.string.btn_cancel)),
        )
    }

    /** The export row's tap: opens the export screen, or explains where it
     *  lives on a host that cannot start an Activity (the workspace page). */
    private fun openDeckExport() {
        if (host.openDeckExport()) return
        host.present(
            OverlayAlert.Builder(ctx)
                .setTitle(ctx.getString(R.string.anki_export_row_label))
                .setMessage(ctx.getString(R.string.anki_export_workspace_hint))
                .addCancelButton(ctx.getString(R.string.btn_cancel)),
        )
    }

    // ── Dictionaries on cards ────────────────────────────────────────────

    /**
     * Loads the built-in dictionary plus every imported TERMS dictionary for
     * the current source language, then draws the toggle rows. The preference
     * stores EXCLUDED keys, so an empty preference (the default) includes
     * every dictionary, including ones imported later.
     */
    private fun loadDictionaryEntries() {
        dictionariesLoaded = true
        scope.launch {
            val appCtx = ctx.applicationContext
            val titles = try {
                withContext(Dispatchers.IO) {
                    val lang = Prefs(appCtx).sourceLangId.yomitanConsumingLang()
                    YomitanDataStore.termDictionaryTitles(appCtx, lang)
                }
            } catch (_: Exception) {
                emptyMap()
            }
            if (!alive) return@launch
            dictionaryEntries.clear()
            dictionaryEntries += AnkiDictionarySelection.BUILT_IN_KEY to
                ctx.getString(R.string.anki_dictionaries_builtin_label)
            for ((id, title) in titles) {
                if (id.isBlank()) continue
                dictionaryEntries += AnkiDictionarySelection.keyFor(true, id) to
                    title.ifBlank { id }
            }
            renderDictionaryRows()
        }
    }

    /** Rebuilds the dictionary toggle rows from [dictionaryEntries]. */
    private fun renderDictionaryRows() {
        val card = dictionaryCard ?: return
        card.removeAllViews()
        val inflater = LayoutInflater.from(ctx)
        val excluded = AnkiDictionarySelection.parse(prefs.ankiDictExcluded)
        dictionaryEntries.forEachIndexed { idx, (key, label) ->
            if (idx > 0) card.addView(inflater.inflate(R.layout.settings_row_divider, card, false))
            val row = inflater.inflate(R.layout.anki_card_type_picker_row, card, false)
            row.findViewById<TextView>(R.id.tvRowTitle).text = label
            row.findViewById<TextView>(R.id.tvRowSubtitle).visibility = View.GONE
            val check = row.findViewById<ImageView>(R.id.ivSelectedCheck)
            val included = AnkiDictionarySelection.allows(excluded, key)
            check.visibility = if (included) View.VISIBLE else View.GONE
            if (included) {
                check.imageTintList = ColorStateList.valueOf(ctx.themeColor(R.attr.ptAccent))
            }
            row.setOnClickListener {
                val current = AnkiDictionarySelection.parse(prefs.ankiDictExcluded)
                prefs.ankiDictExcluded = AnkiDictionarySelection.encode(
                    AnkiDictionarySelection.toggle(current, key),
                )
                renderDictionaryRows()
            }
            card.addView(row)
        }
    }

    // ── Audio ────────────────────────────────────────────────────────────

    /** Opt-in game-audio recording for sentence cards: the card's switch
     *  row, not yet added. */
    private fun buildAudioRow(inflater: LayoutInflater, card: ViewGroup): View {
        val row = inflater.inflate(R.layout.settings_row_switch, card, false)
        row.findViewById<TextView>(R.id.tvRowTitle).text =
            ctx.getString(R.string.anki_game_audio_row_title)
        row.findViewById<TextView>(R.id.tvRowSubtitle).apply {
            text = ctx.getString(R.string.anki_game_audio_row_subtitle)
            isVisible = true
        }
        gameAudioSwitch = row.findViewById(R.id.switchRowToggle)
        gameAudioSwitch.isChecked = prefs.recordGameAudio
        gameAudioSwitch.setOnCheckedChangeListener { _, checked ->
            if (settingAudioSwitch) return@setOnCheckedChangeListener
            if (!checked) {
                CaptureService.setRecordGameAudio(ctx, false)
            } else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED
            ) {
                CaptureService.setRecordGameAudio(ctx, true)
            } else {
                // The pref is written by the answer, not here: a refusal
                // leaves it off.
                host.requestPermission(Manifest.permission.RECORD_AUDIO)
            }
        }
        row.setOnClickListener { gameAudioSwitch.toggle() }
        return row
    }

    private fun onRecordAudioResult(granted: Boolean) {
        if (granted) CaptureService.setRecordGameAudio(ctx, true)
        if (!alive) return
        // The switch on show may not be the one that asked (the page was
        // rebuilt under the prompt): put it where the answer leaves the
        // pref, without it asking again.
        settingAudioSwitch = true
        gameAudioSwitch.isChecked = granted
        settingAudioSwitch = false
        if (!granted) {
            Toast.makeText(ctx, R.string.anki_game_audio_permission_denied, Toast.LENGTH_LONG).show()
        }
    }

    // ── Rows ─────────────────────────────────────────────────────────────

    /** A `settings_row_value` titled [titleRes], not yet added. */
    private fun valueRow(inflater: LayoutInflater, card: ViewGroup, titleRes: Int): View {
        val row = inflater.inflate(R.layout.settings_row_value, card, false)
        row.findViewById<TextView>(R.id.tvRowTitle).text = ctx.getString(titleRes)
        row.findViewById<TextView>(R.id.tvRowValue).text = ""
        // The chevron's app:tint is AppCompat-only: tint in code for both hosts.
        row.findViewById<ImageView>(R.id.ivRowChevron).imageTintList =
            ColorStateList.valueOf(ctx.themeColor(R.attr.ptTextMuted))
        return row
    }

    /** An inset row divider, added to [card]. */
    private fun divider(inflater: LayoutInflater, card: ViewGroup): View =
        inflater.inflate(R.layout.settings_row_divider, card, false).also { card.addView(it) }
}
