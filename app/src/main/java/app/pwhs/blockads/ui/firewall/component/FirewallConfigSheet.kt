package app.pwhs.blockads.ui.firewall.component

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.data.entities.FirewallRule
import app.pwhs.blockads.ui.common.AppInfoData
import app.pwhs.blockads.ui.component.AppModalBottomSheet
import app.pwhs.blockads.ui.component.LiquidGlassSwitch
import app.pwhs.blockads.ui.firewall.initialFirewallNetworkFlags
import app.pwhs.blockads.ui.theme.TextSecondary
import app.pwhs.blockads.utils.FirewallScheduleTimes
import com.google.accompanist.drawablepainter.rememberDrawablePainter

private enum class FirewallConfigTab { GENERAL, SCHEDULE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FirewallConfigSheet(
    app: AppInfoData,
    existingRule: FirewallRule?,
    onSave: (FirewallRule) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        modifier = modifier
    ) {
        FirewallConfigContent(
            app = app,
            existingRule = existingRule,
            onSave = onSave,
            onDelete = onDelete,
            modifier = Modifier.navigationBarsPadding()
        )
    }
}

@Composable
fun FirewallConfigContent(
    app: AppInfoData,
    existingRule: FirewallRule?,
    onSave: (FirewallRule) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val initialScheduleDays = existingRule?.scheduleDays ?: FirewallRule.ALL_DAYS
    val isRuleEnabled = existingRule?.isEnabled == true

    var selectedTab by rememberSaveable(app.packageName) { mutableStateOf(FirewallConfigTab.GENERAL) }
    var blockWifi by remember(app.packageName, existingRule) {
        mutableStateOf(initialFirewallNetworkFlags(existingRule).first)
    }
    var blockMobileData by remember(app.packageName, existingRule) {
        mutableStateOf(initialFirewallNetworkFlags(existingRule).second)
    }
    var blockRoaming by remember(app.packageName, existingRule) {
        mutableStateOf(if (isRuleEnabled) existingRule.blockRoaming else false)
    }
    var blockLan by remember(app.packageName, existingRule) {
        mutableStateOf(if (isRuleEnabled) existingRule.blockLan else false)
    }
    var scheduleEnabled by remember(app.packageName, existingRule) {
        mutableStateOf(existingRule?.scheduleEnabled ?: false)
    }
    var scheduleDays by remember(app.packageName, existingRule) {
        mutableIntStateOf(initialScheduleDays)
    }

    fun persistRule(
        wifi: Boolean = blockWifi,
        mobile: Boolean = blockMobileData,
        roaming: Boolean = blockRoaming,
        lan: Boolean = blockLan,
        schedule: Boolean = scheduleEnabled,
        days: Int = scheduleDays,
        dayOverrides: String = existingRule?.scheduleDayOverrides.orEmpty()
    ) {
        onSave(
            FirewallRule(
                id = existingRule?.id ?: 0,
                packageName = app.packageName,
                blockWifi = wifi,
                blockMobileData = mobile,
                blockRoaming = roaming,
                blockLan = lan,
                scheduleEnabled = schedule,
                scheduleStartHour = existingRule?.scheduleStartHour ?: 22,
                scheduleStartMinute = existingRule?.scheduleStartMinute ?: 0,
                scheduleEndHour = existingRule?.scheduleEndHour ?: 6,
                scheduleEndMinute = existingRule?.scheduleEndMinute ?: 0,
                scheduleDays = days,
                scheduleDayOverrides = dayOverrides,
                isEnabled = true
            )
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
    ) {
        // App Header + App Info action
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = rememberDrawablePainter(drawable = app.icon),
                contentDescription = app.label,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            FilledTonalIconButton(
                onClick = {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", app.packageName, null)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    context.startActivity(intent)
                },
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = stringResource(R.string.firewall_app_info),
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Tab bar: General vs Schedule
        val selectedIndex = selectedTab.ordinal
        SecondaryTabRow(
            selectedTabIndex = selectedIndex,
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.primary,
            indicator = {
                TabRowDefaults.SecondaryIndicator(
                    modifier = Modifier.tabIndicatorOffset(selectedIndex),
                    color = MaterialTheme.colorScheme.primary,
                    height = 2.5.dp
                )
            },
            divider = {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            }
        ) {
            Tab(
                selected = selectedTab == FirewallConfigTab.GENERAL,
                onClick = { selectedTab = FirewallConfigTab.GENERAL },
                text = {
                    Text(
                        text = stringResource(R.string.firewall_config_tab_general),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (selectedTab == FirewallConfigTab.GENERAL) FontWeight.Bold else FontWeight.Medium,
                        color = if (selectedTab == FirewallConfigTab.GENERAL) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            )
            Tab(
                selected = selectedTab == FirewallConfigTab.SCHEDULE,
                onClick = { selectedTab = FirewallConfigTab.SCHEDULE },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.firewall_schedule),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (selectedTab == FirewallConfigTab.SCHEDULE) FontWeight.Bold else FontWeight.Medium,
                            color = if (selectedTab == FirewallConfigTab.SCHEDULE) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        if (scheduleEnabled) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                        }
                    }
                }
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            when (selectedTab) {
                FirewallConfigTab.GENERAL -> {
                    ConfigToggleRow(
                        icon = Icons.Default.Wifi,
                        title = stringResource(R.string.firewall_block_wifi),
                        checked = blockWifi,
                        onCheckedChange = {
                            blockWifi = it
                            persistRule(wifi = it)
                        }
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    ConfigToggleRow(
                        icon = Icons.Default.SignalCellularAlt,
                        title = stringResource(R.string.firewall_block_mobile),
                        checked = blockMobileData,
                        onCheckedChange = {
                            blockMobileData = it
                            persistRule(mobile = it)
                        }
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    ConfigToggleRow(
                        icon = Icons.Default.Public,
                        title = stringResource(R.string.firewall_block_roaming),
                        checked = blockRoaming,
                        onCheckedChange = {
                            blockRoaming = it
                            persistRule(roaming = it)
                        }
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    ConfigToggleRow(
                        icon = Icons.Default.Lan,
                        title = stringResource(R.string.firewall_block_lan),
                        checked = blockLan,
                        onCheckedChange = {
                            blockLan = it
                            persistRule(lan = it)
                        }
                    )
                }

                FirewallConfigTab.SCHEDULE -> {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Schedule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.firewall_schedule),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = stringResource(R.string.firewall_schedule_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                }
                                LiquidGlassSwitch(
                                    checked = scheduleEnabled,
                                    onCheckedChange = {
                                        scheduleEnabled = it
                                        persistRule(schedule = it)
                                    },
                                )
                            }

                            AnimatedVisibility(visible = scheduleEnabled) {
                                FirewallScheduleEditor(
                                    packageName = app.packageName,
                                    existingRule = existingRule,
                                    scheduleDays = scheduleDays,
                                    onScheduleDaysChange = { updatedDays ->
                                        scheduleDays = updatedDays
                                        persistRule(days = updatedDays)
                                    },
                                    onDayTimeChange = { calendarDay, updatedWindow ->
                                        val overrides = FirewallScheduleTimes.setForDay(
                                            existingRule?.scheduleDayOverrides.orEmpty(),
                                            calendarDay,
                                            updatedWindow
                                        )
                                        persistRule(dayOverrides = overrides)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (existingRule != null) {
                Spacer(modifier = Modifier.height(20.dp))

                OutlinedButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(
                        text = stringResource(R.string.firewall_reset_rule),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ConfigToggleRow(
    icon: ImageVector,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) MaterialTheme.colorScheme.error else TextSecondary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            LiquidGlassSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                checkedTrackColor = MaterialTheme.colorScheme.error,
            )
        }
    }
}
