package app.pwhs.blockads.ui.settings.component

import android.net.Uri
import androidx.compose.runtime.Composable
import app.pwhs.blockads.ui.logs.dialog.ConfirmClearLogDialog
import app.pwhs.blockads.ui.logs.dialog.LogRetentionDialog
import app.pwhs.blockads.ui.settings.SettingsViewModel

/** Hosts modal dialogs owned by SettingsScreen to keep the main screen under line limits. */
@Composable
fun SettingsDialogsHost(
    viewModel: SettingsViewModel,
    dnsResponseType: String,
    logRetentionDays: Int,
    automationEnabled: Boolean,
    automationToken: String,
    showDnsResponseTypeDialog: Boolean,
    onDismissDnsResponseTypeDialog: () -> Unit,
    showClearConfirm: Boolean,
    onDismissClearConfirm: () -> Unit,
    showRetentionDialog: Boolean,
    onDismissRetentionDialog: () -> Unit,
    showResetConfirm: Boolean,
    onDismissResetConfirm: () -> Unit,
    showAutomationDialog: Boolean,
    onDismissAutomationDialog: () -> Unit,
    showExportPassphraseDialog: Boolean,
    onConfirmExportPassphrase: (String?) -> Unit,
    onDismissExportPassphraseDialog: () -> Unit,
    pendingEncryptedImportUri: Uri?,
    importPassphraseError: Boolean,
) {
    if (showDnsResponseTypeDialog) {
        DnsResponseTypeDialog(
            dnsResponseType = dnsResponseType,
            onUpdateResponseType = { type ->
                viewModel.setDnsResponseType(type)
                onDismissDnsResponseTypeDialog()
            },
            onDismiss = onDismissDnsResponseTypeDialog
        )
    }

    if (showClearConfirm) {
        ConfirmClearLogDialog(
            onClear = {
                viewModel.clearLogs()
                onDismissClearConfirm()
            },
            onDismiss = onDismissClearConfirm
        )
    }

    if (showRetentionDialog) {
        LogRetentionDialog(
            selectedDays = logRetentionDays,
            onSelectDays = { viewModel.setLogRetentionDays(it) },
            onDismiss = onDismissRetentionDialog
        )
    }

    if (showResetConfirm) {
        ConfirmResetSettingsDialog(
            onReset = {
                viewModel.resetSettings()
                onDismissResetConfirm()
            },
            onDismiss = onDismissResetConfirm
        )
    }

    if (showAutomationDialog) {
        AutomationSecurityDialog(
            automationEnabled = automationEnabled,
            automationToken = automationToken,
            onToggleEnabled = { viewModel.setAutomationEnabled(it) },
            onRegenerateToken = { viewModel.regenerateAutomationToken() },
            onDismiss = onDismissAutomationDialog
        )
    }

    if (showExportPassphraseDialog) {
        EncryptedBackupDialog(
            mode = EncryptedBackupDialogMode.EXPORT_OPTIONAL,
            onConfirm = onConfirmExportPassphrase,
            onDismiss = onDismissExportPassphraseDialog
        )
    }

    if (pendingEncryptedImportUri != null) {
        EncryptedBackupDialog(
            mode = EncryptedBackupDialogMode.IMPORT_REQUIRED,
            showError = importPassphraseError,
            onConfirm = { passphrase ->
                passphrase?.let { viewModel.submitEncryptedImportPassphrase(it) }
            },
            onDismiss = { viewModel.dismissEncryptedImportDialog() }
        )
    }
}
