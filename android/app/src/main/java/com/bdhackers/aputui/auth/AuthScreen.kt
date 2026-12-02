package com.bdhackers.aputui.auth

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.bdhackers.aputui.ui.theme.BoardAction
import com.bdhackers.aputui.ui.theme.BoardActionVariant
import com.bdhackers.aputui.ui.theme.BoardNotice
import com.bdhackers.aputui.ui.theme.BoardTitle
import com.bdhackers.aputui.ui.theme.BoardTone
import com.bdhackers.aputui.ui.theme.boardPalette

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
    error: String? = null,
) {
    val palette = boardPalette()
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "APU sign in",
                style = BoardTitle,
                color = palette.ink,
                modifier = Modifier.weight(1f),
            )
            BoardAction(label = "Cancel", onClick = onCancel, variant = BoardActionVariant.Quiet)
        }
        error?.let { BoardNotice(message = it, tone = BoardTone.Alert) }
        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f),
            factory = { context: Context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val target = request?.url?.toString().orEmpty()
                            return handleAuthRedirect(target, onCode)
                        }
                    }
                    loadUrl(loginUrl)
                }
            },
            update = {},
        )
    }
}
