package app.pwhs.blockads.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.ui.theme.BlockadsTheme

@Composable
fun UndoSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    SnackbarHost(
        hostState = hostState,
        modifier = modifier,
        snackbar = { data -> UndoSnackbar(snackbarData = data) }
    )
}

@Composable
fun UndoSnackbar(
    snackbarData: SnackbarData,
    modifier: Modifier = Modifier
) {
    val message = snackbarData.visuals.message
    val actionLabel = snackbarData.visuals.actionLabel
    val hasAction = !actionLabel.isNullOrBlank()
    val isSingleActionPill = hasAction && (message.isBlank() || message == actionLabel)

    val containerColor = MaterialTheme.colorScheme.primary
    val contentColor = MaterialTheme.colorScheme.onPrimary

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        if (isSingleActionPill) {
            Surface(
                onClick = { snackbarData.performAction() },
                shape = CircleShape,
                color = containerColor,
                contentColor = contentColor,
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Undo,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = actionLabel!!,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else {
            Surface(
                shape = CircleShape,
                color = containerColor,
                contentColor = contentColor,
                shadowElevation = 6.dp,
                modifier = Modifier.widthIn(max = 360.dp)
            ) {
                Row(
                    modifier = Modifier.padding(
                        start = 16.dp,
                        end = if (hasAction) 6.dp else 16.dp,
                        top = 6.dp,
                        bottom = 6.dp
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!hasAction) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (hasAction) {
                        VerticalDivider(
                            modifier = Modifier.height(16.dp),
                            color = contentColor.copy(alpha = 0.3f)
                        )
                        Surface(
                            onClick = { snackbarData.performAction() },
                            shape = CircleShape,
                            color = contentColor.copy(alpha = 0.18f),
                            contentColor = contentColor
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Undo,
                                    contentDescription = null,
                                    tint = contentColor,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = actionLabel!!,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = contentColor
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private class PreviewSnackbarData(
    override val visuals: SnackbarVisuals
) : SnackbarData {
    override fun performAction() = Unit
    override fun dismiss() = Unit
}

private class PreviewSnackbarVisuals(
    override val message: String,
    override val actionLabel: String?,
    override val withDismissAction: Boolean = false,
    override val duration: SnackbarDuration = SnackbarDuration.Short
) : SnackbarVisuals

@Preview(showBackground = true)
@Composable
private fun UndoSnackbarPillLightPreview() {
    BlockadsTheme(themeMode = AppPreferences.THEME_LIGHT) {
        UndoSnackbar(
            snackbarData = PreviewSnackbarData(
                PreviewSnackbarVisuals(
                    message = "Undo last action",
                    actionLabel = "Undo last action"
                )
            )
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun UndoSnackbarDarkPreview() {
    BlockadsTheme(themeMode = AppPreferences.THEME_DARK) {
        UndoSnackbar(
            snackbarData = PreviewSnackbarData(
                PreviewSnackbarVisuals(
                    message = "Removed rule",
                    actionLabel = "Undo"
                )
            )
        )
    }
}
