package app.pwhs.blockads.service

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

enum class TproxyProbeOutcome {
    PASSED,
    FAILED,
    SKIPPED_OFFLINE,
}

/**
 * End-to-end IPv4 TPROXY DNS data-plane probe executed from the privileged UID 0
 * [RootTproxyDnsService] process. Sends a UDP DNS A query for `local.pwhs.app` to
 * an unroutable RFC 5737 TEST-NET-2 address (`198.51.100.53:53`): only if the
 * kernel mangle OUTPUT -> policy route -> lo PREROUTING TPROXY -> Go engine path
 * is working will the engine immediately synthesize `64.29.17.100` (offline-safe).
 */
object RootTproxyProbe {

    private const val PROBE_HOST = "local.pwhs.app"
    private const val PROBE_DST_IP = "198.51.100.53"
    private const val PROBE_DST_PORT = 53
    private const val DEFAULT_TX_ID = 0x5A5A
    private val EXPECTED_SYNTH_IP = byteArrayOf(64, 29, 17, 100)

    internal fun buildLocalAssetDnsQuery(txId: Int = DEFAULT_TX_ID): ByteArray {
        val out = ByteArrayOutputStream(64)
        // Header: ID, Flags (RD=1), QDCOUNT=1, ANCOUNT=0, NSCOUNT=0, ARCOUNT=0
        out.write((txId ushr 8) and 0xFF)
        out.write(txId and 0xFF)
        out.write(0x01)
        out.write(0x00)
        out.write(0x00)
        out.write(0x01)
        repeat(6) { out.write(0x00) }
        // Question: local.pwhs.app IN A
        for (label in PROBE_HOST.split('.')) {
            out.write(label.length)
            out.write(label.toByteArray(Charsets.US_ASCII))
        }
        out.write(0x00)
        out.write(0x00)
        out.write(0x01) // QTYPE = A
        out.write(0x00)
        out.write(0x01) // QCLASS = IN
        return out.toByteArray()
    }

    internal fun isExpectedLocalAssetReply(
        packet: ByteArray,
        length: Int,
        expectedTxId: Int = DEFAULT_TX_ID,
    ): Boolean {
        if (length < 16) return false
        val txId = ((packet[0].toInt() and 0xFF) shl 8) or (packet[1].toInt() and 0xFF)
        if (txId != (expectedTxId and 0xFFFF)) return false
        val isResponse = (packet[2].toInt() and 0x80) != 0
        val rcode = packet[3].toInt() and 0x0F
        val anCount = ((packet[6].toInt() and 0xFF) shl 8) or (packet[7].toInt() and 0xFF)
        if (!isResponse || rcode != 0 || anCount < 1) return false

        // Look for the 4-byte RDATA of 64.29.17.100 preceded by RDLENGTH = 0x0004.
        for (i in 12..(length - 6)) {
            if (packet[i] == 0.toByte() &&
                packet[i + 1] == 4.toByte() &&
                packet[i + 2] == EXPECTED_SYNTH_IP[0] &&
                packet[i + 3] == EXPECTED_SYNTH_IP[1] &&
                packet[i + 4] == EXPECTED_SYNTH_IP[2] &&
                packet[i + 5] == EXPECTED_SYNTH_IP[3]
            ) {
                return true
            }
        }
        return false
    }

    fun probeIpv4Tproxy(timeoutMs: Int = 1_200): TproxyProbeOutcome {
        val query = buildLocalAssetDnsQuery(DEFAULT_TX_ID)
        var socket: DatagramSocket? = null
        return try {
            socket = DatagramSocket()
            socket.soTimeout = timeoutMs
            val dst = InetAddress.getByName(PROBE_DST_IP)
            try {
                socket.send(DatagramPacket(query, query.size, dst, PROBE_DST_PORT))
            } catch (e: IOException) {
                val msg = e.message.orEmpty()
                if (msg.contains("ENETUNREACH", ignoreCase = true) ||
                    msg.contains("EHOSTUNREACH", ignoreCase = true) ||
                    msg.contains("unreachable", ignoreCase = true)
                ) {
                    return TproxyProbeOutcome.SKIPPED_OFFLINE
                }
                return TproxyProbeOutcome.FAILED
            }

            val recvBuf = ByteArray(512)
            val resp = DatagramPacket(recvBuf, recvBuf.size)
            socket.receive(resp)
            if (isExpectedLocalAssetReply(recvBuf, resp.length, DEFAULT_TX_ID)) {
                TproxyProbeOutcome.PASSED
            } else {
                TproxyProbeOutcome.FAILED
            }
        } catch (_: SocketTimeoutException) {
            TproxyProbeOutcome.FAILED
        } catch (_: Throwable) {
            TproxyProbeOutcome.FAILED
        } finally {
            runCatching { socket?.close() }
        }
    }
}
