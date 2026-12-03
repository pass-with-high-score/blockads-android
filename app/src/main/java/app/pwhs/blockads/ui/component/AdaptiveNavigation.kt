package app.pwhs.blockads.ui.component

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pwhs.blockads.ui.data.BottomBarScreen

private const val TABLET_SMALLEST_WIDTH_DP = 600
private const val LANDSCAPE_TWO_PANE_WIDTH_DP = 840

/**
 * Window size in dp, read from the window rather than the device configuration so
 * multi-window and freeform resizes are honoured on both orientations.
 */
@Composable
fun rememberWindowSizeDp(): WindowSizeDp {
    val windowInfo = LocalWindowInfo.current
    val density = LocalDensity.current
    return remember(windowInfo.containerSize, density) {
        with(density) {
            WindowSizeDp(
                width = windowInfo.containerSize.width.toDp(),
                height = windowInfo.containerSize.height.toDp(),
            )
        }
    }
}

@Immutable
data class WindowSizeDp(val width: Dp, val height: Dp)

/**
 * Expanded layouts cover tablets and phone landscape windows wide enough for two panes,
 * so rotating the device or unfolding it reuses the same rail and list-detail layout.
 */
@Composable
fun rememberIsExpandedLayout(): Boolean {
    val window = rememberWindowSizeDp()
    return window.width >= TABLET_SMALLEST_WIDTH_DP.dp ||
        (window.width > window.height && window.width >= LANDSCAPE_TWO_PANE_WIDTH_DP.dp)
}

@Composable
fun rememberIsExpandedLayout(maxWidth: Dp): Boolean {
    val expanded = rememberIsExpandedLayout()
    return expanded && maxWidth >= TABLET_SMALLEST_WIDTH_DP.dp
}

@Composable
fun rememberIsTabletOrFold(): Boolean {
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    return remember(configuration.smallestScreenWidthDp, context) {
        val isTablet = configuration.smallestScreenWidthDp >= TABLET_SMALLEST_WIDTH_DP
        val hasHingeSensor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)
        isTablet || hasHingeSensor
    }
}

@Composable
fun BlockAdsNavigationBar(
    screens: List<BottomBarScreen>,
    currentTab: BottomBarScreen,
    firewallEnabled: Boolean,
    showLabels: Boolean,
    floatingCapsule: Boolean = false,
    onSelectTab: (BottomBarScreen) -> Unit
) {
    CompositionLocalProvider(
        LocalDensity provides Density(
            density = LocalDensity.current.density,
            fontScale = 1f
        )
    ) {
        if (floatingCapsule) {
            FloatingCapsuleBottomBar(
                screens = screens,
                currentTab = currentTab,
                firewallEnabled = firewallEnabled,
                showLabels = false,
                onSelectTab = onSelectTab
            )
        } else {
            val selectedRequester = rememberInitialFocusRequester()
            val barShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassChrome(shape = barShape)
            ) {
                NavigationBar(
                    windowInsets = WindowInsets.navigationBars,
                    containerColor = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ) {
                    screens.forEach { screen ->
                        NavigationBarItem(
                            selected = currentTab == screen,
                            onClick = { onSelectTab(screen) },
                            icon = { NavTabIcon(screen = screen, firewallEnabled = firewallEnabled) },
                            label = if (showLabels) {
                                { NavTabLabel(screen = screen) }
                            } else null,
                            alwaysShowLabel = showLabels,
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                            ),
                            modifier = Modifier
                                .then(
                                    if (currentTab == screen) {
                                        Modifier.focusRequester(selectedRequester)
                                    } else {
                                        Modifier
                                    }
                                )
                                .dpadFocusRing(RoundedCornerShape(16.dp))
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun BlockAdsNavigationRail(
    screens: List<BottomBarScreen>,
    currentTab: BottomBarScreen,
    firewallEnabled: Boolean,
    showLabels: Boolean,
    floatingCapsule: Boolean = false,
    onSelectTab: (BottomBarScreen) -> Unit,
    modifier: Modifier = Modifier
) {
    CompositionLocalProvider(
        LocalDensity provides Density(
            density = LocalDensity.current.density,
            fontScale = 1f
        )
    ) {
        if (floatingCapsule) {
            FloatingCapsuleNavigationRail(
                screens = screens,
                currentTab = currentTab,
                firewallEnabled = firewallEnabled,
                showLabels = false,
                onSelectTab = onSelectTab,
                modifier = modifier
            )
        } else {
            // Phone landscape windows are short, so the rail drops labels instead of clipping.
            val compactRail = rememberWindowSizeDp().height < 480.dp
            val itemLabels = showLabels && !compactRail
            val selectedRequester = rememberInitialFocusRequester()
            NavigationRail(
                modifier = modifier
                    .fillMaxHeight()
                    .glassChrome(shape = RoundedCornerShape(0.dp)),
                windowInsets = WindowInsets.statusBars.union(WindowInsets.navigationBars),
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(vertical = if (compactRail) 8.dp else 12.dp),
                    verticalArrangement = Arrangement.spacedBy(
                        space = if (compactRail) 4.dp else 8.dp,
                        alignment = Alignment.CenterVertically
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    screens.forEach { screen ->
                        NavigationRailItem(
                            selected = currentTab == screen,
                            onClick = { onSelectTab(screen) },
                            icon = { NavTabIcon(screen = screen, firewallEnabled = firewallEnabled) },
                            label = if (itemLabels) {
                                { NavTabLabel(screen = screen) }
                            } else null,
                            alwaysShowLabel = itemLabels,
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                            ),
                            modifier = Modifier
                                .then(
                                    if (currentTab == screen) {
                                        Modifier.focusRequester(selectedRequester)
                                    } else {
                                        Modifier
                                    }
                                )
                                .dpadFocusRing(RoundedCornerShape(16.dp))
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun NavTabIcon(
    screen: BottomBarScreen,
    firewallEnabled: Boolean
) {
    if (screen == BottomBarScreen.Firewall && firewallEnabled) {
        BurningFireIcon(contentDescription = stringResource(screen.labelRes))
    } else {
        Icon(
            painter = painterResource(screen.icon),
            contentDescription = stringResource(screen.labelRes),
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
internal fun NavTabLabel(screen: BottomBarScreen) {
    Text(
        text = stringResource(screen.labelRes),
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = LocalTextStyle.current.copy(
            fontSize = 10.5.sp,
            letterSpacing = (-0.2).sp
        )
    )
}
