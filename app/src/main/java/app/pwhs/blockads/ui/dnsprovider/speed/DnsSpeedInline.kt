package app.pwhs.blockads.ui.dnsprovider.speed

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.data.entities.DnsProviders
import app.pwhs.blockads.ui.dnsprovider.component.DnsProviderGroupCard
import app.pwhs.blockads.ui.theme.BlockadsTheme

@Composable
internal fun SpeedControls(
    targets: List<DnsSpeedTarget>,
    state: DnsSpeedUiState,
    onIntent: (DnsSpeedIntent) -> Unit,
) {
    if (state.running) {
        val done = state.total - state.pending.size
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.dns_speed_progress, done, state.total), Modifier.weight(1f))
            TextButton(onClick = { onIntent(DnsSpeedIntent.Cancel) }) { Text(stringResource(R.string.cancel)) }
        }
        LinearProgressIndicator(progress = { done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
        return
    }
    FilledTonalButton(
        onClick = { onIntent(DnsSpeedIntent.Start(targets)) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
    ) {
        Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(
            stringResource(if (state.results.isEmpty()) R.string.dns_speed_title else R.string.dns_speed_all),
            modifier = Modifier.padding(start = 8.dp),
        )
    }
    if (state.results.isEmpty()) {
        Text(
            stringResource(R.string.dns_speed_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun SpeedReading(
    target: DnsSpeedTarget,
    state: DnsSpeedUiState,
    fastest: Boolean,
    onRetry: (DnsSpeedTarget) -> Unit,
) {
    val result = state.results[target]
    if (target !in state.pending && result == null) return
    Column(
        modifier = Modifier.padding(start = 6.dp)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp, maxWidth = 100.dp)
            .clickable(
                enabled = !state.running,
                role = Role.Button,
                onClickLabel = stringResource(R.string.dns_speed_test_one, target.displayName(), target.protocol.speedLabel()),
            ) { onRetry(target) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        if (result == null) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = when (result) {
                    is DnsSpeedResult.Success -> stringResource(R.string.proxy_ping_ms, result.milliseconds)
                    DnsSpeedResult.Timeout -> stringResource(R.string.proxy_ping_timeout)
                    DnsSpeedResult.Refused -> stringResource(R.string.sni_proxy_fail_refused)
                    DnsSpeedResult.Failed -> stringResource(R.string.dns_speed_failed)
                },
                modifier = Modifier.weight(1f, fill = false),
                color = if (result is DnsSpeedResult.Success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
        }
        if (fastest) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(6.dp)) {
                Text(
                    stringResource(R.string.dns_speed_fastest),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun DnsSpeedTarget.displayName() = if (id == AppPreferences.CUSTOM_DNS_PROVIDER_ID) {
    stringResource(R.string.dns_custom_title)
} else name

@Composable
internal fun DnsProtocol.speedLabel() = when (this) {
    DnsProtocol.PLAIN -> stringResource(R.string.dns_speed_plain)
    DnsProtocol.DOH -> stringResource(R.string.dns_doh_badge)
    DnsProtocol.DOH3 -> "DoH3"
    DnsProtocol.DOT -> "DoT"
    DnsProtocol.DOQ -> "DoQ"
    DnsProtocol.ODOH -> "ODoH"
}

@Preview(showBackground = true, widthDp = 328)
@Preview(showBackground = true, widthDp = 380, fontScale = 1.2f)
@Composable
private fun SpeedPreview() {
    val providers = listOf(DnsProviders.SYSTEM, DnsProviders.ADGUARD_STAMP, DnsProviders.CLOUDFLARE)
    val targets = providers.map { it.asTarget() }
    val state = DnsSpeedUiState(results = mapOf(
        targets[0] to DnsSpeedResult.Timeout,
        targets[1] to DnsSpeedResult.Success(34),
        targets[2] to DnsSpeedResult.Success(22),
    ))
    BlockadsTheme {
        DnsProviderGroupCard(
            providers = providers,
            selectedProviderId = DnsProviders.CLOUDFLARE.id,
            onSelectProvider = {},
            speedState = state,
            fastest = state.fastestBuiltIn(providers),
        )
    }
}
