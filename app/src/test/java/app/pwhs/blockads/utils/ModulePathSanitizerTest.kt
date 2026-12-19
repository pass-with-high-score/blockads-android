package app.pwhs.blockads.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModulePathSanitizerTest {

    @Test
    fun `rejects broad directory prefixes and generic first-party paths`() {
        val rejected = listOf(
            "",
            "   ",
            "/",
            "/api/",
            "/api",
            "/api/v1",
            "/graphql",
            "/main.js",
            "/MAIN.JS",
            "/app.js",
            "/index.js",
            "/bundle.js",
            "/assets/",
            "/js/",
            "/ad.js",
            "pagead.js",
        )
        rejected.forEach { path ->
            assertFalse("Expected rejected: '$path'", ModulePathSanitizer.isSafeGlobalBlockPath(path))
        }
    }

    @Test
    fun `accepts specific ad and tracker paths`() {
        val accepted = listOf(
            "/pagead.js",
            "/adservice/banner.js",
            "/api/test-suite/ads/banner.js",
            "/analytics_tracker.js",
        )
        accepted.forEach { path ->
            assertTrue("Expected accepted: '$path'", ModulePathSanitizer.isSafeGlobalBlockPath(path))
        }
    }
}
