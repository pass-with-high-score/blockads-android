package app.pwhs.blockads.ui.firewall.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.settings.component.SectionHeader
import app.pwhs.blockads.ui.theme.BlockadsTheme
import app.pwhs.blockads.ui.wireguard.component.SettingToggleCard
import org.koin.androidx.compose.koinViewModel

@Composable
fun FirewallSettingsScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: FirewallSettingsViewModel = koinViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    FirewallSettingsContent(
        uiState = uiState,
        onIntent = viewModel::sendIntent,
        onNavigateBack = onNavigateBack,
        modifier = modifier
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FirewallSettingsContent(
    uiState: FirewallSettingsUiState,
    onIntent: (FirewallSettingsUiIntent) -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.firewall_settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.accessibility_navigate_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                SectionHeader(title = stringResource(R.string.firewall_settings_section_general))
            }

            item {
                SettingToggleCard(
                    icon = Icons.Filled.Shield,
                    title = stringResource(R.string.firewall_title),
                    description = stringResource(R.string.firewall_settings_enable_desc),
                    checked = uiState.isFirewallEnabled,
                    onCheckedChange = { onIntent(FirewallSettingsUiIntent.SetFirewallEnabled(it)) }
                )
            }

            item {
                Spacer(modifier = Modifier.height(4.dp))
                SectionHeader(title = stringResource(R.string.firewall_settings_section_behavior))
            }

            item {
                SettingToggleCard(
                    icon = Icons.Filled.NotificationsActive,
                    title = stringResource(R.string.firewall_prompt_toggle_title),
                    description = stringResource(R.string.firewall_prompt_toggle_desc),
                    checked = uiState.isPromptEnabled,
                    onCheckedChange = { onIntent(FirewallSettingsUiIntent.SetPromptEnabled(it)) }
                )
            }

            item {
                AnimatedVisibility(visible = uiState.pendingPromptCount > 0) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.firewall_prompt_pending_banner,
                                    uiState.pendingPromptCount
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { onIntent(FirewallSettingsUiIntent.ReopenPrompts) }
                            ) {
                                Text(stringResource(R.string.firewall_prompt_reopen))
                            }
                        }
                    }
                }
            }

            item {
                SettingToggleCard(
                    icon = Icons.Filled.Block,
                    title = stringResource(R.string.firewall_block_new_apps_title),
                    description = stringResource(R.string.firewall_block_new_apps_desc),
                    checked = uiState.isBlockNewAppsEnabled,
                    onCheckedChange = { onIntent(FirewallSettingsUiIntent.SetBlockNewAppsEnabled(it)) }
                )
            }
        }
    }
}

@Preview(name = "Light")
@Composable
private fun FirewallSettingsLightPreview() {
    BlockadsTheme(themeMode = "light") {
        FirewallSettingsContent(
            uiState = FirewallSettingsUiState(
                isFirewallEnabled = true,
                isPromptEnabled = false,
                isBlockNewAppsEnabled = true
            ),
            onIntent = {},
            onNavigateBack = {}
        )
    }
}

@Preview(name = "Dark")
@Composable
private fun FirewallSettingsDarkPreview() {
    BlockadsTheme(themeMode = "dark") {
        FirewallSettingsContent(
            uiState = FirewallSettingsUiState(
                isFirewallEnabled = true,
                isPromptEnabled = true,
                isBlockNewAppsEnabled = false,
                pendingPromptCount = 2
            ),
            onIntent = {},
            onNavigateBack = {}
        )
    }
}
