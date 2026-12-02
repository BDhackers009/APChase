package com.bdhackers.aputui.auth

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

const val APU_LOGIN_URL =
    "https://auth.apu.edu.my/login?endpoint=apchase&redirect_url=https://apspace.apu.edu.my&app_name=apspace"

fun extractAuthCode(url: String): String? =
    runCatching { Uri.parse(url).getQueryParameter("code") }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }

fun handleAuthRedirect(url: String, onCode: (String) -> Unit): Boolean {
    val code = extractAuthCode(url) ?: return false
    onCode(code)
    return true
}

@Composable
fun AuthScreen(
    onCode: (String) -> Unit,
    onCancel: () -> Unit,
    loginUrl: String = APU_LOGIN_URL,
) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context: Context ->
            WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.domStorageEnabled = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        val url = request?.url?.toString().orEmpty()
                        return handleAuthRedirect(url, onCode)
                    }
                }
                loadUrl(loginUrl)
            }
        },
        update = {},
    )
}
