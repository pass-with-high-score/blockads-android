package app.pwhs.blockads.protonvpn.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.protonvpn.R
import app.pwhs.blockads.protonvpn.data.ProtonSession

@Composable
fun ProtonAccountHeaderCard(
    session: ProtonSession,
    isLoading: Boolean,
    isSyncing: Boolean,
    isPinging: Boolean,
    onRefresh: () -> Unit,
    onPingAll: () -> Unit,
    onSyncImported: () -> Unit,
    onRegenerateKey: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF6D4AFF).copy(alpha = 0.12f),
                modifier = Modifier.size(42.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Image(
                        painter = painterResource(R.drawable.ic_proton_vpn),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = session.username,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = session.planTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF6D4AFF),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(onClick = onPingAll, enabled = !isLoading && !isPinging) {
                if (isPinging) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = Icons.Default.Speed,
                        contentDescription = stringResource(R.string.proton_ping_all),
                    )
                }
            }

            IconButton(onClick = onSyncImported, enabled = !isLoading && !isSyncing) {
                if (isSyncing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = Icons.Default.Sync,
                        contentDescription = stringResource(R.string.proton_sync_imported),
                    )
                }
            }

            Box {
                IconButton(onClick = { menuExpanded = true }, enabled = !isLoading) {
                    Icon(imageVector = Icons.Default.MoreVert, contentDescription = null)
                }
                ProtonIosPopupMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    ProtonIosMenuItem(
                        text = stringResource(R.string.proton_refresh_servers),
                        icon = Icons.Default.Refresh,
                        onClick = {
                            menuExpanded = false
                            onRefresh()
                        },
                    )
                    ProtonIosMenuThinDivider()
                    ProtonIosMenuItem(
                        text = stringResource(R.string.proton_sync_imported),
                        icon = Icons.Default.Sync,
                        onClick = {
                            menuExpanded = false
                            onSyncImported()
                        },
                    )
                    ProtonIosMenuThinDivider()
                    ProtonIosMenuItem(
                        text = stringResource(R.string.proton_regen_key),
                        icon = Icons.Default.Key,
                        onClick = {
                            menuExpanded = false
                            onRegenerateKey()
                        },
                    )
                    ProtonIosMenuGroupDivider()
                    ProtonIosMenuItem(
                        text = stringResource(R.string.proton_sign_out),
                        icon = Icons.AutoMirrored.Filled.Logout,
                        isDestructive = true,
                        onClick = {
                            menuExpanded = false
                            onLogout()
                        },
                    )
                }
            }
        }
    }
}
