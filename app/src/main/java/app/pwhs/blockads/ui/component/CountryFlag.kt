package app.pwhs.blockads.ui.component

import android.annotation.SuppressLint
import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pwhs.blockads.ui.theme.BlockadsTheme
import java.util.concurrent.ConcurrentHashMap

object CountryFlagRegistry {
    private val cache = ConcurrentHashMap<String, Int>()

    @DrawableRes
    @SuppressLint("DiscouragedApi")
    fun getFlagResId(context: Context, countryCode: String?): Int? {
        if (countryCode.isNullOrBlank()) return null
        val normalized = when (val lower = countryCode.trim().lowercase()) {
            "uk" -> "gb"
            else -> lower
        }
        if (normalized.length != 2 || !normalized[0].isLetter() || !normalized[1].isLetter()) {
            return null
        }
        val resId = cache.getOrPut(normalized) {
            context.resources.getIdentifier("flag_$normalized", "drawable", context.packageName)
        }
        return resId.takeIf { it != 0 }
    }
}

/**
 * Renders a circular 128px WebP country flag (circle-flags) for [countryCode].
 * Falls back to a clean ISO country-code badge when no drawable exists,
 * or a server icon when [countryCode] is null/blank (never renders Unicode flag emojis).
 */
@Composable
fun CountryFlag(
    countryCode: String?,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp
) {
    val context = LocalContext.current
    val cleanCode = countryCode?.trim()?.uppercase().orEmpty()
    val flagRes = remember(cleanCode) {
        CountryFlagRegistry.getFlagResId(context, cleanCode)
    }

    if (flagRes != null) {
        Image(
            painter = painterResource(id = flagRes),
            contentDescription = cleanCode,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    shape = CircleShape
                )
        )
    } else if (cleanCode.length >= 2) {
        val labelFontSize = (size.value * 0.34f).coerceIn(7f, 14f).sp
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = cleanCode.take(2),
                fontSize = labelFontSize,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    } else {
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.Dns,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.5f)
            )
        }
    }
}

@Preview(name = "Light")
@Composable
private fun CountryFlagLightPreview() {
    BlockadsTheme(themeMode = "light") {
        CountryFlag(countryCode = "VN", size = 32.dp)
    }
}

@Preview(name = "Dark Fallback")
@Composable
private fun CountryFlagDarkFallbackPreview() {
    BlockadsTheme(themeMode = "dark") {
        CountryFlag(countryCode = "ZZ", size = 32.dp)
    }
}
