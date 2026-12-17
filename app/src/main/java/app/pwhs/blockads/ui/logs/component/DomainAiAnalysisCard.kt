package app.pwhs.blockads.ui.logs.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.theme.DangerRed
import app.pwhs.blockads.ui.theme.TextSecondary
import app.pwhs.blockads.ui.theme.WhitelistAmber
import app.pwhs.blockads.utils.AiDomainClassifier
import app.pwhs.blockads.utils.AiSignal
import kotlin.math.roundToInt

private val AiAccentPurple = Color(0xFF7C3AED)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DomainAiAnalysisCard(
    domain: String,
    isBlocked: Boolean,
    isWhitelisted: Boolean,
    onBlockDomain: () -> Unit,
    onWhitelistDomain: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val verdict = remember(domain) {
        if (domain.isBlank() || !domain.contains('.') || AiDomainClassifier.isIpAddress(domain)) null
        else AiDomainClassifier.getOrLoad(context)?.classify(domain)
    } ?: return

    val percent = (verdict.score * 100f).roundToInt().coerceIn(0, 100)
    val (verdictLabel, verdictColor) = when {
        verdict.isAd -> stringResource(R.string.log_ai_verdict_ad) to DangerRed
        verdict.score >= 0.45f -> stringResource(R.string.log_ai_verdict_suspicious) to WhitelistAmber
        else -> stringResource(R.string.log_ai_verdict_safe) to MaterialTheme.colorScheme.primary
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = AiAccentPurple,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.log_ai_analysis_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(verdictColor.copy(alpha = 0.14f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "$percent% · $verdictLabel",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = verdictColor
                    )
                }
            }

            LinearProgressIndicator(
                progress = { verdict.score.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = verdictColor,
                trackColor = verdictColor.copy(alpha = 0.14f)
            )

            if (verdict.signals.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    verdict.signals.forEach { signal ->
                        val isPositiveSafe = signal == AiSignal.SAFE_SERVICE_PREFIX
                        val chipColor = if (isPositiveSafe) MaterialTheme.colorScheme.primary else TextSecondary
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(chipColor.copy(alpha = 0.10f))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = signalLabel(signal),
                                style = MaterialTheme.typography.labelSmall,
                                color = chipColor
                            )
                        }
                    }
                }
            }

            val showBlockSuggestion = verdict.isAd && !isBlocked && !isWhitelisted
            val showWhitelistSuggestion = !verdict.isAd && verdict.score < 0.35f && isBlocked && !isWhitelisted
            if (showBlockSuggestion || showWhitelistSuggestion) {
                FilledTonalButton(
                    onClick = if (showBlockSuggestion) onBlockDomain else onWhitelistDomain,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        imageVector = if (showBlockSuggestion) Icons.Rounded.Block else Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (showBlockSuggestion) R.string.log_ai_suggest_block
                            else R.string.log_ai_suggest_whitelist
                        ),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun signalLabel(signal: AiSignal): String = when (signal) {
    AiSignal.AD_KEYWORD -> stringResource(R.string.log_ai_signal_ad_keyword)
    AiSignal.SUBDOMAIN_AD -> stringResource(R.string.log_ai_signal_subdomain_ad)
    AiSignal.SUSPICIOUS_TLD -> stringResource(R.string.log_ai_signal_suspicious_tld)
    AiSignal.HIGH_ENTROPY -> stringResource(R.string.log_ai_signal_high_entropy)
    AiSignal.SAFE_SERVICE_PREFIX -> stringResource(R.string.log_ai_signal_safe_prefix)
}
