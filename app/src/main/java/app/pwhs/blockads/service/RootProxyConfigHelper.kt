package app.pwhs.blockads.service

import android.content.Context
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.service.vpn.UpstreamDnsResolver
import app.pwhs.blockads.utils.LocaleHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber

data class RootProxyRuntimeConfig(
    val httpsFiltering: Boolean,
    val filterHttp3: Boolean,
    val blockDohBypass: Boolean,
    val browserPackages: Set<String>,
    val browserUids: List<Int>,
)

class RootProxyConfigHelper(
    private val context: Context,
    private val appPrefs: AppPreferences,
    private val filterRepo: FilterListRepository,
    private val dnsResolver: UpstreamDnsResolver,
) {
    suspend fun configureEngine(goTunnelAdapter: GoTunnelAdapter): RootProxyRuntimeConfig {
        dnsResolver.resolveAndConfigureDns(goTunnelAdapter)

        val safeSearch = appPrefs.safeSearchEnabled.first()
        val youtubeSafe = appPrefs.youtubeRestrictedMode.first()
        val responseType = appPrefs.dnsResponseType.first()
        goTunnelAdapter.configureSafeSearch(safeSearch, youtubeSafe)
        goTunnelAdapter.setBlockResponseType(responseType)

        val preferredIpType = appPrefs.preferredIPType.first()
        goTunnelAdapter.setPreferredIPType(preferredIpType)

        val blockDohBypass = appPrefs.getBlockDohBypassSnapshot()
        goTunnelAdapter.setBlockDohBypass(blockDohBypass)

        val appLang = appPrefs.appLanguage.first()
        LocaleHelper.syncLocalAssetLanguage(context, appLang)

        val httpsFiltering = appPrefs.httpsFilteringEnabled.first()
        val filterHttp3 = httpsFiltering && appPrefs.getFilterHttp3Snapshot()
        val browserPackages = if (httpsFiltering) {
            (appPrefs.getSelectedBrowsersOrNullSnapshot() ?: TunnelRuleLoader.loadPresetBrowsers(context)).toSet()
        } else {
            emptySet()
        }
        val browserUids = browserPackages.mapNotNull { pkg ->
            runCatching { context.packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull()
        }.distinct()

        Timber.d(
            "Configured Root Proxy engine: preferredIp=$preferredIpType, blockDoh=$blockDohBypass, " +
                "https=$httpsFiltering, filterHttp3=$filterHttp3, browsers=${browserPackages.size}"
        )

        return RootProxyRuntimeConfig(
            httpsFiltering = httpsFiltering,
            filterHttp3 = filterHttp3,
            blockDohBypass = blockDohBypass,
            browserPackages = browserPackages,
            browserUids = browserUids,
        )
    }

    fun startLiveWatchers(scope: CoroutineScope, goTunnelAdapter: GoTunnelAdapter): List<Job> {
        val filterJob = scope.launch {
            filterRepo.domainCountFlow.drop(1).collectLatest { count ->
                Timber.d("Filter count changed to $count in Root Proxy. Updating Go Tries & Cosmetics.")
                goTunnelAdapter.updateTries()
                goTunnelAdapter.updateCosmeticRules()
            }
        }
        val langJob = scope.launch {
            appPrefs.appLanguage.drop(1).collectLatest { lang ->
                LocaleHelper.syncLocalAssetLanguage(context, lang)
            }
        }
        val dohBypassJob = scope.launch {
            appPrefs.blockDohBypass.drop(1).collectLatest { enabled ->
                goTunnelAdapter.setBlockDohBypass(enabled)
            }
        }
        val preferredIpJob = scope.launch {
            appPrefs.preferredIPType.drop(1).collectLatest { ipType ->
                goTunnelAdapter.setPreferredIPType(ipType)
            }
        }
        val trustedDnsJob = scope.launch {
            combine(
                appPrefs.useSystemDnsOnTrustedEnabled,
                appPrefs.trustedSsids,
                TrustedNetworkManager.wifiInfoFlow,
            ) { enabled, ssids, wifiInfo -> Triple(enabled, ssids, wifiInfo) }
                .distinctUntilChanged()
                .drop(1)
                .collectLatest {
                    dnsResolver.resolveAndConfigureDns(goTunnelAdapter)
                }
        }
        return listOf(filterJob, langJob, dohBypassJob, preferredIpJob, trustedDnsJob)
    }
}
