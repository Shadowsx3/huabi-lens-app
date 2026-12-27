package com.huabi.lens.ui

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.huabi.lens.AnkiManager
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.anki.AnkiDeckProfiles
import com.huabi.lens.anki.DeckProfile
import com.huabi.lens.applyAccentOverlay
import com.huabi.lens.applyDialogEdgeToEdge
import com.huabi.lens.fullScreenDialogTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Add/edit dialog for one deck-routing profile ([DeckProfile]): name,
 * deck, foreground app package filter, optional language-pair fallback,
 * tags and optional card-type override. Built programmatically (no new
 * layout resources). Shown from [AnkiSettingsActivity] through
 * [AnkiSettingsContent.Host.openDeckProfileEditor]; the workspace host
 * receives the same method when wired (see docs/ANKI_CARD_TOOLS_AUDIT.md).
 *
 * Saving upserts the profile, makes it the active profile (quick switch) and
 * fires [onSaved]. Deleting removes it and clears the active id if it was
 * active.
 */
class AnkiDeckProfileDialog : DialogFragment() {

    var onSaved: (() -> Unit)? = null

    private var profileId: String? = null
    private var column: LinearLayout? = null
    private var insetTop = 0
    private var insetBottom = 0

    /** In-progress form values. Kept on the fragment and mirrored into the
     *  saved-state bundle so rotation or process recreation does not wipe
     *  what the user typed before the async deck/model load finishes. */
    private data class Draft(
        val name: String,
        val packages: String,
        val language: String,
        val tags: String,
        val deckId: Long?,
        val deckName: String,
        val modelId: Long?,
        val modelName: String,
    )

    private var draft: Draft? = null
    private var nameField: EditText? = null
    private var packagesField: EditText? = null
    private var languageField: EditText? = null
    private var tagsField: EditText? = null
    private var deckSpinnerRef: Spinner? = null
    private var modelSpinnerRef: Spinner? = null
    private var deckChoicesRef: List<DeckChoice> = emptyList()
    private var modelChoicesRef: List<ModelChoice> = emptyList()

    private data class DeckChoice(val id: Long, val name: String)
    private data class ModelChoice(val id: Long?, val label: String)

