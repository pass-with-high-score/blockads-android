package app.pwhs.blockads.ui.settings.aishield

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.component.LocalFloatingBottomBarPadding
import app.pwhs.blockads.ui.settings.component.SectionHeader
import app.pwhs.blockads.ui.settings.component.SettingItem
import app.pwhs.blockads.ui.settings.component.SettingsCard
import app.pwhs.blockads.ui.settings.component.SettingsToggleItem
import app.pwhs.blockads.ui.theme.DangerRed
import app.pwhs.blockads.ui.theme.TextSecondary
import app.pwhs.blockads.ui.theme.WhitelistAmber
import org.koin.androidx.compose.koinViewModel
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs
import kotlin.math.roundToInt

private val AiPurple = Color(0xFF7C3AED)

@Composable
fun AiShieldScreen(
    canNavigateBack: Boolean = true,
    onNavigateBack: () -> Unit,
    viewModel: AiShieldViewModel = koinViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.effect.collect { effect ->
            when (effect) {
                is AiShieldUiEffect.ShowSnackbar -> snackbarHostState.showSnackbar(effect.message)
            }
        }
    }

    AiShieldScreenContent(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        canNavigateBack = canNavigateBack,
        onNavigateBack = onNavigateBack,
        onIntent = viewModel::onIntent
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiShieldScreenContent(
    uiState: AiShieldUiState,
    snackbarHostState: SnackbarHostState,
    canNavigateBack: Boolean = true,
    onNavigateBack: () -> Unit,
    onIntent: (AiShieldUiIntent) -> Unit
) {
    val context = LocalContext.current
    val dividerColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.08f)
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { onIntent(AiShieldUiIntent.ImportLocalFile(it)) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.settings_ai_domain_shield),
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    if (canNavigateBack) {
                        IconButton(onClick = onNavigateBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.accessibility_navigate_back)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // 1. Model Status Hero Card
            SettingsCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(AiPurple.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (uiState.isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp,
                                color = AiPurple
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = AiPurple,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                uiState.isLoading -> stringResource(R.string.settings_ai_downloading)
                                uiState.isModelDownloaded -> stringResource(
                                    R.string.ai_shield_status_ready,
                                    uiState.modelVersion ?: "v12"
                                )
                                else -> stringResource(R.string.ai_shield_not_downloaded)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        val detailText = if (uiState.isModelDownloaded) {
                            val sizeStr = Formatter.formatShortFileSize(context, uiState.fileSizeBytes)
                            val dateStr = if (uiState.lastUpdatedMs > 0L) {
                                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                    .format(Date(uiState.lastUpdatedMs))
                            } else ""
                            "$sizeStr · $dateStr"
                        } else {
                            stringResource(R.string.settings_ai_domain_shield_desc)
                        }
                        Text(
                            text = detailText,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }

            // 2. Enable & Sensitivity
            Column {
                SectionHeader(
                    title = stringResource(R.string.ai_shield_section_protection),
                    description = stringResource(R.string.ai_shield_section_protection_desc)
                )
                Spacer(modifier = Modifier.height(10.dp))
                SettingsCard {
                    Column {
                        SettingsToggleItem(
                            icon = Icons.Default.AutoAwesome,
                            iconTint = AiPurple,
                            title = stringResource(R.string.settings_ai_domain_shield),
                            subtitle = stringResource(R.string.settings_ai_domain_shield_desc),
                            isChecked = uiState.isEnabled,
                            onCheckedChange = { onIntent(AiShieldUiIntent.ToggleEnabled(it)) }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = dividerColor)
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(
                                text = stringResource(R.string.ai_shield_sensitivity_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(8.dp))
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
                                    val selected = abs(uiState.threshold - value) < 0.03f
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { onIntent(AiShieldUiIntent.SetThreshold(value)) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surface
                                        },
                                        border = BorderStroke(
                                            width = 1.dp,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                                            }
                                        )
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 6.dp, vertical = 10.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                text = stringResource(labelRes),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = if (selected) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                }
                                            )
                                            Text(
                                                text = pct,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (selected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    TextSecondary
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Model File Management (OTA + Local Import + Delete)
            Column {
                SectionHeader(
                    title = stringResource(R.string.ai_shield_section_model),
                    description = stringResource(R.string.ai_shield_section_model_desc)
                )
                Spacer(modifier = Modifier.height(10.dp))
                SettingsCard {
                    Column {
                        SettingItem(
                            icon = Icons.Default.CloudDownload,
                            iconTint = Color(0xFF2563EB),
                            title = stringResource(R.string.ai_shield_action_update),
                            desc = stringResource(R.string.ai_shield_action_update_desc),
                            onClick = { onIntent(AiShieldUiIntent.DownloadOrUpdate) }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = dividerColor)
                        SettingItem(
                            icon = Icons.Default.FileOpen,
                            iconTint = Color(0xFF059669),
                            title = stringResource(R.string.ai_shield_action_import),
                            desc = stringResource(R.string.ai_shield_action_import_desc),
                            onClick = { importLauncher.launch(arrayOf("*/*")) }
                        )
                        if (uiState.isModelDownloaded) {
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = dividerColor)
                            SettingItem(
                                icon = Icons.Default.DeleteOutline,
                                iconTint = DangerRed,
                                title = stringResource(R.string.ai_shield_action_delete),
                                desc = stringResource(R.string.ai_shield_action_delete_desc),
                                onClick = { onIntent(AiShieldUiIntent.DeleteModel) }
                            )
                        }
                    }
                }
            }

            // 4. Live Domain Tester
            Column {
                SectionHeader(
                    title = stringResource(R.string.ai_shield_tester_title),
                    description = stringResource(R.string.ai_shield_tester_desc)
                )
                Spacer(modifier = Modifier.height(10.dp))
                SettingsCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = uiState.testDomainInput,
                                onValueChange = { onIntent(AiShieldUiIntent.UpdateTestDomain(it)) },
                                placeholder = { Text("ads.example.com") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(
                                    onDone = { onIntent(AiShieldUiIntent.RunDomainTest) }
                                ),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            )
                            FilledTonalIconButton(
                                onClick = { onIntent(AiShieldUiIntent.RunDomainTest) },
                                enabled = uiState.testDomainInput.isNotBlank() && uiState.isModelDownloaded
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = stringResource(R.string.ai_shield_tester_title)
                                )
                            }
                        }
                        uiState.testVerdict?.let { verdict ->
                            val pct = (verdict.score * 100f).roundToInt().coerceIn(0, 100)
                            val (label, color) = when {
                                verdict.isAd -> stringResource(R.string.log_ai_verdict_ad) to DangerRed
                                verdict.score >= 0.45f -> stringResource(R.string.log_ai_verdict_suspicious) to WhitelistAmber
                                else -> stringResource(R.string.log_ai_verdict_safe) to MaterialTheme.colorScheme.primary
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = verdict.domain,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "$pct% · $label",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = color
                                )
                            }
                            LinearProgressIndicator(
                                progress = { verdict.score.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = color,
                                trackColor = color.copy(alpha = 0.14f)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp + LocalFloatingBottomBarPadding.current))
        }
    }
}
