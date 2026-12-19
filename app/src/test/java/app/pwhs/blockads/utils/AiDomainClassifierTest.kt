package app.pwhs.blockads.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class AiDomainClassifierTest {

    /**
     * Builds a minimal valid BTRE v1 binary with 1 tree (3 nodes) branching on [featureIdx] <= [splitVal].
     */
    private fun buildSyntheticBtre(
        nFeatures: Int = 24,
        featureIdx: Int = 12,
        splitVal: Float = 0.5f
    ): ByteArray {
        val buf = ByteBuffer.allocate(16 + 4 + 4 + 3 * 10).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('B'.code.toByte())
        buf.put('T'.code.toByte())
        buf.put('R'.code.toByte())
        buf.put('E'.code.toByte())
        buf.putShort(1)                 // version
        buf.putShort(nFeatures.toShort())
        buf.putShort(1)                 // n_trees
        buf.putShort(0)                 // reserved
        buf.putFloat(0f)                // base_value
        buf.putInt(0)                   // tree 0 offset
        buf.putInt(3)                   // total nodes
        // Node 0: branch on featureIdx <= splitVal -> left=1 (safe), right=2 (ad)
        buf.put(featureIdx.toByte()); buf.put(0.toByte()); buf.putShort(1); buf.putShort(2); buf.putFloat(splitVal)
        // Node 1: leaf safe (-3.0 -> ~4.7%)
        buf.put((-1).toByte()); buf.put(0.toByte()); buf.putShort(0); buf.putShort(0); buf.putFloat(-3.0f)
        // Node 2: leaf ad (+3.0 -> ~95.3%)
        buf.put((-1).toByte()); buf.put(0.toByte()); buf.putShort(0); buf.putShort(0); buf.putFloat(3.0f)
        return buf.array()
    }

    /**
     * Deterministic 64-bucket CNGR v1 binary matching Python `export_char_ngram.save_cngr_v1()`
     * with weights `w_i = ((i * 37) % 255) - 127`, `scale = 0.05f`, `bias = -0.25f`.
     */
    private fun buildSyntheticCngr(): ByteArray {
        val nBuckets = 64
        val buf = ByteBuffer.allocate(20 + nBuckets).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('C'.code.toByte())
        buf.put('N'.code.toByte())
        buf.put('G'.code.toByte())
        buf.put('R'.code.toByte())
        buf.putShort(1)         // version
        buf.putShort(0)         // reserved
        buf.putInt(nBuckets)
        buf.putFloat(0.05f)     // scale
        buf.putFloat(-0.25f)    // bias
        for (i in 0 until nBuckets) {
            buf.put((((i * 37) % 255) - 127).toByte())
        }
        return buf.array()
    }

    @Test
    fun cngrV1_matchesPythonReferenceWithin1e6() {
        val cngr = AiCharNgramModel.fromStream(ByteArrayInputStream(buildSyntheticCngr()))
        val expectedFromPython = listOf(
            "portal.vietcombank.com.vn" to 0.0251611978,
            "adguard.com" to 0.0111223137,
            "paypalobjects.com" to 0.9947245258,
            "trbinance.com" to 0.0915726517,
            "firebaseremoteconfig.googleapis.com" to 0.9922310480,
            "hb.examplebank.com" to 0.9501190200,
            "adservice.google.com" to 0.0071448105,
            "ms4.applvn.com" to 0.0039546921,
            "firebaselogging-pa.googleapis.com" to 0.9674936001,
            "paypal-security-login.xyz" to 0.2579873058,
            "xn--pple-43d.com" to 0.0978590136,
        )
        var maxDiff = 0.0
        for ((domain, expected) in expectedFromPython) {
            val actual = cngr.score(domain)
            val diff = abs(actual - expected)
            if (diff > maxDiff) maxDiff = diff
            assertTrue("CNGR parity mismatch on $domain: actual=$actual expected=$expected diff=$diff", diff < 1e-6)
        }
        assertTrue("maxDiff=$maxDiff should be < 1e-6", maxDiff < 1e-6)
    }

    @Test
    fun hybridBtre25_usesCharNgramFeatureAndRejectsMissingCngr() {
        val btre25 = buildSyntheticBtre(nFeatures = 25, featureIdx = 24, splitVal = 0.5f)

        // Fallback check: 25-feature BTRE without CNGR must fail cleanly instead of crashing later
        try {
            AiDomainClassifier.fromStream(ByteArrayInputStream(btre25), charNgramModel = null)
            fail("Expected IllegalArgumentException when 25-feature BTRE has no CNGR model")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        val cngr = AiCharNgramModel.fromStream(ByteArrayInputStream(buildSyntheticCngr()))
        val classifier = AiDomainClassifier.fromStream(ByteArrayInputStream(btre25), charNgramModel = cngr)
        assertEquals(25, classifier.nFeatures)
        // firebaselogging-pa.googleapis.com has synthetic CNGR score 0.9675 > 0.5 -> leaf +3.0 -> blocked
        assertTrue(classifier.classify("firebaselogging-pa.googleapis.com").isAd)
        // adguard.com has synthetic CNGR score 0.0111 <= 0.5 -> leaf -3.0 -> safe
        assertFalse(classifier.classify("adguard.com").isAd)
    }

    @Test
    fun btreClassifier_evaluatesV12FeatureRulesAndExemptsBenignDomains() {
        val classifier = AiDomainClassifier.fromStream(ByteArrayInputStream(buildSyntheticBtre(nFeatures = 24)))

        val adDomains = listOf(
            "googleads.g.doubleclick.net",
            "ms4.applovin.com",
            "ms4.applvn.com",
            "api16-access-wf-sg.pangle.io",
            "mtg-native.mtgglobals.com",
            "samsungads.com",
            "sonicsads.example.com",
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
            "adcb.com",
            "advanzia.com",
            "hb.examplebank.com",
            "paypalobjects.com",
            "trbinance.com",
            "threads.net",
            "downloads.example.com",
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

        // Verify short *bank typosquat exemption (bbank/vbank/vrbank should not trigger has_brand_combo)
        val feats = DoubleArray(24)
        AiDomainClassifier.extractFeatures("vrbank.de", feats)
        assertEquals(0.0, feats[17], 0.0)
        AiDomainClassifier.extractFeatures("paypalobjects.com", feats)
        assertEquals(0.0, feats[17], 0.0)
        AiDomainClassifier.extractFeatures("trbinance.com", feats)
        assertEquals(0.0, feats[17], 0.0)
    }

    @Test
    fun modelConfig_parsesV12MetaJson() {
        val json = """
            {
              "version": "v12_hybrid_char_ngram",
              "decision_threshold": 0.75,
              "char_ngram_file": "adblock_char_ngram.bin",
              "ad_roots": ["customadnet"],
              "sub_ad_tokens": ["trk"],
              "benign_ad_words": ["adblock", "adguard", "adcb", "advanzia"],
              "benign_ads_suffixes": ["loads", "roads"],
              "benign_ads_words": ["threads", "salads"]
            }
        """.trimIndent()
        val config = AiModelConfig.fromJson(json)
        assertEquals("v12_hybrid_char_ngram", config.version)
        assertEquals(0.75f, config.decisionThreshold, 0.0001f)
        assertEquals("adblock_char_ngram.bin", config.charNgramFile)
        assertTrue("customadnet" in config.adRoots)
        assertTrue("adcb" in config.benignAdWords)
        assertTrue("threads" in config.benignAdsWords)

        val classifier = AiDomainClassifier.fromStream(ByteArrayInputStream(buildSyntheticBtre()), config)
        assertTrue(classifier.classify("cdn.customadnet.com").isAd)
        assertFalse(classifier.classify("adblock.turtlecute.org").isAd)
    }
}
