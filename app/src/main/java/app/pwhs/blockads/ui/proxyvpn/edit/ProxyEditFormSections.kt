package app.pwhs.blockads.ui.proxyvpn.edit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import app.pwhs.blockads.ui.component.LiquidGlassSwitch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.data.entities.ProxyProtocol

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
fun ProxyQuickImportCard(
    onPasteLink: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ContentPaste,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(10.dp)
                        .size(20.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(R.string.proxy_quick_import_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.proxy_quick_import_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = onPasteLink,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.proxy_action_paste_link),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProtocolSelector(
    selectedProtocol: ProxyProtocol,
    onProtocolSelect: (ProxyProtocol) -> Unit,
    modifier: Modifier = Modifier,
    useFlowLayout: Boolean = false
) {
    val protocols = remember {
        listOf(
            ProxyProtocol.VLESS,
            ProxyProtocol.VMESS,
            ProxyProtocol.SHADOWSOCKS,
            ProxyProtocol.TROJAN,
            ProxyProtocol.HYSTERIA2,
            ProxyProtocol.TUIC,
            ProxyProtocol.MASQUE,
            ProxyProtocol.SOCKS5,
            ProxyProtocol.SOCKS4,
            ProxyProtocol.HTTP,
            ProxyProtocol.HTTPS,
            ProxyProtocol.SSH
        )
    }

    if (useFlowLayout) {
        FlowRow(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            protocols.forEach { protocol ->
                FilterChip(
                    selected = selectedProtocol == protocol,
                    onClick = { onProtocolSelect(protocol) },
                    label = { Text(protocol.displayName) },
                    shape = RoundedCornerShape(10.dp)
                )
            }
        }
    } else {
        LazyRow(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(protocols) { protocol ->
                FilterChip(
                    selected = selectedProtocol == protocol,
                    onClick = { onProtocolSelect(protocol) },
                    label = { Text(protocol.displayName) },
                    shape = RoundedCornerShape(10.dp)
                )
            }
        }
    }
}

@Composable
fun BasicConfigCard(
    state: ProxyEditUiState,
    onIntent: (ProxyEditIntent) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = state.name,
                onValueChange = { onIntent(ProxyEditIntent.SetName(it)) },
                label = { Text(stringResource(R.string.proxy_field_remark)) },
                placeholder = { Text(stringResource(R.string.proxy_field_remark_placeholder)) },
                shape = ProxyFieldShape,
                colors = proxyFieldColors(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = state.server,
                    onValueChange = { onIntent(ProxyEditIntent.SetServer(it)) },
                    label = { Text(stringResource(R.string.proxy_field_server)) },
                    placeholder = { Text(stringResource(R.string.proxy_field_server_placeholder)) },
                    shape = ProxyFieldShape,
                    colors = proxyFieldColors(),
                    isError = state.errors.containsKey(ProxyEditViewModel.KEY_SERVER),
                    supportingText = state.errors[ProxyEditViewModel.KEY_SERVER]?.let { { Text(it) } },
                    singleLine = true,
                    modifier = Modifier.weight(0.68f)
                )

                OutlinedTextField(
                    value = state.port,
                    onValueChange = { onIntent(ProxyEditIntent.SetPort(it)) },
                    label = { Text(stringResource(R.string.proxy_field_port)) },
                    shape = ProxyFieldShape,
                    colors = proxyFieldColors(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = state.errors.containsKey(ProxyEditViewModel.KEY_PORT),
                    supportingText = state.errors[ProxyEditViewModel.KEY_PORT]?.let { { Text(it) } },
                    singleLine = true,
                    modifier = Modifier.weight(0.32f)
                )
            }
        }
    }
}

