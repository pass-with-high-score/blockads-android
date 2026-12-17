package app.pwhs.blockads.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AiDomainClassifierTest {

    private fun loadClassifier(): AiDomainClassifier {
        val modelFile = File("src/main/assets/ai/adblock_trees.bin")
        assertTrue("Expected bundled BTRE model at ${modelFile.absolutePath}", modelFile.isFile)
        return modelFile.inputStream().use { AiDomainClassifier.fromStream(it) }
    }

    @Test
    fun classify_flagsAdAndTrackingDomains() {
        val classifier = loadClassifier()
        val ads = listOf(
            "googleads.g.doubleclick.net",
            "telemetry-pixel.tracker-ads.buzz",
            "ms4.applovin.com",
            "prod-mediate-events.applovin.com",
            "api16-access-wf-sg.pangle.io",
            "mtg-native.mtgglobals.com",
            "configure.rayjump.com",
            "gateway.unityads.unity3d.com",
            "sdkapi.dsp-api.moloco.com",
            "cdn2.inner-active.mobi",
            "config.inmobi.com",
            "in.appcenter.ms",
            "firebase-settings.crashlytics.com",
            "tw4msf.cdn-settings.appsflyersdk.com",
            "mobile.pipe.aria.microsoft.com"
        )
        for (domain in ads) {
            val verdict = classifier.classify(domain)
            assertTrue("Expected $domain to be blocked, got score=${verdict.score}", verdict.isAd)
        }
        assertTrue(AiSignal.AD_KEYWORD in classifier.classify("googleads.g.doubleclick.net").signals)
    }

    @Test
    fun classify_allowsLegitimateBankingAndInfrastructureDomains() {
        val classifier = loadClassifier()
        val safeDomains = listOf(
            "www.google.com",
            "vietcombank.com.vn",
            "portal.vietcombank.com.vn",
            "api.github.com",
            "mail.google.com",
            "s3.amazon.com",
            "lh3.googleusercontent.com",
            "rr1---sn-nx57ynsk.googlevideo.com",
            "tidy-room.prod.circlegames.net",
            "www.facebook.com"
        )
        for (safe in safeDomains) {
            val verdict = classifier.classify(safe)
            assertFalse("Expected $safe to be safe, got score=${verdict.score}", verdict.isAd)
        }
    }
}
