package app.pwhs.blockads.ui.dnsprovider.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.data.entities.DnsProvider
import app.pwhs.blockads.ui.dnsprovider.speed.DnsSpeedUiState
import app.pwhs.blockads.ui.dnsprovider.speed.DnsSpeedTarget
import app.pwhs.blockads.ui.dnsprovider.speed.SpeedReading
import app.pwhs.blockads.ui.dnsprovider.speed.asTarget
import app.pwhs.blockads.ui.dnsprovider.speed.speedLabel
import app.pwhs.blockads.ui.settings.component.SettingsCard

@Composable
fun DnsProviderGroupCard(
    providers: List<DnsProvider>,
    selectedProviderId: String?,
    onSelectProvider: (DnsProvider) -> Unit,
    modifier: Modifier = Modifier,
    speedState: DnsSpeedUiState = DnsSpeedUiState(),
    fastest: Set<DnsSpeedTarget> = emptySet(),
    onRetry: (DnsSpeedTarget) -> Unit = {},
) {
    val dividerColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.08f)

    SettingsCard(modifier = modifier) {
        Column {
            providers.forEachIndexed { index, provider ->
                val isSelected = provider.id == selectedProviderId
                val target = remember(provider) { provider.asTarget() }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isSelected) {
                                Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.06f))
                            } else Modifier
                        )
                        .clickable { onSelectProvider(provider) }
                        .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(36.dp)) {
                        if (provider.iconRes != null) {
                            Image(
                                painter = painterResource(id = provider.iconRes),
                                contentDescription = null,
                                modifier = Modifier.size(32.dp).clip(CircleShape)
                            )
                        }
                        if (isSelected) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.align(Alignment.BottomEnd).size(18.dp)
                                    .background(MaterialTheme.colorScheme.surface, CircleShape)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = provider.name,
                                modifier = Modifier.weight(1f, fill = false),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )

                            Spacer(modifier = Modifier.width(8.dp))

                            // Protocol Badge
                            val (badgeBg, badgeTextColor) = when (target.protocol) {
                                DnsProtocol.ODOH -> Color(0xFF8B5CF6).copy(alpha = 0.15f) to Color(0xFF7C3AED)
                                DnsProtocol.DOQ -> Color(0xFFF59E0B).copy(alpha = 0.15f) to Color(0xFFD97706)
                                DnsProtocol.PLAIN -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
                                else -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                            }

                            Surface(
                                color = badgeBg,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = target.protocol.speedLabel(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = badgeTextColor,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(1.dp))
                        Text(
                            text = provider.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        // Only show raw IP for plain UDP DNS (avoids confusing users on DoH/DoQ/ODoH)
                        if (target.protocol == DnsProtocol.PLAIN && provider.ipAddress != "0.0.0.0") {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = provider.ipAddress,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    SpeedReading(target, speedState, target in fastest, onRetry)
                }

                if (index < providers.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = dividerColor
                    )
                }
            }
        }
    }
}
