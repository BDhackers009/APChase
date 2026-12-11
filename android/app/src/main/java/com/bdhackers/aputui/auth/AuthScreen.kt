package com.bdhackers.aputui.auth

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.bdhackers.aputui.ui.theme.BoardAction
import com.bdhackers.aputui.ui.theme.BoardActionVariant
import com.bdhackers.aputui.ui.theme.BoardBody
import com.bdhackers.aputui.ui.theme.BoardLabel
import com.bdhackers.aputui.ui.theme.BoardNotice
import com.bdhackers.aputui.ui.theme.BoardProgress
import com.bdhackers.aputui.ui.theme.BoardRule
import com.bdhackers.aputui.ui.theme.BoardTitle
import com.bdhackers.aputui.ui.theme.BoardTone
import com.bdhackers.aputui.ui.theme.boardPalette
import java.io.ByteArrayInputStream
import java.util.Locale
import kotlinx.coroutines.delay

internal enum class AuthPageStatus { Loading, Ready, Failed, TimedOut, Locked }

/**
 * The sign-in page state as a value, so the timeout, lock and retry transitions are
 * testable without a WebView. Snapshot state in the screen wraps this; transitions are pure.
 */
internal data class AuthPageState(
    val status: AuthPageStatus = AuthPageStatus.Loading,
    val attempt: Int = 0,
) {
    fun started(): AuthPageState = copy(status = AuthPageStatus.Loading)

    fun finished(): AuthPageState =
        if (status == AuthPageStatus.Failed || status == AuthPageStatus.Locked) {
            this
        } else {
            copy(status = AuthPageStatus.Ready)
        }

    /** A page only counts as loaded when it finished on one of the allowed sign-in hosts. */
    fun finishedFor(url: String?): AuthPageState =
        if (url == null || shouldBlockAuthUrl(url)) this else finished()

    /** A blocked main-frame navigation is a visible failure; a blocked subframe stays silent. */
    fun afterBlockedNavigation(isForMainFrame: Boolean): AuthPageState =
        if (isForMainFrame) failed() else this

    fun failed(): AuthPageState = copy(status = AuthPageStatus.Failed)

    fun locked(): AuthPageState = copy(status = AuthPageStatus.Locked)

    fun timedOut(): AuthPageState =
        if (status == AuthPageStatus.Loading) copy(status = AuthPageStatus.TimedOut) else this

    /** A retry rebuilds the WebView, which clears a blank or crashed renderer. */
    fun retry(): AuthPageState = AuthPageState(status = AuthPageStatus.Loading, attempt = attempt + 1)
}

/**
 * The retry cooldown as a value. Time is passed in so the transition is testable without a
 * clock or a coroutine.
 */
internal data class AuthRetryState(val readyAtMillis: Long? = null) {
    fun start(nowMillis: Long, cooldownMillis: Long): AuthRetryState =
        AuthRetryState(readyAtMillis = nowMillis + cooldownMillis)

    fun finish(): AuthRetryState = AuthRetryState()

    fun isBlocked(nowMillis: Long): Boolean =
        readyAtMillis != null && nowMillis < readyAtMillis
}

internal const val AUTH_TIMED_OUT_MESSAGE =
    "APU sign-in didn't load. Check your connection and try again."
internal const val AUTH_PAUSED_MESSAGE =
    "APU has paused sign-in for a moment. Wait a few minutes and try again."
internal const val AUTH_RETRY_WAIT_MESSAGE = "Wait a moment before trying again."
internal const val AUTH_HEADER_TAG = "auth_header"
internal const val AUTH_WEBVIEW_TAG = "auth_webview"
internal const val AUTH_PAGE_TAG = "auth_page"

private const val AUTH_TIMEOUT_MILLIS = 20_000L
private const val AUTH_RETRY_COOLDOWN_MILLIS = 10_000L

/** Reads the visible page text only to classify it; the text is never stored or rendered. */
private const val PAGE_TEXT_PROBE = "document.body ? document.body.innerText : ''"

