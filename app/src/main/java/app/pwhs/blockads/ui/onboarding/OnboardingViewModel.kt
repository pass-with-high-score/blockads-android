package app.pwhs.blockads.ui.onboarding

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import app.pwhs.blockads.BuildConfig
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.data.entities.DnsProvider
import app.pwhs.blockads.data.entities.DnsProviders
import app.pwhs.blockads.utils.AnalyticsTracker
import app.pwhs.blockads.utils.CrashReportingManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class OnboardingViewModel(
    private val appPrefs: AppPreferences,
    application: Application
) : AndroidViewModel(application) {

    private val _selectedDnsProvider = MutableStateFlow(DnsProviders.SYSTEM)
    val selectedDnsProvider: StateFlow<DnsProvider> = _selectedDnsProvider.asStateFlow()

    private val _crashReportingOptIn = MutableStateFlow(defaultCrashReportingOptIn())
    val crashReportingOptIn: StateFlow<Boolean> = _crashReportingOptIn.asStateFlow()

    fun selectDnsProvider(provider: DnsProvider) {
        _selectedDnsProvider.value = provider
    }

    fun setCrashReportingEnabled(enabled: Boolean) {
        _crashReportingOptIn.value = enabled
    }

    suspend fun completeOnboarding(skipped: Boolean = false) {
        val effectiveOptIn = if (skipped) false else _crashReportingOptIn.value
        appPrefs.setCrashReportingEnabled(effectiveOptIn)
        CrashReportingManager.toggleSentry(getApplication(), effectiveOptIn)

        // Save DNS provider
        val provider = _selectedDnsProvider.value
        appPrefs.setDnsProviderId(provider.id)
        appPrefs.setUpstreamDns(provider.ipAddress)

        // Set protocol based on provider capabilities
        if (provider.dohUrl != null) {
            if (provider.dohUrl.startsWith("quic://", ignoreCase = true)) {
                appPrefs.setDnsProtocol(DnsProtocol.DOQ)
            } else {
                appPrefs.setDnsProtocol(DnsProtocol.DOH)
            }
            appPrefs.setDohUrl(provider.dohUrl)
        } else {
            appPrefs.setDnsProtocol(DnsProtocol.PLAIN)
        }

        appPrefs.setFallbackDns(selectFallbackDns(provider).ipAddress)

        // Mark onboarding as completed
        appPrefs.setOnboardingCompleted(true)
        AnalyticsTracker.trackOnboarding(
            action = if (skipped) AnalyticsTracker.OnboardingAction.SKIPPED else AnalyticsTracker.OnboardingAction.COMPLETED,
            optIn = effectiveOptIn,
        )
    }

    companion object {
        // Only F-Droid stays strictly off by default; GitHub/Store pre-toggle until confirmed via Get Started.
        internal fun defaultCrashReportingOptIn(flavor: String = BuildConfig.FLAVOR): Boolean =
            flavor != "fdroid"
        /**
         * Select a fallback DNS provider different from the primary one.
         * Uses privacy-friendly Quad9 ↔ AdGuard pairing for standard fallbacks.
         */
        internal fun selectFallbackDns(primary: DnsProvider): DnsProvider {
            return when (primary.id) {
                DnsProviders.QUAD9.id -> DnsProviders.QUAD9_DOQ
                DnsProviders.QUAD9_DOQ.id -> DnsProviders.QUAD9
                DnsProviders.DNSBUNKER.id -> DnsProviders.DNSBUNKER_DOQ
                DnsProviders.DNSBUNKER_DOQ.id -> DnsProviders.DNSBUNKER
                DnsProviders.CLOUDFLARE.id -> DnsProviders.CLOUDFLARE_ODOH
                DnsProviders.CLOUDFLARE_ODOH.id -> DnsProviders.CLOUDFLARE
                DnsProviders.OPENDNS.id -> DnsProviders.OPENDNS_FAMILY
                DnsProviders.OPENDNS_FAMILY.id -> DnsProviders.OPENDNS
                DnsProviders.SYSTEM.id -> DnsProviders.QUAD9
                else -> DnsProviders.ALL_PROVIDERS.firstOrNull {
                    it.id != primary.id && it.id != DnsProviders.SYSTEM.id
                } ?: DnsProviders.QUAD9
            }
        }
    }
}
