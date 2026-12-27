package com.huabi.lens.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.panelAccent
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroButton
import com.huabi.lens.ui.retro.RetroLed
import com.huabi.lens.ui.retro.RetroWallpaper
import com.huabi.lens.ui.retro.RetroWindow
import com.huabi.lens.ui.retro.WindowControls
import com.huabi.lens.ui.retro.onFillInk
import com.huabi.lens.ui.retro.retroHardCase
import com.huabi.lens.ui.retro.retroScanlines

/**
 * Retro Compose language picker (source, target and standalone pick-source
 * modes), hosted by [LanguageSetupActivity]. All page building, search,
 * selection, installation, deletion and download state stay in
 * [LanguagePickerBinder] / [TargetPackInstaller]; this file only renders the
 * shared [LanguagePickerPageData] and surfaces progress, errors and delete
 * confirmations as Compose overlays in the home/onboarding retro skin.
 */

// ── Compose UI state (driven by the Activity host) ──────────────────────

/** One in-flight download/preload overlay. [onCancel] aborts the job. */
internal data class LanguagePickerProgressUi(
    val id: Int,
    val title: String,
    val message: String,
    val percent: Int?,
    val indeterminate: Boolean,
    val onCancel: () -> Unit,
)

/** Delete-confirmation overlay state. */
internal data class LanguagePickerConfirmUi(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val onConfirm: () -> Unit,
)

/** Terminal error notice state. */
internal data class LanguagePickerErrorUi(val message: String)

/**
 * Snapshots the binder's host callbacks into Compose state. All mutations
 * happen on the main thread (the binder and installer trampoline progress
 * updates through their main handler / lifecycle scope).
 */
internal class LanguagePickerUiState {
    var title by mutableStateOf("")
    var revision by mutableIntStateOf(0)
        private set
    var progress by mutableStateOf<LanguagePickerProgressUi?>(null)
        private set
    var confirm by mutableStateOf<LanguagePickerConfirmUi?>(null)
        private set
    var error by mutableStateOf<LanguagePickerErrorUi?>(null)
        private set

    private var nextId = 1

    /**
     * Opens a Compose progress overlay and returns the handle the shared
     * download/preload state machine drives. Tapping Cancel clears the
     * overlay and calls [onDismiss] (the binder cancels its job there).
     */
    fun beginProgress(
        title: String,
        onDismiss: (DismissReason) -> Unit,
    ): PickerProgressHandle {
        val id = nextId++
        fun cancel() {
            if (progress?.id == id) {
                progress = null
                onDismiss(DismissReason.USER)
            }
        }
        progress = LanguagePickerProgressUi(
            id = id,
            title = title,
            message = "",
            percent = null,
            indeterminate = false,
            onCancel = { cancel() },
        )
        return object : PickerProgressHandle {
            private fun update(transform: (LanguagePickerProgressUi) -> LanguagePickerProgressUi) {
                val current = progress
                if (current != null && current.id == id) progress = transform(current)
            }

            override fun setMessage(message: String) = update { it.copy(message = message) }

            override fun setProgress(percent: Int) = update {
                it.copy(percent = percent.coerceIn(0, 100), indeterminate = false)
            }

            override fun setIndeterminate(indeterminate: Boolean) = update {
                it.copy(indeterminate = indeterminate)
            }

            override fun dismiss() {
                if (progress?.id == id) progress = null
            }
        }
    }

    fun cancelProgress() {
        progress?.onCancel?.invoke()
    }

    fun showConfirm(title: String, message: String, confirmLabel: String, onConfirm: () -> Unit) {
        confirm = LanguagePickerConfirmUi(title, message, confirmLabel, onConfirm)
    }

    fun dismissConfirm() {
        confirm = null
    }

    fun acceptConfirm() {
        val current = confirm ?: return
        confirm = null
        current.onConfirm()
    }

    fun showError(reason: String) {
        error = LanguagePickerErrorUi(reason)
    }

    fun dismissError() {
        error = null
    }

    /** A delete changed installed rows: rebuild page data on next compose. */
    fun refresh() {
        revision++
    }
}

// ── Pure section/search builder (unit-testable) ─────────────────────────

/** One rendered group on the picker page. [title] null = headerless card. */
internal data class PickerSection(
    val title: String?,
    val rows: List<LanguagePickerRow>,
    val query: String?,
)

/**
 * Mirrors the View binder's list rules: blank query shows leading rows
 * (pick mode's "Any", never searched) then Suggested then All; a non-blank
 * query searches [LanguagePickerPageData.allRows] only and labels the single
 * match group with [matchCountLabel]. Returns an empty list for "No results".
 */
