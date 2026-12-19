package app.pwhs.blockads.ui.settings.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R

@Composable
fun ApplicationsSection(
    onNavigateToAppManagement: () -> Unit,
    onNavigateToTrustedNetworks: () -> Unit = {},
    showFirewallSetting: Boolean = false,
    onNavigateToFirewall: () -> Unit = {},
    excludeLan: Boolean = true,
    onSetExcludeLan: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val dividerColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.08f)

    Column(modifier = modifier) {
        SectionHeader(
            title = stringResource(R.string.settings_category_apps),
            description = stringResource(R.string.settings_category_apps_desc)
        )
        Spacer(modifier = Modifier.height(10.dp))

        SettingsCard {
            Column {
                // 1. App Management / Whitelist
                SettingItem(
                    iconPainter = painterResource(R.drawable.ic_settings_app_management),
                    iconTint = Color(0xFFEA580C),
                    title = stringResource(R.string.app_management_title),
                    desc = stringResource(R.string.app_management_desc),
                    onClick = onNavigateToAppManagement
                )

                if (showFirewallSetting) {
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = dividerColor)
                    SettingItem(
                        iconPainter = painterResource(R.drawable.ic_fire),
                        iconTint = Color(0xFFDC2626),
                        title = stringResource(R.string.firewall_title),
                        desc = stringResource(R.string.backup_cat_firewall_desc),
                        onClick = onNavigateToFirewall
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = dividerColor)

                // 3. Trusted Wi-Fi Networks
                SettingItem(
                    iconPainter = painterResource(R.drawable.ic_settings_trusted_wifi),
                    iconTint = Color(0xFF059669),
                    title = stringResource(R.string.trusted_networks_title),
                    desc = stringResource(R.string.trusted_networks_settings_desc),
                    onClick = onNavigateToTrustedNetworks
                )

                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = dividerColor)

                // 4. Exclude LAN Traffic (Split Kill Switch)
                SettingsToggleItem(
                    iconPainter = painterResource(R.drawable.ic_settings_exclude_lan),
                    iconTint = Color(0xFF059669),
                    title = stringResource(R.string.exclude_lan_title),
                    subtitle = stringResource(R.string.exclude_lan_description),
                    isChecked = excludeLan,
                    onCheckedChange = onSetExcludeLan
                )
            }
        }
    }
}
