package app.pwhs.blockads.ui.browser.component

import android.view.ViewGroup
import android.webkit.WebView

internal fun disposeWebViewSafely(webView: WebView?) {
    if (webView == null) return
    runCatching {
        webView.stopLoading()
        webView.clearHistory()
        webView.clearFormData()
        webView.removeJavascriptInterface("__blockads_video_bridge")
        webView.removeJavascriptInterface("blockadsPickerProxy")
        webView.removeJavascriptInterface("__blockadsLogger")
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.removeAllViews()
        webView.destroy()
    }
}
