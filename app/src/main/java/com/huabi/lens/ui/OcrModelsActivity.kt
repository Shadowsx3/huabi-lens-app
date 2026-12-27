package com.huabi.lens.ui

import android.os.Bundle
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.huabi.lens.CaptureService
import com.huabi.lens.OcrQualityProfile
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.OcrBackend
import com.huabi.lens.language.Recommendation
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ocr.OcrProfile
import com.huabi.lens.ocr.OcrProfileApplier
import com.huabi.lens.ocr.OcrProfileBackends
import com.huabi.lens.ocr.OcrProfileStore
import com.huabi.lens.ocr.OcrProfileTemplate
import com.huabi.lens.ocr.OcrUsageContext
import com.huabi.lens.ocr.registry.OcrModelManager
import com.huabi.lens.ocr.registry.OcrPackModelHelper
import com.huabi.lens.ocr.registry.ocrLabel
import com.huabi.lens.ocr.registry.selectionToken
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroAlertDialog
import com.huabi.lens.ui.retro.RetroDialogWindow
import com.huabi.lens.ui.retro.RetroInputField
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroSupportLabel
import com.huabi.lens.ui.retro.RetroSupportNote
import com.huabi.lens.ui.retro.RetroSupportScaffold
import com.huabi.lens.ui.retro.RetroSupportWindow
import com.huabi.lens.ui.retro.onFillInk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One reader model row in the catalog. */
data class OcrModelItem(
    val backend: OcrBackend,
    val token: String,
    val label: String,
    val description: String,
    val meta: String,
    val selected: Boolean,
    val recommended: Boolean,
    val downloaded: Boolean,
    val busy: Boolean = false,
)

/** One starter profile row. */
data class OcrTemplateItem(
    val template: OcrProfileTemplate,
    val title: String,
    val description: String,
    val summary: String,
)

/** One saved user profile row. */
data class OcrProfileItem(
    val profile: OcrProfile,
    val summary: String,
    val active: Boolean,
)

data class OcrModelsUi(
    val loaded: Boolean = false,
    val language: SourceLangId = SourceLangId.JA,
    val languageName: String = "",
    val standardLabel: String = "",
    val clarityLabel: String = "",
    val activeProfileName: String? = null,
    val models: List<OcrModelItem> = emptyList(),
    val templates: List<OcrTemplateItem> = emptyList(),
    val profiles: List<OcrProfileItem> = emptyList(),
    val tokens: List<String> = emptyList(),
    val tokenLabels: Map<String, String> = emptyMap(),
    val standardToken: String? = null,
    /** Ranked "Recommended for you" OCR readers from ModelAdvisor. */
    val advisor: List<Recommendation> = emptyList(),
)

data class OcrBusyState(val title: String, val detail: String? = null, val progress: Float? = null)

data class OcrEditorState(
    val id: String,
    val name: String,
    val language: SourceLangId,
    val standardToken: String?,
    val contextTokens: Map<String, String>,
    val clarityKey: String,
    val createdAtMs: Long = 0L,
    val error: String? = null,
)

/**
 * Retro OCR model catalog and profile manager. Shows every reader available
 * for the current source language (built-in or downloadable, with plain
 * descriptions and size/status), one-tap starter profiles for common
 * situations (game dialogue, manga vertical text, fast menus, inverted or
 * soft text), and user-created profiles that save a main reader, per-use
 * readers and clarity together. Applying a profile downloads any missing
 * model first, then writes the standard reader, per-use overrides, clarity
 * and live overlay refresh atomically.
 */
class OcrModelsActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    private lateinit var prefs: Prefs
    private var ui by mutableStateOf(OcrModelsUi())
    private var busy by mutableStateOf<OcrBusyState?>(null)
    private var busyJob: Job? = null
    private var errorMessage by mutableStateOf<String?>(null)
    private var editor by mutableStateOf<OcrEditorState?>(null)
    private var pendingDelete by mutableStateOf<OcrProfile?>(null)

    override fun onContentCreated(savedInstanceState: Bundle?) {
        prefs = Prefs(this)
        refresh()
        restoreTransientState(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        editor?.let { ed ->
            outState.putBoolean(KEY_EDITOR_OPEN, true)
            outState.putString(KEY_EDITOR_ID, ed.id)
            outState.putString(KEY_EDITOR_NAME, ed.name)
            outState.putString(KEY_EDITOR_LANG, ed.language.code)
            outState.putString(KEY_EDITOR_STANDARD, ed.standardToken)
            outState.putString(KEY_EDITOR_CLARITY, ed.clarityKey)
            outState.putString(KEY_EDITOR_ERROR, ed.error)
            outState.putLong(KEY_EDITOR_CREATED, ed.createdAtMs)
            outState.putStringArrayList(KEY_EDITOR_CTX_KEYS, ArrayList(ed.contextTokens.keys))
            outState.putStringArrayList(KEY_EDITOR_CTX_VALUES, ArrayList(ed.contextTokens.values))
        }
        pendingDelete?.let { outState.putString(KEY_PENDING_DELETE, it.id) }
        errorMessage?.let { outState.putString(KEY_ERROR, it) }
    }

    /** An open editor, delete prompt or error notice survives rotation. */
    private fun restoreTransientState(savedInstanceState: Bundle?) {
        val saved = savedInstanceState ?: return
        errorMessage = saved.getString(KEY_ERROR)
        saved.getString(KEY_PENDING_DELETE)?.let { id ->
            pendingDelete = OcrProfileStore.from(this).profile(id)
        }
        if (saved.getBoolean(KEY_EDITOR_OPEN, false)) {
            val keys = saved.getStringArrayList(KEY_EDITOR_CTX_KEYS).orEmpty()
            val values = saved.getStringArrayList(KEY_EDITOR_CTX_VALUES).orEmpty()
            val contextTokens = LinkedHashMap<String, String>()
            keys.forEachIndexed { index, key ->
                values.getOrNull(index)?.let { contextTokens[key] = it }
            }
            editor = OcrEditorState(
                id = saved.getString(KEY_EDITOR_ID).orEmpty(),
                name = saved.getString(KEY_EDITOR_NAME).orEmpty(),
                language = saved.getString(KEY_EDITOR_LANG)
                    ?.let { SourceLangId.fromCode(it) } ?: prefs.sourceLangId,
                standardToken = saved.getString(KEY_EDITOR_STANDARD),
                contextTokens = contextTokens,
                clarityKey = saved.getString(KEY_EDITOR_CLARITY)
                    ?: OcrQualityProfile.STANDARD.key,
                createdAtMs = saved.getLong(KEY_EDITOR_CREATED, 0L),
                error = saved.getString(KEY_EDITOR_ERROR),
            )
        }
    }

    override fun onResume() {
        super.onResume()
        if (::prefs.isInitialized) refresh()
    }

    private fun refresh() {
        val ctx = applicationContext
        lifecycleScope.launch {
            val next = withContext(Dispatchers.IO) { buildUi(ctx) }
            ui = next
        }
    }

    private fun buildUi(ctx: android.content.Context): OcrModelsUi {
        val language = prefs.sourceLangId
        val available = OcrModelManager.availableBackends(ctx, language)
        val tokens = available.map { it.selectionToken }.distinct()
        val labels = tokens.associateWith { token ->
            available.firstOrNull { it.selectionToken == token }?.ocrLabel(ctx) ?: token
        }
        val selectedToken = OcrModelManager.standardBackend(ctx, language)?.selectionToken
        val defaultToken = available.firstOrNull()?.selectionToken
        val models = available.map { backend ->
            val token = backend.selectionToken
            val builtIn = backend.packKeys.isEmpty() || backend.packKeys.all { OcrPackModelHelper(it).isBundled }
            val downloaded = backend.packKeys.all { OcrPackModelHelper(it).isInstalled(ctx) }
            val sizeBytes = backend.packKeys.sumOf { OcrPackModelHelper(it).expectedSize(ctx) }
            val meta = buildList {
                if (builtIn) add(ctx.getString(R.string.ocr_catalog_builtin))
                else add(Formatter.formatShortFileSize(ctx, sizeBytes))
                if (!builtIn && downloaded) add(ctx.getString(R.string.ocr_catalog_installed))
            }.joinToString(" · ")
            OcrModelItem(
                backend = backend,
                token = token,
                label = backend.ocrLabel(ctx),
                description = ctx.getString(backendDescriptionRes(backend)),
                meta = meta,
                selected = token == selectedToken,
                recommended = token == defaultToken,
                downloaded = downloaded,
            )
        }
        val standardLabel = available.firstOrNull { it.selectionToken == selectedToken }?.ocrLabel(ctx)
            ?: models.firstOrNull()?.label
            ?: ctx.getString(R.string.ocr_catalog_no_token)
        val store = OcrProfileStore.from(ctx)
        val savedProfiles = store.profilesFor(language)
        val activeProfile = store.activeId(language)?.let { id -> savedProfiles.firstOrNull { it.id == id } }
        val templates = OcrProfileTemplate.entries.mapNotNull { template ->
            val p = OcrProfileBackends.templateProfile(ctx, template, language) ?: return@mapNotNull null
            OcrTemplateItem(
                template = template,
                title = ctx.getString(template.titleRes),
                description = ctx.getString(template.descriptionRes),
                summary = profileSummary(ctx, p, labels, available),
            )
        }
        val profileItems = savedProfiles
            .sortedWith(compareByDescending<OcrProfile> { it.id == activeProfile?.id }.thenByDescending { it.updatedAtMs })
            .map { p ->
                OcrProfileItem(
                    profile = p,
                    summary = profileSummary(ctx, p, labels, available),
                    active = p.id == activeProfile?.id,
                )
            }
        val advisor = runCatching {
            com.huabi.lens.language.ModelAdvisor
                .recommend(collectAdvisorInput(ctx, prefs))
                .ocr
        }.getOrDefault(emptyList())
        return OcrModelsUi(
            loaded = true,
            language = language,
            languageName = language.displayName(),
            standardLabel = standardLabel,
            clarityLabel = clarityLabel(ctx, prefs.ocrQualityProfileKey),
            activeProfileName = activeProfile?.name,
            models = models,
            templates = templates,
            profiles = profileItems,
            tokens = tokens,
            tokenLabels = labels,
            standardToken = selectedToken ?: defaultToken,
            advisor = advisor,
        )
    }

    /** Run a recommendation through the existing useModel flow: an installed
     *  engine switches immediately, a missing pack downloads only after this
     *  explicit tap and is then selected. */
    private fun useAdvisorRecommendation(rec: Recommendation) {
        val token = rec.ocrToken ?: return
        val item = ui.models.firstOrNull { it.token == token } ?: return
        if (item.selected) return
        useModel(item)
    }

    private fun profileSummary(
        ctx: android.content.Context,
        p: OcrProfile,
        labels: Map<String, String>,
        available: List<OcrBackend>,
    ): String {
        val labelOf = { token: String? ->
            token?.let { labels[it] ?: available.firstOrNull { b -> b.selectionToken == it }?.ocrLabel(ctx) ?: it }
        }
        val engine = labelOf(p.standardToken) ?: ctx.getString(R.string.ocr_catalog_no_token)
        val clarity = clarityShortLabel(ctx, p.clarityKey)
        val overrides = p.contextTokens.entries.mapNotNull { (key, token) ->
            contextLabelRes(key)?.let { labelRes ->
                "${ctx.getString(labelRes)}: ${labelOf(token) ?: token}"
            }
        }
        val base = ctx.getString(R.string.ocr_catalog_profile_summary, engine, clarity)
        return if (overrides.isEmpty()) base else base + " · " + overrides.joinToString(" · ")
    }

    private fun useModel(item: OcrModelItem) {
        if (busy != null || item.selected) return
        val ctx = applicationContext
        val language = ui.language
        busyJob = lifecycleScope.launch {
            busy = OcrBusyState(title = getString(R.string.ocr_catalog_preparing), detail = item.label)
            val ok = if (item.downloaded) {
                true
            } else {
                withContext(Dispatchers.IO) { installWithProgress(ctx, item.backend) }
            }
            busy = null
            busyJob = null
            if (!ok) {
                errorMessage = getString(R.string.ocr_catalog_download_failed)
                return@launch
            }
            if (item.downloaded) {
                // Already on disk: immediate, no IO needed.
                prefs.setOcrBackendToken(language, item.token)
            } else {
                withContext(Dispatchers.IO) { prefs.setOcrBackendToken(language, item.token) }
            }
            OcrProfileStore.from(ctx).setActiveId(language, null)
            runCatching { CaptureService.instance?.refreshLiveOverlay() }
            refresh()
        }
    }

    private suspend fun installWithProgress(
        ctx: android.content.Context,
        backend: OcrBackend,
    ): Boolean = OcrModelManager.installBackend(ctx, backend) { key, progress ->
        if (progress is com.huabi.lens.translation.llm.OnDeviceLlmDownloader.Progress.Downloading) {
            val pct = if (progress.total > 0) ((progress.received * 100L) / progress.total).toInt() else null
            runOnUiThread {
                val label = ui.tokenLabels[backend.selectionToken] ?: backend.selectionToken
                busy = OcrBusyState(
                    title = getString(R.string.ocr_catalog_downloading),
                    detail = pct?.let { getString(R.string.ocr_catalog_download_progress, label, it) } ?: "$label · $key",
                    progress = pct?.let { it / 100f },
                )
            }
        }
    }

    private fun applyTemplate(item: OcrTemplateItem) {
        if (busy != null) return
        val ctx = applicationContext
        val language = ui.language
        val profile = OcrProfileBackends.templateProfile(ctx, item.template, language) ?: run {
            errorMessage = getString(R.string.ocr_catalog_download_failed)
            return
        }
        applyProfileInternal(ctx, profile, item.title)
    }

    private fun applyProfile(item: OcrProfileItem) {
        if (busy != null) return
        applyProfileInternal(applicationContext, item.profile, item.profile.name)
    }

    private fun applyProfileInternal(
        ctx: android.content.Context,
        profile: OcrProfile,
        successName: String,
    ) {
        busyJob = lifecycleScope.launch {
            busy = OcrBusyState(title = getString(R.string.ocr_catalog_preparing), detail = successName)
            val outcome = withContext(Dispatchers.IO) {
                OcrProfileApplier.apply(ctx, profile) { _, received, total ->
                    if (total > 0) {
                        val pct = ((received * 100L) / total).toInt()
                        runOnUiThread {
                            busy = OcrBusyState(
                                title = getString(R.string.ocr_catalog_downloading),
                                detail = getString(R.string.ocr_catalog_download_progress, successName, pct),
                                progress = pct / 100f,
                            )
                        }
                    }
                }
            }
            busy = null
            busyJob = null
            if (outcome.ok) {
                Toast.makeText(this@OcrModelsActivity, getString(R.string.ocr_catalog_profile_applied, successName), Toast.LENGTH_SHORT).show()
                refresh()
            } else {
                errorMessage = outcome.error ?: getString(R.string.ocr_catalog_download_failed)
            }
        }
    }

    private fun openNewProfile() {
        val ctx = applicationContext
        val draft = OcrProfileBackends.currentDraft(ctx, ui.language)
        val standard = draft.standardToken ?: ui.standardToken
        editor = OcrEditorState(
            id = "",
            name = "",
            language = ui.language,
            standardToken = standard,
            contextTokens = draft.contextTokens,
            clarityKey = draft.clarityKey,
        )
    }

    private fun openEditProfile(p: OcrProfile) {
        editor = OcrEditorState(
            id = p.id,
            name = p.name,
            language = ui.language,
            standardToken = p.standardToken ?: ui.standardToken,
            contextTokens = p.contextTokens,
            clarityKey = p.clarityKey,
            createdAtMs = p.createdAtMs,
        )
    }

    private fun saveEditor() {
        val state = editor ?: return
        val clean = com.huabi.lens.ocr.OcrProfileCodec.cleanName(state.name)
        if (clean.isEmpty()) {
            editor = state.copy(error = getString(R.string.ocr_catalog_name_required))
            return
        }
        val saved = OcrProfileStore.from(this).save(
            OcrProfile(
                id = state.id,
                name = clean,
                languageCode = state.language.code,
                standardToken = state.standardToken,
                contextTokens = state.contextTokens,
                clarityKey = state.clarityKey,
                createdAtMs = state.createdAtMs,
                updatedAtMs = 0L,
            ),
        )
        if (saved == null) {
            editor = state.copy(error = getString(R.string.ocr_catalog_name_required))
            return
        }
        // Editing the active profile keeps it active; updating its members is
        // explicit via Apply, as the editor hint says.
        editor = null
        Toast.makeText(this, getString(R.string.ocr_catalog_profile_saved), Toast.LENGTH_SHORT).show()
        refresh()
    }

    private fun deleteProfile(profile: OcrProfile) {
        OcrProfileStore.from(this).delete(profile.id)
        pendingDelete = null
        Toast.makeText(this, getString(R.string.ocr_catalog_profile_deleted), Toast.LENGTH_SHORT).show()
        refresh()
    }

    @Composable
    override fun ComposeContent() {
        OcrModelsScreen(
            ui = ui,
            busy = busy,
            onCancelBusy = {
                busyJob?.cancel()
                busyJob = null
                busy = null
                refresh()
            },
            errorMessage = errorMessage,
            editor = editor,
            pendingDelete = pendingDelete,
            onBack = { finish() },
            onAdvisorAction = ::useAdvisorRecommendation,
            onUseModel = ::useModel,
            onApplyTemplate = ::applyTemplate,
            onApplyProfile = ::applyProfile,
            onNewProfile = ::openNewProfile,
            onEditProfile = { openEditProfile(it.profile) },
            onAskDeleteProfile = { pendingDelete = it.profile },
            onDeleteConfirmed = { pendingDelete?.let(::deleteProfile) },
            onDeleteDismissed = { pendingDelete = null },
            onErrorDismissed = { errorMessage = null },
            onEditorDismiss = { editor = null },
            onEditorName = { v -> editor = editor?.copy(name = v, error = null) },
            onEditorStandard = { token -> editor = editor?.copy(standardToken = token) },
            onEditorContext = { context, token ->
                val ed = editor ?: return@OcrModelsScreen
                val next = ed.contextTokens.toMutableMap()
                if (token == null) next.remove(context.storageKey) else next[context.storageKey] = token
                editor = ed.copy(contextTokens = next)
            },
            onEditorClarity = { key -> editor = editor?.copy(clarityKey = key) },
            onEditorSave = ::saveEditor,
        )
    }
    private companion object {
        const val KEY_EDITOR_OPEN = "ocr_models_editor_open"
        const val KEY_EDITOR_ID = "ocr_models_editor_id"
        const val KEY_EDITOR_NAME = "ocr_models_editor_name"
        const val KEY_EDITOR_LANG = "ocr_models_editor_lang"
        const val KEY_EDITOR_STANDARD = "ocr_models_editor_standard"
        const val KEY_EDITOR_CLARITY = "ocr_models_editor_clarity"
        const val KEY_EDITOR_ERROR = "ocr_models_editor_error"
        const val KEY_EDITOR_CREATED = "ocr_models_editor_created"
        const val KEY_EDITOR_CTX_KEYS = "ocr_models_editor_ctx_keys"
        const val KEY_EDITOR_CTX_VALUES = "ocr_models_editor_ctx_values"
        const val KEY_PENDING_DELETE = "ocr_models_pending_delete"
        const val KEY_ERROR = "ocr_models_error"
    }

}

