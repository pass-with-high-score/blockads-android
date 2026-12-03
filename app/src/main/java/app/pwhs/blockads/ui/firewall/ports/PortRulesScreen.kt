package app.pwhs.blockads.ui.firewall.ports

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.R
import app.pwhs.blockads.data.entities.PortAction
import app.pwhs.blockads.data.entities.PortDirection
import app.pwhs.blockads.data.entities.PortProtocol
import app.pwhs.blockads.data.entities.PortRule
import app.pwhs.blockads.service.portrules.FirewallPlatform
import app.pwhs.blockads.ui.common.AppInfoData
import app.pwhs.blockads.ui.theme.TextSecondary
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PortRulesScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PortRulesViewModel = koinViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showAddDialog by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(Unit) {
        viewModel.effect.collect { effect ->
            if (effect is PortRulesEffect.ShowMessage) {
                android.widget.Toast.makeText(context, effect.message, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.port_rules_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.port_rules_platform, state.platform.label),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        @Suppress("DEPRECATION")
                        Icon(Icons.Filled.ArrowBack, contentDescription = null)
                    }
                },
                actions = {
                    Switch(
                        checked = state.isEnabled,
                        onCheckedChange = { viewModel.processIntent(PortRulesIntent.SetEnabled(it)) }
                    )
                    Spacer(modifier = Modifier.padding(end = 8.dp))
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddDialog = true }) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.port_rules_add))
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                StrictModeCard(
                    isStrict = state.isStrict,
                    onToggle = { viewModel.processIntent(PortRulesIntent.SetStrict(it)) }
                )
            }
            item { PlatformRow(current = state.platform, onSelect = { viewModel.processIntent(PortRulesIntent.SetPlatform(it)) }) }
            if (state.rules.isEmpty() && !state.isLoading) {
                item {
                    Text(
                        text = stringResource(R.string.port_rules_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            }
            if (state.globalRules.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.port_rules_all_apps)) }
                items(state.globalRules, key = { it.id }) { rule ->
                    RuleRow(
                        rule = rule,
                        label = "",
                        onDelete = { viewModel.processIntent(PortRulesIntent.DeleteRule(rule.id)) }
                    )
                }
            }
            if (state.appRules.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.port_rules_per_app)) }
                items(state.appRules, key = { it.id }) { rule ->
                    RuleRow(
                        rule = rule,
                        label = state.labelFor(rule),
                        onDelete = { viewModel.processIntent(PortRulesIntent.DeleteRule(rule.id)) }
                    )
                }
            }
            item {
                TextButton(onClick = { viewModel.processIntent(PortRulesIntent.RestoreDefaults) }) {
                    Text(stringResource(R.string.port_rules_restore_defaults))
                }
            }
        }
    }

    if (showAddDialog) {
        AddPortRuleDialog(
            apps = state.apps,
            onDismiss = { showAddDialog = false },
            onConfirm = { packageName, direction, protocol, start, end, action ->
                viewModel.processIntent(
                    PortRulesIntent.AddRule(packageName, direction, protocol, start, end, action)
                )
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun StrictModeCard(isStrict: Boolean, onToggle: (Boolean) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.port_rules_strict_title), style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stringResource(R.string.port_rules_strict_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            Switch(checked = isStrict, onCheckedChange = onToggle)
        }
    }
}

@Composable
private fun PlatformRow(current: FirewallPlatform, onSelect: (FirewallPlatform) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { expanded = true },
            label = { Text(current.label) }
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            FirewallPlatform.entries.forEach { platform ->
                DropdownMenuItem(
                    text = { Text(platform.label) },
                    onClick = {
                        expanded = false
                        onSelect(platform)
                    }
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp)
    )
}

@Composable
private fun RuleRow(rule: PortRule, label: String, onDelete: () -> Unit) {
    val directionLabel = stringResource(
        if (rule.direction == PortDirection.OUTBOUND) R.string.port_rules_direction_out
        else R.string.port_rules_direction_in
    )
    val summary = buildList {
        add(if (rule.action == PortAction.ALLOW) "✓ ${rule.portRange}" else "✕ ${rule.portRange}")
        add(directionLabel)
        if (label.isNotEmpty()) add(label)
    }.joinToString(" · ")

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = summary, style = MaterialTheme.typography.bodyMedium)
                val detail = listOfNotNull(
                    rule.protocol.takeIf { it != PortProtocol.ANY }?.name,
                    rule.note.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                if (detail.isNotEmpty()) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.port_rules_delete))
            }
        }
    }
}

