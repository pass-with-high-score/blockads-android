package app.pwhs.blockads.data.repository

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import app.pwhs.blockads.R
import app.pwhs.blockads.data.AppDatabase
import app.pwhs.blockads.data.dao.ConfigDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.shared.data.entities.FilterList
import app.pwhs.blockads.data.model.SniProxyRule
import app.pwhs.blockads.data.model.SniProxyRuleCodec
import app.pwhs.blockads.service.AdBlockVpnService
import app.pwhs.blockads.service.RootProxyService
import app.pwhs.blockads.service.ServiceController
import app.pwhs.blockads.service.TrustedNetworkManager
import app.pwhs.blockads.service.portrules.FirewallPlatform
import app.pwhs.blockads.service.vpn.VpnNotificationManager
import app.pwhs.blockads.ui.appmanagement.data.AppDataUsageProvider
import app.pwhs.blockads.ui.appmanagement.data.AppUsageTimeRange
import app.pwhs.blockads.ui.appmanagement.data.UidTrafficStats
import app.pwhs.blockads.ui.filter.detail.FilterRuleBreakdown
import app.pwhs.blockads.ui.filter.detail.FilterRuleBreakdownLoader
import app.pwhs.blockads.utils.CaCertHelper
import app.pwhs.blockads.utils.CrashReportingManager
import app.pwhs.blockads.utils.CurrentNetworkType
import app.pwhs.blockads.utils.DeviceManager
import app.pwhs.blockads.utils.ExportHelper
import app.pwhs.blockads.utils.FileLoggingTree
import app.pwhs.blockads.utils.LocaleHelper
import app.pwhs.blockads.utils.NetworkInfoHelper
import app.pwhs.blockads.utils.SettingsBackupManager
import app.pwhs.blockads.utils.TorConnectHelper
import app.pwhs.blockads.utils.WgConfigIssue
import app.pwhs.blockads.utils.describe
import app.pwhs.blockads.worker.DailySummaryScheduler
import app.pwhs.blockads.worker.FilterUpdateScheduler
import app.pwhs.blockads.worker.LogCleanupWorker
import app.pwhs.blockads.worker.ConfigUpdateScheduler
import app.pwhs.shared.data.dao.CustomDnsRuleDao
import app.pwhs.shared.data.dao.FilterListDao
import app.pwhs.shared.data.dao.FirewallRuleDao
import app.pwhs.shared.data.dao.WhitelistDomainDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val icon: Drawable,
    val uid: Int = -1,
    val isSystemApp: Boolean = false
)

data class BrowserCandidate(
    val packageName: String,
    val appName: String,
    val uid: Int,
    val icon: Drawable?
)

/** Android platform operations used by ViewModels, kept behind the repository layer. */
class PlatformRepository(private val context: Context) {

    private val appContext get() = context.applicationContext

    fun getString(@StringRes id: Int, vararg args: Any): String =
        if (args.isEmpty()) context.getString(id) else context.getString(id, *args)

    fun describeWgIssue(issue: WgConfigIssue): String = issue.describe(context.resources)

    // ── VPN / services ───────────────────────────────────────────────────

    fun requestRestart() = ServiceController.requestRestart(appContext)

    fun requestStart() = ServiceController.requestStart(appContext)

    fun restartAdBlockVpn() = AdBlockVpnService.requestRestart(appContext)

    fun isVpnRunning(): Boolean = AdBlockVpnService.isRunning

    fun isRootProxyRunning(): Boolean = RootProxyService.isRunning

    fun stopVpnService() {
        val intent = Intent(appContext, AdBlockVpnService::class.java).apply {
            action = AdBlockVpnService.ACTION_STOP
        }
        appContext.startService(intent)
    }

    fun startVpnService() {
        val intent = Intent(appContext, AdBlockVpnService::class.java).apply {
            action = AdBlockVpnService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.startForegroundService(intent)
        } else {
            appContext.startService(intent)
        }
    }

    fun startRootProxy() = RootProxyService.start(appContext)

    fun stopVpn() {
        if (RootProxyService.isRunning) stopRootProxy()
        if (AdBlockVpnService.isRunning) stopVpnService()
    }

    fun pauseVpn() {
        val serviceClass = when {
            RootProxyService.isRunning -> RootProxyService::class.java
            AdBlockVpnService.isRunning -> AdBlockVpnService::class.java
            else -> return
        }
        val action = if (serviceClass == RootProxyService::class.java) {
            RootProxyService.ACTION_PAUSE_1H
        } else {
            AdBlockVpnService.ACTION_PAUSE_1H
        }
        val intent = Intent(appContext, serviceClass).apply { this.action = action }
        appContext.startService(intent)
    }

