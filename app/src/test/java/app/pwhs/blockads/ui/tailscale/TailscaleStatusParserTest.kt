package app.pwhs.blockads.ui.tailscale

import app.pwhs.blockads.service.tailscale.TaildropTransferStatus
import app.pwhs.blockads.service.tailscale.TaildropTransferTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TailscaleStatusParserTest {

    @Test
    fun parse_readsSupportsTaildropAndLastSeen() {
        val json = """
            {
              "state": "CONNECTED",
              "tailscale_ips": ["100.116.188.84"],
              "magic_dns_name": "blockads.ts.net",
              "self_node": {"id": 1},
              "peers": [
                {
                  "id": 2,
                  "name": "muse.tailbbf426.ts.net",
                  "ips": ["100.81.240.85"],
                  "os": "",
                  "online": true,
                  "is_exit_node": false,
                  "is_self": false,
                  "supports_taildrop": false,
                  "last_seen": 1700000000,
                  "relay": "nyc"
                },
                {
                  "id": 3,
                  "name": "lightsail-dns-test.tailbbf426.ts.net",
                  "ips": ["100.65.171.121"],
                  "os": "linux",
                  "online": true,
                  "is_exit_node": false,
                  "is_self": false,
                  "supports_taildrop": true,
                  "relay": "syd"
                }
              ]
            }
        """.trimIndent()

        val existing = mapOf(
            3L to TailscalePeer(
                id = 3L,
                name = "lightsail-dns-test.tailbbf426.ts.net",
                ips = listOf("100.65.171.121"),
                os = "linux",
                online = true,
                isExitNode = false,
                lastPingMs = 120L,
                lastPingDirect = false,
                lastPingRelay = "syd",
            )
        )

        val parsed = TailscaleStatusParser.parse(json, emptySet(), existing)
        val muse = parsed.peers.first { it.id == 2L }
        val lightsail = parsed.peers.first { it.id == 3L }

        assertFalse(muse.supportsTaildrop)
        assertEquals(1700000000L, muse.lastSeen)
        assertTrue(lightsail.supportsTaildrop)
        assertEquals(120L, lightsail.lastPingMs)
        assertEquals(false, lightsail.lastPingDirect)
        assertEquals("syd", lightsail.lastPingRelay)
    }

    @Test
    fun parse_defaultsSupportsTaildropToTrueWhenFieldMissing() {
        val json = """
            {
              "state": "CONNECTED",
              "peers": [
                {
                  "id": 10,
                  "name": "legacy-peer",
                  "ips": ["100.64.0.10"],
                  "os": "linux",
                  "online": true
                }
              ]
            }
        """.trimIndent()

        val parsed = TailscaleStatusParser.parse(json, emptySet(), emptyMap())
        assertTrue(parsed.peers.single().supportsTaildrop)
    }

    @Test
    fun transferTask_computesProgressAndActiveFlag() {
        val unknownSize = TaildropTransferTask(
            transferId = "t1",
            peerId = 2L,
            peerName = "lightsail",
            fileName = "app.apk",
            sourceUri = "content://file/1",
            bytesSent = 100L,
            totalBytes = 0L,
            status = TaildropTransferStatus.PREPARING,
        )
        assertTrue(unknownSize.isActive)
        assertNull(unknownSize.progress)
        assertEquals(0, unknownSize.progressPercent)

        val half = unknownSize.copy(
            bytesSent = 500L,
            totalBytes = 1000L,
            status = TaildropTransferStatus.SENDING,
        )
        assertTrue(half.isActive)
        assertEquals(0.5f, half.progress)
        assertEquals(50, half.progressPercent)

        val done = half.copy(bytesSent = 1000L, status = TaildropTransferStatus.COMPLETED)
        assertFalse(done.isActive)
        assertEquals(100, done.progressPercent)
    }

    @Test
    fun parse_readsUserProfileFields() {
        val json = """
            {
              "state": "CONNECTED",
              "user_login_name": "alice@example.com",
              "user_display_name": "Alice",
              "user_profile_pic_url": "https://example.com/pic.png",
              "peers": []
            }
        """.trimIndent()

        val parsed = TailscaleStatusParser.parse(json, emptySet(), emptyMap())
        assertEquals("alice@example.com", parsed.userLoginName)
        assertEquals("Alice", parsed.userDisplayName)
        assertEquals("https://example.com/pic.png", parsed.userProfilePicUrl)
    }
}
