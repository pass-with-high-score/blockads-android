package app.pwhs.blockads.service

import android.content.Context
import android.os.UserManager
import app.pwhs.blockads.utils.AppShortcutManager
import app.pwhs.blockads.widget.AdBlockWidgetProvider

/**
 * Keeps launcher widgets, Quick Settings tile, and dynamic app shortcuts in sync
 * whenever protection state changes.
 */
object SystemUiSyncHelper {
    fun syncAll(context: Context) {
        val appContext = context.applicationContext ?: context
        val userManager = appContext.getSystemService(UserManager::class.java)
        if (userManager != null && !userManager.isUserUnlocked) return
        runCatching { AdBlockWidgetProvider.sendUpdateBroadcast(appContext) }
        runCatching { AdBlockTileService.requestUpdate(appContext) }
        runCatching { AppShortcutManager.updateDynamicShortcuts(appContext) }
    }
}
