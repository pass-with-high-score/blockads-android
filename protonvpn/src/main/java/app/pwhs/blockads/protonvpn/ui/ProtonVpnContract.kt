package app.pwhs.blockads.protonvpn.ui

import app.pwhs.blockads.protonvpn.data.ProtonHumanVerificationChallenge
import app.pwhs.blockads.protonvpn.data.ProtonLogicalServer
import app.pwhs.blockads.protonvpn.data.ProtonPingResult
import app.pwhs.blockads.protonvpn.data.ProtonSession
import app.pwhs.blockads.protonvpn.data.ProtonSyncSnapshot

data class ProtonImportSheetState(
    val server: ProtonLogicalServer,
    val profileName: String,
    val useProtonDns: Boolean = false,
    val activateImmediately: Boolean = true,
    val previewConfigText: String? = null,
    val isSubmitting: Boolean = false,
    val wgPingResult: ProtonPingResult? = null,
)

data class ProtonCountryGroup(
    val countryCode: String,
    val servers: List<ProtonLogicalServer>,
    val bestLoad: Int,
    val bestPingMs: Long? = null,
)

data class ProtonVpnUiState(
    val session: ProtonSession? = null,
    val pendingTwoFactorSession: ProtonSession? = null,
    val humanVerificationChallenge: ProtonHumanVerificationChallenge? = null,
    val username: String = "",
    val password: String = "",
    val twoFactorCode: String = "",
    val isPasswordVisible: Boolean = false,
    val isLoading: Boolean = false,
    val isSyncingProfiles: Boolean = false,
    val isPingingServers: Boolean = false,
    val servers: List<ProtonLogicalServer> = emptyList(),
    val pingByServerId: Map<String, ProtonPingResult> = emptyMap(),
    val searchQuery: String = "",
    val showOnlyFree: Boolean = true,
    val selectedRegion: ProtonRegion = ProtonRegion.ALL,
    val expandedCountries: Set<String> = emptySet(),
    val importSheetState: ProtonImportSheetState? = null,
    val importedServerIds: Set<String> = emptySet(),
    val errorMessage: String? = null,
) {
    val isSignedIn: Boolean
        get() = session != null

    val isAwaitingTwoFactor: Boolean
        get() = pendingTwoFactorSession != null

    val eligibleServers: List<ProtonLogicalServer>
        get() {
            val maxTier = session?.maxTier ?: 0
            return servers
                .asSequence()
                .filter { it.isOnline }
                .filter { server ->
                    if (showOnlyFree) server.tier == 0 else server.tier <= maxTier
                }
                .toList()
        }

    val availableRegions: List<ProtonRegion>
        get() {
            val present = eligibleServers.map { ProtonCountryUtils.regionOf(it.exitCountry) }.toSet()
            return buildList {
                add(ProtonRegion.ALL)
                listOf(
                    ProtonRegion.EUROPE,
                    ProtonRegion.AMERICAS,
                    ProtonRegion.ASIA_PACIFIC,
                    ProtonRegion.OTHER,
                ).forEach { if (it in present) add(it) }
            }
        }

    val filteredServers: List<ProtonLogicalServer>
        get() {
            val q = searchQuery.trim().lowercase()
            return eligibleServers
                .asSequence()
                .filter { server ->
                    selectedRegion == ProtonRegion.ALL ||
                        ProtonCountryUtils.regionOf(server.exitCountry) == selectedRegion
                }
                .filter { server ->
                    if (q.isEmpty()) true
                    else server.name.lowercase().contains(q) ||
                        server.exitCountry.lowercase().contains(q) ||
                        ProtonCountryUtils.countryDisplayName(server.exitCountry).lowercase().contains(q) ||
                        server.city.orEmpty().lowercase().contains(q)
                }
                .sortedWith(compareBy<ProtonLogicalServer> { it.tier }.thenBy { it.load }.thenBy { it.score })
                .toList()
        }

    val groupedCountries: List<ProtonCountryGroup>
        get() = filteredServers
            .groupBy { it.exitCountry.uppercase() }
            .map { (code, list) ->
                val sorted = list.sortedWith(
                    compareBy<ProtonLogicalServer> { it.tier }
                        .thenBy { (pingByServerId[it.id] as? ProtonPingResult.Success)?.latencyMs ?: Long.MAX_VALUE }
                        .thenBy { it.load }
                        .thenBy { it.name }
                )
                val bestPing = sorted
                    .mapNotNull { (pingByServerId[it.id] as? ProtonPingResult.Success)?.latencyMs }
                    .minOrNull()
                ProtonCountryGroup(
                    countryCode = code,
                    servers = sorted,
                    bestLoad = sorted.minOfOrNull { it.load } ?: 0,
                    bestPingMs = bestPing,
                )
            }
            .sortedWith(
                compareBy<ProtonCountryGroup> { it.bestPingMs ?: Long.MAX_VALUE }
                    .thenBy { ProtonCountryUtils.countryDisplayName(it.countryCode) }
            )

    val fastestServer: ProtonLogicalServer?
        get() = filteredServers.minWithOrNull(
            compareBy<ProtonLogicalServer> {
                (pingByServerId[it.id] as? ProtonPingResult.Success)?.latencyMs ?: Long.MAX_VALUE
            }.thenBy { it.load }.thenBy { it.score }
        )
}

