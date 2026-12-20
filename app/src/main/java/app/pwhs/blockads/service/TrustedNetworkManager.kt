package app.pwhs.blockads.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import app.pwhs.blockads.R
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import app.pwhs.blockads.data.datastore.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * Trusted Wi-Fi networks (#197).
 *
 * Watches the connected Wi-Fi SSID and, when "Pause on trusted networks" is
 * enabled, auto-pauses BlockAds on a trusted SSID and auto-resumes when the
 * device leaves it. Registered once from [BlockAdsApplication] so it runs for
 * the whole process lifetime.
 *
 * Limitation: auto-resume only fires while the app process is alive. While
 * protection is ON the foreground service keeps it alive, so entering a
 * trusted network reliably pauses; resuming after the process was killed
 * happens on next app launch / boot. Documented in the UI.
 */
class TrustedNetworkManager(
    private val context: Context,
    private val appPrefs: AppPreferences,
) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var registered = false

    // FLAG_INCLUDE_LOCATION_INFO (API 31+) is required so ConnectivityManager includes
    // WifiInfo (SSID/BSSID) in NetworkCapabilities.transportInfo while the app is in background.
    private val callback: ConnectivityManager.NetworkCallback =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onAvailable(network: Network) = handleWifiAvailable(network)
                override fun onLost(network: Network) = handleWifiLost(network)
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                    handleWifiCapabilitiesChanged(network, caps)
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = handleWifiAvailable(network)
                override fun onLost(network: Network) = handleWifiLost(network)
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                    handleWifiCapabilitiesChanged(network, caps)
            }
        }

    private fun handleWifiAvailable(network: Network) {
        activeWifiNetwork = network
        val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
        val extracted = caps?.let { extractWifiInfoFromCapabilities(it) } ?: queryWifiManagerInfo(context)
        updateObservedWifiInfo(network, extracted)
        evaluate()
    }

    private fun handleWifiLost(network: Network) {
        if (activeWifiNetwork == network) {
            activeWifiNetwork = null
            _wifiInfoFlow.value = null
        }
        evaluate()
    }

    private fun handleWifiCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
        activeWifiNetwork = network
        val extracted = extractWifiInfoFromCapabilities(caps) ?: queryWifiManagerInfo(context)
        updateObservedWifiInfo(network, extracted)
        evaluate()
    }

    private fun updateObservedWifiInfo(network: Network, info: Pair<String, String?>?) {
        activeWifiNetwork = network
        if (info != null || _wifiInfoFlow.value != null) {
            _wifiInfoFlow.value = info
        }
    }

    fun start() {
        if (registered) return
        try {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            cm.registerNetworkCallback(request, callback)
            registered = true
            Timber.d("TrustedNetworkManager started")
            evaluate()
        } catch (e: Exception) {
            Timber.e(e, "TrustedNetworkManager register failed")
        }

        // Re-evaluate when the settings change (toggle flipped or an SSID
        // added/removed) — otherwise enabling the feature while already
        // connected to a trusted network wouldn't pause until the next
        // network change.
        scope.launch {
            combine(
                appPrefs.pauseOnTrustedEnabled,
                appPrefs.trustedSsids
            ) { enabled, ssids -> enabled to ssids }
                .distinctUntilChanged()
                .collect { evaluate() }
        }
    }

    private fun evaluate() {
        scope.launch {
            lock.withLock {
                try {
                    // If the feature was turned off (or all SSIDs removed) while
                    // we had auto-paused, resume protection and clear the notice.
                    val featureOn = appPrefs.getPauseOnTrustedEnabledSnapshot()
                    val trusted = appPrefs.getTrustedSsidsSnapshot()
                    if (!featureOn || trusted.isEmpty()) {
                        if (appPrefs.getPausedByTrustedSnapshot() &&
                            !(AdBlockVpnService.isRunning || RootProxyService.isRunning)
                        ) {
                            appPrefs.setPausedByTrusted(false)
                            cancelPausedNotification()
                            ServiceController.requestStart(context)
                        }
                        return@withLock
                    }

                    val wifiInfo = currentWifiInfo(context)
                    val ssid = wifiInfo?.first
                    val bssid = wifiInfo?.second
                    val onTrusted = isTrusted(trusted, ssid, bssid)
                    val running = AdBlockVpnService.isRunning || RootProxyService.isRunning
                    val pausedByUs = appPrefs.getPausedByTrustedSnapshot()
                    Timber.d("TrustedNet evaluate: ssid=$ssid bssid=$bssid trusted=$trusted onTrusted=$onTrusted running=$running pausedByUs=$pausedByUs")

                    when {
                        // Entered a trusted network while protected → pause.
                        onTrusted && running -> {
                            Timber.d("Trusted network '$ssid' — pausing BlockAds")
                            appPrefs.setPausedByTrusted(true, ssid.orEmpty())
                            ServiceController.requestStop(context)
                            showPausedNotification(ssid.orEmpty())
                        }
                        // Left the trusted network and we had paused → resume.
                        !onTrusted && pausedByUs && !running -> {
                            Timber.d("Left trusted network (now '$ssid') — resuming BlockAds")
                            appPrefs.setPausedByTrusted(false)
                            cancelPausedNotification()
                            ServiceController.requestStart(context)
                        }
                        // User manually started while on a trusted net, or any
                        // other state — clear the stale pause flag.
                        running && pausedByUs -> {
                            appPrefs.setPausedByTrusted(false)
                            cancelPausedNotification()
                        }
                    }
                } catch (e: Exception) {
                    Timber.e(e, "TrustedNetworkManager evaluate failed")
                }
            }
        }
    }

    private fun showPausedNotification(ssid: String) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.trusted_networks_title),
                        NotificationManager.IMPORTANCE_LOW
                    ).apply { setShowBadge(false) }
                )
            }
            val tapIntent = PendingIntent.getActivity(
                context, 0,
                android.content.Intent(context, app.pwhs.blockads.MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val text = if (ssid.isNotEmpty())
                context.getString(R.string.trusted_networks_paused_text, ssid)
            else context.getString(R.string.trusted_networks_paused_text_generic)
            val n = androidx.core.app.NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif_shield_paused)
                .setContentTitle(context.getString(R.string.trusted_networks_paused_title))
                .setContentText(text)
                .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(text))
                .setOngoing(false)
                .setAutoCancel(false)
                .setContentIntent(tapIntent)
                .build()
            nm.notify(NOTIFICATION_ID, n)
        } catch (e: Exception) {
            Timber.w(e, "showPausedNotification failed")
        }
    }

    private fun cancelPausedNotification() {
        try {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .cancel(NOTIFICATION_ID)
        } catch (_: Exception) {
        }
    }

    data class TrustedNetworkEntry(
        val ssid: String,
        val bssid: String? = null
    ) {
        fun encode(): String = if (bssid.isNullOrBlank()) ssid else "$ssid|${bssid.lowercase()}"

        fun matches(currentSsid: String?, currentBssid: String?): Boolean {
            if (currentSsid == null || currentSsid != ssid) return false
            if (bssid.isNullOrBlank()) return true
            return currentBssid != null && currentBssid.equals(bssid, ignoreCase = true)
        }
    }

    companion object {
        private const val CHANNEL_ID = "blockads_trusted_channel"
        private const val NOTIFICATION_ID = 30
        private const val INVALID_BSSID = "02:00:00:00:00:00"
        private val BSSID_REGEX = Regex("^[0-9a-fA-F]{2}(:[0-9a-fA-F]{2}){5}$")

        @Volatile
        private var activeWifiNetwork: Network? = null
        private val _wifiInfoFlow = MutableStateFlow<Pair<String, String?>?>(null)
        val wifiInfoFlow: StateFlow<Pair<String, String?>?> = _wifiInfoFlow.asStateFlow()

        internal fun resetObservedWifiInfoForTest() {
            activeWifiNetwork = null
            _wifiInfoFlow.value = null
        }

        fun hasBackgroundLocationPermission(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        }

        internal fun parseWifiInfo(info: WifiInfo?): Pair<String, String?>? {
            if (info == null) return null
            @Suppress("DEPRECATION")
            val rawSsid = info.ssid ?: return null
            val ssid = rawSsid.trim('"')
            if (ssid.isEmpty() || ssid == "<unknown ssid>") return null
            @Suppress("DEPRECATION")
            val rawBssid = info.bssid
            val bssid = rawBssid
                ?.takeIf { it.isNotBlank() && it != INVALID_BSSID && BSSID_REGEX.matches(it) }
                ?.lowercase()
            return ssid to bssid
        }

        internal fun extractWifiInfoFromCapabilities(caps: NetworkCapabilities): Pair<String, String?>? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
            val transportInfo = caps.transportInfo as? WifiInfo ?: return null
            return parseWifiInfo(transportInfo)
        }

        private fun queryWifiManagerInfo(context: Context): Pair<String, String?>? {
            return try {
                val wifi = context.applicationContext
                    .getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
                @Suppress("DEPRECATION")
                parseWifiInfo(wifi.connectionInfo)
            } catch (e: Exception) {
                Timber.w(e, "queryWifiManagerInfo failed")
                null
            }
        }

        fun parseEntry(raw: String): TrustedNetworkEntry {
            val sep = raw.lastIndexOf('|')
            if (sep > 0 && sep < raw.lastIndex) {
                val candidateBssid = raw.substring(sep + 1)
                if (BSSID_REGEX.matches(candidateBssid)) {
                    return TrustedNetworkEntry(
                        ssid = raw.substring(0, sep),
                        bssid = candidateBssid.lowercase()
                    )
                }
            }
            return TrustedNetworkEntry(ssid = raw, bssid = null)
        }

        fun isTrusted(
            trustedEntries: Set<String>,
            currentSsid: String?,
            currentBssid: String?
        ): Boolean {
            if (currentSsid == null || trustedEntries.isEmpty()) return false
            return trustedEntries.any { parseEntry(it).matches(currentSsid, currentBssid) }
        }

        /**
         * Returns the connected Wi-Fi (SSID, optional BSSID), or null
         * if not on Wi-Fi / unavailable / location permission missing.
         */
        fun currentWifiInfo(context: Context): Pair<String, String?>? {
            // SSID/BSSID requires location permission on Android 10+.
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
            ) return null

            // 1. Prefer live WifiManager info when available (always fresh in foreground / API < 31).
            queryWifiManagerInfo(context)?.let { return it }

            // 2. Fallback to NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) cached WifiInfo
            //    while a Wi-Fi network is active (works in background on Android 12+ with
            //    ACCESS_BACKGROUND_LOCATION).
            if (activeWifiNetwork != null) {
                _wifiInfoFlow.value?.let { return it }
            }

            return null
        }

        /**
         * Returns the connected Wi-Fi SSID (without surrounding quotes), or null
         * if not on Wi-Fi / unavailable / location permission missing.
         */
        fun currentSsid(context: Context): String? = currentWifiInfo(context)?.first
    }
}
