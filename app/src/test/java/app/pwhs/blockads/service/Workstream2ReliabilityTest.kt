package app.pwhs.blockads.service

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.pwhs.blockads.data.dao.FilterListDao
import app.pwhs.blockads.data.entities.FilterList
import app.pwhs.blockads.data.repository.CustomFilterLocalCompiler
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class Workstream2ReliabilityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `RootProxyService watchdog state detects dead Go engine and missing iptables`() {
        assertEquals(
            RootProxyService.Companion.WatchdogAction.TEARDOWN_ENGINE_DEAD,
            RootProxyService.evaluateWatchdogState(engineRunning = false, iptablesActive = true)
        )
        assertEquals(
            RootProxyService.Companion.WatchdogAction.TEARDOWN_ENGINE_DEAD,
            RootProxyService.evaluateWatchdogState(engineRunning = false, iptablesActive = false)
        )
        assertEquals(
            RootProxyService.Companion.WatchdogAction.REAPPLY_IPTABLES,
            RootProxyService.evaluateWatchdogState(engineRunning = true, iptablesActive = false)
        )
        assertEquals(
            RootProxyService.Companion.WatchdogAction.OK,
            RootProxyService.evaluateWatchdogState(engineRunning = true, iptablesActive = true)
        )
    }

    @Test
    fun `CustomFilterLocalCompiler preserves existing filter binaries when recompile fails`() = runTest {
        val filesDir = tempFolder.newFolder()
        val cacheDir = tempFolder.newFolder()
        val remoteDir = File(filesDir, "remote_filters").apply { mkdirs() }
        val existingTrie = File(remoteDir, "42.trie").apply { writeText("valid-trie-bytes") }
        val existingBloom = File(remoteDir, "42.bloom").apply { writeText("valid-bloom-bytes") }

        val ctx = mockk<Context> {
            io.mockk.every { this@mockk.filesDir } returns filesDir
            io.mockk.every { this@mockk.cacheDir } returns cacheDir
        }
        val dao = mockk<FilterListDao>(relaxed = true)
        val client = HttpClient(
            MockEngine { respond("||ads.example^", HttpStatusCode.OK) }
        )
        val compiler = CustomFilterLocalCompiler(
            context = ctx,
            client = client,
            filterListDao = dao,
            compileFilterFn = { _, tempTriePath, _ ->
                File(tempTriePath).writeText("partial-corrupt")
                throw IllegalStateException("Simulated compile failure mid-stream")
            }
        )
        val filter = FilterList(
            id = 42,
            name = "AtomicTest",
            url = "https://filters.example/list.txt",
            originalUrl = "https://filters.example/list.txt",
            trieUrl = "local://42.trie",
            bloomUrl = "local://42.bloom"
        )

        val result = compiler.recompileOrUpdateLocally(filter)
        assertTrue(result.isFailure)
        assertEquals("valid-trie-bytes", existingTrie.readText())
        assertEquals("valid-bloom-bytes", existingBloom.readText())
        assertTrue(remoteDir.listFiles().orEmpty().none { it.name.contains(".tmp.") })
        coVerify(exactly = 0) { dao.update(any()) }
    }
}