@Composable
fun TransportCard(
    state: ProxyEditUiState,
    onIntent: (ProxyEditIntent) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.proxy_field_network),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !state.network.equals("ws", ignoreCase = true),
                    onClick = { onIntent(ProxyEditIntent.SetNetwork("tcp")) },
                    label = { Text(stringResource(R.string.proxy_transport_tcp)) },
                    shape = RoundedCornerShape(10.dp)
                )
                FilterChip(
                    selected = state.network.equals("ws", ignoreCase = true),
                    onClick = { onIntent(ProxyEditIntent.SetNetwork("ws")) },
                    label = { Text(stringResource(R.string.proxy_transport_ws)) },
                    shape = RoundedCornerShape(10.dp)
                )
            }

            AnimatedVisibility(visible = state.network.equals("ws", ignoreCase = true)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = state.wsPath,
                        onValueChange = { onIntent(ProxyEditIntent.SetWsPath(it)) },
                        label = { Text(stringResource(R.string.proxy_field_ws_path)) },
                        placeholder = { Text("/") },
                        shape = ProxyFieldShape,
                        colors = proxyFieldColors(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = state.wsHost,
                        onValueChange = { onIntent(ProxyEditIntent.SetWsHost(it)) },
                        label = { Text(stringResource(R.string.proxy_field_ws_host)) },
                        placeholder = { Text("example.com") },
                        shape = ProxyFieldShape,
                        colors = proxyFieldColors(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
fun TlsRealityCard(
    state: ProxyEditUiState,
    onIntent: (ProxyEditIntent) -> Unit,
    modifier: Modifier = Modifier,
    onReadClipboard: () -> String = { "" },
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = state.sni,
                onValueChange = { onIntent(ProxyEditIntent.SetSni(it)) },
                label = { Text(stringResource(R.string.proxy_field_sni)) },
                shape = ProxyFieldShape,
                colors = proxyFieldColors(),
                placeholder = { Text(state.server.ifEmpty { "example.com" }) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.proxy_field_allow_insecure),
                    style = MaterialTheme.typography.bodyMedium
                )
                LiquidGlassSwitch(
                    checked = state.allowInsecure,
                    onCheckedChange = { onIntent(ProxyEditIntent.SetAllowInsecure(it)) }
                )
            }

            if (state.security.equals("reality", ignoreCase = true)) {
                DropdownField(
                    label = stringResource(R.string.proxy_field_fingerprint),
                    options = listOf("chrome", "firefox", "safari", "edge", "random"),
                    selected = state.fingerprint,
                    onSelected = { onIntent(ProxyEditIntent.SetFingerprint(it)) }
                )
                OutlinedTextField(
                    value = state.publicKey,
                    onValueChange = { onIntent(ProxyEditIntent.SetPublicKey(it)) },
                    label = { Text(stringResource(R.string.proxy_field_public_key)) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    trailingIcon = {
                        IconButton(onClick = {
                            val clip = onReadClipboard().trim()
                            if (clip.isNotEmpty()) onIntent(ProxyEditIntent.SetPublicKey(clip))
                        }) {
                            Icon(
                                imageVector = Icons.Default.ContentPaste,
                                contentDescription = stringResource(R.string.wireguard_action_paste),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    },
                    shape = ProxyFieldShape,
                    colors = proxyFieldColors(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = state.shortId,
                        onValueChange = { onIntent(ProxyEditIntent.SetShortId(it)) },
                        label = { Text(stringResource(R.string.proxy_field_short_id)) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        shape = ProxyFieldShape,
                        colors = proxyFieldColors(),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = state.spiderX,
                        onValueChange = { onIntent(ProxyEditIntent.SetSpiderX(it)) },
                        label = { Text(stringResource(R.string.proxy_field_spider_x)) },
                        shape = ProxyFieldShape,
                        colors = proxyFieldColors(),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
fun RawJsonCard(
    isRawMode: Boolean,
    rawJson: String,
    error: String?,
    onToggle: (Boolean) -> Unit,
    onChangeJson: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.proxy_raw_json_toggle),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                LiquidGlassSwitch(
                    checked = isRawMode,
                    onCheckedChange = onToggle
                )
            }

            AnimatedVisibility(visible = isRawMode) {
                OutlinedTextField(
                    value = rawJson,
                    onValueChange = onChangeJson,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    shape = ProxyFieldShape,
                    colors = proxyFieldColors(),
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    minLines = 8,
                    maxLines = 14,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
