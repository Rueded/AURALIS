package com.auralis.app

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/** 设置 / 修改 / 清除"备份口令"的对话框。 */
@Composable
fun BackupPassphraseDialog(
    isSet: Boolean,
    onDismiss: () -> Unit,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    var pass by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var errorRes by remember { mutableStateOf<Int?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.auralisGlassDialogBorder(),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        containerColor = rememberGlassSurfaceStyle(strong = true).fill,
        tonalElevation = 0.dp,
        title = { Text(stringResource(R.string.backup_passphrase_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.backup_passphrase_dialog_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                AuralisTextField(
                    value = pass,
                    onValueChange = { pass = it; errorRes = null },
                    placeholder = stringResource(R.string.backup_passphrase_field),
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPass = !showPass }, modifier = Modifier.size(32.dp)) {
                            Icon(
                                if (showPass) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                AuralisTextField(
                    value = confirm,
                    onValueChange = { confirm = it; errorRes = null },
                    placeholder = stringResource(R.string.backup_passphrase_confirm),
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                errorRes?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            ApplyDialogBlur()
            AuralisActionButton(
                text = stringResource(R.string.backup_passphrase_save),
                style = AuralisButtonStyle.PRIMARY,
                enabled = pass.isNotEmpty(),
                onClick = {
                    when {
                        pass.length < 8 -> errorRes = R.string.backup_passphrase_err_short
                        pass != confirm -> errorRes = R.string.backup_passphrase_err_mismatch
                        !BackupPassphraseStore.set(context, pass) -> errorRes = R.string.backup_passphrase_err_save
                        else -> {
                            Toast.makeText(context, context.getString(R.string.backup_passphrase_saved), Toast.LENGTH_LONG).show()
                            onChanged()
                            onDismiss()
                        }
                    }
                }
            )
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (isSet) {
                    AuralisActionButton(
                        text = stringResource(R.string.backup_passphrase_clear),
                        style = AuralisButtonStyle.DESTRUCTIVE,
                        onClick = {
                            BackupPassphraseStore.clear(context)
                            Toast.makeText(context, context.getString(R.string.backup_passphrase_cleared), Toast.LENGTH_LONG).show()
                            onChanged()
                            onDismiss()
                        }
                    )
                }
                AuralisActionButton(
                    text = stringResource(android.R.string.cancel),
                    style = AuralisButtonStyle.GHOST,
                    onClick = onDismiss
                )
            }
        }
    )
}
