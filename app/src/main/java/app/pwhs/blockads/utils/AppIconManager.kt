package app.pwhs.blockads.utils

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.pwhs.blockads.R
import app.pwhs.blockads.service.SystemUiSyncHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppIconVariant(
    val id: String,
    val aliasSuffix: String,
    @StringRes val labelRes: Int,
    @DrawableRes val bgRes: Int?,
    @DrawableRes val fgRes: Int,
    @DrawableRes val mipmapRes: Int,
    val isDiscreet: Boolean = false,
) {
    DEFAULT(
        id = "default",
        aliasSuffix = "MainActivityDefault",
        labelRes = R.string.app_icon_classic,
        bgRes = null,
        fgRes = R.drawable.ic_launcher_foreground,
        mipmapRes = R.mipmap.ic_launcher,
    ),
    CYCLONE(
        id = "cyclone",
        aliasSuffix = "MainActivityCyclone",
        labelRes = R.string.app_icon_cyclone,
        bgRes = R.drawable.ic_app_icon_cyclone_bg,
        fgRes = R.drawable.ic_app_icon_cyclone_fg,
        mipmapRes = R.mipmap.ic_launcher_cyclone,
    ),
    WIND(
        id = "wind",
        aliasSuffix = "MainActivityWind",
        labelRes = R.string.app_icon_wind,
        bgRes = R.drawable.ic_app_icon_wind_bg,
        fgRes = R.drawable.ic_app_icon_wind_fg,
        mipmapRes = R.mipmap.ic_launcher_wind,
    ),
    VORTEX_SHIELD(
        id = "vortex_shield",
        aliasSuffix = "MainActivityVortexShield",
        labelRes = R.string.app_icon_vortex_shield,
        bgRes = R.drawable.ic_app_icon_vortex_shield_bg,
        fgRes = R.drawable.ic_app_icon_vortex_shield_fg,
        mipmapRes = R.mipmap.ic_launcher_vortex_shield,
    ),
    GALE(
        id = "gale",
        aliasSuffix = "MainActivityGale",
        labelRes = R.string.app_icon_gale,
        bgRes = R.drawable.ic_app_icon_gale_bg,
        fgRes = R.drawable.ic_app_icon_gale_fg,
        mipmapRes = R.mipmap.ic_launcher_gale,
    ),
    DISCREET(
        id = "discreet",
        aliasSuffix = "MainActivityDiscreet",
        labelRes = R.string.app_icon_discreet,
        bgRes = R.drawable.ic_app_icon_discreet_bg,
        fgRes = R.drawable.ic_app_icon_discreet_fg,
        mipmapRes = R.mipmap.ic_launcher_discreet,
        isDiscreet = true,
    ),
}

object AppIconManager {

    private const val ALIAS_PACKAGE = "app.pwhs.blockads"

    private val _activeIcon = MutableStateFlow<AppIconVariant?>(null)
    val activeIconFlow: StateFlow<AppIconVariant?> = _activeIcon.asStateFlow()

    fun componentName(context: Context, variant: AppIconVariant): ComponentName =
        ComponentName(context.packageName, "$ALIAS_PACKAGE.${variant.aliasSuffix}")

    fun getActiveIcon(context: Context): AppIconVariant {
        val pm = context.packageManager
        val resolved = AppIconVariant.entries.firstOrNull { variant ->
            pm.getComponentEnabledSetting(componentName(context, variant)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } ?: AppIconVariant.DEFAULT
        if (_activeIcon.value != resolved) {
            _activeIcon.value = resolved
        }
        return resolved
    }

    fun setActiveIcon(context: Context, target: AppIconVariant) {
        val pm = context.packageManager
        pm.setComponentEnabledSetting(
            componentName(context, target),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )
        for (variant in AppIconVariant.entries) {
            if (variant == target) continue
            pm.setComponentEnabledSetting(
                componentName(context, variant),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
        _activeIcon.value = target
        SystemUiSyncHelper.syncAll(context)
    }
}
