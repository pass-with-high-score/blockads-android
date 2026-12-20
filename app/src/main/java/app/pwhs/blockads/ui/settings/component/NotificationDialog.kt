package app.pwhs.blockads.ui.settings.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.ui.component.RadioOption
import app.pwhs.blockads.ui.component.SingleChoiceRadioDialog

@Composable
fun NotificationDialog(
    autoUpdateNotification: String,
    onUpdateNotification: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val options = listOf(
        AppPreferences.NOTIFICATION_NORMAL to R.string.settings_auto_update_notification_normal,
        AppPreferences.NOTIFICATION_SILENT to R.string.settings_auto_update_notification_silent,
        AppPreferences.NOTIFICATION_NONE to R.string.settings_auto_update_notification_none,
    ).map { (type, labelRes) ->
        RadioOption(value = type, title = stringResource(labelRes))
    }

    SingleChoiceRadioDialog(
        title = stringResource(R.string.settings_auto_update_notification),
        options = options,
        selectedValue = autoUpdateNotification,
        onConfirm = onUpdateNotification,
        onDismiss = onDismiss,
        modifier = modifier,
    )
}