package app.pwhs.blockadstv.ui.screens.settings

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pwhs.blockadstv.R
import app.pwhs.blockadstv.data.datastore.TvPreferences
import app.pwhs.blockadstv.data.remote.AiModelDownloadManager
import app.pwhs.blockadstv.data.repository.FilterListRepository
import app.pwhs.blockadstv.ui.components.TvSwitch
import app.pwhs.blockadstv.ui.theme.NeonGreen
import app.pwhs.blockadstv.ui.theme.TextSecondary
import kotlinx.coroutines.launch
import kotlin.math.abs

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun AiShieldSettingsDialog(
    isEnabled: Boolean,
    threshold: Float,
    tvPrefs: TvPreferences,
    filterRepo: FilterListRepository,
    downloadManager: AiModelDownloadManager,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloadFailedText = stringResource(R.string.settings_ai_download_failed)
    val deletedText = stringResource(R.string.ai_shield_deleted)
    val updateSuccessTemplate = stringResource(R.string.ai_shield_update_success, "%s")
    var modelInfo by remember { mutableStateOf(downloadManager.getModelInfo()) }
    var isLoading by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.border.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_ai_domain_shield),
                style = MaterialTheme.typography.headlineSmall
            )
            val statusText = when {
                isLoading -> stringResource(R.string.settings_ai_downloading)
                modelInfo.isDownloaded -> {
                    val size = Formatter.formatShortFileSize(context, modelInfo.fileSizeBytes)
                    "${stringResource(R.string.ai_shield_status_ready, modelInfo.version ?: "v12")} · $size"
                }
                else -> stringResource(R.string.ai_shield_not_downloaded)
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodyMedium,
                color = if (modelInfo.isDownloaded) NeonGreen else TextSecondary
            )

            // 1. Toggle AI Domain Shield
            TvAiActionRow(
                title = stringResource(R.string.settings_ai_domain_shield),
                subtitle = stringResource(R.string.settings_ai_domain_shield_desc),
                trailing = { TvSwitch(checked = isEnabled) },
                onClick = {
                    if (isLoading) return@TvAiActionRow
                    scope.launch {
                        if (isEnabled) {
                            tvPrefs.setAiDomainShieldEnabled(false)
                            filterRepo.aiDomainShieldEnabled = false
                            return@launch
                        }
                        if (!downloadManager.isModelDownloaded()) {
                            isLoading = true
                            val res = downloadManager.downloadOrUpdate(force = true)
                            isLoading = false
                            modelInfo = downloadManager.getModelInfo()
                            res.onSuccess { ver ->
                                filterRepo.reloadAiClassifier()
                                tvPrefs.setAiDomainShieldEnabled(true)
                                filterRepo.aiDomainShieldEnabled = true
                                statusMessage = updateSuccessTemplate.replace("%s", ver)
                            }.onFailure {
                                statusMessage = downloadFailedText
                            }
                        } else {
                            tvPrefs.setAiDomainShieldEnabled(true)
                            filterRepo.aiDomainShieldEnabled = true
                            filterRepo.reloadAiClassifier()
                        }
                    }
                }
            )

            // 2. Sensitivity selector (3 equal D-Pad focusable options)
            Text(
                text = stringResource(R.string.ai_shield_sensitivity_title),
                style = MaterialTheme.typography.titleSmall,
                color = TextSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val presets = listOf(
                    Triple(0.85f, R.string.ai_shield_sensitivity_safe, "85%"),
                    Triple(0.75f, R.string.ai_shield_sensitivity_balanced, "75%"),
                    Triple(0.65f, R.string.ai_shield_sensitivity_strict, "65%")
                )
                presets.forEach { (value, labelRes, pct) ->
                    val selected = abs(threshold - value) < 0.03f
                    var focused by remember { mutableStateOf(false) }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                when {
                                    focused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                                    selected -> NeonGreen.copy(alpha = 0.16f)
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                }
                            )
                            .border(
                                width = if (focused || selected) 1.5.dp else 1.dp,
                                color = when {
                                    focused -> MaterialTheme.colorScheme.primary
                                    selected -> NeonGreen
                                    else -> Color.Transparent
                                },
                                shape = RoundedCornerShape(10.dp)
                            )
                            .onFocusChanged { focused = it.isFocused }
                            .clickable {
                                scope.launch {
                                    tvPrefs.setAiDomainShieldThreshold(value)
                                    filterRepo.aiDomainShieldThreshold = value
                                }
                            }
                            .padding(vertical = 10.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1
                        )
                        Text(
                            text = pct,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) NeonGreen else TextSecondary
                        )
                    }
                }
            }

            // 3. Download / Update OTA Model
            TvAiActionRow(
                title = stringResource(R.string.ai_shield_action_update),
                subtitle = stringResource(R.string.ai_shield_action_update_desc),
                onClick = {
                    if (isLoading) return@TvAiActionRow
                    scope.launch {
                        isLoading = true
                        val res = downloadManager.downloadOrUpdate(force = true)
                        isLoading = false
                        modelInfo = downloadManager.getModelInfo()
                        res.onSuccess { ver ->
                            filterRepo.reloadAiClassifier()
                            statusMessage = updateSuccessTemplate.replace("%s", ver)
                        }.onFailure {
                            statusMessage = downloadFailedText
                        }
                    }
                }
            )

            // 4. Delete Model (when installed)
            if (modelInfo.isDownloaded) {
                TvAiActionRow(
                    title = stringResource(R.string.ai_shield_action_delete),
                    subtitle = stringResource(R.string.ai_shield_action_delete_desc),
                    onClick = {
                        if (isLoading) return@TvAiActionRow
                        scope.launch {
                            tvPrefs.setAiDomainShieldEnabled(false)
                            filterRepo.aiDomainShieldEnabled = false
                            downloadManager.deleteModel()
                            filterRepo.reloadAiClassifier()
                            modelInfo = downloadManager.getModelInfo()
                            statusMessage = deletedText
                        }
                    }
                )
            }

            statusMessage?.let { msg ->
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = NeonGreen
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun TvAiActionRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    var isFocused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (isFocused) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            )
            .border(
                width = if (isFocused) 1.5.dp else 1.dp,
                color = if (isFocused) MaterialTheme.colorScheme.primary else Color.Transparent,
                shape = RoundedCornerShape(12.dp)
            )
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        trailing?.invoke()
    }
}
