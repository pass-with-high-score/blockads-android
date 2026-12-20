package app.pwhs.blockadstv.di

import app.pwhs.blockadstv.data.TvDatabase
import app.pwhs.blockadstv.data.datastore.TvPreferences
import app.pwhs.blockadstv.data.remote.FilterDownloadManager
import app.pwhs.blockadstv.data.repository.FilterListRepository
import app.pwhs.blockadstv.ui.screens.home.TvHomeViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpMethod
import java.io.IOException
import java.util.concurrent.TimeUnit
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val tvAppModule = module {
    // HTTP client
    single {
        HttpClient(OkHttp) {
            engine {
                config {
                    connectTimeout(30, TimeUnit.SECONDS)
                    readTimeout(60, TimeUnit.SECONDS)
                    writeTimeout(60, TimeUnit.SECONDS)
                    retryOnConnectionFailure(true)
                }
            }

            install(HttpRequestRetry) {
                retryOnExceptionIf(maxRetries = 2) { request, cause ->
                    request.method == HttpMethod.Get && cause is IOException
                }
                exponentialDelay(base = 2.0, baseDelayMs = 500)
            }

            install(HttpTimeout) {
                requestTimeoutMillis = 60_000
                connectTimeoutMillis = 30_000
                socketTimeoutMillis = 60_000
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

    // Firewall
    single { app.pwhs.blockadstv.service.TvFirewallManager(get()) }

    // Preferences
    single { TvPreferences(androidContext()) }

    // Repositories
    single { FilterDownloadManager(androidContext(), get()) }
    single { app.pwhs.blockadstv.data.remote.AiModelDownloadManager(androidContext(), get()) }
    single { FilterListRepository(androidContext(), get(), get(), get(), get(), get()) }
    single { app.pwhs.blockadstv.utils.SubscriptionManager(get(), get()) }

    // ViewModels
    viewModel { TvHomeViewModel(get(), get(), get()) }
    viewModel { app.pwhs.blockadstv.ui.screens.proxy.ProxyViewModel(get(), get()) }
}
