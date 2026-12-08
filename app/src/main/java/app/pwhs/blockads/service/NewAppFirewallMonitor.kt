package app.pwhs.blockads.service

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.FirewallRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Watches for newly installed apps and applies a default-deny [FirewallRule]
 * when both the firewall and "Block new apps by default" are enabled.
 *
 * Registered dynamically from [app.pwhs.blockads.BlockAdsApplication] because
 * Android 8+ blocks manifest-declared receivers for implicit ACTION_PACKAGE_ADDED broadcasts.
 */
class NewAppFirewallMonitor(
    private val context: Context,
    private val appPrefs: AppPreferences,
    private val firewallRuleDao: FirewallRuleDao,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val onRuleApplied: () -> Unit = { ServiceController.requestRestart(context) }
) {
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_PACKAGE_ADDED) return
            if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            val packageName = intent.data?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
            scope.launch { handleNewPackage(packageName) }
        }
    }

    fun start() {
        if (registered) return
        val filter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
            addDataScheme("package")
        }
        try {
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            registered = true
            Timber.d("NewAppFirewallMonitor started")
        } catch (e: Exception) {
            Timber.e(e, "Failed to register NewAppFirewallMonitor")
        }
    }

    fun stop() {
        if (!registered) return
        runCatching { context.unregisterReceiver(receiver) }
        registered = false
    }

    internal suspend fun handleNewPackage(packageName: String): Boolean {
        if (packageName.isBlank() || packageName == context.packageName) return false
        return try {
            if (!appPrefs.firewallEnabled.first() || !appPrefs.firewallBlockNewApps.first()) {
                return false
            }
            if (!hasInternetPermission(packageName)) return false
            if (firewallRuleDao.getByPackageName(packageName) != null) return false

            firewallRuleDao.insert(
                FirewallRule(
                    packageName = packageName,
                    blockWifi = true,
                    blockMobileData = true,
                    isEnabled = true
                )
            )
            onRuleApplied()
            Timber.i("Blocked newly installed app by default: $packageName")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Failed to apply default firewall rule for $packageName")
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun hasInternetPermission(packageName: String): Boolean = try {
        val pkgInfo = context.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        pkgInfo.requestedPermissions?.contains(Manifest.permission.INTERNET) == true
    } catch (_: Exception) {
        false
    }
}