sealed interface ProtonVpnUiIntent {
    data class UsernameChanged(val value: String) : ProtonVpnUiIntent
    data class PasswordChanged(val value: String) : ProtonVpnUiIntent
    data class TwoFactorCodeChanged(val value: String) : ProtonVpnUiIntent
    data object TogglePasswordVisibility : ProtonVpnUiIntent
    data object SubmitLogin : ProtonVpnUiIntent
    data object SubmitTwoFactor : ProtonVpnUiIntent
    data object CancelTwoFactor : ProtonVpnUiIntent
    data class HumanVerificationCompleted(val token: String, val type: String) : ProtonVpnUiIntent
    data object HumanVerificationCancelled : ProtonVpnUiIntent
    data object RefreshServers : ProtonVpnUiIntent
    data object PingAllServers : ProtonVpnUiIntent
    data object SyncImportedProfiles : ProtonVpnUiIntent
    data object RegenerateKey : ProtonVpnUiIntent
    data object Logout : ProtonVpnUiIntent
    data class SearchQueryChanged(val value: String) : ProtonVpnUiIntent
    data class SelectRegion(val region: ProtonRegion) : ProtonVpnUiIntent
    data class ToggleCountryExpanded(val countryCode: String) : ProtonVpnUiIntent
    data class ToggleFreeOnly(val onlyFree: Boolean) : ProtonVpnUiIntent
    data class OpenImportSheet(val server: ProtonLogicalServer) : ProtonVpnUiIntent
    data object OpenFastestImportSheet : ProtonVpnUiIntent
    data class SheetProfileNameChanged(val value: String) : ProtonVpnUiIntent
    data class SheetUseProtonDnsChanged(val useProtonDns: Boolean) : ProtonVpnUiIntent
    data class SheetActivateImmediatelyChanged(val activateImmediately: Boolean) : ProtonVpnUiIntent
    data object TestWireGuardInSheet : ProtonVpnUiIntent
    data object ConfirmImportFromSheet : ProtonVpnUiIntent
    data object DismissImportSheet : ProtonVpnUiIntent
    data object ClearError : ProtonVpnUiIntent
}

sealed interface ProtonVpnUiEffect {
    data class WireGuardConfigReady(
        val profileName: String,
        val configText: String,
        val activateImmediately: Boolean,
        val closeScreen: Boolean,
    ) : ProtonVpnUiEffect

    data class SyncProfilesRequested(
        val snapshot: ProtonSyncSnapshot,
    ) : ProtonVpnUiEffect

    data class ShowMessage(val message: String) : ProtonVpnUiEffect
}
