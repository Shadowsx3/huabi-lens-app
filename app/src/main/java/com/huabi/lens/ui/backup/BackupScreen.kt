package com.huabi.lens.ui.backup

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.backup.BackupManager
import com.huabi.lens.backup.BackupManager.BackupPreview
import com.huabi.lens.backup.BackupManager.BackupResult
import com.huabi.lens.backup.BackupManager.RestoreMode
import com.huabi.lens.backup.BackupManager.RestoreResult
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroAlertDialog
import com.huabi.lens.ui.retro.RetroStyle
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroWallpaper
import com.huabi.lens.ui.retro.RetroWindow
import com.huabi.lens.ui.retro.WindowControls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private enum class BackupBusy { NONE, EXPORTING, INSPECTING, RESTORING }

@Composable
fun BackupRoute(onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val appCtx = ctx.applicationContext
    val retro = LocalRetroStyle.current
    val scope = rememberCoroutineScope()

    var busy by remember { mutableStateOf(BackupBusy.NONE) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<BackupPreview?>(null) }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var confirmReplace by remember { mutableStateOf(false) }

    fun runExport(uri: Uri) {
        busy = BackupBusy.EXPORTING
        message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { BackupManager.export(appCtx, uri) }
            busy = BackupBusy.NONE
            when (result) {
                is BackupResult.Success -> {
                    message = ctx.getString(
                        R.string.backup_export_done,
                        result.summary.fileCount,
                        formatBytes(result.summary.bytes),
                    )
                    messageIsError = false
                }
                is BackupResult.Failure -> {
                    message = ctx.getString(R.string.backup_export_failed, result.message)
                    messageIsError = true
                }
            }
        }
    }

    fun runInspect(uri: Uri) {
        busy = BackupBusy.INSPECTING
        message = null
        preview = null
        restoreUri = uri
        scope.launch {
            val result = withContext(Dispatchers.IO) { BackupManager.inspect(appCtx, uri) }
            busy = BackupBusy.NONE
            if (result.valid) {
                preview = result
            } else {
                restoreUri = null
                message = ctx.getString(R.string.backup_preview_invalid, result.error.orEmpty())
                messageIsError = true
            }
        }
    }

    fun runRestore(mode: RestoreMode) {
        val uri = restoreUri ?: return
        busy = BackupBusy.RESTORING
        message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { BackupManager.restore(appCtx, uri, mode) }
            busy = BackupBusy.NONE
            when (result) {
                is RestoreResult.Success -> {
                    message = ctx.getString(R.string.backup_restore_done, result.restored, result.skipped)
                    messageIsError = false
                    preview = null
                    restoreUri = null
                }
                is RestoreResult.Failure -> {
                    message = ctx.getString(R.string.backup_restore_failed, result.message)
                    messageIsError = true
                }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri: Uri? ->
        if (uri != null && busy == BackupBusy.NONE) runExport(uri)
    }
    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null && busy == BackupBusy.NONE) runInspect(uri)
    }

    BackHandler { if (busy == BackupBusy.NONE) onClose() }

    Box(Modifier.fillMaxSize()) {
        RetroWallpaper(Modifier.matchParentSize())
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            RetroWindow(
                titleBarColor = retro.titleYellow,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                shadow = 3.dp,
                corner = 16.dp,
                titleBar = {
                    Text(
                        text = stringResource(R.string.backup_kicker),
                        color = retro.titleInk,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.2.sp,
                        modifier = Modifier.weight(1f),
                    )
                    WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
                },
                content = {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(R.string.backup_title),
                                color = retro.text,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Black,
                                lineHeight = 26.sp,
                                modifier = Modifier.weight(1f),
                            )
                            RetroSupportButton(
                                text = stringResource(R.string.backup_close),
                                onClick = onClose,
                                enabled = busy == BackupBusy.NONE,
                                modifier = Modifier.heightIn(min = 40.dp),
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.backup_subtitle),
                            color = retro.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                },
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp)
                    .padding(top = 4.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RetroSupportButton(
                    text = when (busy) {
                        BackupBusy.EXPORTING -> stringResource(R.string.backup_exporting)
                        BackupBusy.INSPECTING, BackupBusy.RESTORING -> stringResource(R.string.backup_restoring)
                        else -> stringResource(R.string.backup_export)
                    },
                    onClick = { exportLauncher.launch(BackupManager.suggestedFileName()) },
                    primary = true,
                    enabled = busy == BackupBusy.NONE,
                    modifier = Modifier.fillMaxWidth(),
                )
                RetroSupportButton(
                    text = if (busy == BackupBusy.INSPECTING) {
                        stringResource(R.string.backup_inspecting)
                    } else {
                        stringResource(R.string.backup_restore)
                    },
                    onClick = { openLauncher.launch(arrayOf("*/*")) },
                    enabled = busy == BackupBusy.NONE,
                    modifier = Modifier.fillMaxWidth(),
                )

                message?.let { text ->
                    val shape = RoundedCornerShape(12.dp)
                    Text(
                        text = text,
                        color = retro.text,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 17.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(if (messageIsError) retro.soft(retro.danger) else retro.panelInset)
                            .border(1.5.dp, retro.ink, shape)
                            .padding(horizontal = 11.dp, vertical = 9.dp),
                    )
                    if (!messageIsError && busy == BackupBusy.NONE && preview == null) {
                        Text(
                            text = stringResource(R.string.backup_restart_note),
                            color = retro.textHint,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                        )
                    }
                }

                val currentPreview = preview
                if (currentPreview != null) {
                    BackupPreviewCard(
                        retro = retro,
                        preview = currentPreview,
                        busy = busy,
                        onMerge = { runRestore(RestoreMode.MERGE) },
                        onReplace = { confirmReplace = true },
                        onCancel = {
                            preview = null
                            restoreUri = null
                        },
                    )
                }

                InfoPanel(
                    retro = retro,
                    title = stringResource(R.string.backup_includes_title),
                    body = stringResource(R.string.backup_includes_body),
                    titleColor = retro.titleTeal,
                )
                InfoPanel(
                    retro = retro,
                    title = stringResource(R.string.backup_excludes_title),
                    body = stringResource(R.string.backup_excludes_body),
                    titleColor = retro.titleBerry,
                )
            }
        }
    }

    if (confirmReplace) {
        RetroAlertDialog(
            title = stringResource(R.string.backup_confirm_replace_title),
            message = stringResource(R.string.backup_confirm_replace_body),
            confirmLabel = stringResource(R.string.backup_confirm_replace_action),
            onConfirm = {
                confirmReplace = false
                runRestore(RestoreMode.REPLACE)
            },
            onDismiss = { confirmReplace = false },
            dismissLabel = stringResource(R.string.backup_cancel),
            iconRes = R.drawable.ic_warning_triangle,
            titleBarColor = retro.titleBerry,
            confirmFill = retro.titleBerry,
            confirmTextColor = retro.titleInk,
        )
    }
}

