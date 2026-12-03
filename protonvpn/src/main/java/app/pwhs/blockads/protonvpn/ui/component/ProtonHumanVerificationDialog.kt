package app.pwhs.blockads.protonvpn.ui.component

import android.annotation.SuppressLint
import android.net.Uri
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import app.pwhs.blockads.protonvpn.data.ProtonHumanVerificationChallenge
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

@Serializable
private data class Hv3Message(
    val type: String = "",
    val payload: Hv3Payload? = null,
)

@Serializable
private data class Hv3Payload(
    val type: String? = null,
    val token: String? = null,
    val text: String? = null,
)

private class ProtonAndroidHvInterface(
    private val onLoaded: () -> Unit,
    private val onSolved: (token: String, type: String) -> Unit,
) {
    private val delivered = AtomicBoolean(false)
    private val json = Json { ignoreUnknownKeys = true }

    @JavascriptInterface
    fun dispatch(response: String) {
        val msg = runCatching { json.decodeFromString<Hv3Message>(response) }.getOrNull() ?: return
        when (msg.type) {
            "LOADED" -> onLoaded()
            "HUMAN_VERIFICATION_SUCCESS" -> {
                val token = msg.payload?.token.orEmpty()
                val tokenType = msg.payload?.type.orEmpty().ifBlank { "captcha" }
                if (token.isNotBlank() && delivered.compareAndSet(false, true)) {
                    onSolved(token, tokenType)
                }
            }
        }
    }
}

/**
 * Displays Proton's official `verify.proton.me` HV3 challenge directly inside the screen's Scaffold
 * using Proton's native `AndroidInterface.dispatch` bridge so the user can complete it directly.
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun ProtonHumanVerificationContent(
    challenge: ProtonHumanVerificationChallenge,
    onCompleted: (token: String, type: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var isLoading by remember { mutableStateOf(true) }

    val verifyUrl = remember(challenge) {
        challenge.webUrl?.takeIf { it.startsWith("https://verify.proton.me") } ?: run {
            val methodsParam = challenge.methods.joinToString(",")
            Uri.Builder()
                .scheme("https")
                .authority("verify.proton.me")
                .appendQueryParameter("embed", "true")
                .appendQueryParameter("token", challenge.startToken)
                .appendQueryParameter("methods", methodsParam)
                .appendQueryParameter("theme", "2")
                .appendQueryParameter("vpn", "true")
                .build()
                .toString()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    addJavascriptInterface(
                        ProtonAndroidHvInterface(
                            onLoaded = { post { isLoading = false } },
                            onSolved = { token, type ->
                                post { onCompleted(token, type) }
                            },
                        ),
                        "AndroidInterface",
                    )
                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            view?.scrollTo(0, 0)
                            isLoading = false
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val host = request?.url?.host.orEmpty()
                            val allowed = host.endsWith("proton.me") ||
                                host.endsWith("protonvpn.com") ||
                                host.endsWith("hcaptcha.com")
                            if (!allowed) {
                                Timber.w("Blocked unexpected HV navigation host: $host")
                            }
                            return !allowed
                        }
                    }
                    loadUrl(
                        verifyUrl,
                        mapOf("x-pm-appversion" to "android-vpn@5.22.3.0"),
                    )
                }
            },
        )

        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        }
    }
}
