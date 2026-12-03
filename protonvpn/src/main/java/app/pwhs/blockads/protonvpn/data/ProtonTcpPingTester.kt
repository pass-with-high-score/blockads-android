package app.pwhs.blockads.protonvpn.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

sealed interface ProtonPingResult {
    data object Measuring : ProtonPingResult
    data class Success(val latencyMs: Long) : ProtonPingResult
    data object Timeout : ProtonPingResult
    data class Error(val message: String) : ProtonPingResult
}

/**
 * Fast parallel TCP handshake RTT measurer for Proton VPN servers (`EntryIP:443`).
 * Uses representative-per-country sampling for large Plus server lists so 100+ countries
 * finish in ~1-2 seconds without overwhelming sockets or the UI thread.
 */
object ProtonTcpPingTester {

    private const val PROTON_TCP_PING_PORT = 443
    private const val DEFAULT_TIMEOUT_MS = 1800
    private const val MAX_CONCURRENCY = 16

    suspend fun pingHost(
        host: String,
        port: Int = PROTON_TCP_PING_PORT,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
        socketProtector: ((Socket) -> Unit)? = null,
    ): ProtonPingResult = withContext(Dispatchers.IO) {
        if (host.isBlank()) return@withContext ProtonPingResult.Error("No IP")
        val socket = Socket()
        try {
            socketProtector?.invoke(socket)
            val startNs = System.nanoTime()
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            ProtonPingResult.Success(elapsedMs)
        } catch (_: SocketTimeoutException) {
            ProtonPingResult.Timeout
        } catch (e: Exception) {
            ProtonPingResult.Error(e.message ?: "Unreachable")
        } finally {
            runCatching { socket.close() }
        }
    }

    /**
     * Picks up to [maxPerCountry] lowest-load servers per country, pings them in parallel,
     * and emits batched updates via [onBatchResult].
     */
    suspend fun pingCountryRepresentatives(
        servers: List<ProtonLogicalServer>,
        maxPerCountry: Int = 1,
        socketProtector: ((Socket) -> Unit)? = null,
        onBatchResult: (Map<String, ProtonPingResult>) -> Unit,
    ) {
        val targets = servers
            .groupBy { it.exitCountry.uppercase() }
            .values
            .flatMap { list ->
                list.sortedBy { it.load }.take(maxPerCountry)
            }
        pingTargetsBatched(targets, socketProtector, onBatchResult)
    }

    suspend fun pingTargetsBatched(
        targets: List<ProtonLogicalServer>,
        socketProtector: ((Socket) -> Unit)? = null,
        onBatchResult: (Map<String, ProtonPingResult>) -> Unit,
    ) = coroutineScope {
        val semaphore = Semaphore(MAX_CONCURRENCY)
        val byIp = targets
            .mapNotNull { srv ->
                val ip = srv.firstAvailablePhysical()?.wireGuardEntryIp ?: return@mapNotNull null
                srv.id to ip
            }
            .groupBy({ it.second }, { it.first })

        val pending = ConcurrentHashMap<String, ProtonPingResult>()
        byIp.map { (ip, ids) ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val result = pingHost(ip, socketProtector = socketProtector)
                    ids.forEach { id -> pending[id] = result }
                    if (pending.size >= 12) {
                        val snapshot = HashMap<String, ProtonPingResult>()
                        val iter = pending.entries.iterator()
                        while (iter.hasNext()) {
                            val entry = iter.next()
                            snapshot[entry.key] = entry.value
                            iter.remove()
                        }
                        if (snapshot.isNotEmpty()) {
                            onBatchResult(snapshot)
                        }
                    }
                }
            }
        }.awaitAll()

        if (pending.isNotEmpty()) {
            onBatchResult(HashMap(pending))
        }
    }
}
