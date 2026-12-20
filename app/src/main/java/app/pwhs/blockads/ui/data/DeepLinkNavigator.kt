package app.pwhs.blockads.ui.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface DeepLinkTarget {
    data object Logs : DeepLinkTarget
    data object ProxyVpn : DeepLinkTarget
    data class Browser(val url: String = "") : DeepLinkTarget
}

object DeepLinkNavigator {
    private val _pendingTarget = MutableStateFlow<DeepLinkTarget?>(null)
    val pendingTarget: StateFlow<DeepLinkTarget?> = _pendingTarget.asStateFlow()

    fun navigate(target: DeepLinkTarget) {
        _pendingTarget.value = target
    }

    fun consume() {
        _pendingTarget.value = null
    }
}
