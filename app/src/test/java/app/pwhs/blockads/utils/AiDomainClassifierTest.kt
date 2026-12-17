package app.pwhs.blockads.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
class AiDomainClassifierTest {

    /**
     * Builds a minimal valid BTRE v1 binary with 1 tree (3 nodes) that classifies
     * `ad_intent_delta > 0.5` (feature index 12) as ad (+3.0 -> ~95%) else safe (-3.0 -> ~5%).
     */
    private fun buildSyntheticBtre(): ByteArray {
        val buf = ByteBuffer.allocate(16 + 4 + 4 + 3 * 10).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('B'.code.toByte())
        buf.put('T'.code.toByte())
        buf.put('R'.code.toByte())
        buf.put('E'.code.toByte())
        buf.putShort(1)   // version
        buf.putShort(24)  // n_features
        buf.putShort(1)   // n_trees
        buf.putShort(0)   // reserved
        buf.putFloat(0f)  // base_value
        buf.putInt(0)     // tree 0 offset
        buf.putInt(3)     // total nodes
        // Node 0: branch on feature 12 (ad_intent_delta) <= 0.5 -> left=1 (safe), right=2 (ad)
        buf.put(12.toByte()); buf.put(0.toByte()); buf.putShort(1); buf.putShort(2); buf.putFloat(0.5f)
        // Node 1: leaf safe (-3.0)
        buf.put((-1).toByte()); buf.put(0.toByte()); buf.putShort(0); buf.putShort(0); buf.putFloat(-3.0f)
        // Node 2: leaf ad (+3.0)
        buf.put((-1).toByte()); buf.put(0.toByte()); buf.putShort(0); buf.putShort(0); buf.putFloat(3.0f)
        return buf.array()
    }

    @Test
    fun btreClassifier_evaluatesMobileAdsAndExemptsBenignDomains() {
        val classifier = AiDomainClassifier.fromStream(ByteArrayInputStream(buildSyntheticBtre()))

        val adDomains = listOf(
            "googleads.g.doubleclick.net",
            "ms4.applovin.com",
            "api16-access-wf-sg.pangle.io",
            "mtg-native.mtgglobals.com",
            "samsungads.com",
            "iadsdk.apple.com",
            "metrika.yandex.ru",
            "data.mistat.intl.xiaomi.com",
            "logservice.hicloud.com",
            "log.byteoversea.com",
            "firebaselogging-pa.googleapis.com",
            "mobile.events.data.microsoft.com"
        )
        for (domain in adDomains) {
            val verdict = classifier.classify(domain)
            assertTrue("Expected $domain to be flagged, got score=${verdict.score}", verdict.isAd)
        }

        val safeDomains = listOf(
            "www.google.com",
            "vietcombank.com.vn",
            "portal.vietcombank.com.vn",
            "api.github.com",
            "adblock.turtlecute.org",
            "adguard.com",
            "blog.example.com",
            "s3.amazon.com",
            "lh3.googleusercontent.com",
            "firebaseremoteconfig.googleapis.com",
            "login.microsoftonline.com",
            "13.107.139.11",
            "13.127.150.100",
            "192.168.1.1",
            "2001:4860:4860::8888",
            "printer.local"
        )
        for (domain in safeDomains) {
            val verdict = classifier.classify(domain)
            assertFalse("Expected $domain to be safe, got score=${verdict.score}", verdict.isAd)
        }
    }

    @Test
    fun modelConfig_parsesDynamicMetaJson() {
        val json = """
            {
              "version": "v8_ota_test",
              "decision_threshold": 0.72,
              "ad_roots": ["customadnet"],
              "sub_ad_tokens": ["trk"],
              "benign_ad_words": ["adblock", "adguard"]
            }
        """.trimIndent()
        val config = AiModelConfig.fromJson(json)
        assertEquals("v8_ota_test", config.version)
        assertEquals(0.72f, config.decisionThreshold, 0.0001f)
        assertTrue("customadnet" in config.adRoots)
        assertTrue("adblock" in config.benignAdWords)

        val classifier = AiDomainClassifier.fromStream(ByteArrayInputStream(buildSyntheticBtre()), config)
        assertTrue(classifier.classify("cdn.customadnet.com").isAd)
        assertFalse(classifier.classify("adblock.turtlecute.org").isAd)
    }
}
