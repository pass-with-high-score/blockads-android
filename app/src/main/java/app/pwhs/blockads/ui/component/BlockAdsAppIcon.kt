package app.pwhs.blockads.ui.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.R
import app.pwhs.blockads.utils.AppIconManager
import app.pwhs.blockads.utils.AppIconVariant

@Composable
fun rememberActiveAppIcon(): AppIconVariant {
    val context = LocalContext.current
    val initial = remember(context) { AppIconManager.getActiveIcon(context) }
    val active by AppIconManager.activeIconFlow.collectAsStateWithLifecycle()
    return active ?: initial
}

@Composable
fun BlockAdsAppIcon(
    variant: AppIconVariant,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    showBackground: Boolean = true,
    tint: ColorFilter? = null,
) {
    if (!showBackground) {
        Image(
            painter = painterResource(variant.fgRes),
            contentDescription = stringResource(variant.labelRes),
            contentScale = ContentScale.Fit,
            colorFilter = tint,
            modifier = modifier.scale(if (variant.bgRes != null) 1.25f else 1f),
        )
        return
    }

    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier.clip(shape),
        contentAlignment = Alignment.Center,
    ) {
        if (variant.bgRes != null) {
            Image(
                painter = painterResource(variant.bgRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Image(
                painter = painterResource(variant.fgRes),
                contentDescription = stringResource(variant.labelRes),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.12f),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colorResource(R.color.ic_launcher_background)),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(variant.fgRes),
                    contentDescription = stringResource(variant.labelRes),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(0.68f),
                )
            }
        }
    }
}
