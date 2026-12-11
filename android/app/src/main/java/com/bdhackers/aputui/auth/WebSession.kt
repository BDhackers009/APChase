package com.bdhackers.aputui.auth

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase

/**
 * The WebView keeps its own cookie jar, cache and form data outside [AuthSession], so a
 * sign-out has to wipe those or the next sign-in silently re-authenticates. A platform
 * failure here must never interrupt sign-out.
 */
object AppWebSession {
    fun clear(context: Context? = null) {
        val appContext = context?.applicationContext
        runCatching {
            val cookies = CookieManager.getInstance()
            cookies.removeAllCookies {
                // The callback runs after the jar is emptied; flush then so nothing is pending.
                runCatching { CookieManager.getInstance().flush() }
            }
            cookies.flush()
        }
        runCatching { WebStorage.getInstance().deleteAllData() }
        appContext?.let { clearWebViewData(it) }
    }

    private fun clearWebViewData(context: Context) {
        runCatching { WebViewDatabase.getInstance(context).clearFormData() }
        runCatching {
            val webView = WebView(context)
            webView.clearCache(true)
            webView.destroy()
        }
    }
}
