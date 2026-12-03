package app.pwhs.blockads.utils

import android.os.ParcelFileDescriptor
import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.data.entities.DnsProvider
import app.pwhs.blockads.service.AdBlockVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlin.random.Random

/**
 * Measures real resolver round-trip latency across DoH, ODoH, DoQ/DoH3, DoT, and plain UDP DNS.
 * Uses short-lived protected sockets / HttpURLConnections to avoid leaking threads or VPN loops.
 */
class DnsLatencyTester(
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val maxConcurrent: Int = MAX_CONCURRENT_PROBES
) {
    companion object {
        private const val DEFAULT_TIMEOUT_MS = 2_500
        private const val MAX_CONCURRENT_PROBES = 6
        private const val PROBE_DOMAIN = "example.com"
        private val QUERY_PACKET = buildQueryPacket(PROBE_DOMAIN)

        private fun buildQueryPacket(domain: String): ByteArray {
            val out = ByteArrayOutputStream(32)
            val txId = Random.nextInt(1, 0xFFFF)
            out.write((txId shr 8) and 0xFF)
            out.write(txId and 0xFF)
            out.write(0x01); out.write(0x00) // RD=1
            out.write(0x00); out.write(0x01) // QDCOUNT=1
            out.write(0x00); out.write(0x00)
            out.write(0x00); out.write(0x00)
            out.write(0x00); out.write(0x00)
            for (label in domain.split('.')) {
                val b = label.toByteArray(Charsets.UTF_8)
                out.write(b.size)
                out.write(b)
            }
            out.write(0x00)
            out.write(0x00); out.write(0x01) // QTYPE=A
            out.write(0x00); out.write(0x01) // QCLASS=IN
            return out.toByteArray()
        }
    }

    suspend fun pingProvider(
        provider: DnsProvider,
        systemFallbackIp: String? = null
    ): NodePingResult = withContext(Dispatchers.IO) {
        if (provider.id == "system") {
            val target = systemFallbackIp?.takeIf { it.isNotBlank() && it != "0.0.0.0" }
                ?: return@withContext NodePingResult.Error("Local")
            return@withContext probeUdpDns(target, 53)
        }

        val rawUrl = provider.dohUrl?.trim()
        if (rawUrl.isNullOrEmpty()) {
            return@withContext probeUdpDns(provider.ipAddress, 53)
        }

        val stamp = if (DnsStampParser.isStamp(rawUrl)) DnsStampParser.parse(rawUrl) else null
        val protocol = stamp?.protocol ?: when {
            provider.odohRelayUrl != null -> DnsProtocol.ODOH
            rawUrl.startsWith("quic://", ignoreCase = true) -> DnsProtocol.DOQ
            rawUrl.startsWith("h3://", ignoreCase = true) -> DnsProtocol.DOH3
            rawUrl.startsWith("tls://", ignoreCase = true) -> DnsProtocol.DOT
            else -> DnsProtocol.DOH
        }
        val endpointUrl = stamp?.url ?: rawUrl
        val serverIp = stamp?.serverAddr?.takeIf { it.isNotBlank() } ?: provider.ipAddress

        when (protocol) {
            DnsProtocol.DOH, DnsProtocol.ODOH -> {
                val dohResult = probeDoh(endpointUrl)
                if (dohResult is NodePingResult.Success) dohResult
                else if (serverIp.isNotBlank() && serverIp != "0.0.0.0") probeUdpDns(serverIp, 53)
                else dohResult
            }
            DnsProtocol.DOH3 -> {
                val httpsEquiv = "https://${endpointUrl.removePrefix("h3://").removePrefix("H3://")}"
                val dohResult = probeDoh(httpsEquiv)
                if (dohResult is NodePingResult.Success) dohResult
                else probeUdpOrTcp(serverIp, 53, extractHost(endpointUrl), 443)
            }
            DnsProtocol.DOQ -> {
                val udpResult = if (serverIp.isNotBlank() && serverIp != "0.0.0.0") {
                    probeUdpDns(serverIp, 53)
                } else {
                    NodePingResult.Error("No IP")
                }
                if (udpResult is NodePingResult.Success) udpResult
                else probeTcpConnect(extractHost(endpointUrl), 853)
            }
            DnsProtocol.DOT -> probeTcpConnect(extractHost(endpointUrl).ifBlank { serverIp }, 853)
            DnsProtocol.PLAIN -> probeUdpDns(serverIp, 53)
        }
    }

    suspend fun pingAll(
        providers: List<DnsProvider>,
        systemFallbackIp: String? = null,
        onResult: suspend (id: String, NodePingResult) -> Unit
    ) = coroutineScope {
        val semaphore = Semaphore(maxConcurrent)
        providers.map { provider ->
            async {
                semaphore.withPermit {
                    onResult(provider.id, NodePingResult.Testing)
                    val res = runCatching { pingProvider(provider, systemFallbackIp) }
                        .getOrElse { NodePingResult.Error(it.message ?: "Failed") }
                    onResult(provider.id, res)
                }
            }
        }.awaitAll()
    }

    private fun probeDoh(urlStr: String): NodePingResult {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(urlStr)
            val start = System.nanoTime()
            conn = (url.openConnection() as HttpsURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "POST"
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/dns-message")
                setRequestProperty("Accept", "application/dns-message")
            }
            conn.outputStream.use { it.write(QUERY_PACKET) }
            val code = conn.responseCode
            val rtt = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            if (code in 200..299) {
                conn.inputStream.use { it.readBytes() }
                NodePingResult.Success(rtt)
            } else {
                NodePingResult.Error("HTTP $code")
            }
        } catch (_: SocketTimeoutException) {
            NodePingResult.Timeout
        } catch (e: Exception) {
            NodePingResult.Error(e.message ?: "Failed")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun probeUdpOrTcp(ip: String, udpPort: Int, host: String, tcpPort: Int): NodePingResult {
        val udp = if (ip.isNotBlank() && ip != "0.0.0.0") probeUdpDns(ip, udpPort) else null
        return if (udp is NodePingResult.Success) udp else probeTcpConnect(host, tcpPort)
    }

    private fun probeUdpDns(host: String, port: Int): NodePingResult {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty() || cleanHost == "0.0.0.0") return NodePingResult.Error("Invalid IP")
        return DatagramSocket().use { socket ->
            try {
                socket.soTimeout = timeoutMs
                runCatching {
                    ParcelFileDescriptor.fromDatagramSocket(socket).use { pfd ->
                        AdBlockVpnService.tunnelSocketProtector?.protect(pfd.fd.toLong())
                    }
                }
                val address = InetAddress.getByName(cleanHost)
                val req = DatagramPacket(QUERY_PACKET, QUERY_PACKET.size, address, port)
                val respBuf = ByteArray(512)
                val resp = DatagramPacket(respBuf, respBuf.size)
                val start = System.nanoTime()
                socket.send(req)
                socket.receive(resp)
                val rtt = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
                NodePingResult.Success(rtt)
            } catch (_: SocketTimeoutException) {
                NodePingResult.Timeout
            } catch (e: Exception) {
                NodePingResult.Error(e.message ?: "Failed")
            }
        }
    }

    private fun probeTcpConnect(host: String, port: Int): NodePingResult {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) return NodePingResult.Error("Invalid host")
        val socket = Socket()
        return try {
            AdBlockVpnService.socketProtector?.invoke(socket)
            val start = System.nanoTime()
            socket.connect(InetSocketAddress(cleanHost, port), timeoutMs)
            val rtt = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            NodePingResult.Success(rtt)
        } catch (_: SocketTimeoutException) {
            NodePingResult.Timeout
        } catch (e: Exception) {
            NodePingResult.Error(e.message ?: "Failed")
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun extractHost(url: String): String {
        val stripped = url.removePrefix("quic://").removePrefix("QUIC://")
            .removePrefix("h3://").removePrefix("H3://")
            .removePrefix("tls://").removePrefix("TLS://")
            .substringBefore('/')
        return if (stripped.startsWith("[")) {
            stripped.substringAfter('[').substringBefore(']')
        } else {
            stripped.substringBefore(':')
        }
    }
}
