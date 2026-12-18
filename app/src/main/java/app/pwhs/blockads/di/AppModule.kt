package app.pwhs.blockads.di

import app.pwhs.blockads.BuildConfig
import app.pwhs.blockads.data.AppDatabase
import app.pwhs.shared.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.remote.FilterDownloadManager
import app.pwhs.blockads.data.remote.api.CustomFilterApi
import app.pwhs.blockads.data.repository.CustomFilterManager
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.data.repository.FilterCatalogRepository
import app.pwhs.blockads.data.repository.PlatformRepository
import app.pwhs.blockads.data.repository.VpnCatalogRepository
import app.pwhs.blockads.service.tailscale.TailscalePeerNotifier
import app.pwhs.blockads.ui.dnsprovider.DnsProviderViewModel
import app.pwhs.blockads.ui.filter.detail.FilterDetailViewModel
import app.pwhs.blockads.ui.filter.overlap.FilterOverlapViewModel
import app.pwhs.blockads.ui.filter.FilterSetupViewModel
import app.pwhs.blockads.ui.home.HomeViewModel
import app.pwhs.blockads.ui.logs.LogViewModel
import app.pwhs.blockads.ui.onboarding.OnboardingViewModel
import app.pwhs.blockads.ui.appearance.AppearanceViewModel
import app.pwhs.blockads.ui.settings.SettingsViewModel
import app.pwhs.blockads.ui.statistics.StatisticsViewModel
import app.pwhs.blockads.ui.appmanagement.AppManagementViewModel
import app.pwhs.blockads.ui.domainrules.DomainRulesViewModel
import app.pwhs.blockads.ui.firewall.FirewallViewModel
import app.pwhs.blockads.ui.splash.SplashViewModel
import app.pwhs.blockads.ui.wireguard.WireGuardEditViewModel
import app.pwhs.blockads.ui.wireguard.WireGuardImportViewModel
import app.pwhs.blockads.ui.proxyvpn.ProxyVpnViewModel
import app.pwhs.blockads.ui.vpncatalog.VpnCatalogViewModel
import app.pwhs.blockads.ui.httpsfiltering.HttpsFilteringViewModel
import app.pwhs.blockads.ui.httpsfiltering.wizard.CertInstallationWizardViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.cio.endpoint
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import org.koin.android.ext.koin.androidApplication
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import timber.log.Timber

