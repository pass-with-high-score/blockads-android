package app.pwhs.blockads.ui.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R

enum class EncryptedBackupDialogMode {
    EXPORT_OPTIONAL,
    IMPORT_REQUIRED
}

@Composable
fun EncryptedBackupDialog(
    mode: EncryptedBackupDialogMode,
    showError: Boolean = false,
    onConfirm: (passphrase: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }

    val titleRes = if (mode == EncryptedBackupDialogMode.EXPORT_OPTIONAL) {
        R.string.backup_encrypt_dialog_title
    } else {
        R.string.backup_decrypt_dialog_title
    }
    val descRes = if (mode == EncryptedBackupDialogMode.EXPORT_OPTIONAL) {
        R.string.backup_encrypt_dialog_desc
    } else {
        R.string.backup_decrypt_dialog_desc
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = stringResource(titleRes), fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(descRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text(stringResource(R.string.backup_passphrase_hint)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = showError,
                    supportingText = if (showError) {
                        { Text(stringResource(R.string.backup_passphrase_wrong)) }
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(passphrase.takeIf { it.isNotBlank() })
                },
                enabled = mode == EncryptedBackupDialogMode.EXPORT_OPTIONAL || passphrase.isNotBlank()
            ) {
                Text(
                    text = when {
                        mode == EncryptedBackupDialogMode.IMPORT_REQUIRED ->
                            stringResource(R.string.backup_decrypt_confirm)
                        passphrase.isBlank() ->
                            stringResource(R.string.backup_export_plain)
                        else ->
                            stringResource(R.string.backup_export_encrypted)
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}
