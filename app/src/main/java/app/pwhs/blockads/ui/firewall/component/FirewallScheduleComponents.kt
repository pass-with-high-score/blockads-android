package app.pwhs.blockads.ui.firewall.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.data.entities.FirewallRule
import app.pwhs.blockads.ui.theme.TextSecondary
import app.pwhs.blockads.utils.FirewallScheduleTimes
import app.pwhs.blockads.utils.ScheduleTimeRange
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale

private val scheduleDayOptions = listOf(
    Calendar.MONDAY to FirewallRule.DAY_MONDAY,
    Calendar.TUESDAY to FirewallRule.DAY_TUESDAY,
    Calendar.WEDNESDAY to FirewallRule.DAY_WEDNESDAY,
    Calendar.THURSDAY to FirewallRule.DAY_THURSDAY,
    Calendar.FRIDAY to FirewallRule.DAY_FRIDAY,
    Calendar.SATURDAY to FirewallRule.DAY_SATURDAY,
    Calendar.SUNDAY to FirewallRule.DAY_SUNDAY
)

private const val WEEKDAYS_MASK =
    FirewallRule.DAY_MONDAY or FirewallRule.DAY_TUESDAY or FirewallRule.DAY_WEDNESDAY or
        FirewallRule.DAY_THURSDAY or FirewallRule.DAY_FRIDAY

private const val WEEKENDS_MASK = FirewallRule.DAY_SATURDAY or FirewallRule.DAY_SUNDAY

private data class ScheduleTimeEdit(val calendarDay: Int, val isStart: Boolean)

@Composable
internal fun FirewallScheduleEditor(
    packageName: String,
    existingRule: FirewallRule?,
    scheduleDays: Int,
    onScheduleDaysChange: (Int) -> Unit,
    onDayTimeChange: (calendarDay: Int, updatedWindow: ScheduleTimeRange) -> Unit,
    modifier: Modifier = Modifier
) {
    var editingTime by remember(packageName) { mutableStateOf<ScheduleTimeEdit?>(null) }
    val fullDayNames = remember { DateFormatSymbols.getInstance(Locale.getDefault()).weekdays }

    Column(modifier = modifier.fillMaxWidth()) {
        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SchedulePresetChip(
                label = stringResource(R.string.firewall_schedule_preset_everyday),
                selected = scheduleDays == FirewallRule.ALL_DAYS,
                onClick = { onScheduleDaysChange(FirewallRule.ALL_DAYS) }
            )
            SchedulePresetChip(
                label = stringResource(R.string.firewall_schedule_preset_weekdays),
                selected = scheduleDays == WEEKDAYS_MASK,
                onClick = { onScheduleDaysChange(WEEKDAYS_MASK) }
            )
            SchedulePresetChip(
                label = stringResource(R.string.firewall_schedule_preset_weekends),
                selected = scheduleDays == WEEKENDS_MASK,
                onClick = { onScheduleDaysChange(WEEKENDS_MASK) }
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                scheduleDayOptions.forEachIndexed { index, (calendarDay, dayMask) ->
                    val isDaySelected = (scheduleDays and dayMask) != 0
                    val dayName = fullDayNames.getOrNull(calendarDay).orEmpty()
                    val window = existingRule?.let {
                        FirewallScheduleTimes.getForDay(it, calendarDay)
                    } ?: ScheduleTimeRange(22, 0, 6, 0)

                    ScheduleDayRow(
                        dayName = dayName,
                        selected = isDaySelected,
                        window = window,
                        onToggleDay = { checked ->
                            val updatedDays = if (checked) {
                                scheduleDays or dayMask
                            } else {
                                scheduleDays and dayMask.inv()
                            }
                            onScheduleDaysChange(updatedDays)
                        },
                        onEditStart = { editingTime = ScheduleTimeEdit(calendarDay, isStart = true) },
                        onEditEnd = { editingTime = ScheduleTimeEdit(calendarDay, isStart = false) }
                    )

                    if (index < scheduleDayOptions.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        )
                    }
                }
            }
        }
    }

    editingTime?.let { edit ->
        val dayName = fullDayNames.getOrNull(edit.calendarDay).orEmpty()
        val window = existingRule?.let {
            FirewallScheduleTimes.getForDay(it, edit.calendarDay)
        } ?: ScheduleTimeRange(22, 0, 6, 0)
        ScheduleTimePickerDialog(
            initialHour = if (edit.isStart) window.startHour else window.endHour,
            initialMinute = if (edit.isStart) window.startMinute else window.endMinute,
            title = stringResource(
                R.string.firewall_schedule_edit_time_title,
                stringResource(if (edit.isStart) R.string.firewall_schedule_from else R.string.firewall_schedule_to),
                dayName
            ),
            onConfirm = { hour, minute ->
                val updatedWindow = if (edit.isStart) {
                    window.copy(startHour = hour, startMinute = minute)
                } else {
                    window.copy(endHour = hour, endMinute = minute)
                }
                onDayTimeChange(edit.calendarDay, updatedWindow)
                editingTime = null
            },
            onDismiss = { editingTime = null }
        )
    }
}

@Composable
private fun SchedulePresetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
        },
        shape = RoundedCornerShape(10.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
    )
}

@Composable
private fun ScheduleDayRow(
    dayName: String,
    selected: Boolean,
    window: ScheduleTimeRange,
    onToggleDay: (Boolean) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit
) {
    val startTime = String.format(Locale.US, "%02d:%02d", window.startHour, window.startMinute)
    val endTime = String.format(Locale.US, "%02d:%02d", window.endHour, window.endMinute)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggleDay(!selected) }
            .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = selected,
            onCheckedChange = onToggleDay,
            colors = CheckboxDefaults.colors(
                checkedColor = MaterialTheme.colorScheme.primary
            ),
            modifier = Modifier.semantics { contentDescription = dayName }
        )
        Text(
            text = dayName,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else TextSecondary,
            modifier = Modifier
                .weight(1f)
                .alpha(if (selected) 1f else 0.65f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        ScheduleTimePill(
            time = startTime,
            enabled = selected,
            description = stringResource(R.string.firewall_schedule_start_for, dayName, startTime),
            onClick = onEditStart
        )
        Text(
            text = "–",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .alpha(if (selected) 1f else 0.45f)
        )
        ScheduleTimePill(
            time = endTime,
            enabled = selected,
            description = stringResource(R.string.firewall_schedule_end_for, dayName, endTime),
            onClick = onEditEnd
        )
    }
}

@Composable
private fun ScheduleTimePill(
    time: String,
    enabled: Boolean,
    description: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.5f)
            .semantics(mergeDescendants = true) { contentDescription = description },
        shape = RoundedCornerShape(8.dp),
        color = if (enabled) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        },
        border = BorderStroke(
            1.dp,
            if (enabled) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            }
        )
    ) {
        Text(
            text = time,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) MaterialTheme.colorScheme.primary else TextSecondary,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduleTimePickerDialog(
    initialHour: Int,
    initialMinute: Int,
    title: String,
    onConfirm: (Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    val timePickerState = rememberTimePickerState(
        initialHour = initialHour,
        initialMinute = initialMinute,
        is24Hour = true
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            TimePicker(state = timePickerState)
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(timePickerState.hour, timePickerState.minute) }) {
                Text(
                    text = stringResource(android.R.string.ok),
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_cancel))
            }
        }
    )
}
