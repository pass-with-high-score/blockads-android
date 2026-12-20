package app.pwhs.blockads.ui.logs.dialog

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.component.RadioOption
import app.pwhs.blockads.ui.component.SingleChoiceRadioDialog

@Composable
fun LogRetentionDialog(
    selectedDays: Int,
    onSelectDays: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val options = listOf(
        0 to R.string.log_retention_off,
        1 to R.string.log_retention_1d,
        3 to R.string.log_retention_3d,
        7 to R.string.log_retention_7d,
    ).map { (days, labelRes) ->
        RadioOption(value = days, title = stringResource(labelRes))
    }

    SingleChoiceRadioDialog(
        title = stringResource(R.string.log_retention_title),
        options = options,
        selectedValue = selectedDays,
        onConfirm = { days ->
            onSelectDays(days)
            onDismiss()
        },
        onDismiss = onDismiss,
        modifier = modifier,
    )
}
