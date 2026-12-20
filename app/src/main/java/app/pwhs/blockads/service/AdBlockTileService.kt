package app.pwhs.blockads.service

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences
import kotlinx.coroutines.runBlocking
import org.koin.android.ext.android.inject

class AdBlockTileService : TileService() {

    private val appPrefs: AppPreferences by inject()

    companion object {
        fun requestUpdate(context: Context) {
            runCatching {
                requestListeningState(
                    context,
                    ComponentName(context, AdBlockTileService::class.java),
                )
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        unlockAndRun {
            if (AdBlockVpnService.isStopping) return@unlockAndRun

            val isRootRunning = RootProxyService.isRunning
            val isVpnRunning = AdBlockVpnService.isRunning
            if (isRootRunning) {
                RootProxyService.stop(this)
                applyOptimisticState(starting = false)
                return@unlockAndRun
            }
            if (isVpnRunning) {
                AdBlockVpnService.stop(this)
                applyOptimisticState(starting = false)
                return@unlockAndRun
            }

            val routingMode = runBlocking { appPrefs.getRoutingModeSnapshot() }
            if (routingMode == AppPreferences.ROUTING_MODE_ROOT) {
                RootProxyService.start(this)
            } else {
                AdBlockVpnService.start(this)
            }
            applyOptimisticState(starting = true)
        }
    }

    private fun applyOptimisticState(starting: Boolean) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.app_name)
        if (starting) {
            tile.state = Tile.STATE_ACTIVE
            tile.icon = Icon.createWithResource(this, R.drawable.ic_notif_shield_connecting)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = getString(R.string.tile_subtitle_connecting)
            }
        } else {
            tile.state = Tile.STATE_INACTIVE
            tile.icon = Icon.createWithResource(this, R.drawable.ic_notif_shield_stopped)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = getString(R.string.tile_subtitle_stopping)
            }
        }
        tile.updateTile()
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val effectiveState = ServiceController.currentStateValue()
        val isRoot = RootProxyService.isRunning
        val isVpn = AdBlockVpnService.isRunning
        val isActive = effectiveState == VpnState.RUNNING || isRoot || isVpn

        tile.label = getString(R.string.app_name)
        when {
            effectiveState == VpnState.STARTING || effectiveState == VpnState.RESTARTING -> {
                tile.state = Tile.STATE_UNAVAILABLE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_notif_shield_connecting)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.tile_subtitle_connecting)
                }
            }
            effectiveState == VpnState.STOPPING -> {
                tile.state = Tile.STATE_UNAVAILABLE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_notif_shield_stopped)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.tile_subtitle_stopping)
                }
            }
            isActive -> {
                tile.state = Tile.STATE_ACTIVE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_notif_shield_active)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(
                        if (isRoot) R.string.tile_subtitle_protected_root
                        else R.string.tile_subtitle_protected_vpn,
                    )
                }
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_notif_shield_stopped)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.tile_subtitle_disabled)
                }
            }
        }
        tile.updateTile()
    }
}