internal fun backendDescriptionRes(backend: OcrBackend): Int = when (backend) {
    is OcrBackend.Meiki -> R.string.ocr_desc_meiki
    is OcrBackend.MidaVocr -> R.string.ocr_desc_mida_vocr6
    is OcrBackend.Paddle ->
        if (backend.fast) R.string.ocr_desc_paddle_fast else R.string.ocr_desc_paddle_accurate
    else -> R.string.ocr_desc_mlkit
}

internal fun clarityLabel(ctx: android.content.Context, key: String): String = when (OcrQualityProfile.fromKey(key)) {
    OcrQualityProfile.STANDARD -> ctx.getString(R.string.settings_ocr_clarity_standard)
    OcrQualityProfile.GENTLE -> ctx.getString(R.string.settings_ocr_clarity_gentle)
    OcrQualityProfile.STRONG -> ctx.getString(R.string.settings_ocr_clarity_strong)
    OcrQualityProfile.DARK_TEXT -> ctx.getString(R.string.settings_ocr_clarity_dark)
    OcrQualityProfile.LIGHT_TEXT -> ctx.getString(R.string.settings_ocr_clarity_light)
}

internal fun clarityShortLabel(ctx: android.content.Context, key: String): String = when (OcrQualityProfile.fromKey(key)) {
    OcrQualityProfile.STANDARD -> ctx.getString(R.string.ocr_clarity_short_standard)
    OcrQualityProfile.GENTLE -> ctx.getString(R.string.ocr_clarity_short_gentle)
    OcrQualityProfile.STRONG -> ctx.getString(R.string.ocr_clarity_short_strong)
    OcrQualityProfile.DARK_TEXT -> ctx.getString(R.string.ocr_clarity_short_dark)
    OcrQualityProfile.LIGHT_TEXT -> ctx.getString(R.string.ocr_clarity_short_light)
}

