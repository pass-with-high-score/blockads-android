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

sealed interface ProtonPingResult {
    data object Measuring : ProtonPingResult
    data class Success(val latencyMs: Long) : ProtonPingResult
    data object Timeout : ProtonPingResult
    data class Error(val message: String) : ProtonPingResult
}

/**
 * Fast parallel TCP handshake RTT measurer for Proton VPN servers (`EntryIP:443`).
 */
object ProtonTcpPingTester {

    private const val PROTON_TCP_PING_PORT = 443
    private const val DEFAULT_TIMEOUT_MS = 2500
    private const val MAX_CONCURRENCY = 8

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

    suspend fun pingServers(
        servers: List<ProtonLogicalServer>,
        socketProtector: ((Socket) -> Unit)? = null,
        onResult: (serverId: String, result: ProtonPingResult) -> Unit,
    ) = coroutineScope {
        val semaphore = Semaphore(MAX_CONCURRENCY)
        // Deduplicate by EntryIP so multiple logical servers sharing a physical IP are only pinged once.
        val byIp = servers
            .mapNotNull { srv ->
                val ip = srv.firstAvailablePhysical()?.wireGuardEntryIp ?: return@mapNotNull null
                srv.id to ip
            }
            .groupBy({ it.second }, { it.first })

        byIp.map { (ip, ids) ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val result = pingHost(ip, socketProtector = socketProtector)
                    ids.forEach { id -> onResult(id, result) }
                }
            }
        }.awaitAll()
    }
}
