package app.pwhs.blockads.utils

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import app.pwhs.blockads.data.entities.ProxyProfile
import app.pwhs.blockads.data.entities.ProxyProtocol
import app.pwhs.blockads.service.AdBlockVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Helpers for routing traffic through a local or remote Tor SOCKS5 daemon (Orbot / Tor / InviZible Pro).
 */
object TorConnectHelper {
    const val TOR_PROFILE_ID = "tor_socks5_builtin"
    const val DEFAULT_TOR_HOST = "127.0.0.1"
    const val DEFAULT_TOR_PORT = 9050
    const val ORBOT_PACKAGE = "org.torproject.android"
    const val INVIZIBLE_PACKAGE = "pan.alexander.tordnscrypt.stable"
    const val INVIZIBLE_GP_PACKAGE = "pan.alexander.tordnscrypt.gp"

    val TOR_APP_PACKAGES = setOf(
        ORBOT_PACKAGE,
        INVIZIBLE_PACKAGE,
        INVIZIBLE_GP_PACKAGE
    )

    fun buildTorProxyProfile(
        host: String = DEFAULT_TOR_HOST,
        port: Int = DEFAULT_TOR_PORT
    ): ProxyProfile {
        val cleanHost = host.trim().ifEmpty { DEFAULT_TOR_HOST }
        val validPort = port.takeIf { it in 1..65535 } ?: DEFAULT_TOR_PORT
        return ProxyProfile(
            id = TOR_PROFILE_ID,
            name = "Tor Network (SOCKS5)",
            protocol = ProxyProtocol.SOCKS5,
            server = cleanHost,
            port = validPort,
            security = "none",
            tag = "TOR"
        )
    }

    /**
     * Connects to [host]:[port] and runs a 3-byte SOCKS5 greeting (VER=5, NMETHODS=1, NO_AUTH=0)
     * to confirm a live Tor / SOCKS5 proxy is listening before routing device traffic through it.
     */
    suspend fun checkTorSocks5Reachable(
        host: String = DEFAULT_TOR_HOST,
        port: Int = DEFAULT_TOR_PORT,
        timeoutMs: Int = 1500
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanHost = host.trim().ifEmpty { DEFAULT_TOR_HOST }
        if (port !in 1..65535) return@withContext false
        val socket = Socket()
        try {
            AdBlockVpnService.socketProtector?.invoke(socket)
            socket.soTimeout = timeoutMs
            socket.connect(InetSocketAddress(cleanHost, port), timeoutMs)
            val out = socket.getOutputStream()
            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()
            val reply = ByteArray(2)
            val read = socket.getInputStream().read(reply)
            read == 2 && reply[0] == 0x05.toByte()
        } catch (_: Exception) {
            false
        } finally {
            runCatching { socket.close() }
        }
    }

    fun findInstalledTorApp(context: Context): String? {
        val pm = context.packageManager
        return TOR_APP_PACKAGES.firstOrNull { pkg ->
            try {
                pm.getPackageInfo(pkg, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }
    }

    fun getInstalledTorPackages(context: Context): Set<String> {
        val pm = context.packageManager
        return TOR_APP_PACKAGES.filter { pkg ->
            try {
                pm.getPackageInfo(pkg, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }.toSet()
    }

    fun launchOrInstallOrbot(context: Context) {
        val installed = findInstalledTorApp(context)
        if (installed != null) {
            if (installed == ORBOT_PACKAGE) {
                runCatching {
                    context.sendBroadcast(
                        Intent("org.torproject.android.intent.action.START").apply {
                            setPackage(ORBOT_PACKAGE)
                        }
                    )
                }
            }
            val launchIntent = context.packageManager.getLaunchIntentForPackage(installed)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchIntent != null) {
                runCatching { context.startActivity(launchIntent) }
                return
            }
        }
        val fdroidIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://f-droid.org/packages/$ORBOT_PACKAGE/")
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        runCatching { context.startActivity(fdroidIntent) }
    }
}
