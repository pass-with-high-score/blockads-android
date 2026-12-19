package app.pwhs.blockads.ui.data

import app.pwhs.blockads.data.datastore.AppPreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class BottomBarScreenTest {

    @Test
    fun `default tabs respect secondary tab and flavor`() {
        assertEquals(
            listOf(
                BottomBarScreen.Home,
                BottomBarScreen.FilterSetup,
                BottomBarScreen.Firewall,
                BottomBarScreen.DomainRule,
                BottomBarScreen.Settings,
            ),
            BottomBarScreen.resolveBottomBarScreens(null, AppPreferences.BOTTOM_NAV_TAB_AUTO, isStore = false),
        )
        assertEquals(
            BottomBarScreen.Proxy,
            BottomBarScreen.resolveBottomBarScreens(null, AppPreferences.BOTTOM_NAV_TAB_AUTO, isStore = true)[1],
        )
        assertEquals(
            BottomBarScreen.FilterSetup,
            BottomBarScreen.resolveBottomBarScreens("", AppPreferences.BOTTOM_NAV_TAB_FILTER, isStore = true)[1],
        )
        assertEquals(
            BottomBarScreen.Proxy,
            BottomBarScreen.resolveBottomBarScreens("   ", AppPreferences.BOTTOM_NAV_TAB_VPN, isStore = false)[1],
        )
    }

    @Test
    fun `custom tabs round trip and enforce required home and settings`() {
        val custom = listOf(BottomBarScreen.Logs, BottomBarScreen.Dns, BottomBarScreen.AiShield)
        val serialized = BottomBarScreen.serialize(custom)
        assertEquals("logs,dns,ai_shield", serialized)

        assertEquals(
            listOf(
                BottomBarScreen.Home,
                BottomBarScreen.Logs,
                BottomBarScreen.Dns,
                BottomBarScreen.AiShield,
                BottomBarScreen.Settings,
            ),
            BottomBarScreen.resolveBottomBarScreens(serialized, AppPreferences.BOTTOM_NAV_TAB_AUTO, isStore = false),
        )
    }

    @Test
    fun `deduplicates ignores invalid ids and caps at max five while keeping required tabs`() {
        val resolved = BottomBarScreen.resolveBottomBarScreens(
            "logs,unknown_tab,logs,statistics,dns,ai_shield,firewall,settings,home",
            AppPreferences.BOTTOM_NAV_TAB_AUTO,
            isStore = false,
        )
        assertEquals(
            listOf(
                BottomBarScreen.Logs,
                BottomBarScreen.Statistics,
                BottomBarScreen.Dns,
                BottomBarScreen.Settings,
                BottomBarScreen.Home,
            ),
            resolved,
        )
    }

    @Test
    fun `resolveStartTab returns target when active or falls back to home`() {
        val active = listOf(BottomBarScreen.Home, BottomBarScreen.Logs, BottomBarScreen.Settings)
        assertEquals(BottomBarScreen.Logs, BottomBarScreen.resolveStartTab("logs", active))
        assertEquals(BottomBarScreen.Home, BottomBarScreen.resolveStartTab("dns", active))
        assertEquals(BottomBarScreen.Home, BottomBarScreen.resolveStartTab(null, active))
        assertEquals(BottomBarScreen.Home, BottomBarScreen.resolveStartTab("invalid", active))
    }

    @Test
    fun `extended tabs round trip and resolve as start tab`() {
        val extended = listOf(
            BottomBarScreen.AppManagement,
            BottomBarScreen.HttpsFiltering,
            BottomBarScreen.Tailscale,
            BottomBarScreen.GeoIp,
            BottomBarScreen.TrustedNetworks,
        )
        assertEquals("apps,https,tailscale,geoip,trusted_wifi", BottomBarScreen.serialize(extended))

        val resolved = BottomBarScreen.resolveBottomBarScreens(
            "home,apps,https,tailscale,settings",
            AppPreferences.BOTTOM_NAV_TAB_AUTO,
            isStore = false,
        )
        assertEquals(
            listOf(
                BottomBarScreen.Home,
                BottomBarScreen.AppManagement,
                BottomBarScreen.HttpsFiltering,
                BottomBarScreen.Tailscale,
                BottomBarScreen.Settings,
            ),
            resolved,
        )
        assertEquals(BottomBarScreen.Tailscale, BottomBarScreen.resolveStartTab("tailscale", resolved))
        assertEquals(BottomBarScreen.Home, BottomBarScreen.resolveStartTab("geoip", resolved))

        val secondaryExtended = BottomBarScreen.resolveBottomBarScreens(
            "home,geoip,trusted_wifi,settings",
            AppPreferences.BOTTOM_NAV_TAB_AUTO,
            isStore = false,
        )
        assertEquals(
            listOf(
                BottomBarScreen.Home,
                BottomBarScreen.GeoIp,
                BottomBarScreen.TrustedNetworks,
                BottomBarScreen.Settings,
            ),
            secondaryExtended,
        )
        assertEquals(BottomBarScreen.TrustedNetworks, BottomBarScreen.resolveStartTab("trusted_wifi", secondaryExtended))
    }
}
