package app.pwhs.blockads.ui.settings.component

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ContactSupport
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.component.AppModalBottomSheet
import app.pwhs.blockads.utils.FeedbackType
import app.pwhs.blockads.utils.SupportIntentHelper

@Composable
fun SettingsTopBarActions(
    onOpenSupport: () -> Unit,
    onDonateClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.padding(end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            onClick = onDonateClick,
            shape = CircleShape,
            color = Color(0xFFE11D48).copy(alpha = 0.12f),
            border = BorderStroke(1.dp, Color(0xFFE11D48).copy(alpha = 0.28f)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Favorite,
                    contentDescription = null,
                    tint = Color(0xFFE11D48),
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.settings_donate_short),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFE11D48),
                )
            }
        }
        IconButton(onClick = onOpenSupport) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ContactSupport,
                contentDescription = stringResource(R.string.support_sheet_title),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SupportBottomSheet(
    onOpenFeedback: (FeedbackType) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Forum,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(28.dp),
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.support_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(16.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Column {
                    SupportRow(
                        icon = Icons.Default.HelpOutline,
                        iconTint = Color(0xFF0EA5E9),
                        title = stringResource(R.string.support_item_faq_title),
                        subtitle = stringResource(R.string.support_item_faq_desc),
                        onClick = {
                            onDismiss()
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, "https://github.com/pass-with-high-score/blockads-android#readme".toUri())
                                )
                            }
                        },
                    )
                    SupportDivider()
                    SupportRow(
                        icon = Icons.Default.ReportProblem,
                        iconTint = Color(0xFFF59E0B),
                        title = stringResource(R.string.support_item_missed_ad_title),
                        subtitle = stringResource(R.string.support_item_missed_ad_desc),
                        onClick = {
                            onDismiss()
                            onOpenFeedback(FeedbackType.MISSED_AD)
                        },
                    )
                    SupportDivider()
                    SupportRow(
                        icon = Icons.Default.BugReport,
                        iconTint = Color(0xFFEF4444),
                        title = stringResource(R.string.support_item_bug_title),
                        subtitle = stringResource(R.string.support_item_bug_desc),
                        onClick = {
                            onDismiss()
                            onOpenFeedback(FeedbackType.BUG)
                        },
                    )
                    SupportDivider()
                    SupportRow(
                        icon = Icons.Default.AutoAwesome,
                        iconTint = Color(0xFF8B5CF6),
                        title = stringResource(R.string.support_item_feature_title),
                        subtitle = stringResource(R.string.support_item_feature_desc),
                        onClick = {
                            onDismiss()
                            onOpenFeedback(FeedbackType.FEATURE)
                        },
                    )
                    SupportDivider()
                    SupportRow(
                        icon = Icons.Default.ThumbUp,
                        iconTint = Color(0xFF16A34A),
                        title = stringResource(R.string.support_item_rate_title),
                        subtitle = stringResource(R.string.support_item_rate_desc),
                        onClick = {
                            onDismiss()
                            SupportIntentHelper.openPlayStore(context)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SupportDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        thickness = 0.5.dp,
    )
}

@Composable
private fun SupportRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
