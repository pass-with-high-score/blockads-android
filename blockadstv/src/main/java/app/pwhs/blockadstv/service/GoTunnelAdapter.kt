package app.pwhs.blockadstv.service

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import app.pwhs.blockadstv.data.dao.DnsLogDao
import app.pwhs.blockadstv.data.entities.DnsLogEntry
import app.pwhs.blockadstv.data.repository.FilterListRepository
import app.pwhs.blockadstv.utils.AppNameResolver
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import timber.log.Timber
import tunnel.AppResolver
import tunnel.AppUidResolver
import tunnel.DomainChecker
import tunnel.FirewallChecker
import tunnel.SocketProtector
import tunnel.UIDResolver

class GoTunnelAdapter(
    private val context: Context,
    private val filterRepo: FilterListRepository,
    private val dnsLogDao: DnsLogDao,
    private val scope: CoroutineScope,
    private val appNameResolver: AppNameResolver,
    private val firewallManager: TvFirewallManager,
) {
    private val engine = tunnel.Tunnel.newEngine()

    @Volatile
    private var isRunning = false

    @Volatile
    private var portRules: List<String> = emptyList()

    fun configureDns(
        protocol: String,
        primary: String,
        fallback: String,
        dohUrl: String,
        odohRelayUrl: String = "",
    ) {
        engine.setDNS(protocol, primary, fallback, dohUrl)
        if (protocol.equals("ODOH", ignoreCase = true) || odohRelayUrl.isNotBlank()) {
            engine.setODoHRelay(odohRelayUrl)
        }
    }

    fun setBlockResponseType(responseType: String) {
        engine.setBlockResponseType(responseType)
    }

    private fun setupDomainChecker() {
        engine.setDomainChecker(object : DomainChecker {
            override fun isBlocked(domain: String): Boolean = filterRepo.isBlocked(domain)
            override fun getBlockReason(domain: String): String = filterRepo.getBlockReason(domain)
            override fun hasCustomRule(domain: String): Long = filterRepo.hasCustomRule(domain)
        })
    }

    private fun setupUidResolver() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        engine.setUIDResolver(UIDResolver { protocol, localIP, localPort, remoteIP, remotePort ->
            try {
                val protoInt = protocol.toInt()
                val portInt = localPort.toInt()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cm != null) {
                    val osProto = when (protoInt) {
                        6 -> OsConstants.IPPROTO_TCP
                        17 -> OsConstants.IPPROTO_UDP
                        else -> return@UIDResolver -1L
                    }
                    val local = InetSocketAddress(InetAddress.getByName(localIP), portInt)
                    val remote = InetSocketAddress(InetAddress.getByName(remoteIP), remotePort.toInt())
                    val uid = cm.getConnectionOwnerUid(osProto, local, remote)
                    if (uid >= 0) return@UIDResolver uid.toLong()
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    return@UIDResolver findUidInProcNet(protoInt, portInt).toLong()
                }
                -1L
            } catch (e: Exception) {
                -1L
            }
        })
    }

    private fun findUidInProcNet(protocol: Int, localPort: Int): Int {
        if (localPort <= 0) return -1
        val hexPort = String.format(Locale.US, "%04X", localPort)
        val paths = when (protocol) {
            6 -> arrayOf("/proc/net/tcp", "/proc/net/tcp6")
            17 -> arrayOf("/proc/net/udp", "/proc/net/udp6")
            else -> return -1
        }
        for (path in paths) {
            findUidInProcFile(File(path), hexPort)?.let { if (it >= 0) return it }
        }
        return -1
    }

    private fun findUidInProcFile(file: File, hexPort: String): Int? {
        if (!file.exists()) return null
        return try {
            file.bufferedReader(Charsets.UTF_8).use { reader ->
                reader.readLine() ?: return null
                var line = reader.readLine()
                while (line != null) {
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty()) {
                        val parts = trimmed.split(WHITESPACE_REGEX)
                        if (parts.size >= 8) {
                            val localAddress = parts[1]
                            val colonIdx = localAddress.lastIndexOf(':')
                            if (colonIdx >= 0) {
                                val portHex = localAddress.substring(colonIdx + 1)
                                if (portHex.equals(hexPort, ignoreCase = true)) {
                                    parts[7].toIntOrNull()?.let { return it }
                                }
                            }
                        }
                    }
                    line = reader.readLine()
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private val WHITESPACE_REGEX = "\\s+".toRegex()

    private fun setupAppUidResolver() {
        engine.setAppUidResolver(AppUidResolver { uid ->
            try {
                val uidInt = uid.toInt()
                context.packageManager.getPackagesForUid(uidInt)?.firstOrNull()
                    ?: (if (uidInt >= 100_000) {
                        context.packageManager.getPackagesForUid(uidInt % 100_000)?.firstOrNull()
                    } else {
                        null
                    })
                    ?: ""
            } catch (e: Exception) {
                ""
            }
        })
    }

    private fun setupAppResolver() {
        engine.setAppResolver(AppResolver { sourcePort, sourceIP, destIP, destPort ->
            try {
                val identity = appNameResolver.resolveIdentity(
                    sourcePort.toInt(), sourceIP, destIP, destPort.toInt()
                )
                if (identity.packageName.isEmpty()) return@AppResolver ""
                identity.packageName
            } catch (e: Exception) {
                ""
            }
        })
    }

    private fun setupFirewallChecker() {
        engine.setFirewallChecker(FirewallChecker { appName ->
            try {
                if (appName.isEmpty()) return@FirewallChecker false
                firewallManager.shouldBlock(appName)
            } catch (e: Exception) {
                Timber.e(e, "Firewall check failed for $appName")
                false
            }
        })
    }

    private fun setupLogCallback() {
        engine.setLogCallback { domain, blocked, queryType, responseTimeMs, packageNameOrAppName, resolvedIP, blockedBy ->
            scope.launch(Dispatchers.IO) {
                try {
                    val friendlyAppName = if (packageNameOrAppName.isNotEmpty() && packageNameOrAppName.contains(".")) {
                        try {
                            val pm = context.packageManager
                            val info = pm.getApplicationInfo(packageNameOrAppName, 0)
                            pm.getApplicationLabel(info).toString()
                        } catch (e: Exception) {
                            packageNameOrAppName
                        }
                    } else {
                        packageNameOrAppName
                    }

                    val entry = DnsLogEntry(
                        domain = domain,
                        isBlocked = blocked,
                        queryType = dnsQueryTypeToString(queryType.toInt()),
                        responseTimeMs = responseTimeMs,
                        appName = friendlyAppName,
                        packageName = packageNameOrAppName,
                        resolvedIp = resolvedIP,
                        blockedBy = blockedBy,
                        timestamp = System.currentTimeMillis(),
                    )
                    dnsLogDao.insert(entry)
                } catch (e: Exception) {
                    Timber.e(e, "Error logging DNS query for $domain")
                }
            }
        }
    }

    fun start(
        vpnInterface: ParcelFileDescriptor,
        socketProtector: ((Int) -> Boolean)? = null,
        proxyProtocol: String = "",
        proxyConfigJson: String = "",
        useFullTunnel: Boolean = false,
    ) {
        if (isRunning) return
        isRunning = true

        if (proxyProtocol.isNotEmpty() && proxyConfigJson.isNotEmpty()) {
            try {
                engine.setProxyNodeConfig(proxyProtocol, proxyConfigJson)
            } catch (e: Exception) {
                Timber.e(e, "Failed to configure proxy node in Go engine")
            }
        }

        setupUidResolver()
        setupAppUidResolver()
        setupAppResolver()
        setupDomainChecker()
        setupFirewallChecker()
        setupLogCallback()
        updateTries()
        if (portRules.isNotEmpty()) setPortRules(portRules)

        val fd = vpnInterface.fd
        val fullTunnel = useFullTunnel || proxyConfigJson.isNotEmpty()
        Timber.d("Starting Go tunnel engine with fd=$fd, fullTunnel=$fullTunnel, hasProxy=${proxyConfigJson.isNotEmpty()}")

        val protector = SocketProtector { fd ->
            socketProtector?.invoke(fd.toInt()) ?: false
        }

        if (fullTunnel) {
            engine.startFull(fd.toLong(), protector)
        } else {
            engine.start(fd.toLong(), protector, "")
        }
    }

    suspend fun startStandalone(port: Int): Boolean {
        if (isRunning) {
            stop()
            kotlinx.coroutines.delay(300)
        }

        setupUidResolver()
        setupAppUidResolver()
        setupAppResolver()
        setupDomainChecker()
        setupFirewallChecker()
        setupLogCallback()
        updateTries()
        if (portRules.isNotEmpty()) setPortRules(portRules)

        Timber.d("Starting TV Go tunnel engine in STANDALONE mode on port $port")
        val deferred = kotlinx.coroutines.CompletableDeferred<Boolean>()

        scope.launch(Dispatchers.IO) {
            try {
                launch {
                    kotlinx.coroutines.delay(500)
                    if (!deferred.isCompleted) {
                        isRunning = true
                        deferred.complete(true)
                    }
                }
                engine.startStandalone(port.toLong())
            } catch (e: Exception) {
                Timber.e(e, "TV Go standalone engine crashed or failed to start")
                isRunning = false
                if (!deferred.isCompleted) {
                    deferred.complete(false)
                }
            }
        }

        return try {
            kotlinx.coroutines.withTimeout(2000) {
                deferred.await()
            }
        } catch (e: Exception) {
            Timber.e(e, "Timeout or error starting TV Go standalone engine")
            isRunning = false
            false
        }
    }

    fun isEngineRunning(): Boolean = engine.isRunning

    fun stop() {
        isRunning = false
        engine.stop()
        Timber.d("Go tunnel engine stopped")
    }

    fun updateTries() {
        engine.setTries(
            filterRepo.getAdTriePath(),
            filterRepo.getSecurityTriePath(),
            filterRepo.getAdBloomPath(),
            filterRepo.getSecurityBloomPath(),
        )
    }

    /**
     * Port firewall rules compiled for the engine. They are applied as the
     * active ruleset, so a rule edit takes effect without a VPN restart.
     */
    fun setPortRules(portRules: List<String>) {
        this.portRules = portRules
        runCatching {
            engine.setRulesetConfig(portRulesetYaml(portRules))
        }.onFailure { Timber.e(it, "Failed to apply port rules") }
    }

    private fun portRulesetYaml(portRules: List<String>): String = buildString {
        appendLine("rules:")
        portRules.forEach { append("  - ").appendLine(it) }
    }

    fun setSniProxyRules(rulesJson: String) {
        try {
            engine.setSniProxyRules(rulesJson)
        } catch (e: Exception) {
            Timber.e(e, "Failed to update SNI proxy rules")
        }
    }

    companion object {
        private fun dnsQueryTypeToString(type: Int): String = when (type) {
            1 -> "A"
            28 -> "AAAA"
            5 -> "CNAME"
            else -> "OTHER"
        }
    }
}
