package app.pwhs.blockads.ui.proxyvpn

enum class ProxyVpnErrorCategory(val wire: String) {
    SUBSCRIPTION("PROXY_SUBSCRIPTION"),
    WIREGUARD_CONFIG("WIREGUARD_CONFIG"),
}

data class ProxyVpnError(
    val message: String,
    val category: ProxyVpnErrorCategory,
)