internal fun buildPickerSections(
    page: LanguagePickerPageData,
    rawQuery: String,
    suggestedTitle: String,
    allTitle: String,
    matchCountLabel: (Int) -> String,
): List<PickerSection> {
    val query = normalizeQuery(rawQuery)
    if (query.isEmpty()) {
        return buildList {
            if (page.leadingRows.isNotEmpty()) {
                add(PickerSection(title = null, rows = page.leadingRows, query = null))
            }
            if (page.suggestedRows.isNotEmpty()) {
                add(PickerSection(title = suggestedTitle, rows = page.suggestedRows, query = null))
            }
            if (page.allRows.isNotEmpty()) {
                add(PickerSection(title = allTitle, rows = page.allRows, query = null))
            }
        }
    }
    val matches = page.allRows.filter { it.matches(query) }
    if (matches.isEmpty()) return emptyList()
    return listOf(
        PickerSection(
            title = matchCountLabel(matches.size),
            rows = matches,
            query = query,
        ),
    )
}

// ── Screen ───────────────────────────────────────────────────────────────

/**
 * Full-screen retro picker. [mode] is one of [LanguageSetupActivity]'s
 * MODE_SOURCE / MODE_TARGET / MODE_PICK_SOURCE. [onPickSource] receives the
 * picked language code (or null for "Any") in pick mode; [onBack] is the
 * Activity's cancel/finish path once no overlay is open.
 */
