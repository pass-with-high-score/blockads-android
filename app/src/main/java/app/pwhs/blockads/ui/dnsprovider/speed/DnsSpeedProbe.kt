package app.pwhs.blockads.ui.dnsprovider.speed

import android.content.Context
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.DnsProviders
import app.pwhs.blockads.service.vpn.UpstreamDnsResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import tunnel.Tunnel

internal class DnsSpeedProbe(private val context: Context, prefs: AppPreferences) {
    private val resolver = UpstreamDnsResolver(context, prefs)

    suspend fun measure(target: DnsSpeedTarget): Long = withContext(Dispatchers.IO) {
        val primary = if (target.id == DnsProviders.SYSTEM.id) {
            val servers = resolver.getSystemDnsServers(context)
            // Never attribute the service's emergency public fallback to System Default.
            if (servers.isEmpty()) return@withContext -1L
            resolver.resolveSystemDnsPair(servers, "").first
        } else {
            target.primary
        }
        val probe = method ?: return@withContext -1L
        medianDnsLatency {
            probe.invoke(null, target.protocol.name, primary, target.endpoint, target.relay) as? Long ?: -1L
        }
    }

    companion object {
        // The published tunnel is pinned independently of the source build (see docs/TUNNEL.md).
        private val method = try {
            val text = String::class.java
            Tunnel::class.java.getMethod("probeDNSLatency", text, text, text, text)
        } catch (_: NoSuchMethodException) {
            null
        }
        val available get() = method != null
    }
}

// Each native call owns one fresh connection. Never start another sample after cancellation.
internal suspend fun medianDnsLatency(lookup: () -> Long): Long {
    val samples = LongArray(3)
    for (index in samples.indices) {
        currentCoroutineContext().ensureActive()
        val latency = lookup()
        if (latency <= 0) return latency
        samples[index] = latency
    }
    samples.sort()
    return samples[1]
}
