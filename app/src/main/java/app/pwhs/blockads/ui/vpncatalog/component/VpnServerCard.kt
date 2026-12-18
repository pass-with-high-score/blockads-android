package app.pwhs.blockads.ui.vpncatalog.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.ui.proxyvpn.component.CountryFlag
import app.pwhs.blockads.ui.theme.TextSecondary
import app.pwhs.shared.data.entities.VpnServerEntry

@Composable
fun VpnServerCard(
    server: VpnServerEntry,
    isTesting: Boolean,
    isBusy: Boolean,
    isConnectable: Boolean,
    onConnect: () -> Unit,
    onTest: () -> Unit,
    onCredentials: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (server.countryCode.isNotBlank()) {
                    CountryFlag(countryCode = server.countryCode, modifier = Modifier.size(24.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = listOf(server.provider, server.application, server.country)
                            .filter { it.isNotBlank() }
                            .joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete",
                        tint = TextSecondary.copy(alpha = 0.7f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Text(
                text = "${server.host}:${server.port} · ${server.protocol.uppercase()}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (server.zeroLogging) {
                    BadgeText("Zero-log", MaterialTheme.colorScheme.primary)
                }
                val latency = server.latencyMs
                if (latency != null) {
                    BadgeText("${latency} ms", MaterialTheme.colorScheme.secondary)
                }
                server.availabilityPercent?.let { pct ->
                    BadgeText("$pct% online", MaterialTheme.colorScheme.tertiary)
                }
                if (server.activeSessions > 0) {
                    BadgeText("${server.activeSessions} sessions", TextSecondary)
                }
                if (server.hasSavedCredentials) {
                    BadgeText("Credentials saved", MaterialTheme.colorScheme.primary)
                }
                if (server.openVpnConfig.isNotBlank() || server.wireGuardConfig.isNotBlank()) {
                    BadgeText("Config captured", MaterialTheme.colorScheme.primary)
                }
            }

            if (server.notes.isNotBlank()) {
                Text(
                    text = server.notes,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (isConnectable) {
                    Button(
                        onClick = onConnect,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(if (isBusy) "Connecting…" else "Connect")
                    }
                } else {
                    Text(
                        text = "${server.protocol.uppercase()} needs config",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                TextButton(onClick = onTest, enabled = !isTesting) {
                    Text(if (isTesting) "Testing…" else "Test")
                }
                TextButton(onClick = onCredentials) {
                    Text("Credentials")
                }
            }
        }
    }
}

@Composable
private fun BadgeText(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        fontWeight = FontWeight.Medium
    )
}
