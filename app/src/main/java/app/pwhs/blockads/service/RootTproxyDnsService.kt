package app.pwhs.blockads.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.topjohnwu.superuser.ipc.RootService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import tunnel.TproxyDns6
import tunnel.TproxyUdpRelay
import tunnel.Tunnel

/**
 * Privileged root IPC service (runs as UID 0 via libsu RootService) that hosts
 * the dual-stack (IPv4 + IPv6) TPROXY DNS relay ([TproxyDns6]).
 *
 * Running inside RootService grants CAP_NET_ADMIN for IP_TRANSPARENT /
 * IPV6_TRANSPARENT and NETLINK_SOCK_DIAG UID lookups (reading sk->sk_uid set
 * by Android DnsResolver via fchown) so both IPv6 GKI DNS interception and
 * per-app whitelisting work accurately for netd-proxied DNS queries.
 */
class RootTproxyDnsService : RootService() {

    private var relay: TproxyDns6? = null
    private var udpTunnelRelay: TproxyUdpRelay? = null

    private val handler = Handler(Looper.getMainLooper()) { msg ->
        when (msg.what) {
            MSG_START -> {
                val port = msg.arg1
                val forwardAddr = msg.data.getString(KEY_FORWARD_ADDR) ?: "127.0.0.1:15353"
                val bypassAddr = msg.data.getString(KEY_BYPASS_ADDR) ?: ""
                val enableIpv4 = msg.data.getBoolean(KEY_ENABLE_IPV4, false)
                val whitelistCsv = msg.data.getString(KEY_WHITELIST_UIDS) ?: ""
                val tagUid = msg.data.getBoolean(KEY_TAG_UID, false)
                val uidToken = msg.data.getString(KEY_UID_TOKEN) ?: ""
                var ok = false
                var errMsg: String? = null
                try {
                    relay?.stop()
                    val instance = Tunnel.newTproxyDns6()
                    if (tagUid) {
                        instance.setUIDToken(uidToken)
                        instance.startDualWithUID(port.toLong(), forwardAddr, enableIpv4)
                    } else {
                        instance.setWhitelistUIDs(whitelistCsv)
                        instance.startDual(port.toLong(), forwardAddr, bypassAddr, enableIpv4)
                    }
                    relay = instance
                    ok = true
                } catch (e: Throwable) {
                    errMsg = e.message ?: e.javaClass.simpleName
                }
                msg.replyTo?.let { reply ->
                    runCatching {
                        val resp = Message.obtain(null, MSG_START_RESULT, if (ok) 1 else 0, 0).apply {
                            if (errMsg != null) {
                                data = Bundle().apply { putString(KEY_ERROR, errMsg) }
                            }
                        }
                        reply.send(resp)
                    }
                }
                true
            }

            MSG_STOP -> {
                runCatching { relay?.stop() }
                relay = null
                runCatching { udpTunnelRelay?.stop() }
                udpTunnelRelay = null
                true
            }

            MSG_START_UDP_TUNNEL -> {
                val port = msg.arg1
                val forwardAddr = msg.data.getString(KEY_FORWARD_ADDR)
                    ?: "127.0.0.1:${IptablesTunnelRules.LOCAL_TUNNEL_UDP_LOOPBACK_PORT}"
                val enableIpv4 = msg.data.getBoolean(KEY_ENABLE_IPV4, true)
                val whitelistCsv = msg.data.getString(KEY_WHITELIST_UIDS) ?: ""
                var ok = false
                var errMsg: String? = null
                try {
                    udpTunnelRelay?.stop()
                    val instance = Tunnel.newTproxyUdpRelay()
                    instance.setWhitelistUIDs(whitelistCsv)
                    instance.startDual(port.toLong(), forwardAddr, enableIpv4)
                    udpTunnelRelay = instance
                    ok = true
                } catch (e: Throwable) {
                    errMsg = e.message ?: e.javaClass.simpleName
                }
                msg.replyTo?.let { reply ->
                    runCatching {
                        val resp = Message.obtain(null, MSG_START_UDP_TUNNEL_RESULT, if (ok) 1 else 0, 0).apply {
                            if (errMsg != null) {
                                data = Bundle().apply { putString(KEY_ERROR, errMsg) }
                            }
                        }
                        reply.send(resp)
                    }
                }
                true
            }

            MSG_STOP_UDP_TUNNEL -> {
                runCatching { udpTunnelRelay?.stop() }
                udpTunnelRelay = null
                true
            }

            MSG_PROBE_IPV4 -> {
                val reply = msg.replyTo
                val timeoutMs = msg.arg1.takeIf { it > 0 } ?: 1_200
                Thread {
                    val outcome = RootTproxyProbe.probeIpv4Tproxy(timeoutMs)
                    reply?.let { target ->
                        runCatching {
                            val resp = Message.obtain(null, MSG_PROBE_IPV4_RESULT).apply {
                                data = Bundle().apply {
                                    putString(KEY_PROBE_OUTCOME, outcome.name)
                                }
                            }
                            target.send(resp)
                        }
                    }
                }.start()
                true
            }

            else -> false
        }
    }

