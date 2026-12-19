package app.pwhs.blockads.ui.appearance.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.ui.component.BlockAdsNavigationBar
import app.pwhs.blockads.ui.component.FloatingCapsuleBottomBar
import app.pwhs.blockads.ui.component.LiquidGlassPreset
import app.pwhs.blockads.ui.component.LocalLiquidGlassBackdrop
import app.pwhs.blockads.ui.component.LocalLiquidGlassPreset
import app.pwhs.blockads.ui.component.liquidGlassBackdropSource
import app.pwhs.blockads.ui.component.rememberLiquidGlassBackdropState
import app.pwhs.blockads.ui.data.BottomBarScreen
import app.pwhs.blockads.ui.settings.component.SettingsCard

@Composable
fun NavigationGlassPreviewCard(
    screens: List<BottomBarScreen>,
    floatingCapsuleNav: Boolean,
    labelMode: String,
    selectedPreset: String,
    onSelectPreset: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val previewBackdrop = rememberLiquidGlassBackdropState()
    var previewTab by remember { mutableStateOf(screens.firstOrNull() ?: BottomBarScreen.Home) }
    LaunchedEffect(screens) {
        if (previewTab !in screens) {
            previewTab = screens.firstOrNull() ?: BottomBarScreen.Home
        }
    }

    val presets = remember {
        listOf(
            AppPreferences.GLASS_PRESET_CLEAR to R.string.settings_glass_preset_clear,
            AppPreferences.GLASS_PRESET_BALANCED to R.string.settings_glass_preset_balanced,
            AppPreferences.GLASS_PRESET_FROSTED to R.string.settings_glass_preset_frosted,
        )
    }

    SettingsCard(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(
                    if (floatingCapsuleNav) R.string.settings_glass_preview_title
                    else R.string.settings_nav_preview_title
                ),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(
                    if (floatingCapsuleNav) R.string.settings_glass_preview_desc
                    else R.string.settings_nav_preview_desc
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .border(
                        width = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(20.dp),
                    )
                    .consumeWindowInsets(WindowInsets.navigationBars),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .liquidGlassBackdropSource(state = previewBackdrop, enabled = floatingCapsuleNav)
                        .background(
                            if (floatingCapsuleNav) {
                                Brush.linearGradient(
                                    colors = listOf(Color(0xFF1D4ED8), Color(0xFF0EA5E9), Color(0xFF10B981), Color(0xFFF59E0B)),
                                )
                            } else {
                                Brush.verticalGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.surfaceContainerLow,
                                        MaterialTheme.colorScheme.surfaceContainer,
                                    ),
                                )
                            }
                        )
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    val skeletonAlpha = if (floatingCapsuleNav) 0.28f else 0.14f
                    val skeletonColor = if (floatingCapsuleNav) Color.White else MaterialTheme.colorScheme.onSurface
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                modifier = Modifier
                                    .width(84.dp)
                                    .height(22.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(skeletonColor.copy(alpha = skeletonAlpha)),
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(22.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (floatingCapsuleNav) Color.Black.copy(alpha = 0.22f)
                                        else skeletonColor.copy(alpha = 0.08f)
                                    ),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(skeletonColor.copy(alpha = skeletonAlpha * 0.75f)),
                        )
                    }
                }

                if (floatingCapsuleNav) {
                    CompositionLocalProvider(
                        LocalLiquidGlassBackdrop provides previewBackdrop,
                        LocalLiquidGlassPreset provides LiquidGlassPreset.fromKey(selectedPreset),
                    ) {
                        FloatingCapsuleBottomBar(
                            screens = screens,
                            currentTab = previewTab,
                            firewallEnabled = true,
                            labelMode = labelMode,
                            applyNavigationBarsPadding = false,
                            onSelectTab = { previewTab = it },
                        )
                    }
                } else {
                    BlockAdsNavigationBar(
                        screens = screens,
                        currentTab = previewTab,
                        firewallEnabled = true,
                        labelMode = labelMode,
                        floatingCapsule = false,
                        windowInsets = WindowInsets(0, 0, 0, 0),
                        onSelectTab = { previewTab = it },
                    )
                }
            }

            AnimatedVisibility(visible = floatingCapsuleNav) {
                Column {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        presets.forEach { (key, labelRes) ->
                            val isSelected = selectedPreset == key
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
                                    )
                                    .then(
                                        if (isSelected) {
                                            Modifier.border(0.75.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), CircleShape)
                                        } else Modifier
                                    )
                                    .clickable { onSelectPreset(key) }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(labelRes),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
