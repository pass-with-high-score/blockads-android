package app.pwhs.blockadstv.di

import app.pwhs.blockadstv.data.TvDatabase
import app.pwhs.blockadstv.data.datastore.TvPreferences
import app.pwhs.blockadstv.data.remote.FilterDownloadManager
import app.pwhs.blockadstv.data.repository.FilterListRepository
import app.pwhs.blockadstv.ui.screens.home.TvHomeViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.cio.endpoint
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val tvAppModule = module {
    // HTTP client
    single {
        HttpClient(CIO) {
            engine {
                requestTimeout = 60_000
                endpoint {
                    connectTimeout = 30_000
                }
            }
        }
    }

    // Database
    single { TvDatabase.getInstance(androidContext()) }
    single { get<TvDatabase>().dnsLogDao() }
    single { get<TvDatabase>().filterListDao() }
    single { get<TvDatabase>().whitelistDomainDao() }
    single { get<TvDatabase>().customDnsRuleDao() }
    single { get<TvDatabase>().firewallRuleDao() }
    single { get<TvDatabase>().portRuleDao() }

    // Firewall
    single { app.pwhs.blockadstv.service.TvFirewallManager(get()) }
    single { app.pwhs.blockadstv.service.portrules.PortFirewallManager(androidContext(), get(), get()) }

    // Preferences
    single { TvPreferences(androidContext()) }

    // Repositories
    single { FilterDownloadManager(androidContext(), get()) }
    single { FilterListRepository(androidContext(), get(), get(), get()) }
    single { app.pwhs.blockadstv.utils.SubscriptionManager(get(), get()) }

    // ViewModels
    viewModel { TvHomeViewModel(get(), get(), get()) }
    viewModel { app.pwhs.blockadstv.ui.screens.proxy.ProxyViewModel(get(), get()) }
    viewModel { app.pwhs.blockadstv.ui.screens.firewall.PortRulesViewModel(get(), get(), get()) }
}
