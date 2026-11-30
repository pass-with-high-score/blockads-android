package app.pwhs.blockads.ui.proxyvpn

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import app.pwhs.blockads.data.entities.WireGuardProfile
import java.net.URI

internal object ProxyVpnHelpers {
    fun isLikelyHttpProxyUri(raw: String): Boolean = try {
        val uri = URI(raw)
        !uri.rawUserInfo.isNullOrEmpty() ||
            ((uri.path.isNullOrEmpty() || uri.path == "/") && uri.port != -1)
    } catch (_: Exception) {
        false
    }

    fun deriveNameFromUri(app: Application, uri: Uri): String? = runCatching {
        app.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                cursor.getString(idx)?.removeSuffix(".conf")?.takeIf { it.isNotBlank() }
            } else null
        }
    }.getOrNull()

    fun defaultUniqueName(profiles: List<WireGuardProfile>): String {
        val existing = profiles.map { it.name }.toSet()
        var n = 1
        while ("Tunnel $n" in existing) n++
        return "Tunnel $n"
    }
}