    override fun onBind(intent: Intent): IBinder {
        return Messenger(handler).binder
    }

    override fun onUnbind(intent: Intent): Boolean {
        runCatching { relay?.stop() }
        relay = null
        runCatching { udpTunnelRelay?.stop() }
        udpTunnelRelay = null
        return false
    }

    override fun onDestroy() {
        runCatching { relay?.stop() }
        relay = null
        runCatching { udpTunnelRelay?.stop() }
        udpTunnelRelay = null
        super.onDestroy()
    }

    companion object {
        const val MSG_START = 1
        const val MSG_STOP = 2
        const val MSG_START_RESULT = 3
        const val MSG_START_UDP_TUNNEL = 4
        const val MSG_STOP_UDP_TUNNEL = 5
        const val MSG_START_UDP_TUNNEL_RESULT = 6
        const val MSG_PROBE_IPV4 = 7
        const val MSG_PROBE_IPV4_RESULT = 8
        const val KEY_FORWARD_ADDR = "forward_addr"
        const val KEY_BYPASS_ADDR = "bypass_addr"
        const val KEY_ENABLE_IPV4 = "enable_ipv4"
        const val KEY_WHITELIST_UIDS = "whitelist_uids"
        const val KEY_TAG_UID = "tag_uid"
        const val KEY_UID_TOKEN = "uid_token"
        const val KEY_ERROR = "error"
        const val KEY_PROBE_OUTCOME = "probe_outcome"
    }
}

/**
 * Client wrapper for binding to [RootTproxyDnsService] from [RootProxyService].
 */
object RootTproxyClient {

    @Volatile
    private var serviceMessenger: Messenger? = null

    @Volatile
    private var activeConnection: ServiceConnection? = null

    val isConnected: Boolean
        get() = serviceMessenger != null

    @Volatile
    var onDisconnected: (() -> Unit)? = null

    private suspend fun ensureConnected(context: Context): Messenger? {
        serviceMessenger?.let { return it }

        val connected = CompletableDeferred<Messenger?>()
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val messenger = service?.let { Messenger(it) }
                serviceMessenger = messenger
                if (!connected.isCompleted) {
                    connected.complete(messenger)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                val unexpected = activeConnection === this
                serviceMessenger = null
                if (!connected.isCompleted) {
                    connected.complete(null)
                }
                if (unexpected) {
                    Timber.w("RootTproxyDnsService disconnected unexpectedly")
                    onDisconnected?.invoke()
                }
            }
        }
        activeConnection = conn

        val intent = Intent(context.applicationContext, RootTproxyDnsService::class.java)
        try {
            withContext(Dispatchers.Main) {
                RootService.bind(intent, conn)
            }
        } catch (e: Exception) {
            Timber.w(e, "Failed to bind RootTproxyDnsService")
            activeConnection = null
            return null
        }

