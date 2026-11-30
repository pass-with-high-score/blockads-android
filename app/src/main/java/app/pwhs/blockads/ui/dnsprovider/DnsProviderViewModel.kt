package app.pwhs.blockads.ui.dnsprovider

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.DnsCategory
import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.data.entities.DnsProvider
import app.pwhs.blockads.data.entities.DnsProviders
import app.pwhs.blockads.service.ServiceController
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

import timber.log.Timber

class DnsProviderViewModel(
    private val appPrefs: AppPreferences,
    application: Application,
    private val latencyTester: app.pwhs.blockads.utils.DnsLatencyTester = app.pwhs.blockads.utils.DnsLatencyTester()
) : AndroidViewModel(application) {

    private data class BenchmarkUiState(
        val pingResults: Map<String, app.pwhs.blockads.utils.NodePingResult> = emptyMap(),
        val isBenchmarking: Boolean = false,
        val sortByFastest: Boolean = false,
        val fastestProviderId: String? = null
    )

    private val _effects = MutableSharedFlow<DnsProviderUiEffect>(extraBufferCapacity = 1)
    val effects: SharedFlow<DnsProviderUiEffect> = _effects.asSharedFlow()

    private val _selectedTab = MutableStateFlow(0)
    private val _selectedCategory = MutableStateFlow<DnsCategory?>(null)
    private val _showCustomSheet = MutableStateFlow(false)
    private val _showFallbackSheet = MutableStateFlow(false)
    private val _benchmarkState = MutableStateFlow(BenchmarkUiState())
    private var benchmarkJob: kotlinx.coroutines.Job? = null

    val state: StateFlow<DnsProviderUiState> = combine(
        appPrefs.dnsProviderId,
        appPrefs.upstreamDns,
        appPrefs.dnsProtocol,
        appPrefs.dohUrl,
        appPrefs.odohRelayUrl,
        appPrefs.fallbackDns,
        appPrefs.blockDohBypass,
        appPrefs.blockWebRtcLeak,
        _selectedTab,
        _selectedCategory,
        _showCustomSheet,
        _showFallbackSheet,
        _benchmarkState
    ) { args: Array<Any?> ->
        val providerId = args[0] as String?
        val upstream = args[1] as String
        val protocol = args[2] as DnsProtocol
        val doh = args[3] as String
        val odohRelay = args[4] as String
        val fallback = args[5] as String
        val dohBypass = args[6] as Boolean
        val webRtcLeak = args[7] as Boolean
        val tab = args[8] as Int
        val category = args[9] as DnsCategory?
        val showCustom = args[10] as Boolean
        val showFallback = args[11] as Boolean
        val bench = args[12] as BenchmarkUiState

        val isCustom = providerId == AppPreferences.CUSTOM_DNS_PROVIDER_ID ||
                (providerId == null && DnsProviders.getByIp(upstream) == null)

        val activeProvider = if (isCustom) null else DnsProviders.getById(providerId ?: "")
        val providerName = activeProvider?.name ?: if (isCustom) "Custom DNS" else "System Default"

        val endpoint = when (protocol) {
            DnsProtocol.DOH, DnsProtocol.ODOH -> doh
            DnsProtocol.DOH3 -> if (doh.startsWith("h3://", ignoreCase = true)) doh else "h3://${doh.removePrefix("https://")}"
            DnsProtocol.DOT -> "tls://$upstream"
            DnsProtocol.DOQ -> if (doh.startsWith("quic://", ignoreCase = true)) doh else "quic://${doh.removePrefix("https://")}"
            DnsProtocol.PLAIN -> upstream
        }

        val customDisplay = when (protocol) {
            DnsProtocol.DOH, DnsProtocol.ODOH -> doh
            DnsProtocol.DOH3 -> if (doh.startsWith("h3://", ignoreCase = true)) doh else "h3://${doh.removePrefix("https://")}"
            DnsProtocol.DOT -> "tls://$upstream"
            DnsProtocol.DOQ -> if (doh.startsWith("quic://", ignoreCase = true)) doh else "quic://${doh.removePrefix("https://")}"
            DnsProtocol.PLAIN -> upstream
        }

        DnsProviderUiState(
            selectedTab = tab,
            selectedCategory = category,
            selectedProviderId = if (isCustom) null else providerId,
            activeProviderName = providerName,
            activeProtocol = protocol,
            activeEndpoint = endpoint,
            upstreamDns = upstream,
            dohUrl = doh,
            odohRelayUrl = odohRelay,
            fallbackDns = fallback,
            customDnsDisplay = customDisplay,
            isCustomDns = isCustom,
            blockDohBypass = dohBypass,
            blockWebRtcLeak = webRtcLeak,
            showCustomSheet = showCustom,
            showFallbackSheet = showFallback,
            pingResults = bench.pingResults,
            isBenchmarking = bench.isBenchmarking,
            sortByFastest = bench.sortByFastest,
            fastestProviderId = bench.fastestProviderId
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        DnsProviderUiState()
    )

    fun onIntent(intent: DnsProviderUiIntent) {
        when (intent) {
            is DnsProviderUiIntent.SelectTab -> _selectedTab.value = intent.tabIndex
            is DnsProviderUiIntent.SelectCategory -> _selectedCategory.value = intent.category
            is DnsProviderUiIntent.SelectProvider -> selectProvider(intent.provider)
            is DnsProviderUiIntent.BenchmarkAllDns -> benchmarkProviders(autoSelectFastest = false)
            is DnsProviderUiIntent.SelectFastestDns -> benchmarkProviders(autoSelectFastest = true)
            is DnsProviderUiIntent.ToggleSortByFastest -> {
                _benchmarkState.value = _benchmarkState.value.copy(
                    sortByFastest = !_benchmarkState.value.sortByFastest
                )
            }
            is DnsProviderUiIntent.PingSingleDns -> pingSingleDns(intent.provider)
            is DnsProviderUiIntent.OpenCustomSheet -> _showCustomSheet.value = true
            is DnsProviderUiIntent.CloseCustomSheet -> _showCustomSheet.value = false
            is DnsProviderUiIntent.SaveCustomDns -> saveCustomDns(intent.protocol, intent.endpoint, intent.relayUrl)
            is DnsProviderUiIntent.OpenFallbackSheet -> _showFallbackSheet.value = true
            is DnsProviderUiIntent.CloseFallbackSheet -> _showFallbackSheet.value = false
            is DnsProviderUiIntent.SaveFallbackDns -> saveFallbackDns(intent.fallbackIp)
            is DnsProviderUiIntent.ToggleBlockDohBypass -> toggleBlockDohBypass(intent.enabled)
            is DnsProviderUiIntent.ToggleBlockWebRtcLeak -> toggleBlockWebRtcLeak(intent.enabled)
        }
    }

    private fun pingSingleDns(provider: DnsProvider) {
        viewModelScope.launch {
            val current = _benchmarkState.value
            _benchmarkState.value = current.copy(
                pingResults = current.pingResults + (provider.id to app.pwhs.blockads.utils.NodePingResult.Testing)
            )
            val result = latencyTester.pingProvider(provider)
            val updatedMap = _benchmarkState.value.pingResults + (provider.id to result)
            _benchmarkState.value = _benchmarkState.value.copy(
                pingResults = updatedMap,
                fastestProviderId = resolveFastestId(updatedMap)
            )
        }
    }

    private fun benchmarkProviders(autoSelectFastest: Boolean) {
        val cat = _selectedCategory.value
        val targets = if (cat == null) {
            DnsProviders.ALL_PROVIDERS
        } else {
            DnsProviders.ALL_PROVIDERS.filter { it.category == cat }
        }
        if (targets.isEmpty()) return

        benchmarkJob?.cancel()
        benchmarkJob = viewModelScope.launch {
            val testingMap = targets.associate { it.id to app.pwhs.blockads.utils.NodePingResult.Testing }
            _benchmarkState.value = _benchmarkState.value.copy(
                isBenchmarking = true,
                pingResults = _benchmarkState.value.pingResults + testingMap
            )
            try {
                latencyTester.pingAll(targets) { id, res ->
                    val nextResults = _benchmarkState.value.pingResults + (id to res)
                    _benchmarkState.value = _benchmarkState.value.copy(
                        pingResults = nextResults,
                        fastestProviderId = resolveFastestId(nextResults)
                    )
                }
                val resultsNow = _benchmarkState.value.pingResults
                val candidatePool = targets.filter { it.id != DnsProviders.SYSTEM.id }
                val fastestEntry = candidatePool.mapNotNull { p ->
                    val res = resultsNow[p.id] as? app.pwhs.blockads.utils.NodePingResult.Success
                    res?.let { p to it.latencyMs }
                }.minByOrNull { it.second }

                _benchmarkState.value = _benchmarkState.value.copy(
                    isBenchmarking = false,
                    sortByFastest = if (autoSelectFastest) true else _benchmarkState.value.sortByFastest,
                    fastestProviderId = fastestEntry?.first?.id ?: resolveFastestId(resultsNow)
                )

                if (autoSelectFastest) {
                    if (fastestEntry != null) {
                        val (winner, ms) = fastestEntry
                        selectProvider(winner)
                        _effects.emit(
                            DnsProviderUiEffect.ShowToastMessage(
                                getApplication<Application>().getString(R.string.dns_fastest_selected, winner.name, ms)
                            )
                        )
                    } else {
                        _effects.emit(DnsProviderUiEffect.ShowToast(R.string.dns_no_reachable_servers))
                    }
                }
            } finally {
                if (_benchmarkState.value.isBenchmarking) {
                    _benchmarkState.value = _benchmarkState.value.copy(isBenchmarking = false)
                }
            }
        }
    }

    private fun resolveFastestId(results: Map<String, app.pwhs.blockads.utils.NodePingResult>): String? =
        results.entries
            .filter { it.key != DnsProviders.SYSTEM.id }
            .mapNotNull { (id, res) ->
                (res as? app.pwhs.blockads.utils.NodePingResult.Success)?.let { id to it.latencyMs }
            }
            .minByOrNull { it.second }
            ?.first

    override fun onCleared() {
        benchmarkJob?.cancel()
        super.onCleared()
    }

    private fun selectProvider(provider: DnsProvider) {
        viewModelScope.launch {
            appPrefs.setDnsProviderId(provider.id)
            appPrefs.setUpstreamDns(provider.ipAddress)

            if (provider.odohRelayUrl != null && provider.dohUrl != null) {
                appPrefs.setDnsProtocol(DnsProtocol.ODOH)
                appPrefs.setDohUrl(provider.dohUrl)
                appPrefs.setOdohRelayUrl(provider.odohRelayUrl)
            } else if (provider.dohUrl != null) {
                if (app.pwhs.blockads.utils.DnsStampParser.isStamp(provider.dohUrl)) {
                    val parsed = app.pwhs.blockads.utils.DnsStampParser.parse(provider.dohUrl)
                    if (parsed != null) {
                        appPrefs.setDnsProtocol(parsed.protocol)
                        appPrefs.setDohUrl(parsed.url)
                        if (parsed.serverAddr.isNotBlank()) {
                            appPrefs.setUpstreamDns(parsed.serverAddr)
                        }
                    } else {
                        appPrefs.setDnsProtocol(DnsProtocol.DOH)
                        appPrefs.setDohUrl(provider.dohUrl)
                    }
                } else if (provider.dohUrl.startsWith("quic://", ignoreCase = true)) {
                    appPrefs.setDnsProtocol(DnsProtocol.DOQ)
                    appPrefs.setDohUrl(provider.dohUrl)
                } else if (provider.dohUrl.startsWith("h3://", ignoreCase = true)) {
                    appPrefs.setDnsProtocol(DnsProtocol.DOH3)
                    appPrefs.setDohUrl(provider.dohUrl)
                } else {
                    appPrefs.setDnsProtocol(DnsProtocol.DOH)
                    appPrefs.setDohUrl(provider.dohUrl)
                }
            } else {
                appPrefs.setDnsProtocol(DnsProtocol.PLAIN)
            }

            val currentFallback = appPrefs.fallbackDns.first()
            if (currentFallback.isNotBlank() && currentFallback == provider.ipAddress) {
                val fallbackIp = DnsProviders.getSecondaryIp(provider)
                    ?: when (provider.id) {
                        DnsProviders.QUAD9.id, DnsProviders.QUAD9_DOQ.id -> DnsProviders.ADGUARD.ipAddress
                        DnsProviders.ADGUARD.id -> DnsProviders.QUAD9.ipAddress
                        DnsProviders.SYSTEM.id -> DnsProviders.QUAD9.ipAddress
                        else -> DnsProviders.ALL_PROVIDERS.firstOrNull {
                            it.id != provider.id && it.category == DnsCategory.PRIVACY
                        }?.ipAddress ?: DnsProviders.QUAD9.ipAddress
                    }
                appPrefs.setFallbackDns(fallbackIp)
            }
            restartService()
        }
    }

    fun getParsedHost(input: String): String {
        val trimmed = input.trim()
        val stamp = if (app.pwhs.blockads.utils.DnsStampParser.isStamp(trimmed)) {
            app.pwhs.blockads.utils.DnsStampParser.parse(trimmed)
        } else null
        val target = stamp?.url ?: trimmed

        return when {
            target.startsWith("https://", ignoreCase = true) -> {
                try { java.net.URL(target).host } catch (_: Exception) { target }
            }
            target.startsWith("h3://", ignoreCase = true) -> {
                try { java.net.URL("https://" + target.removePrefix("h3://").removePrefix("H3://")).host } catch (_: Exception) { target }
            }
            target.startsWith("quic://", ignoreCase = true) -> {
                try {
                    java.net.URI(target).host ?: target.removePrefix("quic://").removePrefix("QUIC://")
                } catch (_: Exception) {
                    target.removePrefix("quic://").removePrefix("QUIC://")
                }
            }
            target.startsWith("tls://", ignoreCase = true) -> {
                target.removePrefix("tls://").removePrefix("TLS://")
            }
            else -> target
        }
    }

    private fun saveCustomDns(protocol: DnsProtocol, endpoint: String, relayUrl: String) {
        val trimmedEndpoint = endpoint.trim()
        if (trimmedEndpoint.isBlank()) return

        val stamp = if (app.pwhs.blockads.utils.DnsStampParser.isStamp(trimmedEndpoint)) {
            app.pwhs.blockads.utils.DnsStampParser.parse(trimmedEndpoint)
        } else null

        val effectiveProtocol = stamp?.protocol ?: protocol
        val effectiveEndpoint = stamp?.url ?: trimmedEndpoint

        viewModelScope.launch {
            val parsedHost = getParsedHost(effectiveEndpoint)
            val currentFallback = appPrefs.fallbackDns.first().trim()

            if (effectiveProtocol == DnsProtocol.PLAIN && currentFallback.equals(parsedHost, ignoreCase = true)) {
                _effects.emit(DnsProviderUiEffect.ShowToast(R.string.dns_error_duplicate))
                return@launch
            }

            appPrefs.setDnsProviderId(AppPreferences.CUSTOM_DNS_PROVIDER_ID)
            appPrefs.setDnsProtocol(effectiveProtocol)

            when (effectiveProtocol) {
                DnsProtocol.DOH -> {
                    appPrefs.setDohUrl(effectiveEndpoint)
                    appPrefs.setUpstreamDns(parsedHost)
                }
                DnsProtocol.DOH3 -> {
                    val fullDoh3 = if (effectiveEndpoint.startsWith("h3://", ignoreCase = true) || effectiveEndpoint.startsWith("https://", ignoreCase = true)) {
                        effectiveEndpoint
                    } else {
                        "h3://$effectiveEndpoint"
                    }
                    appPrefs.setDohUrl(fullDoh3)
                    appPrefs.setUpstreamDns(parsedHost)
                }
                DnsProtocol.ODOH -> {
                    appPrefs.setDohUrl(effectiveEndpoint)
                    appPrefs.setOdohRelayUrl(relayUrl.trim())
                    appPrefs.setUpstreamDns(parsedHost)
                }
                DnsProtocol.DOQ -> {
                    val fullDoq = if (effectiveEndpoint.startsWith("quic://", ignoreCase = true)) effectiveEndpoint else "quic://$effectiveEndpoint"
                    appPrefs.setDohUrl(fullDoq)
                    appPrefs.setUpstreamDns(parsedHost)
                }
                DnsProtocol.DOT -> {
                    appPrefs.setUpstreamDns(parsedHost)
                }
                DnsProtocol.PLAIN -> {
                    appPrefs.setUpstreamDns(parsedHost)
                }
            }
            _showCustomSheet.value = false
            restartService()
        }
    }


    private fun saveFallbackDns(dns: String) {
        val trimmed = dns.trim()
        viewModelScope.launch {
            if (trimmed.isNotBlank()) {
                val currentUpstream = appPrefs.upstreamDns.first().trim()
                val currentProtocol = appPrefs.dnsProtocol.first()

                if (currentProtocol == DnsProtocol.PLAIN && currentUpstream.equals(trimmed, ignoreCase = true)) {
                    _effects.emit(DnsProviderUiEffect.ShowToast(R.string.dns_error_duplicate))
                    return@launch
                }
            }

            appPrefs.setFallbackDns(trimmed)
            _showFallbackSheet.value = false
            restartService()
        }
    }

    private fun toggleBlockDohBypass(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setBlockDohBypass(enabled)
        }
    }

    private fun toggleBlockWebRtcLeak(enabled: Boolean) {
        viewModelScope.launch {
            appPrefs.setBlockWebRtcLeak(enabled)
        }
    }

    private fun restartService() {
        ServiceController.requestRestart(getApplication<Application>().applicationContext)
    }
}