internal fun authPageFailureText(status: AuthPageStatus): String = when (status) {
    AuthPageStatus.TimedOut -> AUTH_TIMED_OUT_MESSAGE
    AuthPageStatus.Failed -> describeAuthFailure(AuthStep.PageLoad)
    AuthPageStatus.Locked -> AUTH_PAUSED_MESSAGE
    else -> ""
}

/** Matches only Microsoft's temporary-lock phrase, never any other page text. */
internal fun isTemporarilyLockedPage(text: String?): Boolean =
    text?.contains("temporarily locked", ignoreCase = true) == true

/** Third-party cookies are required for the Microsoft SSO challenge to complete. */
internal fun prepareAuthWebView(webView: WebView) {
    runCatching {
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
    }
}

private val redirectHosts = setOf("apspace.apu.edu.my", "www.apspace.apu.edu.my")

/**
 * Explicit hosts the sign-in flow needs, each allowing its own subdomains:
 * APU's portal plus APU and Microsoft Entra/Office 365 login and static asset hosts.
 * A host is matched exactly or as a dot-suffix, never by substring.
 */
private val ALLOWED_AUTH_HOSTS = listOf(
    "apu.edu.my",
    "login.microsoftonline.com",
    "login.live.com",
    "aadcdn.msftauth.net",
    "acctcdn.msftauth.net",
    "secure.aadcdn.microsoftonline-p.com",
)

/** Only https on an allowed sign-in host may load in the WebView; anything else is blocked. */
fun isAllowedAuthUrl(url: String): Boolean {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
    val host = uri.host?.lowercase(Locale.ENGLISH) ?: return false
    if (uri.scheme != "https") return false
    return ALLOWED_AUTH_HOSTS.any { allowed ->
        host == allowed || host.endsWith("." + allowed)
    }
}

/**
 * Pages, redirects and subresources all pass this gate. A null url is left alone:
 * it only occurs when the platform cannot report one, and there is nothing to load.
 */
fun shouldBlockAuthUrl(url: String?): Boolean = url != null && !isAllowedAuthUrl(url)

const val APU_LOGIN_URL =
    "https://auth.apu.edu.my/login?endpoint=/attendance&redirect_url=https://apspace.apu.edu.my&app_name=apspace"

fun extractAuthCode(url: String): String? {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.host !in redirectHosts) return null
    return uri.getQueryParameter("code")?.takeIf { it.isNotBlank() }
}

fun handleAuthRedirect(url: String, onCode: (String) -> Unit): Boolean {
    val code = extractAuthCode(url) ?: return false
    onCode(code)
    return true
}

@Composable
internal fun AuthPageNotice(
    message: String,
    retryBlocked: Boolean = false,
    onRetry: () -> Unit,
) {
    BoardNotice(message = message, tone = BoardTone.Alert)
    if (retryBlocked) {
        Text(
            text = AUTH_RETRY_WAIT_MESSAGE,
            style = BoardLabel,
            color = boardPalette().muted,
        )
    }
    BoardAction(label = "Retry", onClick = onRetry, enabled = !retryBlocked)
}

