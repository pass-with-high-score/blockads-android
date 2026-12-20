package app.pwhs.blockads.ui.proxyvpn.component

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.protonvpn.R as ProtonR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddProxyChoiceBottomSheet(
    onDismiss: () -> Unit,
    onImportLink: () -> Unit,
    onImportFile: () -> Unit,
    onAddCustomWireGuard: () -> Unit = {},
    onAddCustom: () -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenProtonVpn: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Text(
                text = stringResource(R.string.proxy_add_choice_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(16.dp))

            ChoiceOptionCard(
                icon = Icons.Default.ContentPaste,
                title = stringResource(R.string.proxy_add_choice_import),
                desc = stringResource(R.string.proxy_add_choice_import_desc),
                onClick = {
                    onDismiss()
                    onImportLink()
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            ChoiceOptionCard(
                icon = Icons.Default.FileOpen,
                title = stringResource(R.string.proxy_add_choice_wireguard_file),
                desc = stringResource(R.string.proxy_add_choice_wireguard_file_desc),
                onClick = {
                    onDismiss()
                    onImportFile()
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            ChoiceOptionCard(
                icon = Icons.Default.VpnKey,
                title = stringResource(R.string.proxy_add_choice_wireguard_manual),
                desc = stringResource(R.string.proxy_add_choice_wireguard_manual_desc),
                onClick = {
                    onDismiss()
                    onAddCustomWireGuard()
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            ChoiceOptionCard(
                icon = Icons.Default.Tune,
                title = stringResource(R.string.proxy_add_choice_custom),
                desc = stringResource(R.string.proxy_add_choice_custom_desc),
                onClick = {
                    onDismiss()
                    onAddCustom()
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            ChoiceOptionCard(
                icon = Icons.Default.RssFeed,
                title = stringResource(R.string.proxy_add_choice_subscriptions),
                desc = stringResource(R.string.proxy_add_choice_subscriptions_desc),
                onClick = {
                    onDismiss()
                    onOpenSubscriptions()
                }
            )

            if (onOpenProtonVpn != null) {
                Spacer(modifier = Modifier.height(10.dp))

                ChoiceOptionCard(
                    painter = painterResource(ProtonR.drawable.ic_proton_vpn),
                    iconContainerColor = Color(0xFF6D4AFF).copy(alpha = 0.14f),
                    title = stringResource(ProtonR.string.proton_title),
                    desc = stringResource(ProtonR.string.proton_choice_desc),
                    onClick = {
                        onDismiss()
                        onOpenProtonVpn()
                    }
                )
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

@Composable
private fun ChoiceOptionCard(
    title: String,
    desc: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    painter: Painter? = null,
    iconContainerColor: Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.size(44.dp),
                shape = RoundedCornerShape(12.dp),
                color = iconContainerColor
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (painter != null) {
                        Image(
                            painter = painter,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp)
                        )
                    } else if (icon != null) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
