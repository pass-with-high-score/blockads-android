package app.pwhs.blockads.protonvpn

import app.pwhs.blockads.protonvpn.data.ProtonSessionStore
import app.pwhs.blockads.protonvpn.data.ProtonVpnApiClient
import app.pwhs.blockads.protonvpn.ui.ProtonVpnViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

/**
 * Self-contained Koin module for the optional `:protonvpn` feature.
 * Remove this module + the Gradle dependency to drop Proton VPN support completely.
 */
val protonVpnModule = module {
    single { ProtonSessionStore(androidContext()) }
    single { ProtonVpnApiClient(httpClient = get()) }
    viewModel { ProtonVpnViewModel(apiClient = get(), sessionStore = get()) }
}
