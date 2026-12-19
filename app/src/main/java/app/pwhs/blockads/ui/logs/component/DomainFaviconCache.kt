package app.pwhs.blockads.ui.logs.component

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.collection.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.scale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

internal object DomainFaviconCache {
    private const val NEGATIVE_TTL_MS = 24 * 60 * 60 * 1000L
    private const val TARGET_PX = 48

    private val memoryCache = LruCache<String, ImageBitmap>(256)
    private val missingDomains = ConcurrentHashMap<String, Long>()
    private val inFlight = ConcurrentHashMap<String, Deferred<ImageBitmap?>>()
    private val networkLimiter = Semaphore(4)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun peek(rootDomain: String): ImageBitmap? = memoryCache[rootDomain]

    suspend fun getOrLoad(context: Context, rootDomain: String): ImageBitmap? {
        memoryCache[rootDomain]?.let { return it }
        val failedAt = missingDomains[rootDomain]
        if (failedAt != null && System.currentTimeMillis() - failedAt < NEGATIVE_TTL_MS) {
            return null
        }

        val appContext = context.applicationContext
        val created = CompletableDeferred<ImageBitmap?>()
        val existing = inFlight.putIfAbsent(rootDomain, created)
        if (existing != null) return existing.await()

        scope.launch {
            try {
                created.complete(loadInternal(appContext, rootDomain))
            } catch (_: Throwable) {
                created.complete(null)
            } finally {
                inFlight.remove(rootDomain)
            }
        }
        return created.await()
    }

    private suspend fun loadInternal(context: Context, rootDomain: String): ImageBitmap? =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "favicons").apply { if (!exists()) mkdirs() }
            val key = sha256Hex(rootDomain)
            val pngFile = File(dir, "$key.png")
            val missFile = File(dir, "$key.miss")

            if (pngFile.exists() && pngFile.length() > 0) {
                val bmp = BitmapFactory.decodeFile(pngFile.absolutePath)
                if (bmp != null) {
                    val img = bmp.asImageBitmap()
                    memoryCache.put(rootDomain, img)
                    return@withContext img
                }
                pngFile.delete()
            }

            if (missFile.exists()) {
                val age = System.currentTimeMillis() - missFile.lastModified()
                if (age < NEGATIVE_TTL_MS) {
                    missingDomains[rootDomain] = missFile.lastModified()
                    return@withContext null
                }
                missFile.delete()
            }

            networkLimiter.withPermit {
                val hexDomain = rootDomain.encodeToByteArray().joinToString("") { "%02x".format(it) }
                val primaryUrl = "https://favicons.nextdns.io/hex:$hexDomain@2x.png"
                val fallbackUrl = "https://icons.duckduckgo.com/ip3/$rootDomain.ico"

                val bitmap = downloadBitmap(primaryUrl) ?: downloadBitmap(fallbackUrl)
                if (bitmap != null) {
                    val normalized = if (bitmap.width > TARGET_PX || bitmap.height > TARGET_PX) {
                        bitmap.scale(TARGET_PX, TARGET_PX)
                    } else {
                        bitmap
                    }
                    runCatching {
                        pngFile.outputStream().use { out ->
                            normalized.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                    }
                    val img = normalized.asImageBitmap()
                    memoryCache.put(rootDomain, img)
                    return@withPermit img
                } else {
                    val now = System.currentTimeMillis()
                    missingDomains[rootDomain] = now
                    runCatching { missFile.writeBytes(ByteArray(0)) }
                    return@withPermit null
                }
            }
        }

    private fun downloadBitmap(urlString: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 2200
                readTimeout = 2800
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "BlockAds/7.3")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty() || bytes.size > 256_000) return null
            decodeImageOrIco(bytes)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun decodeImageOrIco(bytes: ByteArray): Bitmap? {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bmp ->
            if (bmp.width > 1 && bmp.height > 1) return bmp
        }
        // Fallback: extract embedded PNG payload inside an .ico container if present
        for (i in 0..(bytes.size - 8)) {
            if (bytes[i] == 0x89.toByte() &&
                bytes[i + 1] == 0x50.toByte() &&
                bytes[i + 2] == 0x4E.toByte() &&
                bytes[i + 3] == 0x47.toByte()
            ) {
                return BitmapFactory.decodeByteArray(bytes, i, bytes.size - i)
            }
        }
        return null
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.encodeToByteArray())
        return digest.take(16).joinToString("") { "%02x".format(it) }
    }
}

@Composable
fun DomainFavicon(
    faviconDomain: String?,
    enabled: Boolean,
    size: Dp = 15.dp,
    modifier: Modifier = Modifier,
) {
    if (!enabled || faviconDomain.isNullOrEmpty()) return
    val context = LocalContext.current
    var bitmap by remember(faviconDomain) {
        mutableStateOf(DomainFaviconCache.peek(faviconDomain))
    }

    LaunchedEffect(faviconDomain) {
        if (bitmap == null) {
            bitmap = DomainFaviconCache.getOrLoad(context, faviconDomain)
        }
    }

    bitmap?.let { img ->
        Image(
            bitmap = img,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(3.dp))
        )
    }
}

@Composable
fun HighlightedDomainText(
    subdomainPrefix: String,
    rootDomain: String,
    style: TextStyle,
    rootWeight: FontWeight = FontWeight.SemiBold,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.MiddleEllipsis,
    color: Color = MaterialTheme.colorScheme.onBackground,
    modifier: Modifier = Modifier,
) {
    if (subdomainPrefix.isEmpty()) {
        Text(
            text = rootDomain,
            style = style,
            fontWeight = rootWeight,
            maxLines = maxLines,
            overflow = overflow,
            color = color,
            modifier = modifier
        )
    } else {
        val annotated = remember(subdomainPrefix, rootDomain, color, rootWeight) {
            buildAnnotatedString {
                withStyle(SpanStyle(color = color.copy(alpha = 0.56f), fontWeight = FontWeight.Normal)) {
                    append(subdomainPrefix)
                }
                withStyle(SpanStyle(color = color, fontWeight = rootWeight)) {
                    append(rootDomain)
                }
            }
        }
        Text(
            text = annotated,
            style = style,
            maxLines = maxLines,
            overflow = overflow,
            modifier = modifier
        )
    }
}
