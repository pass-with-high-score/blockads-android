package app.pwhs.blockads.utils

import app.pwhs.blockads.ui.component.AppIconCache
import app.pwhs.blockads.data.entities.ProxyProtocol
import app.pwhs.blockads.ui.browser.interceptor.BrowserAdBlocker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.ServerSocket

@RunWith(RobolectricTestRunner::class)
class TorAndMemoryOptimizationTest {

    @Test
    fun `buildTorProxyProfile produces SOCKS5 Tor node with valid defaults`() {
        val profile = TorConnectHelper.buildTorProxyProfile()
        assertEquals(TorConnectHelper.TOR_PROFILE_ID, profile.id)
        assertEquals(ProxyProtocol.SOCKS5, profile.protocol)
        assertEquals(TorConnectHelper.DEFAULT_TOR_HOST, profile.server)
        assertEquals(TorConnectHelper.DEFAULT_TOR_PORT, profile.port)
        assertEquals("TOR", profile.tag)
    }

    @Test
    fun `checkTorSocks5Reachable succeeds against local SOCKS5 greeting responder`() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val acceptJob = launch(Dispatchers.IO) {
                server.accept().use { client ->
                    val buf = ByteArray(3)
                    val read = client.getInputStream().read(buf)
                    if (read == 3 && buf[0] == 0x05.toByte()) {
                        client.getOutputStream().write(byteArrayOf(0x05, 0x00))
                        client.getOutputStream().flush()
                    }
                }
            }
            val reachable = TorConnectHelper.checkTorSocks5Reachable("127.0.0.1", server.localPort, timeoutMs = 1500)
            acceptJob.join()
            assertTrue(reachable)
        }
    }

    @Test
    fun `checkTorSocks5Reachable returns false on invalid port`() = runBlocking {
        assertFalse(TorConnectHelper.checkTorSocks5Reachable("127.0.0.1", -1))
        assertFalse(TorConnectHelper.checkTorSocks5Reachable("127.0.0.1", 70000))
    }

    @Test
    fun `BrowserAdBlocker clearTransientCaches runs safely`() {
        BrowserAdBlocker.clearTransientCaches()
        AppIconCache.clear()
    }
}
