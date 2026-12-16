package app.pwhs.blockads.utils

import app.pwhs.blockads.data.model.SniProxyRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.EOFException
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class SniProbeFailureReason {
    TIMEOUT,
    REFUSED,
    RESET,
    SSL_ERROR,
    HTTP_ERROR,
    INVALID_TARGET,
    UNKNOWN
}

sealed interface SniProxyProbeStatus {
    data object Checking : SniProxyProbeStatus
    data class Alive(
        val latencyMs: Long,
        val httpStatus: Int? = null,
        val testedIp: String = ""
    ) : SniProxyProbeStatus

    data class Dead(
        val reason: SniProbeFailureReason,
        val detail: String? = null
    ) : SniProxyProbeStatus
}

object SniProxyProber {

    private const val DEFAULT_TIMEOUT_MS = 4_500
    private const val FALLBACK_PROBE_DOMAIN = "www.google.com"

    suspend fun probe(
        rule: SniProxyRule,
        targetIpOverride: String = rule.targetIp,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS
    ): SniProxyProbeStatus = withContext(Dispatchers.IO) {
        val ip = targetIpOverride.trim()
        if (ip.isEmpty() || rule.targetPort !in 1..65535) {
            return@withContext SniProxyProbeStatus.Dead(SniProbeFailureReason.INVALID_TARGET)
        }
        val probeDomain = selectProbeDomain(rule.domains)
        val probePath = selectProbePath(probeDomain)
        probeEndpoint(
            ip = ip,
            port = rule.targetPort,
            sniDomain = probeDomain,
            httpPath = probePath,
            timeoutMs = timeoutMs
        )
    }

    internal fun probeEndpoint(
        ip: String,
        port: Int,
        sniDomain: String,
        httpPath: String,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS
    ): SniProxyProbeStatus {
        val startNanos = System.nanoTime()
        var rawSocket: Socket? = null
        var sslSocket: SSLSocket? = null
        return try {
            rawSocket = Socket().apply {
                soTimeout = timeoutMs
                connect(InetSocketAddress(ip, port), timeoutMs)
            }
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            sslSocket = (factory.createSocket(rawSocket, sniDomain, port, true) as SSLSocket).apply {
                soTimeout = timeoutMs
                val params = sslParameters
                params.serverNames = listOf(SNIHostName(sniDomain))
                sslParameters = params
                startHandshake()
            }
            val verified = HttpsURLConnection.getDefaultHostnameVerifier()
                .verify(sniDomain, sslSocket.session)
            if (!verified) {
                return SniProxyProbeStatus.Dead(
                    reason = SniProbeFailureReason.SSL_ERROR,
                    detail = "Hostname mismatch"
                )
            }

            val request = buildString {
                append("HEAD ").append(httpPath).append(" HTTP/1.1\r\n")
                append("Host: ").append(sniDomain).append("\r\n")
                append("User-Agent: Mozilla/5.0\r\n")
                append("Connection: close\r\n\r\n")
            }
            sslSocket.outputStream.apply {
                write(request.toByteArray(Charsets.US_ASCII))
                flush()
            }

            val statusLine = BufferedReader(InputStreamReader(sslSocket.inputStream, Charsets.US_ASCII))
                .readLine()
            val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(1L)
            val statusCode = parseHttpStatusCode(statusLine)

            when {
                statusLine == null -> SniProxyProbeStatus.Dead(
                    reason = SniProbeFailureReason.RESET,
                    detail = "Empty response"
                )
                statusCode != null && isHealthyHttpStatus(statusCode) -> SniProxyProbeStatus.Alive(
                    latencyMs = elapsedMs,
                    httpStatus = statusCode,
                    testedIp = ip
                )
                statusCode != null -> SniProxyProbeStatus.Dead(
                    reason = SniProbeFailureReason.HTTP_ERROR,
                    detail = "HTTP $statusCode"
                )
                else -> SniProxyProbeStatus.Dead(
                    reason = SniProbeFailureReason.HTTP_ERROR,
                    detail = statusLine.take(40)
                )
            }
        } catch (e: SocketTimeoutException) {
            SniProxyProbeStatus.Dead(SniProbeFailureReason.TIMEOUT, e.message)
        } catch (e: ConnectException) {
            SniProxyProbeStatus.Dead(SniProbeFailureReason.REFUSED, e.message)
        } catch (e: SSLPeerUnverifiedException) {
            SniProxyProbeStatus.Dead(SniProbeFailureReason.SSL_ERROR, e.message)
        } catch (e: SSLHandshakeException) {
            SniProxyProbeStatus.Dead(SniProbeFailureReason.SSL_ERROR, e.message)
        } catch (e: SSLException) {
            SniProxyProbeStatus.Dead(SniProbeFailureReason.SSL_ERROR, e.message)
        } catch (e: EOFException) {
            SniProxyProbeStatus.Dead(SniProbeFailureReason.RESET, e.message)
        } catch (e: SocketException) {
            SniProxyProbeStatus.Dead(SniProbeFailureReason.RESET, e.message)
        } catch (e: Throwable) {
            SniProxyProbeStatus.Dead(SniProbeFailureReason.UNKNOWN, e.message)
        } finally {
            runCatching { sslSocket?.close() }
            runCatching { rawSocket?.close() }
        }
    }

    internal fun selectProbeDomain(domains: List<String>): String {
        val cleaned = domains.mapNotNull { raw ->
            raw.trim()
                .lowercase()
                .removePrefix("*.")
                .removePrefix(".")
                .removeSuffix(".")
                .takeIf { it.isNotEmpty() && !it.contains('*') }
        }
        if (cleaned.isEmpty()) return FALLBACK_PROBE_DOMAIN
        return cleaned.firstOrNull { it.startsWith("www.") }
            ?: cleaned.firstOrNull { !it.endsWith("googlevideo.com") }
            ?: cleaned.first()
    }

    internal fun selectProbePath(domain: String): String =
        if (domain.endsWith("youtube.com") || domain.endsWith("google.com")) "/generate_204" else "/"

    internal fun parseHttpStatusCode(statusLine: String?): Int? {
        if (statusLine.isNullOrBlank()) return null
        val parts = statusLine.trim().split(' ')
        if (parts.size < 2 || !parts[0].startsWith("HTTP/", ignoreCase = true)) return null
        return parts[1].toIntOrNull()
    }

    internal fun isHealthyHttpStatus(code: Int): Boolean = code in 200..499
}
