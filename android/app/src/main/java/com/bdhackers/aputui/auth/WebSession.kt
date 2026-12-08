package com.bdhackers.aputui.auth

import android.webkit.CookieManager
import android.webkit.WebStorage

/**
 * The WebView keeps its own cookie jar and site data outside [AuthSession], so a
 * sign-out also has to wipe those or the next sign-in silently re-authenticates.
 * A platform failure here must never interrupt sign-out.
 */
object AppWebSession {
    fun clear() {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
        runCatching { WebStorage.getInstance().deleteAllData() }
    }
}