@Composable
internal fun AuthScreen(
    onCode: (String) -> Unit,
    onCancel: () -> Unit,
    loginUrl: String = APU_LOGIN_URL,
    error: String? = null,
    busy: Boolean = false,
    timeoutMillis: Long = AUTH_TIMEOUT_MILLIS,
    retryCooldownMillis: Long = AUTH_RETRY_COOLDOWN_MILLIS,
    prepareWebView: (WebView) -> Unit = ::prepareAuthWebView,
    initialPage: AuthPageState = AuthPageState(),
) {
    val palette = boardPalette()
    var page by remember { mutableStateOf(initialPage) }
    var retryState by remember { mutableStateOf(AuthRetryState()) }

    // A page that never reports back must not leave the screen blank forever.
    LaunchedEffect(page.attempt, page.status) {
        if (page.status != AuthPageStatus.Loading) return@LaunchedEffect
        delay(timeoutMillis)
        page = page.timedOut()
    }

    // A failed page cannot be hammered with Retry.
    LaunchedEffect(page.status) {
        when (page.status) {
            AuthPageStatus.Failed, AuthPageStatus.TimedOut, AuthPageStatus.Locked -> {
                retryState = AuthRetryState()
                    .start(SystemClock.elapsedRealtime(), retryCooldownMillis)
                delay(retryCooldownMillis)
                retryState = retryState.finish()
            }
            else -> retryState = retryState.finish()
        }
    }

    val retryBlocked = retryState.isBlocked(SystemClock.elapsedRealtime())

    // The header is a normal, opaque block above the page; the form can never draw under it.
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.paper)
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .testTag(AUTH_HEADER_TAG),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "APU sign in",
                    style = BoardTitle,
                    color = palette.ink,
                    modifier = Modifier.weight(1f),
                )
                BoardAction(
                    label = "Cancel",
                    onClick = onCancel,
                    variant = BoardActionVariant.Quiet,
                    enabled = !busy,
                )
            }

            if (busy) {
                BoardProgress(description = "Signing you in")
                Text(text = "Signing you in...", style = BoardBody, color = palette.muted)
            }
            when (page.status) {
                AuthPageStatus.Loading -> {
                    BoardProgress(description = "Loading APU sign in")
                    Text(text = "Loading APU sign in...", style = BoardBody, color = palette.muted)
                }
                AuthPageStatus.Ready -> Unit
                AuthPageStatus.Failed, AuthPageStatus.TimedOut, AuthPageStatus.Locked ->
                    AuthPageNotice(
                        message = authPageFailureText(page.status),
                        retryBlocked = retryBlocked,
                        onRetry = { page = page.retry() },
                    )
            }
            error?.let { BoardNotice(message = it, tone = BoardTone.Alert) }
            BoardRule()
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(palette.paper)
                .testTag(AUTH_WEBVIEW_TAG),
        ) {
            // Never leave Chromium's own error page (raw URL, net:: codes) on screen.
            if (page.status == AuthPageStatus.Loading || page.status == AuthPageStatus.Ready) {
                key(page.attempt) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize().testTag(AUTH_PAGE_TAG),
                        factory = { context: Context ->
                            WebView(context).apply {
                                prepareWebView(this)
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.javaScriptCanOpenWindowsAutomatically = false
                                webViewClient = object : WebViewClient() {
                                    override fun onPageStarted(
                                        view: WebView?,
                                        url: String?,
                                        favicon: Bitmap?,
                                    ) {
                                        page = if (shouldBlockAuthUrl(url)) {
                                            view?.stopLoading()
                                            page.failed()
                                        } else {
                                            page.started()
                                        }
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        page = page.finishedFor(url)
                                        if (url != null && !shouldBlockAuthUrl(url)) {
                                            view?.evaluateJavascript(PAGE_TEXT_PROBE) { result ->
                                                if (isTemporarilyLockedPage(result)) {
                                                    page = page.locked()
                                                }
                                            }
                                        }
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?,
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            page = page.failed()
                                        }
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?,
                                    ): Boolean {
                                        // The renderer died; the Retry action rebuilds the WebView.
                                        page = page.failed()
                                        return true
                                    }

                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean {
                                        val target = request?.url?.toString().orEmpty()
                                        if (shouldBlockAuthUrl(target)) {
                                            page = page.afterBlockedNavigation(
                                                request?.isForMainFrame == true,
                                            )
                                            return true
                                        }
                                        return handleAuthRedirect(target, onCode)
                                    }

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): WebResourceResponse? {
                                        val target = request?.url?.toString()
                                        if (!shouldBlockAuthUrl(target)) return null
                                        return WebResourceResponse(
                                            "text/plain",
                                            "utf-8",
                                            ByteArrayInputStream(ByteArray(0)),
                                        )
                                    }
                                }
                                loadUrl(loginUrl)
                            }
                        },
                        update = {},
                        onRelease = { webView -> webView.destroy() },
                    )
                }
            }
        }
    }
}
