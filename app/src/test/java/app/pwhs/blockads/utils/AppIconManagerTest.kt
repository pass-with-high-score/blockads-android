package app.pwhs.blockads.utils

import android.app.Application
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppIconManagerTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `getActiveIcon defaults to CLASSIC when none explicitly enabled`() {
        assertEquals(AppIconVariant.DEFAULT, AppIconManager.getActiveIcon(app))
    }

    @Test
    fun `setActiveIcon enables target alias and disables all others`() {
        AppIconManager.setActiveIcon(app, AppIconVariant.CYCLONE)

        assertEquals(AppIconVariant.CYCLONE, AppIconManager.getActiveIcon(app))
        val pm = app.packageManager
        for (variant in AppIconVariant.entries) {
            val expected = if (variant == AppIconVariant.CYCLONE) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            assertEquals(
                "unexpected state for ${variant.name}",
                expected,
                pm.getComponentEnabledSetting(AppIconManager.componentName(app, variant)),
            )
        }
    }

    @Test
    fun `switching back to DEFAULT disables discreet alias`() {
        AppIconManager.setActiveIcon(app, AppIconVariant.DISCREET)
        assertEquals(AppIconVariant.DISCREET, AppIconManager.getActiveIcon(app))

        AppIconManager.setActiveIcon(app, AppIconVariant.DEFAULT)
        assertEquals(AppIconVariant.DEFAULT, AppIconManager.getActiveIcon(app))
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            app.packageManager.getComponentEnabledSetting(
                AppIconManager.componentName(app, AppIconVariant.DISCREET),
            ),
        )
    }
}
