package app.pwhs.blockads.protonvpn.ui.component

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pwhs.blockads.protonvpn.R
import app.pwhs.blockads.protonvpn.data.ProtonPingResult
import app.pwhs.blockads.protonvpn.ui.ProtonCountryUtils
import app.pwhs.blockads.protonvpn.ui.ProtonImportSheetState
import app.pwhs.blockads.protonvpn.ui.ProtonVpnUiIntent

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProtonImportBottomSheet(
    sheetState: ProtonImportSheetState,
    onIntent: (ProtonVpnUiIntent) -> Unit,
    flagContent: @Composable (countryCode: String, size: Dp) -> Unit,
    canTestWireGuard: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val modalState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showPreview by remember { mutableStateOf(false) }
    val context = LocalContext.current

    val server = sheetState.server
    val countryName = remember(server.exitCountry) { ProtonCountryUtils.countryDisplayName(server.exitCountry) }
    val physical = remember(server) { server.firstAvailablePhysical() }
    val endpointText = remember(physical) {
        physical?.wireGuardEntryIp?.let { "$it:${physical.wireGuardPort}" }.orEmpty()
    }

    ModalBottomSheet(
        onDismissRequest = { onIntent(ProtonVpnUiIntent.DismissImportSheet) },
        sheetState = modalState,
        containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header with inline Test WireGuard button
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                flagContent(server.exitCountry, 44.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    val meta = buildString {
                        append(countryName)
                        server.city?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
                        if (endpointText.isNotEmpty()) append(" • $endpointText")
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                    )
                }
                if (canTestWireGuard) {
                    val wgResult = sheetState.wgPingResult
                    val isTesting = wgResult is ProtonPingResult.Measuring
                    val testColor = when (wgResult) {
                        is ProtonPingResult.Success -> Color(0xFF22C55E)
                        ProtonPingResult.Timeout, is ProtonPingResult.Error -> Color(0xFFEF4444)
                        else -> MaterialTheme.colorScheme.primary
                    }
                    OutlinedButton(
                        onClick = { onIntent(ProtonVpnUiIntent.TestWireGuardInSheet) },
                        enabled = !sheetState.isSubmitting && !isTesting,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = null,
                                tint = testColor,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = when (wgResult) {
                                    is ProtonPingResult.Success -> stringResource(R.string.proton_ping_ms_format, wgResult.latencyMs)
                                    ProtonPingResult.Timeout -> stringResource(R.string.proton_ping_timeout)
                                    is ProtonPingResult.Error -> "Error"
                                    else -> "Ping"
                                },
                                color = testColor,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            // Profile Name
            OutlinedTextField(
                value = sheetState.profileName,
                onValueChange = { onIntent(ProtonVpnUiIntent.SheetProfileNameChanged(it)) },
                label = { Text(stringResource(R.string.proton_sheet_profile_name)) },
                singleLine = true,
                enabled = !sheetState.isSubmitting,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            // DNS Routing Selector
            Text(
                text = stringResource(R.string.proton_sheet_dns_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            DnsOptionCard(
                title = stringResource(R.string.proton_sheet_dns_blockads),
                subtitle = stringResource(R.string.proton_sheet_dns_blockads_desc),
                selected = !sheetState.useProtonDns,
                onClick = { onIntent(ProtonVpnUiIntent.SheetUseProtonDnsChanged(false)) },
            )

            DnsOptionCard(
                title = stringResource(R.string.proton_sheet_dns_proton),
                subtitle = stringResource(R.string.proton_sheet_dns_proton_desc),
                selected = sheetState.useProtonDns,
                onClick = { onIntent(ProtonVpnUiIntent.SheetUseProtonDnsChanged(true)) },
            )

            // Activate Immediately Switch
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable {
                        onIntent(
                            ProtonVpnUiIntent.SheetActivateImmediatelyChanged(!sheetState.activateImmediately)
                        )
                    },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.proton_sheet_activate_now),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(R.string.proton_sheet_activate_now_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = sheetState.activateImmediately,
                        onCheckedChange = {
                            onIntent(ProtonVpnUiIntent.SheetActivateImmediatelyChanged(it))
                        },
                    )
                }
            }

            // Collapsible .conf preview
            val previewText = sheetState.previewConfigText
            if (!previewText.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showPreview = !showPreview }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.proton_sheet_preview_conf),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                            )
                            Icon(
                                imageVector = if (showPreview) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                            )
                        }

                        AnimatedVisibility(visible = showPreview) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp)
                                    .padding(bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = previewText.trim(),
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                val copiedMsg = stringResource(R.string.proton_sheet_copied)
                                TextButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("WireGuard Config", previewText))
                                        Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.align(Alignment.End),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.proton_sheet_copy_conf))
                                }
                            }
                        }
                    }
                }
            }

            // Full-width Primary Import CTA
            Button(
                onClick = { onIntent(ProtonVpnUiIntent.ConfirmImportFromSheet) },
                enabled = !sheetState.isSubmitting && sheetState.profileName.isNotBlank(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF6D4AFF),
                    contentColor = Color.White,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                if (sheetState.isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (sheetState.activateImmediately) {
                            stringResource(R.string.proton_sheet_import_activate)
                        } else {
                            stringResource(R.string.proton_sheet_import_only)
                        },
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun DnsOptionCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RadioButton(selected = selected, onClick = onClick)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
