package app.pwhs.blockads.utils

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import io.mockk.verify
import androidx.test.core.app.ApplicationProvider
import app.pwhs.blockads.data.dao.ConfigDao
import app.pwhs.blockads.data.dao.CustomDnsRuleDao
import app.pwhs.blockads.data.dao.FilterListDao
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.dao.WhitelistDomainDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.ConfigProfile
import app.pwhs.blockads.data.entities.ConfigProfileBackup
import app.pwhs.blockads.data.entities.DnsProtocol
import app.pwhs.blockads.data.entities.FullAppConfigBackup
import app.pwhs.blockads.data.entities.HttpsBackupConfig
import app.pwhs.blockads.data.entities.RoutingBackupConfig
import app.pwhs.blockads.data.entities.FilterList
import app.pwhs.blockads.data.entities.SettingsBackup
import app.pwhs.blockads.data.repository.FilterListRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import app.pwhs.blockads.worker.DailySummaryScheduler
import org.junit.After

@RunWith(RobolectricTestRunner::class)
class SettingsBackupManagerTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val appPrefs: AppPreferences = mockk(relaxed = true)
    private val filterListDao: FilterListDao = mockk(relaxed = true)
    private val whitelistDomainDao: WhitelistDomainDao = mockk(relaxed = true)
    private val customDnsRuleDao: CustomDnsRuleDao = mockk(relaxed = true)
    private val firewallRuleDao: FirewallRuleDao = mockk(relaxed = true)
    private val configDao: ConfigDao = mockk(relaxed = true)
    private val filterRepo: FilterListRepository = mockk(relaxed = true)

    private lateinit var manager: SettingsBackupManager

    @Before
    fun setUp() {
        mockkObject(DailySummaryScheduler)
        every { DailySummaryScheduler.scheduleDailySummary(any()) } returns Unit
        every { DailySummaryScheduler.cancelDailySummary(any()) } returns Unit

        coEvery { appPrefs.upstreamDns } returns flowOf("1.1.1.1")
        coEvery { appPrefs.fallbackDns } returns flowOf("8.8.8.8")
        coEvery { appPrefs.autoReconnect } returns flowOf(true)
        coEvery { appPrefs.themeMode } returns flowOf(AppPreferences.THEME_SYSTEM)
        coEvery { appPrefs.appLanguage } returns flowOf(AppPreferences.LANGUAGE_SYSTEM)
        coEvery { appPrefs.safeSearchEnabled } returns flowOf(false)
        coEvery { appPrefs.youtubeRestrictedMode } returns flowOf(false)
        coEvery { appPrefs.dailySummaryEnabled } returns flowOf(true)
        coEvery { appPrefs.milestoneNotificationsEnabled } returns flowOf(false)
        coEvery { appPrefs.firewallEnabled } returns flowOf(false)
        coEvery { appPrefs.dnsProviderId } returns flowOf("cloudflare")
        coEvery { whitelistDomainDao.getAll() } returns flowOf(emptyList())
        coEvery { customDnsRuleDao.getAll() } returns emptyList()
        coEvery { filterListDao.getEnabled() } returns emptyList()

        manager = SettingsBackupManager(
            context = app,
            appPrefs = appPrefs,
            filterListDao = filterListDao,
            whitelistDomainDao = whitelistDomainDao,
            customDnsRuleDao = customDnsRuleDao,
            firewallRuleDao = firewallRuleDao,
            configDao = configDao,
            filterRepo = filterRepo
        )
    }

    @Test
    fun testExportIncludesConfigProfiles() = runTest {
        val testProfile = ConfigProfile(
            id = 1,
            name = "Test Profile",
            content = "[filter_local]\nhost, ad.com, reject",
            isActive = true,
            icon = "gaming"
        )
        coEvery { configDao.getAll() } returns listOf(testProfile)

        val tempFile = File(app.cacheDir, "test_backup.json")
        val uri = Uri.fromFile(tempFile)

        manager.exportBackup(uri)

        val jsonContent = tempFile.readText()
        assertTrue(jsonContent.contains("\"name\": \"Test Profile\""))
        assertTrue(jsonContent.contains("\"configProfiles\""))

        val backup = Json { ignoreUnknownKeys = true }.decodeFromString<SettingsBackup>(jsonContent)
        assertEquals(1, backup.configProfiles.size)
        assertEquals("Test Profile", backup.configProfiles[0].name)
        assertEquals("gaming", backup.configProfiles[0].icon)
        assertTrue(backup.configProfiles[0].isActive)
    }

    @Test
    fun testImportRestoresConfigProfilesAndSetsActive() = runTest {
        val backup = SettingsBackup(
            upstreamDns = "1.1.1.1",
            fallbackDns = "8.8.8.8",
            configProfiles = listOf(
                ConfigProfileBackup(
                    name = "Imported Profile",
                    content = "[filter_local]\nhost, imported.ad, reject\n[rewrite_local]\nignored",
                    isActive = true,
                    icon = "rocket"
                )
            )
        )
        val jsonContent = Json.encodeToString(SettingsBackup.serializer(), backup)
        val tempFile = File(app.cacheDir, "import_test.json")
        tempFile.writeText(jsonContent)
        val uri = Uri.fromFile(tempFile)

        coEvery { configDao.getAll() } returns emptyList()
        coEvery { configDao.insert(any()) } returns 10L

        manager.importBackup(uri)

        coVerify {
            configDao.insert(match {
                it.name == "Imported Profile" &&
                        it.icon == "rocket" &&
                        it.content.contains("host, imported.ad, reject") &&
                        !it.content.contains("[rewrite_local]")
            })
        }
        coVerify {
            configDao.setActive(10L)
        }
    }

    @Test
    fun testImportBackwardCompatibleWithoutProfiles() = runTest {
        val backup = SettingsBackup(
            upstreamDns = "9.9.9.9",
            fallbackDns = "149.112.112.112",
            configProfiles = emptyList()
        )
        val jsonContent = Json.encodeToString(SettingsBackup.serializer(), backup)
        val tempFile = File(app.cacheDir, "legacy_import.json")
        tempFile.writeText(jsonContent)
        val uri = Uri.fromFile(tempFile)

        val existingActive = ConfigProfile(
            id = 1,
            name = "Default",
            content = "[dns]\nserver = 1.1.1.1\n[filter_local]\nfinal, direct",
            isActive = true
        )
        coEvery { configDao.getActive() } returns existingActive

        manager.importBackup(uri)

        coVerify {
            configDao.update(match {
                it.id == 1L && it.content.contains("server = 9.9.9.9")
            })
        }
    }

    @Test
    fun testImportRecoversTrailingGarbageFromNonTruncatedOverwrite() = runTest {
        val validBackup = SettingsBackup(
            version = 2,
            configProfiles = listOf(
                ConfigProfileBackup(
                    name = "Default",
                    content = "[dns]\nserver = 94.140.14.14\n[filter_local]\nhost, \"quoted{brace}.ad\", reject",
                    isActive = true,
                    isBuiltIn = true
                )
            )
        )
        val validJson = Json { prettyPrint = true; encodeDefaults = false }
            .encodeToString(SettingsBackup.serializer(), validBackup)
        val corruptedJson = "\uFEFF" + validJson +
            "\n}er.pwhs.app/filters_adtidy_android_filters_16_optimized.zip\",\n\"isEnabled\": false\n},\n]}"

        val tempFile = File(app.cacheDir, "corrupted_overwrite.json")
        tempFile.writeText(corruptedJson)
        val uri = Uri.fromFile(tempFile)

        coEvery { configDao.getAll() } returns emptyList()
        coEvery { configDao.insert(any()) } returns 42L

        manager.importBackup(uri)

        coVerify {
            configDao.insert(match {
                it.name == "Default" &&
                    it.content.contains("server = 94.140.14.14") &&
                    it.content.contains("\"quoted{brace}.ad\"")
            })
        }
        coVerify { configDao.setActive(42L) }
    }

    @Test
    fun testExportTruncatesExistingLargerFile() = runTest {
        val testProfile = ConfigProfile(
            id = 1,
            name = "Default",
            content = "[dns]\nserver = 1.1.1.1",
            isActive = true,
            isBuiltIn = true
        )
        coEvery { configDao.getAll() } returns listOf(testProfile)

        val tempFile = File(app.cacheDir, "overwrite_truncate.json")
        tempFile.writeText("x".repeat(20_000))
        val uri = Uri.fromFile(tempFile)

        manager.exportBackup(uri)

        val exported = tempFile.readText()
        assertTrue(exported.length < 5_000)
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString<SettingsBackup>(exported)
        assertEquals(3, decoded.version)
        assertEquals(1, decoded.configProfiles.size)
    }

    @Test
    fun testExportHelperOpensContentUriWithTruncateModeAndFallsBack() {
        val contentUri = Uri.parse("content://com.android.externalstorage.documents/document/primary:backup.json")
        val resolver = mockk<ContentResolver>()
        val mockContext = mockk<Context>()
        val outWt = ByteArrayOutputStream()
        every { mockContext.contentResolver } returns resolver
        every { resolver.openOutputStream(contentUri, "wt") } returns outWt

        val stream = ExportHelper.openOutputStream(mockContext, contentUri)
        assertEquals(outWt, stream)
        verify(exactly = 1) { resolver.openOutputStream(contentUri, "wt") }

        val outFallback = ByteArrayOutputStream()
        every { resolver.openOutputStream(contentUri, "wt") } throws IllegalArgumentException("wt unsupported")
        every { resolver.openOutputStream(contentUri) } returns outFallback

        val fallbackStream = ExportHelper.openOutputStream(mockContext, contentUri)
        assertEquals(outFallback, fallbackStream)
        verify(exactly = 1) { resolver.openOutputStream(contentUri) }
    }

    @Test
    fun testImportMatchesBuiltInFilterByOriginalUrlAndReplacesEnabledSet() = runTest {
        val adguardBase = FilterList(
            id = 7L,
            name = "AdGuard Base Filter",
            url = "https://filter.pwhs.app/adguard_base.zip?v=1795350731",
            originalUrl = "https://filters.adtidy.org/extension/ublock/filters/2.txt",
            isEnabled = false,
            isBuiltIn = true,
        )
        val stevenBlack = FilterList(
            id = 1L,
            name = "StevenBlack Unified",
            url = "https://filter.pwhs.app/stevenblack.zip?v=1795350731",
            originalUrl = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
            isEnabled = true,
            isBuiltIn = true,
        )

        // Export with only AdGuard Base Filter enabled
        coEvery { filterListDao.getEnabled() } returns listOf(adguardBase.copy(isEnabled = true))
        coEvery { configDao.getAll() } returns emptyList()
        val tempFile = File(app.cacheDir, "filter_roundtrip_340.json")
        val uri = Uri.fromFile(tempFile)
        manager.exportBackup(uri)

        // Import onto a device where StevenBlack is enabled and AdGuard Base Filter is disabled
        coEvery { filterListDao.getAllSync() } returns listOf(adguardBase, stevenBlack)
        coEvery { configDao.getAll() } returns emptyList()
        coEvery { configDao.insert(any()) } returns 1L

        manager.importBackup(uri)

        // Must enable existing AdGuard Base Filter (id=7) and disable StevenBlack (id=1), never inserting a duplicate "AdGuard_Base_Filter"
        coVerify(exactly = 1) { filterListDao.setEnabled(7L, true) }
        coVerify(exactly = 1) { filterListDao.setEnabled(1L, false) }
        coVerify(exactly = 0) { filterListDao.insert(any()) }
    }

    @Test
    fun testV3ExportAndImportRoundTripsFullConfig() = runTest {
        coEvery { appPrefs.getSniProxyRulesJsonSnapshot() } returns "[{\"id\":\"sni_youtube\",\"targetIp\":\"199.244.183.211\"}]"
        coEvery { appPrefs.dnsProtocol } returns flowOf(DnsProtocol.DOH)
        coEvery { appPrefs.dohUrl } returns flowOf("https://dns.quad9.net/dns-query")
        coEvery { appPrefs.blockDohBypass } returns flowOf(true)
        coEvery { appPrefs.httpsFilteringEnabled } returns flowOf(true)
        coEvery { appPrefs.trustedSsids } returns flowOf(setOf("HomeWiFi"))
        coEvery { appPrefs.accentColor } returns flowOf(AppPreferences.ACCENT_BLUE)
        coEvery { appPrefs.homeWidgets } returns flowOf("stats,recent")
        coEvery { configDao.getAll() } returns emptyList()

        val tempFile = File(app.cacheDir, "v3_full_backup.json")
        val uri = Uri.fromFile(tempFile)
        manager.exportBackup(uri)

        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString<SettingsBackup>(tempFile.readText())
        assertEquals(3, decoded.version)
        val full = decoded.fullConfig
        assertTrue(full != null)
        assertEquals("[{\"id\":\"sni_youtube\",\"targetIp\":\"199.244.183.211\"}]", full!!.sniProxyRulesJson)
        assertEquals("DOH", full.dns.dnsProtocol)
        assertEquals("https://dns.quad9.net/dns-query", full.dns.dohUrl)
        assertEquals(true, full.dns.blockDohBypass)
        assertEquals(true, full.https.enabled)
        assertEquals(listOf("HomeWiFi"), full.trustedNetworks.trustedSsids)
        assertEquals(AppPreferences.ACCENT_BLUE, full.appearance.accentColor)
        assertEquals("stats,recent", full.appearance.homeWidgets)

        coEvery { configDao.insert(any()) } returns 1L
        manager.importBackup(uri)

        coVerify { appPrefs.setSniProxyRulesJson("[{\"id\":\"sni_youtube\",\"targetIp\":\"199.244.183.211\"}]") }
        coVerify { appPrefs.setDnsProtocol(DnsProtocol.DOH) }
        coVerify { appPrefs.setDohUrl("https://dns.quad9.net/dns-query") }
        coVerify { appPrefs.setBlockDohBypass(true) }
        // No CA cert is installed in test env, so HTTPS filtering stays safely disabled on import.
        coVerify { appPrefs.setHttpsFilteringEnabled(false) }
        coVerify { appPrefs.setTrustedSsids(setOf("HomeWiFi")) }
        coVerify { appPrefs.setAccentColor(AppPreferences.ACCENT_BLUE) }
        coVerify { appPrefs.setHomeWidgets("stats,recent") }
    }

    @Test
    fun testRestoreGuardsRootHttpsAndTailscaleWhenPrerequisitesMissing() = runTest {
        val config = FullAppConfigBackup(
            https = HttpsBackupConfig(
                enabled = true,
                filterHttp3 = false,
                useBuiltInRules = false
            ),
            routing = RoutingBackupConfig(
                routingMode = AppPreferences.ROUTING_MODE_ROOT,
                tailscaleEnabled = true
            )
        )
        coEvery { appPrefs.tailscale.getStateJsonSnapshot() } returns ""

        SettingsBackupFullConfigHelper.restoreFullConfig(
            config = config,
            context = app,
            appPrefs = appPrefs,
            filterListDao = filterListDao,
            firewallRuleDao = firewallRuleDao,
            elementRuleDao = null,
            isRootAvailable = { false },
            isHttpsCaInstalled = { false }
        )

        coVerify { appPrefs.setRoutingMode(AppPreferences.ROUTING_MODE_DIRECT) }
        coVerify { appPrefs.setHttpsFilteringEnabled(false) }
        coVerify { appPrefs.setFilterHttp3(false) }
        coVerify { appPrefs.setUseBuiltInHttpsRules(false) }
        coVerify { appPrefs.tailscale.setEnabled(false) }
    }

    @After
    fun tearDown() {
        unmockkObject(DailySummaryScheduler)
    }
}