    fun stopRootProxy() = RootProxyService.stop(appContext)

    suspend fun scheduleUpdates(appPrefs: AppPreferences) {
        FilterUpdateScheduler.scheduleFilterUpdate(appContext, appPrefs)
        ConfigUpdateScheduler.scheduleConfigUpdate(appContext, appPrefs)
    }

    fun scheduleDailySummary() = DailySummaryScheduler.scheduleDailySummary(appContext)

    fun cancelDailySummary() = DailySummaryScheduler.cancelDailySummary(appContext)

    fun syncLogCleanupSchedule(days: Int) = LogCleanupWorker.syncSchedule(appContext, days)

    fun launchOrInstallOrbot() = TorConnectHelper.launchOrInstallOrbot(appContext)

    fun applyAppLanguage(language: String) {
        LocaleHelper.setLocale(appContext, language)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            (appContext as? Activity)?.recreate()
        }
    }

    fun setCrashReportingEnabled(enabled: Boolean) =
        CrashReportingManager.toggleSentry(appContext, enabled)

    fun setDiagnosticLoggingEnabled(enabled: Boolean) =
        FileLoggingTree.setEnabled(appContext, enabled)

    fun cancelWireGuardConfigIssueNotification() =
        VpnNotificationManager.cancelWireGuardConfigIssue(appContext)

    // ── Packages / apps ──────────────────────────────────────────────────

    fun getSelfPackageName(): String = appContext.packageName

    fun loadInstalledApps(includeUninstalled: Boolean): List<InstalledAppInfo> {
        val pm = appContext.packageManager
        val flags = PackageManager.GET_META_DATA or
            if (includeUninstalled) PackageManager.MATCH_UNINSTALLED_PACKAGES else 0
        return pm.getInstalledApplications(flags)
            .filter { it.packageName != appContext.packageName }
            .map { appInfo ->
                InstalledAppInfo(
                    packageName = appInfo.packageName,
                    label = appInfo.loadLabel(pm).toString(),
                    icon = appInfo.loadIcon(pm),
                    uid = appInfo.uid,
                    isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    fun loadFirewallApps(existingBlockedPackages: Set<String>): List<InstalledAppInfo> {
        val pm = appContext.packageManager
        return pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { appInfo ->
                if (appInfo.packageName == appContext.packageName) return@filter false
                val hasInternet = hasInternetPermission(pm, appInfo.packageName)
                (appInfo.enabled && hasInternet) || existingBlockedPackages.contains(appInfo.packageName)
            }
            .map { appInfo ->
                InstalledAppInfo(
                    packageName = appInfo.packageName,
                    label = appInfo.loadLabel(pm).toString(),
                    icon = appInfo.loadIcon(pm),
                    uid = appInfo.uid,
                    isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    private fun hasInternetPermission(pm: PackageManager, packageName: String): Boolean {
        return try {
            val pkgInfo = pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            pkgInfo.requestedPermissions?.contains(android.Manifest.permission.INTERNET) == true
        } catch (_: Exception) {
            false
        }
    }

    fun loadLaunchableApps(): List<Pair<String, String>> {
        val pm = appContext.packageManager
        return pm.getInstalledApplications(0)
            .asSequence()
            .filter { appInfo ->
                appInfo.packageName != appContext.packageName &&
                    ((appInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0 ||
                        pm.getLaunchIntentForPackage(appInfo.packageName) != null)
            }
            .map { appInfo -> appInfo.packageName to pm.getApplicationLabel(appInfo).toString() }
            .toList()
    }

    fun getAppIcon(packageName: String): Drawable? =
        runCatching { appContext.packageManager.getApplicationIcon(packageName) }.getOrNull()

    fun detectBrowsers(curatedPackages: Set<String>): List<BrowserCandidate> {
        val pm = appContext.packageManager
        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com"))
        val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                browserIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(browserIntent, PackageManager.MATCH_ALL)
        }
        val candidates = (activities.mapNotNull { it.activityInfo?.packageName } + curatedPackages).toSet()
        return candidates.mapNotNull { pkgName ->
            try {
                val appInfo = pm.getApplicationInfo(pkgName, 0)
                BrowserCandidate(
                    packageName = pkgName,
                    appName = pm.getApplicationLabel(appInfo).toString(),
                    uid = appInfo.uid,
                    icon = try { pm.getApplicationIcon(pkgName) } catch (_: Exception) { null }
                )
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }.sortedBy { it.appName }
    }

    fun readAssetText(path: String): String? = try {
        appContext.assets.open(path).bufferedReader().use { it.readText() }
    } catch (_: Exception) {
        null
    }

    fun sniProxyEngineJson(rules: List<SniProxyRule>): String =
        SniProxyRuleCodec.toEngineJson(rules, appContext.packageManager)

    // ── Network ──────────────────────────────────────────────────────────

    fun getNetworkNameAndType(): Pair<String, CurrentNetworkType> =
        NetworkInfoHelper.getNetworkNameAndType(appContext)

    fun getLocalIpAddress(): String? = NetworkInfoHelper.getLocalIpAddress()

    fun registerNetworkObserver(callback: ConnectivityManager.NetworkCallback) {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(callback)
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(request, callback)
            }
        } catch (_: Exception) {
        }
    }

    fun unregisterNetworkObserver(callback: ConnectivityManager.NetworkCallback) {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            cm.unregisterNetworkCallback(callback)
        } catch (_: Exception) {
        }
    }

    // ── Storage / content ────────────────────────────────────────────────

    fun filesDir(): File = context.filesDir

    fun cacheDir(): File = context.cacheDir

    fun fileProviderUri(file: File): Uri =
        FileProvider.getUriForFile(context, "${appContext.packageName}.fileprovider", file)

    fun openInputStream(uri: Uri): InputStream? = context.contentResolver.openInputStream(uri)

    fun readTextFromUri(uri: Uri): String? =
        openInputStream(uri)?.use { it.bufferedReader().readText() }

    fun displayNameFromUri(uri: Uri): String? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }.getOrNull()

    fun deriveProxyNameFromUri(uri: Uri): String? =
        displayNameFromUri(uri)?.substringBeforeLast(".")?.takeIf { it.isNotBlank() }

    fun resolveExportTargetUri(uri: Uri?, defaultFileName: String, mimeType: String): Uri =
        ExportHelper.resolveTargetUri(context, uri, defaultFileName, mimeType)

    fun resolveDownloadsUri(fileName: String, mimeType: String): Uri =
        ExportHelper.resolveDownloadsUri(context, fileName, mimeType)

    fun openOutputStream(uri: Uri): OutputStream? = ExportHelper.openOutputStream(context, uri)

    fun saveCertToDownloads(pem: String, fileName: String): File? =
        CaCertHelper.saveCertToDownloads(context, pem, fileName)

    fun saveCertToUri(pem: String, uri: Uri) = CaCertHelper.saveCertToUri(context, pem, uri)

    fun checkCertInTrustStore(pem: String?): Boolean = CaCertHelper.checkCertInTrustStore(pem)

    fun createSecuritySettingsIntent(): Intent = CaCertHelper.createSecuritySettingsIntent()

    fun installSteps(): List<String> = DeviceManager.getInstallSteps(context)

    fun currentBrandName(): String = DeviceManager.currentBrandName

    fun loadUsageByUid(
        uids: List<Int>,
        timeRange: AppUsageTimeRange
    ): Pair<Boolean, Map<Int, UidTrafficStats>> =
        AppDataUsageProvider.loadUsageByUid(context, uids, timeRange)

    suspend fun loadFilterBreakdown(filter: FilterList): FilterRuleBreakdown =
        FilterRuleBreakdownLoader.load(context, filter)

    // ── Trusted networks ─────────────────────────────────────────────────

    fun currentWifiInfo(): Pair<String, String?>? =
        TrustedNetworkManager.currentWifiInfo(appContext)

    fun currentSsid(): String? = TrustedNetworkManager.currentSsid(appContext)

    // ── Backup ───────────────────────────────────────────────────────────

    fun configDao(): ConfigDao = AppDatabase.getInstance(appContext).configDao()

    fun createBackupManager(
        appPrefs: AppPreferences,
        filterListDao: FilterListDao,
        whitelistDomainDao: WhitelistDomainDao,
        customDnsRuleDao: CustomDnsRuleDao,
        firewallRuleDao: FirewallRuleDao,
        configDao: ConfigDao,
        filterRepo: app.pwhs.blockads.data.repository.FilterListRepository
    ): SettingsBackupManager = SettingsBackupManager(
        context = appContext,
        appPrefs = appPrefs,
        filterListDao = filterListDao,
        whitelistDomainDao = whitelistDomainDao,
        customDnsRuleDao = customDnsRuleDao,
        firewallRuleDao = firewallRuleDao,
        configDao = configDao,
        filterRepo = filterRepo
    )
}
