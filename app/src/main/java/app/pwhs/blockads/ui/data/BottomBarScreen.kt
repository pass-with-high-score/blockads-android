package app.pwhs.blockads.ui.data

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences

enum class BottomBarScreen(
    val id: String,
    @StringRes val labelRes: Int,
    @DrawableRes val icon: Int,
    val isRequired: Boolean = false,
) {
    Home(
        id = "home",
        labelRes = R.string.nav_home,
        icon = R.drawable.ic_home,
        isRequired = true,
    ),

    FilterSetup(
        id = "filter",
        labelRes = R.string.nav_filter,
        icon = R.drawable.ic_shield,
    ),

    Proxy(
        id = "proxy",
        labelRes = R.string.nav_proxy,
        icon = R.drawable.ic_nav_proxy,
    ),

    Firewall(
        id = "firewall",
        labelRes = R.string.settings_firewall,
        icon = R.drawable.ic_fire,
    ),

    DomainRule(
        id = "domain_rules",
        labelRes = R.string.domain_rules_title,
        icon = R.drawable.ic_crown,
    ),

    Logs(
        id = "logs",
        labelRes = R.string.nav_logs,
        icon = R.drawable.ic_history,
    ),

    Statistics(
        id = "statistics",
        labelRes = R.string.nav_statistics,
        icon = R.drawable.ic_chart_bar,
    ),

    Dns(
        id = "dns",
        labelRes = R.string.nav_dns,
        icon = R.drawable.ic_dns,
    ),

    AiShield(
        id = "ai_shield",
        labelRes = R.string.nav_ai_shield,
        icon = R.drawable.ic_nav_ai_shield,
    ),

    AppManagement(
        id = "apps",
        labelRes = R.string.nav_apps,
        icon = R.drawable.ic_settings_app_management,
    ),

    HttpsFiltering(
        id = "https",
        labelRes = R.string.nav_https,
        icon = R.drawable.ic_settings_https,
    ),

    Tailscale(
        id = "tailscale",
        labelRes = R.string.nav_tailscale,
        icon = R.drawable.ic_tailscale,
    ),

    GeoIp(
        id = "geoip",
        labelRes = R.string.nav_geoip,
        icon = R.drawable.ic_nav_geoip,
    ),

    TrustedNetworks(
        id = "trusted_wifi",
        labelRes = R.string.nav_trusted_wifi,
        icon = R.drawable.ic_settings_trusted_wifi,
    ),

    Settings(
        id = "settings",
        labelRes = R.string.nav_settings,
        icon = R.drawable.ic_setting,
        isRequired = true,
    );

    companion object {
        const val MIN_TABS = 2
        const val MAX_TABS = 5

        fun fromId(id: String?): BottomBarScreen? = entries.firstOrNull { it.id == id?.trim() }

        fun serialize(tabs: List<BottomBarScreen>): String =
            tabs.distinct().joinToString(",") { it.id }

        fun defaultTabs(secondaryTab: String, isStore: Boolean): List<BottomBarScreen> {
            val second = when (secondaryTab) {
                AppPreferences.BOTTOM_NAV_TAB_FILTER -> FilterSetup
                AppPreferences.BOTTOM_NAV_TAB_VPN -> Proxy
                else -> if (isStore) Proxy else FilterSetup
            }
            return listOf(Home, second, Firewall, DomainRule, Settings)
        }

        fun resolveBottomBarScreens(
            customTabsSerialized: String?,
            secondaryTab: String,
            isStore: Boolean,
        ): List<BottomBarScreen> {
            if (customTabsSerialized.isNullOrBlank()) {
                return defaultTabs(secondaryTab, isStore)
            }
            val parsed = customTabsSerialized
                .split(",")
                .mapNotNull(::fromId)
                .distinct()
                .toMutableList()
            if (Home !in parsed) parsed.add(0, Home)
            if (Settings !in parsed) parsed.add(Settings)
            if (parsed.size <= MAX_TABS) return parsed

            var optionalBudget = MAX_TABS - parsed.count { it.isRequired }
            return parsed.filter { tab ->
                if (tab.isRequired) {
                    true
                } else if (optionalBudget > 0) {
                    optionalBudget--
                    true
                } else {
                    false
                }
            }
        }

        fun resolveBottomBarScreens(secondaryTab: String, isStore: Boolean): List<BottomBarScreen> =
            resolveBottomBarScreens(customTabsSerialized = null, secondaryTab = secondaryTab, isStore = isStore)

        fun resolveStartTab(startTabId: String?, activeTabs: List<BottomBarScreen>): BottomBarScreen {
            val candidate = fromId(startTabId)
            return when {
                candidate != null && candidate in activeTabs -> candidate
                Home in activeTabs -> Home
                else -> activeTabs.firstOrNull() ?: Home
            }
        }
    }
}