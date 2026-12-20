package app.pwhs.blockads.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import app.pwhs.blockads.R
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class BrowserWidgetProviderTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val provider = ComponentName(app, BrowserWidgetProvider::class.java)

    @Test
    fun `bar layout inflates search bar and youtube action`() {
        val manager = AppWidgetManager.getInstance(app)
        manager.bindAppWidgetIdIfAllowed(
            101,
            provider,
            Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 50)
            },
        )

        BrowserWidgetProvider().onReceive(
            app,
            Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(101)),
        )

        val view = shadowOf(manager).getViewFor(101) ?: FrameLayout(app)
        assertNotNull(view.findViewById(R.id.browser_widget_search_bar))
        assertNotNull(view.findViewById(R.id.browser_widget_youtube_btn))
        assertNull(view.findViewById(R.id.browser_widget_logs_btn))
    }

    @Test
    fun `expanded layout inflates all four quick actions`() {
        val manager = AppWidgetManager.getInstance(app)
        manager.bindAppWidgetIdIfAllowed(
            102,
            provider,
            Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 280)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 120)
            },
        )

        BrowserWidgetProvider().onReceive(
            app,
            Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(102)),
        )

        val view = shadowOf(manager).getViewFor(102) ?: FrameLayout(app)
        assertNotNull(view.findViewById(R.id.browser_widget_search_bar))
        assertNotNull(view.findViewById(R.id.browser_widget_youtube_btn))
        assertNotNull(view.findViewById(R.id.browser_widget_search_btn))
        assertNotNull(view.findViewById(R.id.browser_widget_home_btn))
        assertNotNull(view.findViewById(R.id.browser_widget_logs_btn))
    }
}
