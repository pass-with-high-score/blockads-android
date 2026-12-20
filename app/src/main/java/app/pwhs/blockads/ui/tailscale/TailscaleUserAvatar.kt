package app.pwhs.blockads.ui.tailscale

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

private object TailscaleAvatarCache {
    private val cache = LruCache<String, ImageBitmap>(16)

    fun get(url: String): ImageBitmap? = synchronized(cache) { cache.get(url) }

    fun put(url: String, bitmap: ImageBitmap) {
        synchronized(cache) { cache.put(url, bitmap) }
    }
}

@Composable
fun TailscaleUserAvatar(
    profilePicUrl: String,
    displayName: String,
    loginName: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    val avatar by produceState<ImageBitmap?>(
        initialValue = profilePicUrl.takeIf { it.isNotBlank() }?.let { TailscaleAvatarCache.get(it) },
        key1 = profilePicUrl,
    ) {
        val url = profilePicUrl.trim()
        if (url.isEmpty() || !url.startsWith("http")) {
            value = null
            return@produceState
        }
        TailscaleAvatarCache.get(url)?.let {
            value = it
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    instanceFollowRedirects = true
                }
                try {
                    if (conn.responseCode in 200..299) {
                        val bytes = conn.inputStream.use { it.readBytes() }
                        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
                        val img = bmp.asImageBitmap()
                        TailscaleAvatarCache.put(url, img)
                        img
                    } else {
                        null
                    }
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }
    }

    val currentAvatar = avatar
    if (currentAvatar != null) {
        Image(
            bitmap = currentAvatar,
            contentDescription = displayName.ifBlank { loginName },
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(CircleShape),
        )
    } else {
        val initial = (displayName.trim().firstOrNull() ?: loginName.trim().firstOrNull() ?: '?')
            .uppercaseChar()
            .toString()
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}