    override fun getTheme(): Int = fullScreenDialogTheme(requireContext())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        profileId = arguments?.getString(ARG_PROFILE_ID)?.takeIf { it.isNotBlank() }
        draft = savedInstanceState?.getBundle(STATE_DRAFT)?.let { b ->
            Draft(
                name = b.getString(STATE_NAME, ""),
                packages = b.getString(STATE_PACKAGES, ""),
                language = b.getString(STATE_LANGUAGE, ""),
                tags = b.getString(STATE_TAGS, ""),
                deckId = if (b.containsKey(STATE_DECK_ID)) b.getLong(STATE_DECK_ID) else null,
                deckName = b.getString(STATE_DECK_NAME, ""),
                modelId = if (b.containsKey(STATE_MODEL_ID)) b.getLong(STATE_MODEL_ID) else null,
                modelName = b.getString(STATE_MODEL_NAME, ""),
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        syncDraftFromViews()
        super.onSaveInstanceState(outState)
        draft?.let { d ->
            outState.putBundle(STATE_DRAFT, Bundle().apply {
                putString(STATE_NAME, d.name)
                putString(STATE_PACKAGES, d.packages)
                putString(STATE_LANGUAGE, d.language)
                putString(STATE_TAGS, d.tags)
                d.deckId?.let { putLong(STATE_DECK_ID, it) }
                putString(STATE_DECK_NAME, d.deckName)
                d.modelId?.let { putLong(STATE_MODEL_ID, it) }
                putString(STATE_MODEL_NAME, d.modelName)
            })
        }
    }

    private fun syncDraftFromViews() {
        val name = nameField ?: return
        val packages = packagesField ?: return
        val language = languageField ?: return
        val tags = tagsField ?: return
        val deck = deckSpinnerRef?.let { sp -> deckChoicesRef.getOrNull(sp.selectedItemPosition) }
        val model = modelSpinnerRef?.let { sp -> modelChoicesRef.getOrNull(sp.selectedItemPosition) }
        draft = Draft(
            name = name.text.toString(),
            packages = packages.text.toString(),
            language = language.text.toString(),
            tags = tags.text.toString(),
            deckId = deck?.id,
            deckName = deck?.name.orEmpty(),
            modelId = model?.id,
            modelName = model?.label.orEmpty(),
        )
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): android.app.Dialog {
        val dialog = super.onCreateDialog(savedInstanceState)
        applyAccentOverlay(dialog.context.theme, requireContext())
        return dialog
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?,
    ): View {
        val ctx = requireContext()
        val scroll = ScrollView(ctx)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        column = col
        scroll.addView(col)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            insetTop = bars.top
            insetBottom = bars.bottom
            applyColumnPadding()
            insets
        }
        return scroll
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setWindowAnimations(R.style.AnimSlideRight)
            applyDialogEdgeToEdge(this, requireContext())
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val appCtx = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val anki = AnkiManager(appCtx)
            val (decks, models) = withContext(Dispatchers.IO) {
                anki.getDecks() to anki.getModels()
            }
            if (!isAdded) return@launch
            buildForm(decks, models)
        }
    }

    override fun onDestroyView() {
        column = null
        nameField = null
        packagesField = null
        languageField = null
        tagsField = null
        deckSpinnerRef = null
        modelSpinnerRef = null
        super.onDestroyView()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun applyColumnPadding() {
        column?.setPadding(dp(20), insetTop + dp(16), dp(20), insetBottom + dp(28))
    }

    private fun buildForm(decks: Map<Long, String>, models: List<AnkiManager.ModelInfo>) {
        val ctx = context ?: return
        val col = column ?: return
        col.removeAllViews()
        applyColumnPadding()

        val prefs = Prefs(ctx)
        val existing = profileId?.let { id -> AnkiDeckRouter.profiles(prefs).firstOrNull { it.id == id } }
        val editing = existing != null
        val saved = draft

        col.addView(TextView(ctx).apply {
            text = ctx.getString(
                if (editing) R.string.anki_deck_profiles_edit_title
                else R.string.anki_deck_profiles_add,
            )
            textSize = 20f
            setPadding(0, 0, 0, dp(12))
        })

        fun addField(hint: String, value: String, numeric: Boolean = false): EditText {
            val et = EditText(ctx).apply {
                this.hint = hint
                setText(value)
                setSingleLine(true)
                inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
            }
            col.addView(et, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) })
            return et
        }

        fun addLabel(textRes: Int) {
            col.addView(TextView(ctx).apply {
                text = ctx.getString(textRes)
                textSize = 13f
                setPadding(0, dp(14), 0, dp(2))
            })
        }

        val nameEt = addField(
            ctx.getString(R.string.anki_deck_profile_name_hint),
            saved?.name ?: existing?.name.orEmpty(),
        )
        val packagesEt = addField(
            ctx.getString(R.string.anki_deck_profile_packages_hint),
            saved?.packages ?: existing?.foregroundPackages?.joinToString(", ").orEmpty(),
        )
        packagesEt.apply {
            isSingleLine = false
            maxLines = 3
            setHorizontallyScrolling(false)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val languageEt = addField(
            ctx.getString(R.string.anki_deck_profile_language_hint),
            saved?.language ?: existing?.languagePair.orEmpty(),
        )
        val tagsEt = addField(
            ctx.getString(R.string.anki_deck_profile_tags_hint),
            saved?.tags ?: existing?.tags?.joinToString(", ").orEmpty(),
        )
        nameField = nameEt
        packagesField = packagesEt
        languageField = languageEt
        tagsField = tagsEt

        addLabel(R.string.anki_deck_profile_deck_label)
        val deckChoices = ArrayList<DeckChoice>()
        for ((id, name) in decks) deckChoices += DeckChoice(id, name)
        val selectedDeckId = if (saved != null) saved.deckId else existing?.deckId
        val selectedDeckName = if (saved != null) saved.deckName else existing?.deckName.orEmpty()
        if (selectedDeckId != null && deckChoices.none { it.id == selectedDeckId }) {
            deckChoices.add(
                0,
                DeckChoice(
                    selectedDeckId,
                    selectedDeckName.ifBlank { existing?.deckName.orEmpty() },
                ),
            )
        }
        val deckSpinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(
                ctx, android.R.layout.simple_spinner_item, deckChoices.map { it.name },
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        }
        if (selectedDeckId != null) {
            val idx = deckChoices.indexOfFirst { it.id == selectedDeckId }
            if (idx >= 0) deckSpinner.setSelection(idx)
        }
        deckSpinnerRef = deckSpinner
        deckChoicesRef = deckChoices
        col.addView(deckSpinner)

        addLabel(R.string.anki_deck_profile_card_type_label)
        val modelChoices = ArrayList<ModelChoice>()
        modelChoices += ModelChoice(null, ctx.getString(R.string.anki_deck_profile_use_current))
        modelChoices += ModelChoice(-1L, ctx.getString(R.string.anki_card_type_row_empty))
        modelChoices += ModelChoice(AnkiListeningCard.MODEL_ID, ctx.getString(R.string.anki_preset_listening_title))
        for (m in models) modelChoices += ModelChoice(m.id, m.name)
        val selectedModelId = if (saved != null) saved.modelId else existing?.modelId
        val selectedModelLabel = if (saved != null) {
            saved.modelName.ifBlank {
                if (existing?.modelId == saved.modelId) existing?.modelName.orEmpty() else ""
            }
        } else {
            existing?.modelName.orEmpty()
        }
        if (selectedModelId != null && modelChoices.none { it.id == selectedModelId }) {
            modelChoices += ModelChoice(selectedModelId, selectedModelLabel.ifBlank { "#$selectedModelId" })
        }
        val modelSpinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(
                ctx, android.R.layout.simple_spinner_item, modelChoices.map { it.label },
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        }
        val modelIdx = modelChoices.indexOfFirst { it.id == selectedModelId }
        if (modelIdx >= 0) modelSpinner.setSelection(modelIdx)
        modelSpinnerRef = modelSpinner
        modelChoicesRef = modelChoices
        col.addView(modelSpinner)

        val save = PtAccentButton(ctx, minHeightDp = 50).apply {
            label = ctx.getString(R.string.anki_field_mapping_save)
            setOnClickListener {
                val name = nameEt.text.toString().trim()
                val deck = deckChoices.getOrNull(deckSpinner.selectedItemPosition)
                if (name.isEmpty() || deck == null || deck.id < 0L) {
                    Toast.makeText(ctx, R.string.anki_deck_profile_invalid, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val model = modelChoices.getOrNull(modelSpinner.selectedItemPosition)
                val all = AnkiDeckRouter.profiles(prefs)
                val profile = DeckProfile(
                    id = existing?.id ?: AnkiDeckProfiles.nextId(all),
                    name = name,
                    deckId = deck.id,
                    deckName = deck.name,
                    foregroundPackages = AnkiDeckProfiles.parsePackages(packagesEt.text.toString()),
                    languagePair = AnkiDeckProfiles.normalizeLanguagePair(languageEt.text.toString()),
                    tags = AnkiDeckProfiles.parseTags(tagsEt.text.toString()),
                    modelId = model?.id,
                    modelName = if (model?.id == null) "" else model.label,
                    priority = existing?.priority ?: 0,
                )
                AnkiDeckRouter.upsertProfile(prefs, profile)
                AnkiDeckRouter.setActiveProfile(prefs, profile.id)
                onSaved?.invoke()
                dismiss()
            }
        }
        col.addView(save, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(20) })

        val cancel = Button(ctx).apply {
            text = ctx.getString(R.string.btn_cancel)
            setOnClickListener { dismiss() }
        }
        col.addView(cancel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(6) })

        if (existing != null) {
            val delete = Button(ctx).apply {
                text = ctx.getString(R.string.anki_deck_profile_delete)
                setTextColor(ContextCompat.getColor(ctx, android.R.color.holo_red_dark))
                // Destructive and not undoable: the first tap arms the
                // button and spells out the consequence; a second tap deletes.
                var armed = false
                setOnClickListener {
                    if (!armed) {
                        armed = true
                        text = ctx.getString(R.string.anki_deck_profile_delete_confirm)
                        setTextColor(android.graphics.Color.RED)
                        postDelayed({
                            if (isAdded && armed) {
                                armed = false
                                text = ctx.getString(R.string.anki_deck_profile_delete)
                                setTextColor(ContextCompat.getColor(ctx, android.R.color.holo_red_dark))
                            }
                        }, 4000L)
                    } else {
                        armed = false
                        isEnabled = false
                        text = ctx.getString(R.string.anki_deck_profile_deleting)
                        AnkiDeckRouter.deleteProfile(prefs, existing.id)
                        onSaved?.invoke()
                        dismiss()
                    }
                }
            }
            col.addView(delete, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) })
        }
    }

    companion object {
        const val TAG = "AnkiDeckProfileDialog"
        private const val ARG_PROFILE_ID = "profile_id"
        private const val STATE_DRAFT = "draft"
        private const val STATE_NAME = "name"
        private const val STATE_PACKAGES = "packages"
        private const val STATE_LANGUAGE = "language"
        private const val STATE_TAGS = "tags"
        private const val STATE_DECK_ID = "deck_id"
        private const val STATE_DECK_NAME = "deck_name"
        private const val STATE_MODEL_ID = "model_id"
        private const val STATE_MODEL_NAME = "model_name"

        fun newInstance(profileId: String?): AnkiDeckProfileDialog =
            AnkiDeckProfileDialog().apply {
                arguments = Bundle().apply {
                    if (!profileId.isNullOrBlank()) putString(ARG_PROFILE_ID, profileId)
                }
            }
    }
}
