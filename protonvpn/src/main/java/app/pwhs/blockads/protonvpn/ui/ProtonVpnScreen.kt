package app.pwhs.blockads.protonvpn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.protonvpn.R
import app.pwhs.blockads.protonvpn.data.ProtonPingResult
import app.pwhs.blockads.protonvpn.data.ProtonSyncSnapshot
import app.pwhs.blockads.protonvpn.ui.component.ProtonHumanVerificationContent
import app.pwhs.blockads.protonvpn.ui.component.ProtonImportBottomSheet
import app.pwhs.blockads.protonvpn.ui.component.ProtonLoginCard
import app.pwhs.blockads.protonvpn.ui.component.ProtonServerListContent
import org.koin.androidx.compose.koinViewModel
import java.net.Socket

@Composable
private fun DefaultUnicodeFlag(countryCode: String, size: Dp) {
    val flag = remember(countryCode) { ProtonCountryUtils.countryCodeToFlag(countryCode) }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = flag, fontSize = (size.value * 0.5f).sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProtonVpnScreen(
    onNavigateBack: () -> Unit,
    onWireGuardConfigReady: (
        profileName: String,
        configText: String,
        activateImmediately: Boolean,
        closeScreen: Boolean,
    ) -> Unit,
    modifier: Modifier = Modifier,
    onSyncProfiles: suspend (ProtonSyncSnapshot) -> Int = { 0 },
    flagContent: @Composable (countryCode: String, size: Dp) -> Unit = { code, size ->
        DefaultUnicodeFlag(code, size)
    },
    socketProtector: ((Socket) -> Unit)? = null,
    onTestWireGuardPing: (suspend (configText: String) -> ProtonPingResult)? = null,
    viewModel: ProtonVpnViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(socketProtector, onTestWireGuardPing) {
        viewModel.configureHostCallbacks(
            socketProtector = socketProtector,
            wireGuardPingTester = onTestWireGuardPing,
        )
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is ProtonVpnUiEffect.WireGuardConfigReady -> {
                    onWireGuardConfigReady(
                        effect.profileName,
                        effect.configText,
                        effect.activateImmediately,
                        effect.closeScreen,
                    )
                    if (!effect.closeScreen) {
                        snackbarHostState.showSnackbar(
                            resources.getString(R.string.proton_added_message_format, effect.profileName)
                        )
                    }
                }
                is ProtonVpnUiEffect.SyncProfilesRequested -> {
                    val updatedCount = runCatching { onSyncProfiles(effect.snapshot) }.getOrDefault(0)
                    val msg = if (updatedCount > 0) {
                        resources.getQuantityString(R.plurals.proton_synced_message, updatedCount, updatedCount)
                    } else {
                        resources.getString(R.string.proton_synced_none)
                    }
                    snackbarHostState.showSnackbar(msg)
                }
                is ProtonVpnUiEffect.ShowMessage -> {
                    snackbarHostState.showSnackbar(effect.message)
                }
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (state.humanVerificationChallenge != null) {
                            "Proton Verification"
                        } else {
                            stringResource(R.string.proton_title)
                        }
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (state.humanVerificationChallenge != null) {
                                viewModel.onIntent(ProtonVpnUiIntent.HumanVerificationCancelled)
                            } else {
                                onNavigateBack()
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = null,
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val challenge = state.humanVerificationChallenge
            if (challenge != null) {
                ProtonHumanVerificationContent(
                    challenge = challenge,
                    onCompleted = { token, type ->
                        viewModel.onIntent(ProtonVpnUiIntent.HumanVerificationCompleted(token, type))
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                state.errorMessage?.let { error ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { viewModel.onIntent(ProtonVpnUiIntent.ClearError) },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                val activeSession = state.session
                if (activeSession == null) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                    ) {
                        ProtonLoginCard(
                            state = state,
                            onIntent = viewModel::onIntent,
                        )
                    }
                } else {
                    ProtonServerListContent(
                        state = state,
                        session = activeSession,
                        onIntent = viewModel::onIntent,
                        flagContent = flagContent,
                    )
                }
            }
        }
    }

    state.importSheetState?.let { sheetState ->
        ProtonImportBottomSheet(
            sheetState = sheetState,
            onIntent = viewModel::onIntent,
            flagContent = flagContent,
            canTestWireGuard = onTestWireGuardPing != null,
        )
    }
}