val appModule = module {

    // HTTP Client
    single {
        HttpClient(CIO) {
            engine {
                requestTimeout = 60_000
                endpoint {
                    connectTimeout = 30_000
                }
            }

            install(Logging) {
                logger = object : Logger {
                    override fun log(message: String) {
                        Timber.d(message)
                    }
                }
                val logLevel = if (BuildConfig.DEBUG) LogLevel.INFO else LogLevel.NONE
                level = logLevel
            }

            install(HttpTimeout) {
                requestTimeoutMillis = 60_000
                connectTimeoutMillis = 30_000
            }

            install(io.ktor.client.plugins.websocket.WebSockets)
        }
    }

    // DNS Clients (Removed - now handled by Go tunnel)

    // Database
    single { AppDatabase.getInstance(androidContext()) }
    single { get<AppDatabase>().dnsLogDao() }
    single { get<AppDatabase>().filterListDao() }
    single { get<AppDatabase>().whitelistDomainDao() }
    single { get<AppDatabase>().dnsErrorDao() }
    single { get<AppDatabase>().customDnsRuleDao() }
    single { get<AppDatabase>().configDao() }
    single { get<AppDatabase>().firewallRuleDao() }
    single { get<AppDatabase>().elementRuleDao() }
    single { get<AppDatabase>().portRuleDao() }
    single { get<AppDatabase>().vpnServerDao() }

    // Preferences
    single { AppPreferences(androidContext()) }
    single { PlatformRepository(androidContext()) }
    single { TailscalePeerNotifier(androidContext()) }

    // Interactive firewall prompt
    single { app.pwhs.blockads.service.FirewallPromptManager(androidContext(), get()) }

    // Port-level firewall (port rules -> engine ruleset lines)
    single {
        app.pwhs.blockads.service.portrules.PortFirewallManager(
            context = androidContext(),
            dao = get(),
            prefs = get<AppPreferences>().portFirewall
        )
    }

    // Repository
    single { FilterDownloadManager(androidContext(), get()) }
    single {
        FilterListRepository(
            context = androidContext(),
            filterListDao = get(),
            whitelistDomainDao = get(),
            customDnsRuleDao = get(),
            client = get(),
            downloadManager = get(),
            appPreferences = get()
        )
    }
    single { CustomFilterApi(get()) }
    single { FilterCatalogRepository(get()) }
    single {
        VpnCatalogRepository(
            context = androidContext(),
            client = get(),
            dao = get(),
            appPrefs = get(),
            platform = get()
        )
    }
    single {
        CustomFilterManager(
            context = androidContext(),
            client = get(),
            filterListDao = get(),
            customFilterApi = get()
        )
    }

    // Browser Dynamic Rules & Search Suggestions
    single { app.pwhs.blockads.ui.browser.rules.BrowserRuleStorage(androidContext()) }
    single<app.pwhs.blockads.ui.browser.rules.BrowserRuleRepository> {
        app.pwhs.blockads.ui.browser.rules.BrowserRuleRepositoryImpl(
            storage = get(),
            client = get()
        )
    }
    single<app.pwhs.blockads.ui.browser.data.SearchSuggestionRepository> {
        app.pwhs.blockads.ui.browser.data.SearchSuggestionRepositoryImpl(
            client = get()
        )
    }

    // GeoIP Database Manager
    single {
        app.pwhs.blockads.data.geoip.GeoIpManager(
            context = androidContext(),
            client = get()
        )
    }

    // ViewModels
    viewModel {
        HomeViewModel(
            platform = get(),
            appPrefs = get(),
            dnsLogDao = get(),
            filterRepo = get(),
            filterListDao = get(),
            whitelistDomainDao = get(),
            customDnsRuleDao = get()
        )
    }
    viewModel { StatisticsViewModel(dnsLogDao = get(), filterListDao = get()) }
    viewModel {
        LogViewModel(
            dnsLogDao = get(),
            filterListDao = get(),
            whitelistDomainDao = get(),
            customDnsRuleDao = get(),
            filterListRepository = get(),
            appPrefs = get(),
            platform = get(),
            firewallRuleDao = get()
        )
    }
    single {
        app.pwhs.blockads.utils.SettingsBackupManager(
            context = androidApplication(),
            appPrefs = get(),
            filterListDao = get(),
            whitelistDomainDao = get(),
            customDnsRuleDao = get(),
            firewallRuleDao = get(),
            configDao = get(),
            filterRepo = get()
        )
    }
    viewModel {
        SettingsViewModel(
            appPrefs = get(),
            filterRepo = get(),
            dnsLogDao = get(),
            whitelistDomainDao = get(),
            filterListDao = get(),
            customDnsRuleDao = get(),
            firewallRuleDao = get(),
            backupManager = get(),
            platform = get()
        )
    }
    viewModel {
        FilterSetupViewModel(
            filterRepo = get(),
            filterListDao = get(),
            customFilterManager = get(),
            platform = get(),
            appPreferences = get(),
            filterCatalog = get()
        )
    }
    viewModel { (filterId: Long) ->
        FilterDetailViewModel(
            filterId = filterId,
            filterListDao = get(),
            dnsLogDao = get(),
            filterRepo = get(),
            platform = get(),
            customFilterManager = get()
        )
    }
    viewModel {
        app.pwhs.blockads.ui.trustednetworks.TrustedNetworksViewModel(
            appPrefs = get(),
            platform = get()
        )
    }
    viewModel {
        DnsProviderViewModel(
            appPrefs = get(),
            platform = get()
        )
    }
    viewModel {
        AppManagementViewModel(
            appPrefs = get(),
            dnsLogDao = get(),
            platform = get(),
        )
    }
    viewModel {
        OnboardingViewModel(
            appPrefs = get(),
            platform = get()
        )
    }
    viewModel {
        FirewallViewModel(
            appPrefs = get(),
            firewallRuleDao = get(),
            promptManager = get(),
            platform = get()
        )
    }
    viewModel {
        app.pwhs.blockads.ui.firewall.ports.PortRulesViewModel(
            appPrefs = get(),
            portRuleDao = get(),
            portFirewall = get(),
            platform = get()
        )
    }
    viewModel {
        app.pwhs.blockads.ui.firewall.prompt.FirewallPromptViewModel(
            promptManager = get(),
            platform = get()
        )
    }
    viewModel {
        AppearanceViewModel(
            appPrefs = get(),
            platform = get()
        )
    }
    viewModel {
        SplashViewModel(
            appPrefs = get(),
        )
    }
    viewModel {
        FilterOverlapViewModel(
            filterListDao = get(),
            platform = get()
        )
    }
    viewModel {
        DomainRulesViewModel(
            whitelistDomainDao = get(),
            customDnsRuleDao = get(),
            filterRepo = get(),
            appPrefs = get(),
            platform = get()
        )
    }
    viewModel {
        WireGuardImportViewModel(
            platform = get()
        )
    }
    viewModel {
        ProxyVpnViewModel(
            platform = get()
        )
    }
    viewModel {
        VpnCatalogViewModel(
            repository = get()
        )
    }
    viewModel {
        app.pwhs.blockads.ui.vpnsettings.VpnSettingsViewModel(
            platform = get(),
            appPrefs = get()
        )
    }
    viewModel {
        WireGuardEditViewModel(
            platform = get()
        )
    }
    viewModel {
        app.pwhs.blockads.ui.proxyvpn.edit.ProxyEditViewModel(
            platform = get(),
            appPrefs = get()
        )
    }
    viewModel {
        HttpsFilteringViewModel(
            platform = get()
        )
    }
    viewModel {
        CertInstallationWizardViewModel(
            platform = get()
        )
    }
    viewModel {
        app.pwhs.blockads.ui.browser.BrowserViewModel(
            platform = get(),
            ruleRepository = get(),
            suggestionRepository = get(),
            elementRuleDao = get()
        )
    }
    viewModel {
        app.pwhs.blockads.ui.browser.elementrules.ElementRulesViewModel(
            platform = get(),
            elementRuleDao = get()
        )
    }
    viewModel {
        app.pwhs.blockads.ui.settings.geoip.GeoIpViewModel(
            platform = get(),
            geoIpManager = get(),
            appPreferences = get()
        )
    }

    // DNS Leak Test
    single<app.pwhs.blockads.data.repository.DnsLeakRepository> {
        app.pwhs.blockads.data.repository.DnsLeakRepositoryImpl(
            client = get(),
            appPrefs = get(),
        )
    }
    viewModel {
        app.pwhs.blockads.ui.dnsprovider.leak.DnsLeakTestViewModel(
            dnsLeakRepository = get()
        )
    }
    viewModel {
        app.pwhs.blockads.ui.tailscale.TailscaleViewModel(
            platform = get(),
            tailscalePeerNotifier = get()
        )
    }
}

