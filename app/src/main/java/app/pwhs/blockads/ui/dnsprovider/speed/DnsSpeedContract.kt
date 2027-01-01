package app.pwhs.blockads.ui.dnsprovider.speed

import app.pwhs.blockads.data.entities.DnsProvider
import app.pwhs.blockads.data.entities.DnsProviders

sealed interface DnsSpeedResult {
    data class Success(val milliseconds: Long) : DnsSpeedResult
    data object Timeout : DnsSpeedResult
    data object Refused : DnsSpeedResult
    data object Failed : DnsSpeedResult
}

data class DnsSpeedUiState(
    val pending: Set<DnsSpeedTarget> = emptySet(),
    val results: Map<DnsSpeedTarget, DnsSpeedResult> = emptyMap(),
    val total: Int = 0,
) {
    val running get() = pending.isNotEmpty()

    fun fastestBuiltIn(visible: List<DnsProvider>): Set<DnsSpeedTarget> =
        if (running || results.isEmpty()) emptySet() else fastest(visible.map { it.asTarget() })

    fun fastest(targets: List<DnsSpeedTarget>): Set<DnsSpeedTarget> {
        if (running) return emptySet()
        val successful = targets.filter {
            it.id != DnsProviders.SYSTEM.id && results[it] is DnsSpeedResult.Success
        }
        if (successful.isEmpty()) return emptySet()
        val best = successful.minOf { (results[it] as DnsSpeedResult.Success).milliseconds }
        return successful.filterTo(linkedSetOf()) { results[it] == DnsSpeedResult.Success(best) }
    }
}

sealed interface DnsSpeedIntent {
    data class Start(val targets: List<DnsSpeedTarget>) : DnsSpeedIntent
    data object Cancel : DnsSpeedIntent
}
