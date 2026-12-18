package app.pwhs.blockads.ui.vpncatalog

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.ui.theme.TextSecondary
import app.pwhs.blockads.ui.vpncatalog.component.AddVpnServerDialog
import app.pwhs.blockads.ui.vpncatalog.component.VaultPassphraseDialog
import app.pwhs.blockads.ui.vpncatalog.component.VpnCredentialsDialog
import app.pwhs.blockads.ui.vpncatalog.component.VpnServerCard
import app.pwhs.blockads.data.repository.VpnCatalogRepository
import app.pwhs.shared.data.entities.VpnServerEntry
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VpnCatalogScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: VpnCatalogViewModel = koinViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var showAddDialog by remember { mutableStateOf(false) }
    var credentialsServer by remember { mutableStateOf<VpnServerEntry?>(null) }
    var showExportDialog by remember { mutableStateOf(false) }
    var pendingExportPassphrase by remember { mutableStateOf<String?>(null) }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    var showImportDialog by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val passphrase = pendingExportPassphrase
        pendingExportPassphrase = null
        if (uri != null && passphrase != null) {
            viewModel.onIntent(VpnCatalogUiIntent.ExportVault(uri, passphrase))
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingImportUri = uri
            showImportDialog = true
        }
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.onIntent(VpnCatalogUiIntent.ClearMessage)
        }
    }
    LaunchedEffect(state.error) {
        state.error?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.onIntent(VpnCatalogUiIntent.ClearError)
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("VPN Server Catalog") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.onIntent(VpnCatalogUiIntent.Refresh) },
                        enabled = !state.isLoading
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Fetch latest server list")
                    }
                    IconButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Default.FileDownload, contentDescription = "Import encrypted vault")
                    }
                    IconButton(onClick = { showExportDialog = true }) {
                        Icon(Icons.Default.FileUpload, contentDescription = "Export encrypted vault")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAddDialog = true },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Add server") }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "All traffic is filtered by BlockAds first. Only unblocked traffic is relayed to the selected VPN server.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }

            OutlinedTextField(
                value = state.query,
                onValueChange = { viewModel.onIntent(VpnCatalogUiIntent.SetQuery(it)) },
                label = { Text("Search servers, providers, countries") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterMenuChip(
                    label = state.providerFilter?.let { "Provider: $it" } ?: "Provider: All",
                    allLabel = "All providers",
                    options = state.providers,
                    selected = state.providerFilter,
                    onSelect = { viewModel.onIntent(VpnCatalogUiIntent.SetProviderFilter(it)) }
                )
                FilterMenuChip(
                    label = state.applicationFilter?.let { "App: $it" } ?: "App: All",
                    allLabel = "All apps",
                    options = state.applications,
                    selected = state.applicationFilter,
                    onSelect = { viewModel.onIntent(VpnCatalogUiIntent.SetApplicationFilter(it)) }
                )
                FilterMenuChip(
                    label = state.countryFilter?.let { "Country: $it" } ?: "Country: All",
                    allLabel = "All countries",
                    options = state.countries,
                    selected = state.countryFilter,
                    onSelect = { viewModel.onIntent(VpnCatalogUiIntent.SetCountryFilter(it)) }
                )
                FilterChip(
                    selected = state.zeroLogOnly,
                    onClick = {
                        viewModel.onIntent(VpnCatalogUiIntent.SetZeroLogOnly(!state.zeroLogOnly))
                    },
                    label = { Text("Zero-log only") }
                )
                if (state.query.isNotBlank() || state.providerFilter != null ||
                    state.applicationFilter != null || state.countryFilter != null || state.zeroLogOnly
                ) {
                    TextButton(onClick = { viewModel.onIntent(VpnCatalogUiIntent.ClearFilters) }) {
                        Text("Clear")
                    }
                }
            }

            if (state.isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (state.filteredServers.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (state.isLoading) {
                            "Loading VPN servers…"
                        } else {
                            "No VPN servers match these filters. Tap refresh to load the latest list or add a custom server."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.filteredServers, key = { it.id }) { server ->
                        VpnServerCard(
                            server = server,
                            isTesting = state.testingIds.contains(server.id),
                            isBusy = state.busyId == server.id,
                            isConnectable = VpnCatalogRepository.isConnectable(server),
                            onConnect = {
                                viewModel.onIntent(VpnCatalogUiIntent.ConnectServer(server.id))
                            },
                            onTest = {
                                viewModel.onIntent(VpnCatalogUiIntent.TestServer(server.id))
                            },
                            onCredentials = { credentialsServer = server },
                            onDelete = {
                                viewModel.onIntent(VpnCatalogUiIntent.DeleteServer(server.id))
                            }
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddVpnServerDialog(
            onDismiss = { showAddDialog = false },
            onSave = { input ->
                viewModel.onIntent(VpnCatalogUiIntent.AddCustomServer(input))
                showAddDialog = false
            }
        )
    }

    credentialsServer?.let { server ->
        VpnCredentialsDialog(
            server = server,
            onDismiss = { credentialsServer = null },
            onSave = { username, password ->
                viewModel.onIntent(VpnCatalogUiIntent.SaveCredentials(server.id, username, password))
                credentialsServer = null
            }
        )
    }

    if (showExportDialog) {
        VaultPassphraseDialog(
            title = "Export encrypted VPN vault",
            confirmLabel = "Choose file",
            onDismiss = { showExportDialog = false },
            onConfirm = { passphrase ->
                showExportDialog = false
                pendingExportPassphrase = passphrase
                exportLauncher.launch("blockads-vpn-vault.enc")
            }
        )
    }

    if (showImportDialog) {
        VaultPassphraseDialog(
            title = "Import encrypted VPN vault",
            confirmLabel = "Import",
            onDismiss = {
                showImportDialog = false
                pendingImportUri = null
            },
            onConfirm = { passphrase ->
                val uri = pendingImportUri
                showImportDialog = false
                pendingImportUri = null
                if (uri != null) {
                    viewModel.onIntent(VpnCatalogUiIntent.ImportVault(uri, passphrase))
                }
            }
        )
    }
}

@Composable
private fun FilterMenuChip(
    label: String,
    allLabel: String,
    options: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected != null,
            onClick = { expanded = true },
            label = { Text(label) }
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            DropdownMenuItem(
                text = { Text(allLabel) },
                onClick = {
                    onSelect(null)
                    expanded = false
                }
            )
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    }
                )
            }
        }
    }
}