        val remote = withTimeoutOrNull(10_000L) { connected.await() }
        if (remote == null) {
            Timber.w("Timed out binding RootTproxyDnsService")
            stop(context)
        }
        return remote
    }

    suspend fun start(
        context: Context,
        listenPort: Int,
        forwardAddr: String,
        bypassAddr: String = "",
        enableIpv4: Boolean = false,
        whitelistUidsCsv: String = "",
        tagUid: Boolean = false,
        uidToken: String = "",
    ): Boolean {
        stop(context)
        val remote = ensureConnected(context) ?: return false

        val started = CompletableDeferred<Boolean>()
        val replyHandler = Handler(Looper.getMainLooper()) { msg ->
            if (msg.what == RootTproxyDnsService.MSG_START_RESULT) {
                val ok = msg.arg1 == 1
                if (!ok) {
                    val err = msg.data.getString(RootTproxyDnsService.KEY_ERROR)
                    Timber.e("RootTproxyDnsService failed to start TPROXY relay: $err")
                }
                if (!started.isCompleted) started.complete(ok)
                true
            } else {
                false
            }
        }

        val startMsg = Message.obtain(null, RootTproxyDnsService.MSG_START, listenPort, 0).apply {
            data = Bundle().apply {
                putString(RootTproxyDnsService.KEY_FORWARD_ADDR, forwardAddr)
                putString(RootTproxyDnsService.KEY_BYPASS_ADDR, bypassAddr)
                putBoolean(RootTproxyDnsService.KEY_ENABLE_IPV4, enableIpv4)
                putString(RootTproxyDnsService.KEY_WHITELIST_UIDS, whitelistUidsCsv)
                putBoolean(RootTproxyDnsService.KEY_TAG_UID, tagUid)
                putString(RootTproxyDnsService.KEY_UID_TOKEN, uidToken)
            }
            replyTo = Messenger(replyHandler)
        }

        try {
            remote.send(startMsg)
        } catch (e: Exception) {
            Timber.e(e, "Failed to send start command to RootTproxyDnsService")
            stop(context)
            return false
        }

        val ok = withTimeoutOrNull(5_000L) { started.await() } ?: false
        if (!ok) {
            stop(context)
        } else {
            Timber.d(
                "RootTproxyDnsService active on port $listenPort (ipv4=$enableIpv4) -> $forwardAddr (bypass=$bypassAddr, wl=$whitelistUidsCsv)"
            )
        }
        return ok
    }

    suspend fun startUdpTunnel(
        context: Context,
        listenPort: Int = IptablesTunnelRules.LOCAL_TUNNEL_UDP_TPROXY_PORT,
        forwardAddr: String = "127.0.0.1:${IptablesTunnelRules.LOCAL_TUNNEL_UDP_LOOPBACK_PORT}",
        enableIpv4: Boolean = true,
        whitelistUidsCsv: String = "",
    ): Boolean {
        val remote = ensureConnected(context) ?: return false

        val started = CompletableDeferred<Boolean>()
        val replyHandler = Handler(Looper.getMainLooper()) { msg ->
            if (msg.what == RootTproxyDnsService.MSG_START_UDP_TUNNEL_RESULT) {
                val ok = msg.arg1 == 1
                if (!ok) {
                    val err = msg.data.getString(RootTproxyDnsService.KEY_ERROR)
                    Timber.w("RootTproxyDnsService UDP tunnel relay failed: $err")
                }
                if (!started.isCompleted) started.complete(ok)
                true
            } else {
                false
            }
        }

        val msg = Message.obtain(null, RootTproxyDnsService.MSG_START_UDP_TUNNEL, listenPort, 0).apply {
            data = Bundle().apply {
                putString(RootTproxyDnsService.KEY_FORWARD_ADDR, forwardAddr)
                putBoolean(RootTproxyDnsService.KEY_ENABLE_IPV4, enableIpv4)
                putString(RootTproxyDnsService.KEY_WHITELIST_UIDS, whitelistUidsCsv)
            }
            replyTo = Messenger(replyHandler)
        }
        return try {
            remote.send(msg)
            val ok = withTimeoutOrNull(5_000L) { started.await() } ?: false
            if (ok) {
                Timber.d("RootTproxyDnsService UDP tunnel active on port $listenPort -> $forwardAddr")
            }
            ok
        } catch (e: Exception) {
            Timber.w(e, "Failed to send UDP tunnel start command to RootTproxyDnsService")
            false
        }
    }

    fun stopUdpTunnel() {
        val remote = serviceMessenger ?: return
        runCatching {
            remote.send(Message.obtain(null, RootTproxyDnsService.MSG_STOP_UDP_TUNNEL))
        }
    }

    suspend fun probeIpv4Tproxy(timeoutMs: Long = 2_500L): TproxyProbeOutcome {
        val remote = serviceMessenger ?: return TproxyProbeOutcome.FAILED
        val result = CompletableDeferred<TproxyProbeOutcome>()
        val replyHandler = Handler(Looper.getMainLooper()) { msg ->
            if (msg.what == RootTproxyDnsService.MSG_PROBE_IPV4_RESULT) {
                val raw = msg.data.getString(RootTproxyDnsService.KEY_PROBE_OUTCOME)
                val parsed = runCatching { TproxyProbeOutcome.valueOf(raw.orEmpty()) }
                    .getOrDefault(TproxyProbeOutcome.FAILED)
                if (!result.isCompleted) result.complete(parsed)
                true
            } else {
                false
            }
        }
        val probeMsg = Message.obtain(null, RootTproxyDnsService.MSG_PROBE_IPV4, 1_200, 0).apply {
            replyTo = Messenger(replyHandler)
        }
        return try {
            remote.send(probeMsg)
            withTimeoutOrNull(timeoutMs) { result.await() } ?: TproxyProbeOutcome.FAILED
        } catch (e: Exception) {
            Timber.w(e, "Failed to send IPv4 TPROXY probe command")
            TproxyProbeOutcome.FAILED
        }
    }

    fun stop(context: Context) {
        val remote = serviceMessenger
        serviceMessenger = null
        if (remote != null) {
            runCatching {
                remote.send(Message.obtain(null, RootTproxyDnsService.MSG_STOP))
            }
        }
        val conn = activeConnection
        activeConnection = null
        if (conn != null) {
            Handler(Looper.getMainLooper()).post {
                runCatching { RootService.unbind(conn) }
            }
        }
    }
}
