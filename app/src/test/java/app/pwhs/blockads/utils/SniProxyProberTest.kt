package app.pwhs.blockads.utils

import app.pwhs.blockads.data.model.SniProxyRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket

class SniProxyProberTest {

    @Test
    fun selectProbeDomain_prefersWwwDomain() {
        val domain = SniProxyProber.selectProbeDomain(
            listOf("youtubei.googleapis.com", "googlevideo.com", "www.youtube.com")
        )
        assertEquals("www.youtube.com", domain)
    }

    @Test
    fun selectProbeDomain_stripsWildcardsAndFallsBackToGoogleWhenEmpty() {
        assertEquals("example.com", SniProxyProber.selectProbeDomain(listOf("*.example.com.")))
        assertEquals("www.google.com", SniProxyProber.selectProbeDomain(emptyList()))
    }

    @Test
    fun selectProbePath_usesGenerate204ForYoutubeAndGoogle() {
        assertEquals("/generate_204", SniProxyProber.selectProbePath("www.youtube.com"))
        assertEquals("/generate_204", SniProxyProber.selectProbePath("www.google.com"))
        assertEquals("/", SniProxyProber.selectProbePath("www.reddit.com"))
    }

    @Test
    fun parseHttpStatusCode_parsesValidAndInvalidLines() {
        assertEquals(204, SniProxyProber.parseHttpStatusCode("HTTP/1.1 204 No Content"))
        assertEquals(301, SniProxyProber.parseHttpStatusCode("HTTP/1.0 301 Moved Permanently"))
        assertEquals(502, SniProxyProber.parseHttpStatusCode("HTTP/1.1 502 Bad Gateway"))
        assertNull(SniProxyProber.parseHttpStatusCode("GARBAGE"))
        assertNull(SniProxyProber.parseHttpStatusCode(null))
    }

    @Test
    fun isHealthyHttpStatus_accepts2xxTo4xxRejects5xx() {
        assertTrue(SniProxyProber.isHealthyHttpStatus(200))
        assertTrue(SniProxyProber.isHealthyHttpStatus(204))
        assertTrue(SniProxyProber.isHealthyHttpStatus(404))
        assertFalse(SniProxyProber.isHealthyHttpStatus(502))
        assertFalse(SniProxyProber.isHealthyHttpStatus(503))
    }

    @Test
    fun probe_rejectsBlankIpAndInvalidPort() = runBlocking {
        val blankIp = SniProxyProber.probe(SniProxyRule(targetIp = "", targetPort = 443))
        assertTrue(blankIp is SniProxyProbeStatus.Dead)
        assertEquals(SniProbeFailureReason.INVALID_TARGET, (blankIp as SniProxyProbeStatus.Dead).reason)

        val badPort = SniProxyProber.probe(SniProxyRule(targetIp = "127.0.0.1", targetPort = 0))
        assertTrue(badPort is SniProxyProbeStatus.Dead)
        assertEquals(SniProbeFailureReason.INVALID_TARGET, (badPort as SniProxyProbeStatus.Dead).reason)
    }

    @Test
    fun probe_reportsRefusedOnClosedLocalPort() = runBlocking {
        val unusedPort = ServerSocket(0).use { it.localPort }
        val result = SniProxyProber.probe(
            rule = SniProxyRule(
                targetIp = "127.0.0.1",
                targetPort = unusedPort,
                domains = listOf("www.example.com")
            ),
            timeoutMs = 1_500
        )
        assertTrue(result is SniProxyProbeStatus.Dead)
        assertEquals(SniProbeFailureReason.REFUSED, (result as SniProxyProbeStatus.Dead).reason)
    }
}
