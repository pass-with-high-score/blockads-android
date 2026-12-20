package app.pwhs.blockads.ui.wireguard.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.wireguard.PeerFormState
import app.pwhs.blockads.ui.wireguard.WireGuardEditErrors

private const val ALLOWED_IPS_ALL = "0.0.0.0/0, ::/0"
private const val ALLOWED_IPS_IPV4 = "0.0.0.0/0"
private const val KEEPALIVE_RECOMMENDED = "25"

@Composable
fun WireGuardPeerCard(
    index: Int,
    peer: PeerFormState,
    errors: WireGuardEditErrors,
    canDelete: Boolean,
    onUpdate: ((PeerFormState) -> PeerFormState) -> Unit,
    onDelete: () -> Unit,
    onReadClipboard: () -> String,
    modifier: Modifier = Modifier,
) {
    val pskError = errors["peer.${peer.rowId}.presharedKey"]
    val keepaliveError = errors["peer.${peer.rowId}.persistentKeepalive"]
    var showOptional by remember(peer.rowId) {
        mutableStateOf(
            peer.presharedKey.isNotBlank() ||
                peer.persistentKeepalive.isNotBlank() ||
                pskError != null ||
                keepaliveError != null
        )
    }
    var pskVisible by remember(peer.rowId) { mutableStateOf(false) }

    LaunchedEffect(pskError, keepaliveError) {
        if (pskError != null || keepaliveError != null) {
            showOptional = true
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = WireGuardCardShape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        ),
    ) {
        FormColumn {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                ) {
                    Text(
                        text = stringResource(R.string.wireguard_peer_numbered, index + 1),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                if (canDelete) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = stringResource(R.string.wireguard_action_remove_peer),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            WireGuardField(
                value = peer.publicKey,
                label = stringResource(R.string.wireguard_field_public_key),
                error = errors["peer.${peer.rowId}.publicKey"],
                singleLine = true,
                monospace = true,
                trailingIcon = {
                    IconButton(onClick = {
                        val clip = onReadClipboard().trim()
                        if (clip.isNotEmpty()) onUpdate { it.copy(publicKey = clip) }
                    }) {
                        Icon(
                            imageVector = Icons.Default.ContentPaste,
                            contentDescription = stringResource(R.string.wireguard_action_paste),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                },
                onChange = { v -> onUpdate { it.copy(publicKey = v) } },
            )
            WireGuardField(
                value = peer.endpoint,
                label = stringResource(R.string.wireguard_field_endpoint),
                placeholder = "vpn.example.com:51820",
                error = errors["peer.${peer.rowId}.endpoint"],
                singleLine = true,
                onChange = { v -> onUpdate { it.copy(endpoint = v) } },
            )
            WireGuardField(
                value = peer.allowedIPs,
                label = stringResource(R.string.wireguard_field_allowed_ips),
                placeholder = ALLOWED_IPS_ALL,
                error = errors["peer.${peer.rowId}.allowedIPs"],
                onChange = { v -> onUpdate { it.copy(allowedIPs = v) } },
            )

            val normalizedAllowed = peer.allowedIPs.split(",").map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = normalizedAllowed == ALLOWED_IPS_ALL,
                    onClick = { onUpdate { it.copy(allowedIPs = ALLOWED_IPS_ALL) } },
                    label = { Text(stringResource(R.string.wireguard_allowed_ips_all)) },
                    shape = RoundedCornerShape(10.dp),
                )
                FilterChip(
                    selected = normalizedAllowed == ALLOWED_IPS_IPV4,
                    onClick = { onUpdate { it.copy(allowedIPs = ALLOWED_IPS_IPV4) } },
                    label = { Text(stringResource(R.string.wireguard_allowed_ips_ipv4)) },
                    shape = RoundedCornerShape(10.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { showOptional = !showOptional }
                    .padding(vertical = 6.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.wireguard_peer_optional_settings),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    imageVector = if (showOptional) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }

            AnimatedVisibility(visible = showOptional) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    WireGuardField(
                        value = peer.presharedKey,
                        label = stringResource(R.string.wireguard_field_preshared_key),
                        error = pskError,
                        singleLine = true,
                        monospace = true,
                        visualTransformation = if (pskVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { pskVisible = !pskVisible }) {
                                Icon(
                                    imageVector = if (pskVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = stringResource(R.string.wireguard_action_toggle_key),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        },
                        onChange = { v -> onUpdate { it.copy(presharedKey = v) } },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WireGuardField(
                            value = peer.persistentKeepalive,
                            label = stringResource(R.string.wireguard_field_persistent_keepalive),
                            error = keepaliveError,
                            keyboard = KeyboardType.Number,
                            singleLine = true,
                            onChange = { v -> onUpdate { it.copy(persistentKeepalive = v) } },
                            modifier = Modifier.weight(1f),
                        )
                        FilterChip(
                            selected = peer.persistentKeepalive.trim() == KEEPALIVE_RECOMMENDED,
                            onClick = { onUpdate { it.copy(persistentKeepalive = KEEPALIVE_RECOMMENDED) } },
                            label = { Text("${KEEPALIVE_RECOMMENDED}s") },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
