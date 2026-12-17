package app.pwhs.blockads.ui.domainrules.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.utils.SniProbeFailureReason
import app.pwhs.blockads.utils.SniProxyProbeStatus

@Composable
internal fun SniProbeStatusPill(
    status: SniProxyProbeStatus?,
    onClick: () -> Unit
) {
    val isChecking = status is SniProxyProbeStatus.Checking
    val containerColor = when (status) {
        is SniProxyProbeStatus.Alive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f)
        is SniProxyProbeStatus.Dead -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
        else -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.75f)
    }
    val contentColor = when (status) {
        is SniProxyProbeStatus.Alive -> MaterialTheme.colorScheme.primary
        is SniProxyProbeStatus.Dead -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = when (status) {
        null -> stringResource(R.string.sni_proxy_test_one)
        is SniProxyProbeStatus.Checking -> stringResource(R.string.sni_proxy_status_checking)
        is SniProxyProbeStatus.Alive -> stringResource(R.string.sni_proxy_status_alive, status.latencyMs)
        is SniProxyProbeStatus.Dead -> {
            val reasonText = when (status.reason) {
                SniProbeFailureReason.TIMEOUT -> stringResource(R.string.sni_proxy_fail_timeout)
                SniProbeFailureReason.REFUSED -> stringResource(R.string.sni_proxy_fail_refused)
                SniProbeFailureReason.RESET -> stringResource(R.string.sni_proxy_fail_reset)
                SniProbeFailureReason.SSL_ERROR -> stringResource(R.string.sni_proxy_fail_ssl)
                SniProbeFailureReason.HTTP_ERROR -> status.detail ?: stringResource(R.string.sni_proxy_fail_http)
                SniProbeFailureReason.INVALID_TARGET -> stringResource(R.string.sni_proxy_fail_invalid)
                SniProbeFailureReason.UNKNOWN -> stringResource(R.string.sni_proxy_fail_unknown)
            }
            stringResource(R.string.sni_proxy_status_dead, reasonText)
        }
    }
    val pillShape = RoundedCornerShape(8.dp)
    Surface(
        modifier = Modifier
            .clip(pillShape)
            .clickable(enabled = !isChecking, onClick = onClick),
        shape = pillShape,
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            when (status) {
                is SniProxyProbeStatus.Checking -> CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.75.dp,
                    color = contentColor
                )
                is SniProxyProbeStatus.Alive -> Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(13.dp)
                )
                is SniProxyProbeStatus.Dead -> Icon(
                    imageVector = Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(13.dp)
                )
                null -> Icon(
                    imageVector = Icons.Default.NetworkCheck,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (status != null) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun SniMetaPill(
    icon: ImageVector,
    text: String,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
