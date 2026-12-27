package app.pwhs.blockads.ui.settings.component

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.core.content.ContextCompat
import app.pwhs.blockads.R
import app.pwhs.blockads.service.AdBlockTileService
import app.pwhs.blockads.ui.component.AppModalBottomSheet
import app.pwhs.blockads.widget.AdBlockWidgetProvider
import app.pwhs.blockads.widget.BrowserWidgetProvider

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddWidgetsBottomSheet(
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_widgets_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            WidgetPinCard(
                icon = Icons.Default.Shield,
                iconTint = Color(0xFF16A34A),
                title = stringResource(R.string.settings_widget_protection_title),
                description = stringResource(R.string.widget_description),
                onAdd = {
                    requestPinWidget(context, AdBlockWidgetProvider::class.java)
                },
            )

            WidgetPinCard(
                icon = Icons.Default.Search,
                iconTint = Color(0xFF2563EB),
                title = stringResource(R.string.widget_browser_name),
                description = stringResource(R.string.widget_browser_description),
                onAdd = {
                    requestPinWidget(context, BrowserWidgetProvider::class.java)
                },
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                WidgetPinCard(
                    icon = Icons.Default.Tune,
                    iconTint = Color(0xFF7C3AED),
                    title = stringResource(R.string.settings_quick_tile_title),
                    description = stringResource(R.string.settings_quick_tile_desc),
                    onAdd = {
                        requestAddQuickTile(context)
                    },
                )
            }
        }
    }
}

@Composable
private fun WidgetPinCard(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    description: String,
    onAdd: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(iconTint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            FilledTonalButton(onClick = onAdd) {
                Text(stringResource(R.string.settings_widget_add))
            }
        }
    }
}

private fun requestPinWidget(
    context: Context,
    providerClass: Class<out AppWidgetProvider>,
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val manager = AppWidgetManager.getInstance(context)
        if (manager.isRequestPinAppWidgetSupported) {
            val accepted = manager.requestPinAppWidget(
                ComponentName(context, providerClass),
                null,
                null,
            )
            if (accepted) return
        }
    }
    Toast.makeText(
        context,
        context.getString(R.string.settings_widget_pin_unsupported),
        Toast.LENGTH_LONG,
    ).show()
}

private fun requestAddQuickTile(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val statusBarManager = context.getSystemService(StatusBarManager::class.java) ?: return
    statusBarManager.requestAddTileService(
        ComponentName(context, AdBlockTileService::class.java),
        context.getString(R.string.app_name),
        Icon.createWithResource(context, R.drawable.ic_notif_shield_active),
        ContextCompat.getMainExecutor(context),
    ) { result ->
        if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
            result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
        ) {
            Toast.makeText(
                context,
                context.getString(R.string.settings_quick_tile_added),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
}
