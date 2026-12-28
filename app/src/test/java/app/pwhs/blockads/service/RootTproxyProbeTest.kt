package app.pwhs.blockads.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class RootTproxyProbeTest {

    @Test
    fun `buildLocalAssetDnsQuery encodes standard A query for local pwhs app`() {
        val q = RootTproxyProbe.buildLocalAssetDnsQuery(txId = 0x1234)
        assertEquals(0x12.toByte(), q[0])
        assertEquals(0x34.toByte(), q[1])
        assertEquals(0x01.toByte(), q[2]) // RD=1
        assertEquals(0x01.toByte(), q[5]) // QDCOUNT=1
        // Labels: 5 local 4 pwhs 3 app 0
        assertEquals(5.toByte(), q[12])
        assertEquals("local", String(q, 13, 5, Charsets.US_ASCII))
        assertEquals(4.toByte(), q[18])
        assertEquals("pwhs", String(q, 19, 4, Charsets.US_ASCII))
        assertEquals(3.toByte(), q[23])
        assertEquals("app", String(q, 24, 3, Charsets.US_ASCII))
        assertEquals(0.toByte(), q[27])
        // QTYPE=A (1), QCLASS=IN (1)
        assertEquals(1.toByte(), q[29])
        assertEquals(1.toByte(), q[31])
    }

    @Test
    fun `isExpectedLocalAssetReply accepts synthetic 64_29_17_100 answer and rejects mismatches`() {
        val valid = buildSyntheticReply(txId = 0x5A5A, rcode = 0, ip = byteArrayOf(64, 29, 17, 100))
        assertTrue(RootTproxyProbe.isExpectedLocalAssetReply(valid, valid.size, expectedTxId = 0x5A5A))

        // Wrong txId
        assertFalse(RootTproxyProbe.isExpectedLocalAssetReply(valid, valid.size, expectedTxId = 0x1111))

        // Non-zero rcode (NXDOMAIN)
        val nxdomain = buildSyntheticReply(txId = 0x5A5A, rcode = 3, ip = byteArrayOf(64, 29, 17, 100))
        assertFalse(RootTproxyProbe.isExpectedLocalAssetReply(nxdomain, nxdomain.size, expectedTxId = 0x5A5A))

        // Wrong IP
        val wrongIp = buildSyntheticReply(txId = 0x5A5A, rcode = 0, ip = byteArrayOf(1, 2, 3, 4))
        assertFalse(RootTproxyProbe.isExpectedLocalAssetReply(wrongIp, wrongIp.size, expectedTxId = 0x5A5A))

        // Truncated packet
        assertFalse(RootTproxyProbe.isExpectedLocalAssetReply(ByteArray(10), 10, expectedTxId = 0x5A5A))
    }

    private fun buildSyntheticReply(txId: Int, rcode: Int, ip: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write((txId ushr 8) and 0xFF)
        out.write(txId and 0xFF)
        out.write(0x81) // QR=1, RD=1
        out.write(0x80 or (rcode and 0x0F)) // RA=1 + rcode
        out.write(0x00); out.write(0x01) // QDCOUNT=1
        out.write(0x00); out.write(0x01) // ANCOUNT=1
        out.write(0x00); out.write(0x00)
        out.write(0x00); out.write(0x00)
        // Minimal answer RR: name pointer 0xC00C, type A, class IN, ttl 300, rdlen 4, ip
        out.write(byteArrayOf(0xC0.toByte(), 0x0C, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x01, 0x2C, 0x00, 0x04))
        out.write(ip)
        return out.toByteArray()
    }
}
