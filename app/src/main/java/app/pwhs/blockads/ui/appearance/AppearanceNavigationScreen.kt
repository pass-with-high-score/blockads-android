package app.pwhs.blockads.ui.appearance

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.appearance.component.AppearanceScaffold
import app.pwhs.blockads.ui.appearance.component.BottomNavTabsEditorCard
import app.pwhs.blockads.ui.appearance.component.NavigationCard
import app.pwhs.blockads.ui.appearance.component.NavigationGlassPreviewCard
import app.pwhs.blockads.ui.component.rememberIsTabletOrFold
import org.koin.androidx.compose.koinViewModel

@Composable
fun AppearanceNavigationScreen(
    modifier: Modifier = Modifier,
    showBackButton: Boolean = true,
    onNavigateBack: () -> Unit = {},
    viewModel: AppearanceViewModel = koinViewModel()
) {
    val labelMode by viewModel.bottomNavLabelMode.collectAsStateWithLifecycle()
    val activeTabs by viewModel.bottomNavTabs.collectAsStateWithLifecycle()
    val isCustomTabs by viewModel.isCustomBottomNavTabs.collectAsStateWithLifecycle()
    val startTabId by viewModel.bottomNavStartTab.collectAsStateWithLifecycle()
    val navRailPosition by viewModel.navRailPosition.collectAsStateWithLifecycle()
    val floatingCapsuleNav by viewModel.floatingCapsuleNav.collectAsStateWithLifecycle()
    val liquidGlassPreset by viewModel.liquidGlassPreset.collectAsStateWithLifecycle()
    val isTabletOrFold = rememberIsTabletOrFold()

    AppearanceScaffold(
        title = stringResource(R.string.settings_navigation),
        showBackButton = showBackButton,
        onNavigateBack = onNavigateBack,
        modifier = modifier
    ) {
        NavigationGlassPreviewCard(
            screens = activeTabs,
            floatingCapsuleNav = floatingCapsuleNav,
            labelMode = labelMode,
            selectedPreset = liquidGlassPreset,
            onSelectPreset = { viewModel.setLiquidGlassPreset(it) },
        )
        Spacer(modifier = Modifier.height(16.dp))
        BottomNavTabsEditorCard(
            activeTabs = activeTabs,
            isCustomized = isCustomTabs,
            onAddTab = { viewModel.addBottomNavTab(it) },
            onRemoveTab = { viewModel.removeBottomNavTab(it) },
            onMoveTab = { from, to -> viewModel.moveBottomNavTab(from, to) },
            onResetTabs = { viewModel.resetBottomNavTabs() },
        )
        Spacer(modifier = Modifier.height(16.dp))
        NavigationCard(
            labelMode = labelMode,
            onSelectLabelMode = { viewModel.setBottomNavLabelMode(it) },
            activeTabs = activeTabs,
            startTabId = startTabId,
            onSelectStartTab = { viewModel.setBottomNavStartTab(it) },
            floatingCapsuleNav = floatingCapsuleNav,
            onToggleFloatingCapsuleNav = { viewModel.setFloatingCapsuleNav(it) },
            isTabletOrFold = isTabletOrFold,
            navRailPosition = navRailPosition,
            onSelectNavRailPosition = { viewModel.setNavRailPosition(it) }
        )
    }
}
