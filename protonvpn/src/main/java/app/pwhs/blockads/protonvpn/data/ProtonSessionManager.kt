package app.pwhs.blockads.protonvpn.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * Coordinates Proton session persistence and single-flight refresh token rotation.
 *
 * Proton refresh tokens are single-use: every `/auth/v4/refresh` call rotates the refresh token
 * and invalidates the previous one. All authenticated calls therefore read the latest persisted
 * session, serialize refreshes through a [Mutex], and only clear the session when Proton
 * explicitly reports an invalid/revoked token (never on transient network/5xx failures).
 */
class ProtonSessionManager(
    private val apiClient: ProtonVpnApiClient,
    private val sessionStore: ProtonSessionStore,
    private val clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
    private val onSessionActiveChanged: (Boolean) -> Unit = {},
) {
    companion object {
        // Proactively rotate tokens every 3 days so Proton's inactivity timeout (~10-14 days)
        // never expires the session while the user connects via imported WireGuard profiles.
        const val PROACTIVE_REFRESH_INTERVAL_SECONDS = 3L * 24L * 3600L

        private val SESSION_REVOKED_CODE_RANGE = 10001..10099

        internal fun isSessionRevoked(error: Throwable): Boolean = when (error) {
            is ProtonApiException.Unauthorized -> true
            is ProtonApiException.ApiError ->
                error.code == 401 || error.code in SESSION_REVOKED_CODE_RANGE
            else -> false
        }
    }

    private val refreshMutex = Mutex()

    val session: Flow<ProtonSession?> = sessionStore.session

    suspend fun getSessionSnapshot(): ProtonSession? = sessionStore.getSessionSnapshot()

    suspend fun saveSession(session: ProtonSession): ProtonSession = refreshMutex.withLock {
        val stamped = if (session.lastRefreshedAtEpochSec > 0L) {
            session
        } else {
            session.copy(lastRefreshedAtEpochSec = clockEpochSec())
        }
        sessionStore.saveSession(stamped)
        onSessionActiveChanged(true)
        stamped
    }

    /**
     * Atomically updates non-token fields on the latest stored session so stale callers
     * can never overwrite freshly rotated access/refresh tokens.
     */
    suspend fun updateSession(transform: (ProtonSession) -> ProtonSession): ProtonSession? =
        refreshMutex.withLock {
            val latest = sessionStore.getSessionSnapshot() ?: return@withLock null
            val updated = transform(latest)
            sessionStore.saveSession(updated)
            updated
        }

    suspend fun clearSession() = refreshMutex.withLock {
        sessionStore.clearSession()
        onSessionActiveChanged(false)
    }

    suspend fun <T> executeAuthenticated(block: suspend (ProtonSession) -> T): T {
        val current = sessionStore.getSessionSnapshot() ?: throw ProtonApiException.Unauthorized()
        return try {
            block(current)
        } catch (_: ProtonApiException.Unauthorized) {
            val refreshed = refreshLocked(failedSession = current)
            block(refreshed)
        }
    }

    /**
     * Proactively refreshes the stored session if it has not been refreshed within [maxAgeSeconds].
     * Returns `true` if a valid session remains active, `false` if no session exists or it was
     * revoked by Proton. Throws on transient network/server errors so callers (e.g. WorkManager)
     * can retry without dropping the session.
     */
    suspend fun refreshIfStale(maxAgeSeconds: Long = PROACTIVE_REFRESH_INTERVAL_SECONDS): Boolean =
        refreshMutex.withLock {
            val latest = sessionStore.getSessionSnapshot() ?: return@withLock false
            val now = clockEpochSec()
            val age = now - latest.lastRefreshedAtEpochSec
            if (latest.lastRefreshedAtEpochSec > 0L && age in 0 until maxAgeSeconds) {
                return@withLock true
            }
            try {
                val refreshed = apiClient.refreshSession(latest).copy(
                    lastRefreshedAtEpochSec = now,
                )
                sessionStore.saveSession(refreshed)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isSessionRevoked(e)) {
                    Timber.w(e, "Proton background refresh rejected; clearing expired session")
                    sessionStore.clearSession()
                    onSessionActiveChanged(false)
                    false
                } else {
                    Timber.w(e, "Transient error during Proton background refresh; preserving session")
                    throw e
                }
            }
        }

    private suspend fun refreshLocked(failedSession: ProtonSession): ProtonSession =
        refreshMutex.withLock {
            val latest = sessionStore.getSessionSnapshot() ?: throw ProtonApiException.Unauthorized()
            // Another coroutine already rotated tokens while we waited for the lock.
            if (latest.uid == failedSession.uid && latest.accessToken != failedSession.accessToken) {
                return@withLock latest
            }

            val refreshed = try {
                apiClient.refreshSession(latest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isSessionRevoked(e)) {
                    Timber.w(e, "Proton refresh token invalid or revoked; clearing expired session")
                    sessionStore.clearSession()
                    onSessionActiveChanged(false)
                    throw ProtonApiException.Unauthorized()
                }
                Timber.w(e, "Transient error refreshing Proton session; keeping stored session")
                throw e
            }

            val stamped = refreshed.copy(lastRefreshedAtEpochSec = clockEpochSec())
            sessionStore.saveSession(stamped)
            stamped
        }
}
