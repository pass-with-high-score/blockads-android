package app.pwhs.blockads.protonvpn.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class ProtonSessionManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createStore(scope: kotlinx.coroutines.CoroutineScope): ProtonSessionStore {
        val ds = PreferenceDataStoreFactory.create(scope = scope) {
            File(tempFolder.newFolder(), "proton_test.preferences_pb")
        }
        return ProtonSessionStore(ds)
    }

    private fun initialSession(lastRefreshedAt: Long = 1_000L) = ProtonSession(
        username = "alice@proton.me",
        uid = "uid-1",
        accessToken = "access-1",
        refreshToken = "refresh-1",
        lastRefreshedAtEpochSec = lastRefreshedAt,
    )

    @Test
    fun sequentialCalls_reuseRotatedTokensInsteadOfStaleRefreshToken() = runTest {
        val refreshCount = AtomicInteger(0)
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            when {
                path == "/auth/v4/refresh" -> {
                    val count = refreshCount.incrementAndGet()
                    assertEquals("Only single-use refresh_1 should be sent once", 1, count)
                    respond(
                        content = """{"Code":1000,"UID":"uid-1","AccessToken":"access-2","RefreshToken":"refresh-2"}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
                request.headers[HttpHeaders.Authorization] == "Bearer access-1" -> {
                    respond(
                        content = """{"Code":401,"Error":"Invalid access token"}""",
                        status = HttpStatusCode.Unauthorized,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
                path == "/vpn/v2" -> {
                    assertEquals("Bearer access-2", request.headers[HttpHeaders.Authorization])
                    respond(
                        content = """{"Code":1000,"VPN":{"PlanTitle":"Proton VPN Plus","MaxTier":2}}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
                path == "/vpn/v1/logicals" -> {
                    assertEquals("Bearer access-2", request.headers[HttpHeaders.Authorization])
                    respond(
                        content = """{"Code":1000,"LogicalServers":[{"ID":"srv-1","Name":"NL#1","ExitCountry":"NL"}]}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
                else -> error("Unexpected path: $path")
            }
        }

        val apiClient = ProtonVpnApiClient(HttpClient(engine))
        val store = createStore(backgroundScope)
        val manager = ProtonSessionManager(apiClient, store, clockEpochSec = { 5_000L })
        manager.saveSession(initialSession())

        val account = manager.executeAuthenticated { apiClient.fetchAccountInfo(it) }
        assertEquals(2, account.resolvedMaxTier)

        manager.updateSession { it.copy(planTitle = account.resolvedPlanTitle, maxTier = account.resolvedMaxTier) }

        val servers = manager.executeAuthenticated { apiClient.fetchLogicalServers(it) }
        assertEquals(1, servers.size)
        assertEquals(1, refreshCount.get())

        val saved = manager.getSessionSnapshot()
        assertNotNull(saved)
        assertEquals("access-2", saved!!.accessToken)
        assertEquals("refresh-2", saved.refreshToken)
        assertEquals(2, saved.maxTier)
        assertEquals(5_000L, saved.lastRefreshedAtEpochSec)
    }

    @Test
    fun concurrentUnauthorizedCalls_refreshOnlyOnce() = runTest {
        val refreshCount = AtomicInteger(0)
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            when {
                path == "/auth/v4/refresh" -> {
                    refreshCount.incrementAndGet()
                    delay(50)
                    respond(
                        content = """{"Code":1000,"UID":"uid-1","AccessToken":"access-2","RefreshToken":"refresh-2"}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
                request.headers[HttpHeaders.Authorization] == "Bearer access-1" -> {
                    respond(
                        content = """{"Code":401,"Error":"Invalid access token"}""",
                        status = HttpStatusCode.Unauthorized,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
                else -> {
                    assertEquals("Bearer access-2", request.headers[HttpHeaders.Authorization])
                    respond(
                        content = """{"Code":1000,"VPN":{"PlanTitle":"Free","MaxTier":0}}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
            }
        }

        val apiClient = ProtonVpnApiClient(HttpClient(engine))
        val store = createStore(backgroundScope)
        val manager = ProtonSessionManager(apiClient, store, clockEpochSec = { 2_000L })
        manager.saveSession(initialSession())

        val results = listOf(
            async { manager.executeAuthenticated { apiClient.fetchAccountInfo(it) } },
            async { manager.executeAuthenticated { apiClient.fetchAccountInfo(it) } },
        ).awaitAll()

        assertEquals(2, results.size)
        assertEquals(1, refreshCount.get())
    }

    @Test
    fun transientRefreshError_preservesStoredSession() = runTest {
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/auth/v4/refresh" -> throw IOException("Network unreachable")
                else -> respond(
                    content = """{"Code":401,"Error":"Invalid access token"}""",
                    status = HttpStatusCode.Unauthorized,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            }
        }

        val apiClient = ProtonVpnApiClient(HttpClient(engine))
        val store = createStore(backgroundScope)
        val manager = ProtonSessionManager(apiClient, store)
        manager.saveSession(initialSession())

        val result = runCatching {
            manager.executeAuthenticated { apiClient.fetchAccountInfo(it) }
        }
        assertTrue(result.exceptionOrNull() is IOException)
        assertNotNull("Session must NOT be cleared on transient network error", manager.getSessionSnapshot())
    }

    @Test
    fun revokedRefreshToken_clearsStoredSession() = runTest {
        var activeFlag: Boolean? = null
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/auth/v4/refresh" -> respond(
                    content = """{"Code":10013,"Error":"Invalid refresh token"}""",
                    status = HttpStatusCode.BadRequest,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                else -> respond(
                    content = """{"Code":401,"Error":"Invalid access token"}""",
                    status = HttpStatusCode.Unauthorized,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            }
        }

        val apiClient = ProtonVpnApiClient(HttpClient(engine))
        val store = createStore(backgroundScope)
        val manager = ProtonSessionManager(
            apiClient = apiClient,
            sessionStore = store,
            onSessionActiveChanged = { activeFlag = it },
        )
        manager.saveSession(initialSession())
        assertEquals(true, activeFlag)

        val result = runCatching {
            manager.executeAuthenticated { apiClient.fetchAccountInfo(it) }
        }
        assertTrue(result.exceptionOrNull() is ProtonApiException.Unauthorized)
        assertNull("Session must be cleared when Proton rejects refresh token (10013)", manager.getSessionSnapshot())
        assertEquals(false, activeFlag)
    }

    @Test
    fun refreshIfStale_skipsFreshAndRotatesStaleSession() = runTest {
        val refreshCount = AtomicInteger(0)
        var nowSec = 10_000L
        val engine = MockEngine { request ->
            assertEquals("/auth/v4/refresh", request.url.encodedPath)
            refreshCount.incrementAndGet()
            respond(
                content = """{"Code":1000,"UID":"uid-1","AccessToken":"access-2","RefreshToken":"refresh-2"}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }

        val apiClient = ProtonVpnApiClient(HttpClient(engine))
        val store = createStore(backgroundScope)
        val manager = ProtonSessionManager(apiClient, store, clockEpochSec = { nowSec })
        manager.saveSession(initialSession(lastRefreshedAt = 10_000L))

        // 1 day later -> still fresh (< 3 days)
        nowSec = 10_000L + 24L * 3600L
        assertTrue(manager.refreshIfStale())
        assertEquals(0, refreshCount.get())

        // 4 days later -> stale (>= 3 days), should proactively rotate
        nowSec = 10_000L + 4L * 24L * 3600L
        assertTrue(manager.refreshIfStale())
        assertEquals(1, refreshCount.get())
        assertEquals("refresh-2", manager.getSessionSnapshot()?.refreshToken)
        assertEquals(nowSec, manager.getSessionSnapshot()?.lastRefreshedAtEpochSec)

        // When no session is stored, returns false
        manager.clearSession()
        assertFalse(manager.refreshIfStale())
    }
}
