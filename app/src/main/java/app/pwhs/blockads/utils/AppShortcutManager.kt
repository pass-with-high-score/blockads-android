package app.pwhs.blockads.utils

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.pwhs.blockads.MainActivity
import app.pwhs.blockads.R
import app.pwhs.blockads.service.AdBlockVpnService
import app.pwhs.blockads.service.RootProxyService

object AppShortcutManager {

    private const val ID_TOGGLE_VPN = "toggle_vpn_dynamic"

    fun updateDynamicShortcuts(context: Context) {
        val isRunning = AdBlockVpnService.isRunning || RootProxyService.isRunning
        val shortLabel = context.getString(
            if (isRunning) R.string.shortcut_disable_vpn_short else R.string.shortcut_enable_vpn_short,
        )
        val longLabel = context.getString(
            if (isRunning) R.string.shortcut_disable_vpn else R.string.shortcut_enable_vpn,
        )
        val intent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_TOGGLE_SHORTCUT
        }
        val toggleShortcut = ShortcutInfoCompat.Builder(context, ID_TOGGLE_VPN)
            .setShortLabel(shortLabel)
            .setLongLabel(longLabel)
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_shield))
            .setIntent(intent)
            .setRank(0)
            .build()

        runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(context, listOf(toggleShortcut))
        }
    }
}
