package app.pwhs.blockads.ui.appearance

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.appearance.component.AppearanceScaffold
import app.pwhs.blockads.ui.appearance.component.LanguageSelectionCard
import org.koin.androidx.compose.koinViewModel

@Composable
fun AppearanceLanguageScreen(
    modifier: Modifier = Modifier,
    showBackButton: Boolean = true,
    onNavigateBack: () -> Unit = {},
    viewModel: AppearanceViewModel = koinViewModel()
) {
    val appLanguage by viewModel.appLanguage.collectAsStateWithLifecycle()
    var pendingLanguage by rememberSaveable { mutableStateOf<String?>(null) }
    val displayedLanguage = pendingLanguage ?: appLanguage
    val hasPendingChange = pendingLanguage != null && pendingLanguage != appLanguage

    fun applyAndExit(shouldNavigateBack: Boolean) {
        val target = pendingLanguage
        pendingLanguage = null
        // Pop before applying so LocaleManager recreates on the previous screen rather than flashing this list.
        if (shouldNavigateBack) {
            onNavigateBack()
        }
        if (target != null && target != appLanguage) {
            viewModel.setAppLanguage(target)
        }
    }

    BackHandler(enabled = showBackButton && hasPendingChange) {
        applyAndExit(shouldNavigateBack = true)
    }

    AppearanceScaffold(
        title = stringResource(R.string.settings_language),
        showBackButton = showBackButton,
        onNavigateBack = { applyAndExit(shouldNavigateBack = true) },
        modifier = modifier,
        actions = {
            AnimatedVisibility(
                visible = hasPendingChange,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                IconButton(onClick = { applyAndExit(shouldNavigateBack = showBackButton) }) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = stringResource(R.string.ok),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    ) {
        LanguageSelectionCard(
            currentLanguage = displayedLanguage,
            onSelectLanguage = { selected ->
                pendingLanguage = if (selected == appLanguage) null else selected
            }
        )
    }
}
