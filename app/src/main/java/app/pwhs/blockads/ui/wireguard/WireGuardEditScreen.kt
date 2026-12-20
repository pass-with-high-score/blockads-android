package app.pwhs.blockads.ui.wireguard

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.component.rememberIsExpandedLayout
import app.pwhs.blockads.ui.wireguard.component.WireGuardInterfaceCard
import app.pwhs.blockads.ui.wireguard.component.WireGuardOverviewCard
import app.pwhs.blockads.ui.wireguard.component.WireGuardPeerCard
import app.pwhs.blockads.ui.wireguard.component.WireGuardQuickImportCard
import app.pwhs.blockads.ui.wireguard.component.WireGuardSectionHeader
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WireGuardEditScreen(
    profileId: String?,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: WireGuardEditViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val errors by viewModel.errors.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    val readClipboard: () -> String = {
        clipboard.nativeClipboard.primaryClip
            ?.getItemAt(0)?.text?.toString().orEmpty()
    }

    val handlePasteConf: () -> Unit = {
        val clip = readClipboard()
        val ok = viewModel.applyFromConf(clip)
        scope.launch {
            snackbarHostState.showSnackbar(
                resources.getString(
                    if (ok) R.string.wireguard_conf_filled
                    else R.string.wireguard_conf_paste_invalid
                )
            )
        }
    }

    LaunchedEffect(profileId) { viewModel.load(profileId) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is WireGuardEditViewModel.EditEvent.Saved -> {
                    snackbarHostState.showSnackbar(
                        resources.getString(R.string.wireguard_saved, event.name)
                    )
                    onNavigateBack()
                }
                is WireGuardEditViewModel.EditEvent.Failed ->
                    snackbarHostState.showSnackbar(event.message)
            }
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (state.isNew) R.string.wireguard_create_title
                            else R.string.wireguard_edit_title
                        )
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.accessibility_navigate_back),
                        )
                    }
                },
                actions = {
                    if (!state.isNew) {
                        IconButton(onClick = {
                            val conf = viewModel.exportConf()
                            clipboard.nativeClipboard.setPrimaryClip(
                                ClipData.newPlainText("wireguard_conf", conf)
                            )
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    resources.getString(R.string.wireguard_conf_copied)
                                )
                            }
                        }) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = stringResource(R.string.wireguard_action_copy_conf),
                            )
                        }
                    }
                    TextButton(
                        onClick = { viewModel.save() },
                        enabled = !isLoading,
                    ) {
                        Text(
                            text = stringResource(R.string.wireguard_action_save),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (isLoading) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                return@BoxWithConstraints
            }

            val profileSection: @Composable () -> Unit = {
                WireGuardSectionHeader(
                    icon = Icons.Default.Tune,
                    title = stringResource(R.string.wireguard_section_profile),
                )
                WireGuardOverviewCard(
                    state = state,
                    nameError = errors[WireGuardEditViewModel.FIELD_NAME],
                    onNameChange = viewModel::setName,
                )
            }

            val interfaceSection: @Composable () -> Unit = {
                WireGuardSectionHeader(
                    icon = Icons.Default.Dns,
                    title = stringResource(R.string.wireguard_section_interface),
                    badge = if (state.isAmnezia) "AWG" else null,
                )
                WireGuardInterfaceCard(
                    state = state,
                    errors = errors,
                    onPrivateKeyChange = viewModel::setPrivateKey,
                    onAddressesChange = viewModel::setAddresses,
                    onListenPortChange = viewModel::setListenPort,
                    onDnsChange = viewModel::setDns,
                    onReadClipboard = readClipboard,
                )
            }

            val addPeerButton: @Composable () -> Unit = {
                FilledTonalButton(
                    onClick = { viewModel.addPeer() },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.wireguard_action_add_peer))
                }
            }

            if (rememberIsExpandedLayout(maxWidth)) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.46f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (state.isNew) {
                            WireGuardQuickImportCard(onPasteConf = handlePasteConf)
                        }
                        profileSection()
                        interfaceSection()
                        Spacer(Modifier.height(32.dp))
                    }

                    LazyColumn(
                        modifier = Modifier
                            .weight(0.54f)
                            .fillMaxHeight(),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item {
                            WireGuardSectionHeader(
                                icon = Icons.Default.Hub,
                                title = stringResource(R.string.wireguard_section_peers),
                            )
                        }
                        itemsIndexed(state.peers, key = { _, peer -> peer.rowId }) { index, peer ->
                            WireGuardPeerCard(
                                index = index,
                                peer = peer,
                                errors = errors,
                                canDelete = state.peers.size > 1,
                                onUpdate = { transform -> viewModel.updatePeer(peer.rowId, transform) },
                                onDelete = { viewModel.removePeer(peer.rowId) },
                                onReadClipboard = readClipboard,
                            )
                        }
                        item { addPeerButton() }
                        item { Spacer(Modifier.height(40.dp)) }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.isNew) {
                        item { WireGuardQuickImportCard(onPasteConf = handlePasteConf) }
                    }
                    item { profileSection() }
                    item { interfaceSection() }
                    item {
                        WireGuardSectionHeader(
                            icon = Icons.Default.Hub,
                            title = stringResource(R.string.wireguard_section_peers),
                        )
                    }
                    itemsIndexed(state.peers, key = { _, peer -> peer.rowId }) { index, peer ->
                        WireGuardPeerCard(
                            index = index,
                            peer = peer,
                            errors = errors,
                            canDelete = state.peers.size > 1,
                            onUpdate = { transform -> viewModel.updatePeer(peer.rowId, transform) },
                            onDelete = { viewModel.removePeer(peer.rowId) },
                            onReadClipboard = readClipboard,
                        )
                    }
                    item { addPeerButton() }
                    item { Spacer(Modifier.height(48.dp)) }
                }
            }
        }
    }
}
