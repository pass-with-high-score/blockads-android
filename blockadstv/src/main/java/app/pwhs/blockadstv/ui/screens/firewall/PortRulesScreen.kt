package app.pwhs.blockadstv.ui.screens.firewall

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pwhs.blockadstv.R
import app.pwhs.blockadstv.data.entities.PortAction
import app.pwhs.blockadstv.data.entities.PortProtocol
import app.pwhs.blockadstv.data.entities.PortRule
import app.pwhs.blockadstv.ui.components.TvSwitch
import app.pwhs.blockadstv.ui.components.TvTextInput
import app.pwhs.blockadstv.ui.theme.NeonGreen
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PortRulesScreen(
    onDismiss: () -> Unit,
    viewModel: PortRulesViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showAddForm by remember { mutableStateOf(false) }
    var packageName by remember { mutableStateOf("") }
    var portStart by remember { mutableStateOf("") }
    var portEnd by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf(PortProtocol.ANY) }
    var action by remember { mutableStateOf(PortAction.BLOCK) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(980.dp)
                .height(660.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                .padding(28.dp),
        ) {
            Header()
            Spacer(Modifier.height(18.dp))

            ToggleRow(
                title = stringResource(R.string.port_rules_enable),
                checked = state.isEnabled,
                onClick = { viewModel.processIntent(PortRulesIntent.SetEnabled(!state.isEnabled)) },
            )
            ToggleRow(
                title = stringResource(R.string.port_rules_strict),
                checked = state.isStrict,
                onClick = { viewModel.processIntent(PortRulesIntent.SetStrict(!state.isStrict)) },
            )
            Spacer(Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionChip(stringResource(R.string.port_rules_add)) { showAddForm = !showAddForm }
                ActionChip(stringResource(R.string.port_rules_load_defaults)) {
                    viewModel.processIntent(PortRulesIntent.RestoreDefaults)
                }
                ActionChip(stringResource(R.string.port_rules_clear)) {
                    viewModel.processIntent(PortRulesIntent.ClearAll)
                }
            }

            if (showAddForm) {
                AddRuleForm(
                    packageName = packageName,
                    onPackageChange = { packageName = it },
                    portStart = portStart,
                    onPortStartChange = { portStart = it },
                    portEnd = portEnd,
                    onPortEndChange = { portEnd = it },
                    protocol = protocol,
                    action = action,
                    onCycleProtocol = {
                        protocol = PortProtocol.entries[(protocol.ordinal + 1) % PortProtocol.entries.size]
                    },
                    onCycleAction = {
                        action = if (action == PortAction.ALLOW) PortAction.BLOCK else PortAction.ALLOW
                    },
                    onSave = {
                        val start = portStart.toIntOrNull()
                        if (start != null) {
                            viewModel.processIntent(
                                PortRulesIntent.AddRule(
                                    packageName = packageName,
                                    protocol = protocol,
                                    portStart = start,
                                    portEnd = portEnd.toIntOrNull() ?: start,
                                    action = action,
                                )
                            )
                            showAddForm = false
                            packageName = ""
                            portStart = ""
                            portEnd = ""
                        }
                    },
                )
            }

            Spacer(Modifier.height(12.dp))

            if (state.rules.isEmpty()) {
                Text(
                    text = stringResource(R.string.port_rules_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(state.rules, key = { it.id }) { rule ->
                        RuleRow(rule) { viewModel.processIntent(PortRulesIntent.DeleteRule(rule.id)) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Header() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painter = painterResource(R.drawable.ic_shield),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.port_rules_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = stringResource(R.string.port_rules_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AddRuleForm(
    packageName: String,
    onPackageChange: (String) -> Unit,
    portStart: String,
    onPortStartChange: (String) -> Unit,
    portEnd: String,
    onPortEndChange: (String) -> Unit,
    protocol: PortProtocol,
    action: PortAction,
    onCycleProtocol: () -> Unit,
    onCycleAction: () -> Unit,
    onSave: () -> Unit,
) {
    Spacer(Modifier.height(12.dp))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(2f)) {
                TvTextInput(packageName, onPackageChange, stringResource(R.string.port_rules_package_hint))
            }
            Box(Modifier.weight(1f)) {
                TvTextInput(
                    portStart,
                    { onPortStartChange(it.filter(Char::isDigit).take(5)) },
                    stringResource(R.string.port_rules_port_hint),
                )
            }
            Box(Modifier.weight(1f)) {
                TvTextInput(
                    portEnd,
                    { onPortEndChange(it.filter(Char::isDigit).take(5)) },
                    stringResource(R.string.port_rules_port_end_hint),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionChip("Proto: ${protocol.name}", onCycleProtocol)
            ActionChip(
                stringResource(
                    if (action == PortAction.ALLOW) R.string.port_rules_allow else R.string.port_rules_block
                ),
                onCycleAction,
            )
            ActionChip(stringResource(R.string.port_rules_save), onSave)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ToggleRow(title: String, checked: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        TvSwitch(checked = checked)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RuleRow(rule: PortRule, onDelete: () -> Unit) {
    var isFocused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (isFocused) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
            )
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) NeonGreen else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp),
            )
            .onFocusChanged { isFocused = it.isFocused }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${rule.packageName.ifEmpty { "All apps" }} · ${rule.protocol.name} ${rule.portRange}",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (rule.action == PortAction.ALLOW) "ALLOW" else "BLOCK",
            style = MaterialTheme.typography.labelMedium,
            color = if (rule.action == PortAction.ALLOW) NeonGreen else MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.width(16.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .border(BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant), RoundedCornerShape(6.dp))
                .clickable(onClick = onDelete)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(stringResource(R.string.port_rules_delete), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ActionChip(label: String, onClick: () -> Unit = {}) {
    var isFocused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) NeonGreen else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp),
            )
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}
