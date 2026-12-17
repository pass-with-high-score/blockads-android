package app.pwhs.blockads.data.repository

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.pwhs.blockads.data.dao.FilterListDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.model.SniProxyRule
import app.pwhs.blockads.data.model.SniProxyRuleCodec
import app.pwhs.blockads.data.remote.models.FilterList as RemoteFilterList
import app.pwhs.blockads.data.remote.models.RemoteSniProxyConfig
import io.ktor.client.HttpClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FilterListSeederSniTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun codec_roundTripsTargetIpsAndIsBuiltInAndHandlesLegacyJson() {
        val rules = listOf(
            SniProxyRule(
                id = "sni_youtube",
                name = "YouTube SNI",
                targetIp = "199.244.183.211",
                targetIps = listOf("199.244.183.211", "209.23.46.2"),
                targetPort = 443,
                packageNames = listOf("com.google.android.youtube"),
                domains = listOf("googlevideo.com"),
                enabled = true,
                isBuiltIn = true,
            )
        )
        val decoded = SniProxyRuleCodec.fromJsonList(SniProxyRuleCodec.toJsonList(rules))
        assertEquals(rules, decoded)

        val legacyJson = """[{"id":"custom-1","name":"Custom","targetIp":"1.2.3.4","targetPort":443,"packageNames":[],"domains":["example.com"],"enabled":true}]"""
        val legacy = SniProxyRuleCodec.fromJsonList(legacyJson)
        assertEquals(1, legacy.size)
        assertFalse(legacy.first().isBuiltIn)
        assertTrue(legacy.first().targetIps.isEmpty())
    }

    @Test
    fun syncFilters_partitionsSniItemsAndPreservesUserEnabledState() = runTest {
        val dao = mockk<FilterListDao>(relaxed = true) {
            coEvery { getAllSync() } returns emptyList()
            coEvery { insert(any()) } returns 1L
        }
        var storedJson = SniProxyRuleCodec.toJsonList(
            listOf(
                SniProxyRule(
                    id = "custom-rule",
                    name = "My Custom SNI",
                    targetIp = "10.0.0.5",
                    domains = listOf("custom.example"),
                    enabled = true,
                    isBuiltIn = false,
                )
            )
        )
        val prefs = mockk<AppPreferences>(relaxed = true) {
            coEvery { getSniProxyRulesJsonSnapshot() } answers { storedJson }
            coEvery { setSniProxyRulesJson(any()) } answers { storedJson = firstArg() }
        }

        val seeder = FilterListSeeder(app, dao, mockk<HttpClient>(relaxed = true), prefs)

        val initialIncoming = listOf(
            RemoteFilterList(
                id = "sni_youtube",
                name = "YouTube SNI",
                isEnabled = false,
                isBuiltIn = true,
                category = "sni_proxy",
                sniProxy = RemoteSniProxyConfig(
                    targetIp = "199.244.183.211",
                    targetIps = listOf("199.244.183.211", "209.23.46.2"),
                    targetPort = 443,
                    packageNames = listOf("com.google.android.youtube"),
                    domains = listOf("youtubei.googleapis.com", "googlevideo.com"),
                ),
            ),
            RemoteFilterList(
                id = "adguard_base",
                name = "AdGuard Base",
                isEnabled = true,
                category = "ad",
                trieUrl = "https://example.com/adguard.trie",
            ),
        )

        seeder.syncFilters(initialIncoming, allowDelete = false)

        // Only the normal filter should be inserted into FilterListDao (not sni_youtube)
        coVerify(exactly = 1) { dao.insert(match { it.name == "AdGuard Base" }) }
        coVerify(exactly = 0) { dao.insert(match { it.name == "YouTube SNI" }) }

        val afterFirstSync = SniProxyRuleCodec.fromJsonList(storedJson)
        assertEquals(2, afterFirstSync.size)
        val yt1 = afterFirstSync.first { it.id == "sni_youtube" }
        assertFalse(yt1.enabled)
        assertTrue(yt1.isBuiltIn)
        assertEquals("199.244.183.211", yt1.targetIp)
        assertEquals(listOf("199.244.183.211", "209.23.46.2"), yt1.targetIps)

        // Simulate user enabling the built-in YouTube SNI rule
        storedJson = SniProxyRuleCodec.toJsonList(
            afterFirstSync.map { if (it.id == "sni_youtube") it.copy(enabled = true) else it }
        )

        // Simulate backend rotating the SNI IP on next sync
        val rotatedIncoming = listOf(
            initialIncoming.first().copy(
                sniProxy = initialIncoming.first().sniProxy!!.copy(
                    targetIp = "87.120.102.2",
                    targetIps = listOf("87.120.102.2", "209.23.46.2"),
                )
            )
        )
        seeder.syncFilters(rotatedIncoming, allowDelete = false)

        val afterRotation = SniProxyRuleCodec.fromJsonList(storedJson)
        val yt2 = afterRotation.first { it.id == "sni_youtube" }
        assertTrue("User enabled=true must be preserved across IP rotations", yt2.enabled)
        assertEquals("87.120.102.2", yt2.targetIp)
        assertEquals(listOf("87.120.102.2", "209.23.46.2"), yt2.targetIps)
        assertTrue("Custom user rule must be preserved", afterRotation.any { it.id == "custom-rule" })
    }
}
