package app.pwhs.blockads.ui.settings.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.ui.component.RadioOption
import app.pwhs.blockads.ui.component.SingleChoiceRadioDialog

@Composable
fun FrequencyDialog(
    autoUpdateFrequency: String,
    onUpdateFrequencyChange: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val options = listOf(
        AppPreferences.UPDATE_FREQUENCY_6H to R.string.settings_auto_update_frequency_6h,
        AppPreferences.UPDATE_FREQUENCY_12H to R.string.settings_auto_update_frequency_12h,
        AppPreferences.UPDATE_FREQUENCY_24H to R.string.settings_auto_update_frequency_24h,
        AppPreferences.UPDATE_FREQUENCY_48H to R.string.settings_auto_update_frequency_48h,
        AppPreferences.UPDATE_FREQUENCY_MANUAL to R.string.settings_auto_update_frequency_manual,
    ).map { (freq, labelRes) ->
        RadioOption(value = freq, title = stringResource(labelRes))
    }

    SingleChoiceRadioDialog(
        title = stringResource(R.string.settings_auto_update_frequency),
        options = options,
        selectedValue = autoUpdateFrequency,
        onConfirm = onUpdateFrequencyChange,
        onDismiss = onDismiss,
        modifier = modifier,
    )
}