@Composable
private fun BackupPreviewCard(
    retro: RetroStyle,
    preview: BackupPreview,
    busy: BackupBusy,
    onMerge: () -> Unit,
    onReplace: () -> Unit,
    onCancel: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val created = remember(preview.createdAt) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(preview.createdAt))
    }
    RetroWindow(
        titleBarColor = retro.titleTeal,
        modifier = Modifier.fillMaxWidth(),
        shadow = 3.dp,
        corner = 14.dp,
        titleBar = {
            Text(
                text = stringResource(R.string.backup_preview_title),
                color = retro.titleInk,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.weight(1f),
            )
        },
        content = {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(
                    text = ctx.getString(
                        R.string.backup_preview_body,
                        created,
                        preview.appVersion,
                        preview.counts.values.sum(),
                    ),
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
                Spacer(Modifier.height(8.dp))
                preview.counts.entries
                    .filter { it.value > 0 }
                    .sortedBy { it.key }
                    .forEach { (key, count) ->
                        val labelRes = backupCountLabel(key)
                        if (labelRes != 0) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(labelRes),
                                    color = retro.text,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = count.toString(),
                                    color = retro.text,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                        }
                    }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.backup_merge_hint),
                    color = retro.textMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RetroSupportButton(
                        text = stringResource(R.string.backup_merge),
                        onClick = onMerge,
                        primary = true,
                        enabled = busy == BackupBusy.NONE,
                        modifier = Modifier.weight(1f),
                    )
                    RetroSupportButton(
                        text = stringResource(R.string.backup_replace),
                        onClick = onReplace,
                        enabled = busy == BackupBusy.NONE,
                        fill = retro.titleBerry,
                        textColor = retro.titleInk,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.backup_replace_hint),
                    color = retro.textMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                )
                Spacer(Modifier.height(8.dp))
                RetroSupportButton(
                    text = stringResource(R.string.backup_cancel),
                    onClick = onCancel,
                    enabled = busy == BackupBusy.NONE,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}

@Composable
private fun InfoPanel(
    retro: RetroStyle,
    title: String,
    body: String,
    titleColor: androidx.compose.ui.graphics.Color,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape),
    ) {
        Text(
            text = title.uppercase(),
            color = retro.titleInk,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.8.sp,
            modifier = Modifier
                .fillMaxWidth()
                .background(titleColor)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
        Text(
            text = body,
            color = retro.textMuted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
        )
    }
}

private fun backupCountLabel(key: String): Int = when (key) {
    "reader_study" -> R.string.backup_counts_reader_study
    "vocab" -> R.string.backup_counts_vocab
    "reader_library" -> R.string.backup_counts_reader_library
    "news" -> R.string.backup_counts_news
    "emulator_library" -> R.string.backup_counts_emulator_library
    "emulator_saves" -> R.string.backup_counts_emulator_saves
    "emulator_states" -> R.string.backup_counts_emulator_states
    "emulator_dialog_logs" -> R.string.backup_counts_emulator_dialog_logs
    "emulator_core_saves" -> R.string.backup_counts_emulator_core_saves
    "reader_prefs" -> R.string.backup_counts_reader_prefs
    else -> 0
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1024f * 1024f))
    bytes >= 1024L -> String.format(Locale.getDefault(), "%.1f KB", bytes / 1024f)
    else -> "$bytes B"
}
