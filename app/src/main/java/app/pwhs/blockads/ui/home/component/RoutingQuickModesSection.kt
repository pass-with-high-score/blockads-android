package app.pwhs.blockads.ui.home.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.theme.SecurityOrange
import app.pwhs.blockads.ui.theme.TextSecondary

data class QuickModesState(
    val httpsEnabled: Boolean = false,
    val httpsPausedByWireGuard: Boolean = false,
    val tailscaleEnabled: Boolean = false,
    val firewallEnabled: Boolean = false,
    val aiShieldEnabled: Boolean = false,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoutingQuickModesSection(
    state: QuickModesState,
    onToggleHttps: () -> Unit,
    onToggleTailscale: () -> Unit,
    onToggleFirewall: () -> Unit,
    onToggleAiShield: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val httpsPaused = state.httpsEnabled && state.httpsPausedByWireGuard
    val httpsActive = state.httpsEnabled && !state.httpsPausedByWireGuard

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.routing_mode_section_quick_modes),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                selected = httpsActive,
                onClick = onToggleHttps,
                label = {
                    Text(
                        text = if (httpsPaused) {
                            stringResource(R.string.routing_mode_quick_https_paused)
                        } else {
                            "HTTPS"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (httpsPaused) SecurityOrange else androidx.compose.ui.graphics.Color.Unspecified,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (httpsPaused) Icons.Default.PauseCircle else Icons.Outlined.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = if (httpsPaused) SecurityOrange else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            )

            FilterChip(
                selected = state.tailscaleEnabled,
                onClick = onToggleTailscale,
                label = {
                    Text(
                        text = "Tailscale",
                        style = MaterialTheme.typography.labelMedium,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Hub,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            )

            FilterChip(
                selected = state.firewallEnabled,
                onClick = onToggleFirewall,
                label = {
                    Text(
                        text = stringResource(R.string.routing_mode_quick_firewall),
                        style = MaterialTheme.typography.labelMedium,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            )

            FilterChip(
                selected = state.aiShieldEnabled,
                onClick = onToggleAiShield,
                label = {
                    Text(
                        text = "AI Shield",
                        style = MaterialTheme.typography.labelMedium,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            )
        }
    }
}