@Composable
private fun AddPortRuleDialog(
    apps: List<AppInfoData>,
    onDismiss: () -> Unit,
    onConfirm: (String, PortDirection, PortProtocol, Int, Int, PortAction) -> Unit
) {
    val allAppsLabel = stringResource(R.string.port_rules_all_apps)
    var packageName by remember { mutableStateOf(PortRule.ALL_APPS) }
    var appLabel by remember { mutableStateOf(allAppsLabel) }
    var appMenuOpen by remember { mutableStateOf(false) }
    var direction by remember { mutableStateOf(PortDirection.OUTBOUND) }
    var protocol by remember { mutableStateOf(PortProtocol.ANY) }
    var action by remember { mutableStateOf(PortAction.BLOCK) }
    var portText by remember { mutableStateOf("") }

    val parsed = parsePortSpec(portText)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.port_rules_add)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box {
                    OutlinedTextField(
                        value = appLabel,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(stringResource(R.string.port_rules_app)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { appMenuOpen = true }
                    )
                    DropdownMenu(
                        expanded = appMenuOpen,
                        onDismissRequest = { appMenuOpen = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(allAppsLabel) },
                            onClick = {
                                packageName = PortRule.ALL_APPS
                                appLabel = allAppsLabel
                                appMenuOpen = false
                            }
                        )
                        apps.forEach { app ->
                            DropdownMenuItem(
                                text = { Text(app.label) },
                                onClick = {
                                    packageName = app.packageName
                                    appLabel = app.label
                                    appMenuOpen = false
                                }
                            )
                        }
                    }
                }

                ChipRow(
                    title = stringResource(R.string.port_rules_direction),
                    options = PortDirection.entries.map {
                        it to stringResource(
                            if (it == PortDirection.OUTBOUND) R.string.port_rules_direction_out
                            else R.string.port_rules_direction_in
                        )
                    },
                    selected = direction,
                    onSelect = { direction = it }
                )

                ChipRow(
                    title = stringResource(R.string.port_rules_protocol),
                    options = PortProtocol.entries.map { it to it.name },
                    selected = protocol,
                    onSelect = { protocol = it }
                )

                ChipRow(
                    title = stringResource(R.string.port_rules_action),
                    options = PortAction.entries.map {
                        it to stringResource(
                            if (it == PortAction.ALLOW) R.string.port_rules_allow
                            else R.string.port_rules_block
                        )
                    },
                    selected = action,
                    onSelect = { action = it }
                )

                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it },
                    label = { Text(stringResource(R.string.port_rules_ports)) },
                    placeholder = { Text(stringResource(R.string.port_rules_range_hint)) },
                    isError = portText.isNotBlank() && parsed == null,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = parsed != null,
                onClick = {
                    val range = parsed ?: return@TextButton
                    onConfirm(packageName, direction, protocol, range.first, range.second, action)
                }
            ) { Text(stringResource(R.string.port_rules_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.port_rules_cancel)) }
        }
    )
}

@Composable
private fun <T> ChipRow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    Text(title, style = MaterialTheme.typography.labelMedium, color = TextSecondary)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = value == selected,
                onClick = { onSelect(value) },
                label = { Text(label) },
                shape = RoundedCornerShape(8.dp)
            )
        }
    }
}

/** Accepts "443" or "1000-2000". */
internal fun parsePortSpec(raw: String): Pair<Int, Int>? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val parts = text.split("-", limit = 2)
    val start = parts[0].trim().toIntOrNull() ?: return null
    val end = if (parts.size == 2) parts[1].trim().toIntOrNull() ?: return null else start
    if (start !in 1..65535 || end !in 1..65535 || start > end) return null
    return start to end
}