@Composable
internal fun LanguagePickerScreen(
    mode: String,
    pickCurrentCode: String?,
    pickTitle: String?,
    binder: LanguagePickerBinder,
    state: LanguagePickerUiState,
    onPickSource: (String?) -> Unit,
    onBack: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val currentOnPick = rememberUpdatedState(onPickSource)
    val pickCallback: (String?) -> Unit = remember {
        { code: String? -> currentOnPick.value(code) }
    }

    val page = remember(state.revision, mode) {
        when (mode) {
            LanguageSetupActivity.MODE_TARGET -> binder.targetPageData()
            LanguageSetupActivity.MODE_PICK_SOURCE -> binder.pickSourcePageData(
                currentCode = pickCurrentCode,
                title = pickTitle,
                onPicked = pickCallback,
            )
            else -> binder.sourcePageData()
        }
    }

    val title = when (mode) {
        LanguageSetupActivity.MODE_TARGET -> stringResource(R.string.lang_picker_title_target)
        LanguageSetupActivity.MODE_PICK_SOURCE ->
            pickTitle?.takeIf { it.isNotBlank() } ?: stringResource(R.string.lang_picker_title_source)
        else -> stringResource(R.string.lang_picker_title_source)
    }
    val subtitle = when (mode) {
        LanguageSetupActivity.MODE_TARGET -> stringResource(R.string.lang_picker_subtitle_target)
        LanguageSetupActivity.MODE_SOURCE -> stringResource(R.string.lang_picker_subtitle_source)
        else -> null
    }
    val titleBarColor = when (mode) {
        LanguageSetupActivity.MODE_TARGET -> retro.titleTeal
        LanguageSetupActivity.MODE_PICK_SOURCE -> retro.titleYellow
        else -> retro.titlePink
    }
    val titleIcon = when (mode) {
        LanguageSetupActivity.MODE_TARGET -> R.drawable.ic_dictionary
        else -> R.drawable.ic_translate
    }
    val backLabel = stringResource(R.string.lang_picker_back)

    val suggestedTitle = stringResource(R.string.lang_section_suggested)
    val allTitle = stringResource(R.string.lang_section_all)
    val noResultsLabel = stringResource(R.string.lang_search_no_results)
    val selectedCd = stringResource(R.string.lang_picker_selected_cd)
    val deleteCd = stringResource(R.string.lang_delete_pack)
    val downloadLabel = stringResource(R.string.lang_download)

    var query by rememberSaveable(mode) { mutableStateOf("") }
    val sections = remember(page, query, suggestedTitle, allTitle, context) {
        buildPickerSections(
            page = page,
            rawQuery = query,
            suggestedTitle = suggestedTitle,
            allTitle = allTitle,
            matchCountLabel = { count ->
                context.resources.getQuantityString(
                    R.plurals.lang_search_match_count,
                    count,
                    count,
                )
            },
        )
    }
    val hasQuery = normalizeQuery(query).isNotEmpty()
    val showInstallHints = mode != LanguageSetupActivity.MODE_PICK_SOURCE

    // Back: cancel/close the top overlay first, otherwise leave the picker
    // (in onboarding this hands control back to MainActivity, which
    // re-launches the picker on the next unfinished step).
    val handleBack: () -> Unit = {
        when {
            state.progress != null -> state.cancelProgress()
            state.error != null -> state.dismissError()
            state.confirm != null -> state.dismissConfirm()
            else -> onBack()
        }
    }
    BackHandler(onBack = handleBack)

    val hideKeyboard: () -> Unit = { focusManager.clearFocus() }

    Box(
        Modifier
            .fillMaxSize()
            .background(retro.wallpaperBottom),
    ) {
        RetroWallpaper(Modifier.matchParentSize())

        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            val windowWidth = minOf(maxWidth, 640.dp)
            RetroWindow(
                titleBarColor = titleBarColor,
                modifier = Modifier
                    .width(windowWidth)
                    .fillMaxHeight()
                    .align(Alignment.TopCenter),
                shadow = 4.dp,
                corner = 16.dp,
                titleBar = {
                    Box(
                        Modifier
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(retro.panel)
                            .border(2.dp, retro.ink, RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button, onClick = handleBack)
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painterResource(R.drawable.ic_arrow_back),
                                contentDescription = null,
                                tint = retro.text,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                backLabel,
                                color = retro.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.4.sp,
                                maxLines = 1,
                            )
                        }
                    }
                    Spacer(Modifier.width(9.dp))
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(titleBarColor)
                            .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(titleIcon),
                            contentDescription = null,
                            tint = retro.titleInk,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        title.uppercase(),
                        color = retro.titleInk,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.0.sp,
                        lineHeight = 15.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
                },
                content = {
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            color = retro.textMuted,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(
                                start = 14.dp,
                                end = 14.dp,
                                top = 11.dp,
                            ),
                        )
                    }
                    LanguagePickerSearchField(
                        value = query,
                        onValueChange = { query = it },
                        onSearchAction = hideKeyboard,
                    )
                    PixelRule(color = retro.divider)
                    if (hasQuery && sections.isEmpty()) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(horizontal = 24.dp, vertical = 24.dp),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Spacer(Modifier.height(20.dp))
                                Box(
                                    Modifier
                                        .size(46.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(retro.panelSoft)
                                        .border(2.dp, retro.ink, RoundedCornerShape(12.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painterResource(R.drawable.ic_lens_search),
                                        contentDescription = null,
                                        tint = retro.textMuted,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    noResultsLabel,
                                    color = retro.textMuted,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 20.sp,
                                )
                            }
                        }
                    } else {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                        ) {
                            sections.forEachIndexed { index, section ->
                                if (section.title != null) {
                                    Text(
                                        section.title.uppercase(),
                                        color = retro.textMuted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 1.1.sp,
                                        lineHeight = 15.sp,
                                        modifier = Modifier.padding(
                                            start = 4.dp,
                                            top = 2.dp,
                                            bottom = 6.dp,
                                        ),
                                    )
                                }
                                PickerSectionCard(
                                    section = section,
                                    showInstallHints = showInstallHints,
                                    selectedCd = selectedCd,
                                    deleteCd = deleteCd,
                                    downloadLabel = downloadLabel,
                                    onBeforeRowClick = hideKeyboard,
                                )
                                if (index != sections.lastIndex) {
                                    Spacer(Modifier.height(12.dp))
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                },
            )
        }

        // Overlays: progress, delete confirmation, terminal error. Rendered
        // over the full-screen wallpaper in retro windows instead of stock
        // Material dialogs.
        state.progress?.let { progress ->
            val fallbackTitle = stringResource(R.string.lang_download)
            ModalScrim(onDismiss = null) {
                RetroWindow(
                    titleBarColor = retro.titleYellow,
                    modifier = Modifier
                        .widthIn(max = 380.dp)
                        .fillMaxWidth(),
                    shadow = 4.dp,
                    corner = 16.dp,
                    titleBar = {
                        Text(
                            progress.title.ifBlank { fallbackTitle }.uppercase(),
                            color = retro.titleInk,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.0.sp,
                            lineHeight = 15.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
                    },
                    content = {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                        ) {
                            if (progress.message.isNotBlank()) {
                                Text(
                                    progress.message,
                                    color = retro.text,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                )
                                Spacer(Modifier.height(12.dp))
                            }
                            if (!progress.indeterminate && progress.percent != null) {
                                Text(
                                    stringResource(R.string.onboarding_install_percent, progress.percent!!),
                                    color = retro.panelAccent,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                                Spacer(Modifier.height(6.dp))
                            }
                            RetroPickerProgressBar(
                                percent = progress.percent,
                                indeterminate = progress.indeterminate,
                            )
                            Spacer(Modifier.height(16.dp))
                            RetroButton(
                                onClick = { progress.onCancel() },
                                fill = retro.panelSoft,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                elevation = 2.dp,
                                corner = 12.dp,
                            ) {
                                Text(
                                    stringResource(R.string.lang_picker_cancel),
                                    color = retro.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(vertical = 12.dp),
                                )
                            }
                        }
                    },
                )
            }
        }

        state.confirm?.let { confirm ->
            ModalScrim(onDismiss = { state.dismissConfirm() }) {
                RetroWindow(
                    titleBarColor = retro.titleBerry,
                    modifier = Modifier
                        .widthIn(max = 400.dp)
                        .fillMaxWidth(),
                    shadow = 4.dp,
                    corner = 16.dp,
                    titleBar = {
                        Text(
                            confirm.title.uppercase(),
                            color = retro.titleInk,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.0.sp,
                            lineHeight = 15.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
                    },
                    content = {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                        ) {
                            Text(
                                confirm.message,
                                color = retro.text,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            )
                            Spacer(Modifier.height(16.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                RetroButton(
                                    onClick = { state.dismissConfirm() },
                                    fill = retro.panelSoft,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                    elevation = 2.dp,
                                    corner = 12.dp,
                                ) {
                                    Text(
                                        stringResource(R.string.lang_picker_cancel),
                                        color = retro.text,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(vertical = 12.dp),
                                    )
                                }
                                RetroButton(
                                    onClick = { state.acceptConfirm() },
                                    fill = retro.danger,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                    elevation = 2.dp,
                                    corner = 12.dp,
                                ) {
                                    Text(
                                        confirm.confirmLabel,
                                        color = onFillInk(retro.danger),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(vertical = 12.dp),
                                    )
                                }
                            }
                        }
                    },
                )
            }
        }

        state.error?.let { error ->
            ModalScrim(onDismiss = { state.dismissError() }) {
                RetroWindow(
                    titleBarColor = retro.titleBerry,
                    modifier = Modifier
                        .widthIn(max = 400.dp)
                        .fillMaxWidth(),
                    shadow = 4.dp,
                    corner = 16.dp,
                    titleBar = {
                        Text(
                            stringResource(R.string.lang_download_error_title).uppercase(),
                            color = retro.titleInk,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.0.sp,
                            lineHeight = 15.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
                    },
                    content = {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                        ) {
                            Text(
                                error.message,
                                color = retro.text,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            )
                            Spacer(Modifier.height(16.dp))
                            RetroButton(
                                onClick = { state.dismissError() },
                                fill = retro.accent,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                elevation = 3.dp,
                                corner = 12.dp,
                            ) {
                                Text(
                                    stringResource(R.string.lang_picker_ok),
                                    color = onFillInk(retro.accent),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(vertical = 12.dp),
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}

// ── List pieces ──────────────────────────────────────────────────────────

@Composable
private fun PickerSectionCard(
    section: PickerSection,
    showInstallHints: Boolean,
    selectedCd: String,
    deleteCd: String,
    downloadLabel: String,
    onBeforeRowClick: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .retroHardCase(retro.hardShadow, 14.dp, 2.dp)
            .clip(shape)
            .background(retro.panelSoft)
            .border(2.dp, retro.ink, shape),
    ) {
        section.rows.forEachIndexed { index, row ->
            if (index > 0) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .height(1.dp)
                        .background(retro.divider),
                )
            }
            LanguagePickerRowItem(
                row = row,
                query = section.query,
                showInstallHints = showInstallHints,
                selectedCd = selectedCd,
                deleteCd = deleteCd,
                downloadLabel = downloadLabel,
                onBeforeRowClick = onBeforeRowClick,
            )
        }
    }
}

@Composable
private fun LanguagePickerRowItem(
    row: LanguagePickerRow,
    query: String?,
    showInstallHints: Boolean,
    selectedCd: String,
    deleteCd: String,
    downloadLabel: String,
    onBeforeRowClick: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val interaction = remember { MutableInteractionSource() }
    val selectedFill = retro.soft(retro.accent, light = 0.34f, dark = 0.22f)
    val background = if (row.isSelected) selectedFill else Color.Transparent
    val note = row.disabledReason
        ?: row.endonym.takeIf { it.isNotBlank() && !it.equals(row.title, ignoreCase = true) }

    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .background(background)
            .semantics { this.selected = row.isSelected }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = true,
                role = Role.Button,
                onClick = {
                    onBeforeRowClick()
                    row.onRowClick()
                },
            )
            .alpha(if (row.disabled) 0.55f else 1f)
            .padding(
                start = 12.dp,
                end = if (row.canDelete) 6.dp else 10.dp,
                top = 8.dp,
                bottom = 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = highlightedPickerText(
                    raw = row.title,
                    norm = row.titleNorm,
                    query = query,
                    highlight = retro.panelAccent,
                ),
                color = retro.text,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 19.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (note != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (row.disabledReason != null) {
                        AnnotatedString(note)
                    } else {
                        highlightedPickerText(
                            raw = row.endonym,
                            norm = row.endonymNorm,
                            query = query,
                            highlight = retro.panelAccent,
                        )
                    },
                    color = retro.textMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        when {
            row.isSelected -> {
                Box(
                    Modifier
                        .size(40.dp)
                        .semantics { contentDescription = selectedCd }
                        .clip(RoundedCornerShape(10.dp))
                        .background(retro.accent)
                        .border(2.dp, retro.ink, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        tint = onFillInk(retro.accent),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            row.canDelete -> {
                RetroPickerIconButton(
                    iconRes = R.drawable.ic_delete,
                    contentDescription = deleteCd,
                    onClick = row.onTrashClick,
                )
            }
            showInstallHints && row.installed -> {
                Box(
                    Modifier.size(40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    RetroLed(active = true, modifier = Modifier.size(10.dp))
                }
            }
            showInstallHints && !row.disabled && !row.installed -> {
                Box(
                    Modifier
                        .size(40.dp)
                        .semantics { contentDescription = downloadLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_download),
                        contentDescription = null,
                        tint = retro.textMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RetroPickerIconButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .retroHardCase(retro.hardShadow, 10.dp, 2.dp)
            .size(44.dp)
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            tint = retro.textMuted,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun highlightedPickerText(
    raw: String,
    norm: NormalizedText,
    query: String?,
    highlight: Color,
): AnnotatedString {
    val range = norm.originalRange(query) ?: return AnnotatedString(raw)
    val endExclusive = (range.last + 1).coerceAtMost(raw.length)
    if (range.first < 0 || range.first >= endExclusive) return AnnotatedString(raw)
    return buildAnnotatedString {
        append(raw)
        addStyle(
            SpanStyle(color = highlight, fontWeight = FontWeight.Black),
            range.first,
            endExclusive,
        )
    }
}

// ── Search field ─────────────────────────────────────────────────────────

@Composable
private fun LanguagePickerSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    onSearchAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    val hint = stringResource(R.string.lang_search_hint)
    val clearCd = stringResource(R.string.lang_search_clear_cd)
    var focused by remember { mutableStateOf(false) }
    val borderColor = if (focused) retro.panelAccent else retro.ink

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(retro.panelInset)
            .border(2.dp, borderColor, shape)
            .padding(start = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_lens_search),
            contentDescription = null,
            tint = if (focused) retro.panelAccent else retro.textMuted,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .weight(1f)
                .padding(vertical = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    hint,
                    color = retro.textHint,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = retro.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                cursorBrush = SolidColor(retro.panelAccent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearchAction() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .semantics { contentDescription = hint },
            )
        }
        if (value.isNotEmpty()) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = { onValueChange("") },
                    )
                    .semantics { contentDescription = clearCd },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    contentDescription = null,
                    tint = retro.textMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

// ── Retro overlays ───────────────────────────────────────────────────────

@Composable
private fun ModalScrim(
    onDismiss: (() -> Unit)?,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.58f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { onDismiss?.invoke() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Swallow taps on the dialog body so they don't dismiss via the scrim.
        Box(
            Modifier
                .padding(horizontal = 24.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            content = content,
        )
    }
}

@Composable
private fun RetroPickerProgressBar(
    percent: Int?,
    indeterminate: Boolean,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(8.dp)
    val fraction = ((percent ?: 0).coerceIn(0, 100) / 100f)
    val animated by animateFloatAsState(
        targetValue = if (indeterminate) 0f else fraction,
        label = "pickerProgress",
    )
    val transition = rememberInfiniteTransition(label = "pickerProgressPulse")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pickerProgressPulseValue",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(18.dp)
            .clip(shape)
            .background(retro.panelInset)
            .border(2.dp, retro.ink, shape),
    ) {
        if (indeterminate) {
            Box(
                Modifier
                    .fillMaxWidth(0.42f)
                    .fillMaxHeight()
                    .padding(2.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(retro.accent.copy(alpha = pulse))
                    .retroScanlines(retro.scanline),
            )
        } else if (animated > 0.01f) {
            Box(
                Modifier
                    .fillMaxWidth(animated)
                    .fillMaxHeight()
                    .padding(2.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(retro.accent)
                    .retroScanlines(retro.scanline),
            )
        }
    }
}
