package app.pwhs.blockads.ui.settings.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.ui.component.RadioOption
import app.pwhs.blockads.ui.component.SingleChoiceRadioDialog

@Composable
fun BuildModeDialog(
    currentMode: String,
    onModeSelected: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val options = listOf(
        Triple(
            AppPreferences.BUILD_MODE_ONLINE,
            R.string.filter_build_mode_server,
            R.string.filter_build_mode_server_desc,
        ),
        Triple(
            AppPreferences.BUILD_MODE_LOCAL,
            R.string.filter_build_mode_local,
            R.string.filter_build_mode_local_desc,
        ),
    ).map { (mode, titleRes, descRes) ->
        RadioOption(
            value = mode,
            title = stringResource(titleRes),
            description = stringResource(descRes),
        )
    }

    SingleChoiceRadioDialog(
        title = stringResource(R.string.filter_build_mode),
        options = options,
        selectedValue = currentMode,
        onConfirm = onModeSelected,
        onDismiss = onDismiss,
        modifier = modifier,
    )
}
