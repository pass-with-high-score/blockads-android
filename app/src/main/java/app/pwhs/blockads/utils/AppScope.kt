package app.pwhs.blockads.utils

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Shared process-wide IO coroutine scope for short background work dispatched from
 * BroadcastReceivers, widgets, and stateless helpers without spawning leaked scopes.
 */
object AppScope {
    val io: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
