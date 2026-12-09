package app.pwhs.blockads.protonvpn.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Periodically rotates the Proton VPN refresh token in the background so sessions
 * stay alive indefinitely while the user connects through imported WireGuard profiles.
 */
class ProtonSessionRefreshWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params), KoinComponent {

    private val sessionManager: ProtonSessionManager by inject()

    companion object {
        const val WORK_NAME = "proton_session_refresh_work"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<ProtonSessionRefreshWorker>(
                2, TimeUnit.DAYS,
                6, TimeUnit.HOURS,
            )
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }

        suspend fun syncSchedule(context: Context, sessionManager: ProtonSessionManager) {
            if (sessionManager.getSessionSnapshot() != null) {
                schedule(context)
            } else {
                cancel(context)
            }
        }
    }

    override suspend fun doWork(): Result {
        return try {
            val stillActive = sessionManager.refreshIfStale()
            if (!stillActive) {
                cancel(applicationContext)
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Proton background session refresh failed transiently; scheduling retry")
            Result.retry()
        }
    }
}
