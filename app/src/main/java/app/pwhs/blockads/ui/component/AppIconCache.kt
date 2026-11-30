package app.pwhs.blockads.ui.component

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.collection.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object AppIconCache {
    private val MISSING = Any()
    private val cache = LruCache<String, Any>(128)

    fun isCached(packageName: String): Boolean =
        !packageName.contains(".") || cache[packageName] != null

    fun getCached(packageName: String): Drawable? =
        if (!packageName.contains(".")) null else cache[packageName] as? Drawable

    fun load(context: Context, packageName: String): Drawable? {
        if (!packageName.contains(".")) return null
        cache[packageName]?.let { return it as? Drawable }
        val loaded = try {
            val icon = context.packageManager.getApplicationIcon(packageName)
            if (icon.intrinsicWidth > 0 && icon.intrinsicHeight > 0) icon else null
        } catch (_: Exception) {
            null
        }
        cache.put(packageName, loaded ?: MISSING)
        return loaded
    }
}

@Composable
fun rememberAppIconDrawable(packageName: String): Drawable? {
    val context = LocalContext.current
    val initial = if (AppIconCache.isCached(packageName)) AppIconCache.getCached(packageName) else null
    val icon by produceState<Drawable?>(initialValue = initial, packageName) {
        if (!AppIconCache.isCached(packageName)) {
            value = withContext(Dispatchers.IO) { AppIconCache.load(context, packageName) }
        } else {
            value = AppIconCache.getCached(packageName)
        }
    }
    return icon
}
