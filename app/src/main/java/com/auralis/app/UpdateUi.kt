package com.auralis.app

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * 放在 MainActivity 的 setContent 里即可：
 *  - 启动时自动检查一次（12 小时节流）
 *  - 负责显示更新弹窗
 *  - 负责把 UpdateManager 的提示消息变成 Toast（用当前语言的 Context 解析字符串）
 */
@Composable
fun UpdateHost() {
    val context = LocalContext.current
    val state by UpdateManager.state.collectAsState()
    val visible by UpdateManager.dialogVisible.collectAsState()

    LaunchedEffect(Unit) { UpdateManager.autoCheckIfDue(context) }
    LaunchedEffect(Unit) {
        UpdateManager.messages.collect { m ->
            Toast.makeText(context, context.getString(m.res, *m.args.toTypedArray()), Toast.LENGTH_LONG).show()
        }
    }

    if (!visible) return
    val info: UpdateManager.UpdateInfo = when (val s = state) {
        is UpdateManager.State.Available -> s.info
        is UpdateManager.State.Downloading -> s.info
        is UpdateManager.State.Ready -> s.info
        else -> return
    }

    AlertDialog(
        onDismissRequest = { UpdateManager.dismissDialog() },
        modifier = Modifier.auralisGlassDialogBorder(),
        shape = RoundedCornerShape(24.dp),
        containerColor = rememberGlassSurfaceStyle(strong = true).fill,
        tonalElevation = 0.dp,
        title = {
            Text(
                stringResource(R.string.update_dialog_title, info.versionName),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            ApplyDialogBlur()
            Column {
                Text(
                    stringResource(R.string.update_dialog_current, BuildConfig.VERSION_NAME, info.versionName) +
                        if (info.apkSize > 0) " · " + Formatter.formatShortFileSize(context, info.apkSize) else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        info.notes.ifBlank { stringResource(R.string.update_notes_empty) },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                (state as? UpdateManager.State.Downloading)?.let { d ->
                    Spacer(Modifier.height(16.dp))
                    if (d.total > 0) {
                        LinearProgressIndicator(
                            progress = { (d.downloaded.toFloat() / d.total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(
                            R.string.update_downloading,
                            Formatter.formatShortFileSize(context, d.downloaded),
                            if (d.total > 0) Formatter.formatShortFileSize(context, d.total) else "?"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            when (val s = state) {
                is UpdateManager.State.Available ->
                    AuralisActionButton(
                        text = stringResource(R.string.update_btn_download),
                        style = AuralisButtonStyle.PRIMARY,
                        onClick = { UpdateManager.startDownload(context) }
                    )
                is UpdateManager.State.Downloading ->
                    AuralisActionButton(
                        text = stringResource(R.string.update_btn_cancel),
                        style = AuralisButtonStyle.GHOST,
                        onClick = { UpdateManager.cancelDownload() }
                    )
                is UpdateManager.State.Ready ->
                    AuralisActionButton(
                        text = stringResource(R.string.update_btn_install),
                        style = AuralisButtonStyle.PRIMARY,
                        onClick = { UpdateManager.install(context, s.file) }
                    )
                else -> Unit
            }
        },
        dismissButton = {
            Row {
                if (state is UpdateManager.State.Available) {
                    TextButton(onClick = { UpdateManager.skipThisVersion(context) }) {
                        Text(stringResource(R.string.update_btn_skip), maxLines = 1, softWrap = false)
                    }
                }
                TextButton(onClick = { UpdateManager.dismissDialog() }) {
                    Text(stringResource(R.string.update_btn_later), maxLines = 1, softWrap = false)
                }
            }
        }
    )
}
