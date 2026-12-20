package app.pwhs.blockads.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import app.pwhs.blockads.MainActivity
import app.pwhs.blockads.R

class BrowserWidgetProvider : AppWidgetProvider() {

    companion object {
        private const val EXPANDED_MIN_HEIGHT_DP = 100
        internal const val URL_YOUTUBE = "https://m.youtube.com"
        internal const val URL_SEARCH = "https://duckduckgo.com"
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        for (id in appWidgetIds) {
            val options = appWidgetManager.getAppWidgetOptions(id)
            updateWidgetInternal(context, appWidgetManager, id, options)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        updateWidgetInternal(context, appWidgetManager, appWidgetId, newOptions)
    }

    private fun updateWidgetInternal(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        options: Bundle,
    ) {
        val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        val isExpanded = minHeight >= EXPANDED_MIN_HEIGHT_DP
        val layoutRes = if (isExpanded) R.layout.widget_browser_expanded else R.layout.widget_browser_bar
        val views = RemoteViews(context.packageName, layoutRes)

        views.setOnClickPendingIntent(
            R.id.browser_widget_search_bar,
            browserPendingIntent(context, requestCode = 100, url = URL_SEARCH),
        )
        views.setOnClickPendingIntent(
            R.id.browser_widget_youtube_btn,
            browserPendingIntent(context, requestCode = 101, url = URL_YOUTUBE),
        )
        views.setOnClickPendingIntent(
            R.id.browser_widget_home_btn,
            browserPendingIntent(context, requestCode = 102, url = ""),
        )
        if (isExpanded) {
            views.setOnClickPendingIntent(
                R.id.browser_widget_search_btn,
                browserPendingIntent(context, requestCode = 103, url = URL_SEARCH),
            )
            views.setOnClickPendingIntent(
                R.id.browser_widget_logs_btn,
                destinationPendingIntent(context, requestCode = 104, destination = MainActivity.DEST_LOGS),
            )
        }

        appWidgetManager.updateAppWidget(appWidgetId, views)
    }

    private fun browserPendingIntent(
        context: Context,
        requestCode: Int,
        url: String,
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_SHORTCUT_DESTINATION, MainActivity.DEST_BROWSER)
            if (url.isNotBlank()) {
                putExtra(MainActivity.EXTRA_BROWSER_URL, url)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun destinationPendingIntent(
        context: Context,
        requestCode: Int,
        destination: String,
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_SHORTCUT_DESTINATION, destination)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
