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

    private data class DeckChoice(val id: Long, val name: String)
    private data class ModelChoice(val id: Long?, val label: String)

    override fun getTheme(): Int = fullScreenDialogTheme(requireContext())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        profileId = arguments?.getString(ARG_PROFILE_ID)?.takeIf { it.isNotBlank() }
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
            existing?.name.orEmpty(),
        )
        val packagesEt = addField(
            ctx.getString(R.string.anki_deck_profile_packages_hint),
            existing?.foregroundPackages?.joinToString(", ").orEmpty(),
        )
        packagesEt.apply {
            isSingleLine = false
            maxLines = 3
            setHorizontallyScrolling(false)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val languageEt = addField(
            ctx.getString(R.string.anki_deck_profile_language_hint),
            existing?.languagePair.orEmpty(),
        )
        val tagsEt = addField(
            ctx.getString(R.string.anki_deck_profile_tags_hint),
            existing?.tags?.joinToString(", ").orEmpty(),
        )

        addLabel(R.string.anki_deck_profile_deck_label)
        val deckChoices = ArrayList<DeckChoice>()
        for ((id, name) in decks) deckChoices += DeckChoice(id, name)
        if (existing != null && deckChoices.none { it.id == existing.deckId }) {
            deckChoices.add(0, DeckChoice(existing.deckId, existing.deckName))
        }
        val deckSpinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(
                ctx, android.R.layout.simple_spinner_item, deckChoices.map { it.name },
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        }
        existing?.let { ex ->
            val idx = deckChoices.indexOfFirst { it.id == ex.deckId }
            if (idx >= 0) deckSpinner.setSelection(idx)
        }
        col.addView(deckSpinner)

        addLabel(R.string.anki_deck_profile_card_type_label)
        val modelChoices = ArrayList<ModelChoice>()
        modelChoices += ModelChoice(null, ctx.getString(R.string.anki_deck_profile_use_current))
        modelChoices += ModelChoice(-1L, ctx.getString(R.string.anki_card_type_row_empty))
        modelChoices += ModelChoice(AnkiListeningCard.MODEL_ID, ctx.getString(R.string.anki_preset_listening_title))
        for (m in models) modelChoices += ModelChoice(m.id, m.name)
        existing?.modelId?.let { id ->
            if (modelChoices.none { it.id == id }) {
                modelChoices += ModelChoice(id, existing.modelName.ifBlank { "#$id" })
            }
        }
        val modelSpinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(
                ctx, android.R.layout.simple_spinner_item, modelChoices.map { it.label },
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        }
        existing?.let { ex ->
            val idx = modelChoices.indexOfFirst { it.id == ex.modelId }
            if (idx >= 0) modelSpinner.setSelection(idx)
        }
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

        fun newInstance(profileId: String?): AnkiDeckProfileDialog =
            AnkiDeckProfileDialog().apply {
                arguments = Bundle().apply {
                    if (!profileId.isNullOrBlank()) putString(ARG_PROFILE_ID, profileId)
                }
            }
    }
}
