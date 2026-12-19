package app.pwhs.blockadstv.data.repository

import android.content.Context
import app.pwhs.blockadstv.data.dao.CustomDnsRuleDao
import app.pwhs.blockadstv.data.dao.FilterListDao
import app.pwhs.blockadstv.data.dao.WhitelistDomainDao
import app.pwhs.blockadstv.data.remote.FilterDownloadManager
import io.ktor.client.HttpClient
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvFilterListRepositoryCustomRulesTest {

    private val context: Context = mockk(relaxed = true)
    private val filterListDao: FilterListDao = mockk(relaxed = true)
    private val whitelistDao: WhitelistDomainDao = mockk(relaxed = true)
    private val customDnsRuleDao: CustomDnsRuleDao = mockk(relaxed = true)
    private val client: HttpClient = mockk(relaxed = true)
    private val downloadManager: FilterDownloadManager = mockk(relaxed = true)

    private fun createRepo() = FilterListRepository(
        context = context,
        filterListDao = filterListDao,
        whitelistDao = whitelistDao,
        customDnsRuleDao = customDnsRuleDao,
        client = client,
        downloadManager = downloadManager,
    )

    @Test
    fun `whitelisted exact and parent domains allow and override block rules`() = runTest {
        coEvery { whitelistDao.getAllDomains() } returns listOf("Example.com.", "*.wild.org", "override.net")
        coEvery { customDnsRuleDao.getAllowDomains() } returns listOf("custom-allow.io")
        coEvery { customDnsRuleDao.getBlockDomains() } returns listOf("override.net", "blocked.test")

        val repo = createRepo()
        repo.reloadCustomRules()

        // Exact whitelist
        assertEquals(0L, repo.hasCustomRule("example.com"))
        assertFalse(repo.isBlocked("example.com"))
        assertEquals("", repo.getBlockReason("example.com"))

        // Subdomain of whitelisted parent & wildcard
        assertEquals(0L, repo.hasCustomRule("api.example.com."))
        assertEquals(0L, repo.hasCustomRule("sub.wild.org"))
        assertFalse(repo.isBlocked("sub.wild.org"))

        // Custom ALLOW rule
        assertEquals(0L, repo.hasCustomRule("custom-allow.io"))
        assertEquals("", repo.getBlockReason("custom-allow.io"))

        // Whitelist takes precedence over custom BLOCK rule
        assertEquals(0L, repo.hasCustomRule("override.net"))
        assertFalse(repo.isBlocked("override.net"))
        assertEquals("", repo.getBlockReason("override.net"))
    }

    @Test
    fun `custom block rule returns blocked with CUSTOM_RULE reason and unmatched falls through`() = runTest {
        coEvery { whitelistDao.getAllDomains() } returns emptyList()
        coEvery { customDnsRuleDao.getAllowDomains() } returns emptyList()
        coEvery { customDnsRuleDao.getBlockDomains() } returns listOf("blocked.test")

        val repo = createRepo()
        repo.reloadCustomRules()

        assertEquals(1L, repo.hasCustomRule("blocked.test"))
        assertTrue(repo.isBlocked("blocked.test"))
        assertEquals(FilterListRepository.BLOCK_REASON_CUSTOM_RULE, repo.getBlockReason("blocked.test"))

        assertEquals(1L, repo.hasCustomRule("ads.blocked.test"))
        assertTrue(repo.isBlocked("ads.blocked.test"))

        assertEquals(-1L, repo.hasCustomRule("unknown.example"))
        assertFalse(repo.isBlocked("unknown.example"))
        assertEquals("", repo.getBlockReason("unknown.example"))
    }
}