internal fun contextLabelRes(storageKey: String): Int? = when (storageKey) {
    OcrUsageContext.GAME_SCAN.storageKey -> R.string.settings_ocr_context_game_scan
    OcrUsageContext.READING.storageKey -> R.string.settings_ocr_context_reading
    OcrUsageContext.IMAGE_IMPORT.storageKey -> R.string.settings_ocr_context_image_import
    OcrUsageContext.CAMERA.storageKey -> R.string.settings_ocr_context_camera
    OcrUsageContext.NEWS_AUDIO.storageKey -> R.string.settings_ocr_context_news_audio
    else -> null
}

@Composable
private fun OcrModelsScreen(
    ui: OcrModelsUi,
    busy: OcrBusyState?,
    onCancelBusy: () -> Unit,
    errorMessage: String?,
    editor: OcrEditorState?,
    pendingDelete: OcrProfile?,
    onBack: () -> Unit,
    onAdvisorAction: (Recommendation) -> Unit,
    onUseModel: (OcrModelItem) -> Unit,
    onApplyTemplate: (OcrTemplateItem) -> Unit,
    onApplyProfile: (OcrProfileItem) -> Unit,
    onNewProfile: () -> Unit,
    onEditProfile: (OcrProfileItem) -> Unit,
    onAskDeleteProfile: (OcrProfileItem) -> Unit,
    onDeleteConfirmed: () -> Unit,
    onDeleteDismissed: () -> Unit,
    onErrorDismissed: () -> Unit,
    onEditorDismiss: () -> Unit,
    onEditorName: (String) -> Unit,
    onEditorStandard: (String) -> Unit,
    onEditorContext: (OcrUsageContext, String?) -> Unit,
    onEditorClarity: (String) -> Unit,
    onEditorSave: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroSupportScaffold(
        title = stringResource(R.string.ocr_catalog_title),
        titleBarColor = retro.titleTeal,
        iconRes = R.drawable.ic_lens_search,
        onBack = onBack,
    ) {
        RetroSupportNote(text = stringResource(R.string.ocr_catalog_intro))

        RetroSupportWindow(
            title = stringResource(R.string.ocr_catalog_current_title),
            titleBarColor = retro.titleTeal,
            iconRes = R.drawable.ic_check,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    stringResource(R.string.ocr_catalog_standard, ui.standardLabel),
                    color = retro.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    stringResource(R.string.ocr_catalog_clarity, ui.clarityLabel),
                    color = retro.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
                Text(
                    if (ui.activeProfileName != null) {
                        stringResource(R.string.ocr_catalog_active_profile, ui.activeProfileName)
                    } else {
                        stringResource(R.string.ocr_catalog_no_profile)
                    },
                    color = retro.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
        }

        OcrAdvisorWindow(
            recommendations = ui.advisor,
            subtitle = stringResource(R.string.advisor_subtitle_ocr, ui.languageName),
            enabled = busy == null,
            onAction = onAdvisorAction,
        )

        RetroSupportWindow(
            title = stringResource(R.string.ocr_catalog_models_title),
            titleBarColor = retro.titleOrange,
            iconRes = R.drawable.ic_download,
        ) {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.ocr_catalog_models_hint),
                    color = retro.textMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                )
                ui.models.forEachIndexed { index, item ->
                    PixelRule(color = retro.divider, modifier = Modifier.padding(horizontal = 12.dp))
                    if (index >= 0) {
                        OcrModelRow(
                            item = item,
                            enabled = busy == null,
                            onUse = { onUseModel(item) },
                        )
                    }
                }
            }
        }

        RetroSupportWindow(
            title = stringResource(R.string.ocr_catalog_templates_title),
            titleBarColor = retro.titlePink,
            iconRes = R.drawable.ic_card_stack,
        ) {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.ocr_catalog_templates_hint),
                    color = retro.textMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                )
                ui.templates.forEach { item ->
                    PixelRule(color = retro.divider, modifier = Modifier.padding(horizontal = 12.dp))
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                item.title,
                                color = retro.text,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            RetroSupportButton(
                                text = stringResource(R.string.ocr_catalog_apply),
                                onClick = { onApplyTemplate(item) },
                                enabled = busy == null,
                                primary = false,
                            )
                        }
                        Text(
                            item.description,
                            color = retro.textMuted,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                        Text(
                            item.summary,
                            color = retro.textHint,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }
        }

        RetroSupportWindow(
            title = stringResource(R.string.ocr_catalog_my_profiles_title),
            titleBarColor = retro.titleYellow,
            iconRes = R.drawable.ic_save,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (ui.profiles.isEmpty()) {
                    Text(
                        stringResource(R.string.ocr_catalog_my_profiles_empty),
                        color = retro.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                } else {
                    ui.profiles.forEachIndexed { index, item ->
                        if (index > 0) PixelRule(color = retro.divider)
                        OcrProfileRow(
                            item = item,
                            enabled = busy == null,
                            onApply = { onApplyProfile(item) },
                            onEdit = { onEditProfile(item) },
                            onDelete = { onAskDeleteProfile(item) },
                        )
                    }
                }
                RetroSupportButton(
                    text = stringResource(R.string.ocr_catalog_new_profile),
                    onClick = onNewProfile,
                    enabled = busy == null,
                    primary = true,
                    iconRes = R.drawable.ic_add,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (busy != null) {
        RetroDialogWindow(
            title = busy.title,
            onDismiss = {},
            titleBarColor = retro.titleTeal,
            iconRes = R.drawable.ic_lens_search,
            footer = {
                // A multi-megabyte reader download must never trap the user:
                // Cancel aborts the coroutine (and the resumable download).
                RetroSupportButton(
                    text = stringResource(R.string.ocr_catalog_cancel),
                    onClick = onCancelBusy,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    color = retro.accent,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    if (busy.detail != null) {
                        Text(
                            busy.detail!!,
                            color = retro.text,
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp,
                        )
                    }
                    if (busy.progress != null) {
                        Spacer(Modifier.height(8.dp))
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { busy.progress!!.coerceIn(0f, 1f) },
                            color = retro.accent,
                            trackColor = retro.panelInset,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    if (errorMessage != null) {
        RetroAlertDialog(
            title = stringResource(R.string.ocr_catalog_problem_title),
            message = errorMessage,
            confirmLabel = stringResource(R.string.btn_ok),
            onConfirm = onErrorDismissed,
            onDismiss = onErrorDismissed,
            titleBarColor = retro.titleBerry,
            iconRes = R.drawable.ic_warning_triangle,
        )
    }

    if (pendingDelete != null) {
        RetroAlertDialog(
            title = stringResource(R.string.ocr_catalog_delete_title),
            message = stringResource(R.string.ocr_catalog_delete_message, pendingDelete.name),
            confirmLabel = stringResource(R.string.ocr_catalog_delete),
            onConfirm = onDeleteConfirmed,
            onDismiss = onDeleteDismissed,
            dismissLabel = stringResource(R.string.ocr_catalog_cancel),
            iconRes = R.drawable.ic_delete,
            titleBarColor = retro.titleBerry,
            confirmFill = retro.danger,
            confirmTextColor = onFillInk(retro.danger),
        )
    }

    if (editor != null) {
        OcrProfileEditorDialog(
            editor = editor,
            ui = ui,
            onDismiss = onEditorDismiss,
            onName = onEditorName,
            onStandard = onEditorStandard,
            onContext = onEditorContext,
            onClarity = onEditorClarity,
            onSave = onEditorSave,
        )
    }
}

@Composable
private fun OcrModelRow(
    item: OcrModelItem,
    enabled: Boolean,
    onUse: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    Column(
        Modifier
            .fillMaxWidth()
            .semantics { this.selected = item.selected }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.label,
                        color = retro.text,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.selected) {
                        Spacer(Modifier.width(6.dp))
                        StatusTag(
                            text = stringResource(R.string.ocr_catalog_selected),
                            fill = retro.accent,
                        )
                    } else if (item.recommended) {
                        Spacer(Modifier.width(6.dp))
                        StatusTag(
                            text = stringResource(R.string.ocr_catalog_default),
                            fill = retro.titleYellow,
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    item.meta,
                    color = retro.textHint,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            RetroSupportButton(
                text = stringResource(
                    when {
                        item.selected -> R.string.ocr_catalog_in_use
                        item.downloaded -> R.string.ocr_catalog_use
                        else -> R.string.ocr_catalog_download
                    },
                ),
                onClick = onUse,
                enabled = enabled && !item.selected,
                primary = !item.selected,
                iconRes = if (item.downloaded) null else R.drawable.ic_download,
            )
        }
        Text(
            item.description,
            color = retro.textMuted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun OcrProfileRow(
    item: OcrProfileItem,
    enabled: Boolean,
    onApply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    Column(
        Modifier
            .fillMaxWidth()
            .semantics { this.selected = item.active }
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.profile.name,
                color = retro.text,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (item.active) {
                Spacer(Modifier.width(6.dp))
                StatusTag(
                    text = stringResource(R.string.ocr_catalog_active_badge),
                    fill = retro.accent,
                )
            }
        }
        Text(
            item.summary,
            color = retro.textMuted,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RetroSupportButton(
                text = stringResource(R.string.ocr_catalog_apply),
                onClick = onApply,
                enabled = enabled,
                primary = true,
            )
            RetroSupportButton(
                text = stringResource(R.string.ocr_catalog_edit_profile),
                onClick = onEdit,
                enabled = enabled,
                iconRes = R.drawable.ic_edit,
            )
            RetroSupportButton(
                text = stringResource(R.string.ocr_catalog_delete),
                onClick = onDelete,
                enabled = enabled,
                iconRes = R.drawable.ic_delete,
                fill = retro.panelSoft,
            )
        }
    }
}

@Composable
private fun StatusTag(text: String, fill: Color) {
    val retro = LocalRetroStyle.current
    BoxTag(text, fill, onFillInk(fill), retro.ink)
}

@Composable
private fun BoxTag(text: String, fill: Color, textColor: Color, border: Color) {
    val shape = RoundedCornerShape(7.dp)
    androidx.compose.foundation.layout.Box(
        Modifier
            .clip(shape)
            .background(fill)
            .border(1.5.dp, border, shape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text.uppercase(),
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.4.sp,
            maxLines = 1,
        )
    }
}

/** Selectable option chip for the profile editor. Uses contrast-safe ink on
 *  the accent fill so selected options stay readable in both themes. */
@Composable
private fun OcrOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(10.dp)
    androidx.compose.foundation.layout.Box(
        Modifier
            .clip(shape)
            .background(if (selected) retro.accent else retro.panel)
            .border(2.dp, retro.ink, shape)
            .heightIn(min = 44.dp)
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) onFillInk(retro.accent) else retro.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OcrProfileEditorDialog(
    editor: OcrEditorState,
    ui: OcrModelsUi,
    onDismiss: () -> Unit,
    onName: (String) -> Unit,
    onStandard: (String) -> Unit,
    onContext: (OcrUsageContext, String?) -> Unit,
    onClarity: (String) -> Unit,
    onSave: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val isNew = editor.id.isEmpty()
    // Keep the footer (Cancel / Save) on screen on short landscape windows.
    val maxEditorHeight = (LocalConfiguration.current.screenHeightDp.dp - 180.dp)
        .coerceIn(160.dp, 430.dp)
    RetroDialogWindow(
        title = stringResource(if (isNew) R.string.ocr_catalog_new_profile else R.string.ocr_catalog_edit_profile),
        onDismiss = onDismiss,
        titleBarColor = retro.titleBerry,
        iconRes = R.drawable.ic_edit,
        footer = {
            RetroSupportButton(
                text = stringResource(R.string.ocr_catalog_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            RetroSupportButton(
                text = stringResource(R.string.ocr_catalog_save),
                onClick = onSave,
                primary = true,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = maxEditorHeight).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.ocr_catalog_edit_hint),
                color = retro.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
            )
            RetroSupportLabel(stringResource(R.string.ocr_catalog_profile_name))
            RetroInputField(
                value = editor.name,
                onValueChange = onName,
                placeholder = stringResource(R.string.ocr_catalog_profile_name_hint),
                modifier = Modifier.fillMaxWidth(),
            )
            if (editor.error != null) {
                Text(
                    editor.error,
                    color = if (retro.dark) retro.danger else retro.dangerInk,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                )
            }

            RetroSupportLabel(stringResource(R.string.ocr_catalog_section_reader))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ui.tokens.forEach { token ->
                    OcrOptionChip(
                        label = ui.tokenLabels[token] ?: token,
                        selected = editor.standardToken == token,
                        onClick = { onStandard(token) },
                    )
                }
            }

            RetroSupportLabel(stringResource(R.string.ocr_catalog_section_uses))
            OcrUsageContext.entries.forEach { context ->
                val labelRes = contextLabelRes(context.storageKey) ?: return@forEach
                val selected = editor.contextTokens[context.storageKey]
                Text(
                    stringResource(labelRes),
                    color = retro.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OcrOptionChip(
                        label = stringResource(R.string.ocr_catalog_follow_main),
                        selected = selected == null,
                        onClick = { onContext(context, null) },
                    )
                    ui.tokens.forEach { token ->
                        OcrOptionChip(
                            label = ui.tokenLabels[token] ?: token,
                            selected = selected == token,
                            onClick = { onContext(context, token) },
                        )
                    }
                }
            }

            RetroSupportLabel(stringResource(R.string.ocr_catalog_section_clarity))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OcrQualityProfile.entries.forEach { profile ->
                    OcrOptionChip(
                        label = clarityShortLabel(ctx, profile.key),
                        selected = editor.clarityKey == profile.key,
                        onClick = { onClarity(profile.key) },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
