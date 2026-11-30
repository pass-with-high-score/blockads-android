package app.pwhs.blockads.security

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.pwhs.blockads.data.dao.ConfigDao
import app.pwhs.blockads.data.dao.CustomDnsRuleDao
import app.pwhs.blockads.data.dao.FilterListDao
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.dao.WhitelistDomainDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.FilterList
import app.pwhs.blockads.data.remote.FilterDownloadManager
import app.pwhs.blockads.data.repository.CustomFilterLocalCompiler
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.receiver.TaskerReceiver
import app.pwhs.blockads.utils.BackupCryptoHelper
import app.pwhs.blockads.utils.EncryptedBackupPassphraseRequiredException
import app.pwhs.blockads.utils.SettingsBackupManager
import app.pwhs.blockads.worker.DailySummaryScheduler
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException

@RunWith(RobolectricTestRunner::class)
class SecurityHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        mockkObject(DailySummaryScheduler)
        every { DailySummaryScheduler.scheduleDailySummary(any()) } returns Unit
        every { DailySummaryScheduler.cancelDailySummary(any()) } returns Unit
    }

    @After
    fun tearDown() {
        unmockkObject(DailySummaryScheduler)
    }

    @Test
    fun `BackupCryptoHelper round-trips and fails on wrong passphrase`() {
        val secretJson = """{"version":2,"upstreamDns":"1.1.1.1"}"""
        val encrypted = BackupCryptoHelper.encrypt(secretJson, "correct-horse-battery-staple")

        assertTrue(BackupCryptoHelper.isEncrypted(encrypted))
        assertFalse(BackupCryptoHelper.isEncrypted(secretJson))
        assertEquals(secretJson, BackupCryptoHelper.decrypt(encrypted, "correct-horse-battery-staple"))

        try {
            BackupCryptoHelper.decrypt(encrypted, "wrong-passphrase")
            fail("Expected AEADBadTagException for wrong passphrase")
        } catch (_: AEADBadTagException) {
            // Expected
        }
    }

    @Test
    fun `SettingsBackupManager encrypts export and enforces passphrase on import`() = runTest {
        val appPrefs = mockk<AppPreferences>(relaxed = true)
        coEvery { appPrefs.upstreamDns } returns flowOf("9.9.9.9")
        coEvery { appPrefs.fallbackDns } returns flowOf("8.8.8.8")
        coEvery { appPrefs.autoReconnect } returns flowOf(true)
        coEvery { appPrefs.themeMode } returns flowOf(AppPreferences.THEME_SYSTEM)
        coEvery { appPrefs.appLanguage } returns flowOf(AppPreferences.LANGUAGE_SYSTEM)
        coEvery { appPrefs.safeSearchEnabled } returns flowOf(false)
        coEvery { appPrefs.youtubeRestrictedMode } returns flowOf(false)
        coEvery { appPrefs.dailySummaryEnabled } returns flowOf(false)
        coEvery { appPrefs.milestoneNotificationsEnabled } returns flowOf(false)
        coEvery { appPrefs.firewallEnabled } returns flowOf(false)
        coEvery { appPrefs.dnsProviderId } returns flowOf("quad9")

        val whitelistDao = mockk<WhitelistDomainDao>(relaxed = true)
        coEvery { whitelistDao.getAll() } returns flowOf(emptyList())
        val customRuleDao = mockk<CustomDnsRuleDao>(relaxed = true)
        coEvery { customRuleDao.getAll() } returns emptyList()
        val filterListDao = mockk<FilterListDao>(relaxed = true)
        coEvery { filterListDao.getEnabled() } returns emptyList()
        val firewallRuleDao = mockk<FirewallRuleDao>(relaxed = true)
        val configDao = mockk<ConfigDao>(relaxed = true)
        coEvery { configDao.getAll() } returns emptyList()
        val filterRepo = mockk<FilterListRepository>(relaxed = true)

        val manager = SettingsBackupManager(
            context = app,
            appPrefs = appPrefs,
            filterListDao = filterListDao,
            whitelistDomainDao = whitelistDao,
            customDnsRuleDao = customRuleDao,
            firewallRuleDao = firewallRuleDao,
            configDao = configDao,
            filterRepo = filterRepo
        )

        val outFile = File(tempFolder.newFolder(), "encrypted_backup.json")
        val uri = Uri.fromFile(outFile)
        manager.exportBackup(uri, passphrase = "strong-password-42")

        val rawText = outFile.readText()
        assertTrue(BackupCryptoHelper.isEncrypted(rawText))
        assertFalse(rawText.contains("9.9.9.9"))

        try {
            manager.importBackup(uri, passphrase = null)
            fail("Expected EncryptedBackupPassphraseRequiredException")
        } catch (_: EncryptedBackupPassphraseRequiredException) {
            // Expected
        }

        manager.importBackup(uri, passphrase = "strong-password-42")
    }

    @Test
    fun `FilterDownloadManager aborts oversized extracted ZIP bomb`() = runTest {
        val filesDir = tempFolder.newFolder()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("bomb.trie"))
            val chunk = ByteArray(1024 * 1024) // 1 MB of zeros compresses to ~1 KB
            repeat(260) {
                zip.write(chunk)
            }
            zip.closeEntry()
        }
        val zipBytes = out.toByteArray()

        val context = mockk<Context> { every { this@mockk.filesDir } returns filesDir }
        val client = HttpClient(
            MockEngine { request ->
                if (request.url.encodedPath.endsWith(".zip")) {
                    respond(zipBytes, HttpStatusCode.OK)
                } else {
                    respond("not found", HttpStatusCode.NotFound)
                }
            }
        )
        val manager = FilterDownloadManager(context, client)
        val filter = FilterList(
            id = 99,
            name = "ZipBomb",
            url = "https://cdn.example/bomb.txt",
            bloomUrl = "https://cdn.example/bomb.bloom",
            trieUrl = "https://cdn.example/bomb.trie"
        )

        val result = manager.downloadFilterList(filter, forceUpdate = true)
        assertTrue(result.isFailure)
        val targetTrie = File(filesDir, "remote_filters/99.trie")
        assertFalse("Partial bomb trie should be cleaned up", targetTrie.exists())
    }

    @Test
    fun `CustomFilterLocalCompiler blocks HTTPS downgrade and cross-origin include`() {
        val client = HttpClient(MockEngine { respond("", HttpStatusCode.OK) })
        val compiler = CustomFilterLocalCompiler(
            context = app,
            client = client,
            filterListDao = mockk(relaxed = true)
        )
        val baseUrl = "https://filters.example/lists/main.txt"
        val origin = "https://filters.example:443"

        assertNotNull(compiler.resolveSameOriginInclude(baseUrl, origin, "sub/common.txt"))
        assertNull(compiler.resolveSameOriginInclude(baseUrl, origin, "http://filters.example/lists/sub.txt"))
        assertNull(compiler.resolveSameOriginInclude(baseUrl, origin, "https://evil.example/payload.txt"))
    }

    @Test
    fun `TaskerReceiver verifyAuthorization uses constant-time comparison and opt-in gate`() {
        assertFalse(TaskerReceiver.verifyAuthorization(false, "abc123", "abc123"))
        assertFalse(TaskerReceiver.verifyAuthorization(true, "", "abc123"))
        assertFalse(TaskerReceiver.verifyAuthorization(true, "abc123", null))
        assertFalse(TaskerReceiver.verifyAuthorization(true, "abc123", "abc124"))
        assertTrue(TaskerReceiver.verifyAuthorization(true, "abc123", "abc123"))
    }
}
