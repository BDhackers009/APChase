package com.bdhackers.aputui

import android.net.Uri
import android.webkit.WebView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.bdhackers.aputui.auth.APU_LOGIN_URL
import com.bdhackers.aputui.auth.AUTH_HEADER_TAG
import com.bdhackers.aputui.auth.AUTH_PAGE_TAG
import com.bdhackers.aputui.auth.AUTH_PAUSED_MESSAGE
import com.bdhackers.aputui.auth.AUTH_RETRY_WAIT_MESSAGE
import com.bdhackers.aputui.auth.AUTH_TIMED_OUT_MESSAGE
import com.bdhackers.aputui.auth.AUTH_WEBVIEW_TAG
import com.bdhackers.aputui.auth.AuthPageNotice
import com.bdhackers.aputui.auth.AuthPageState
import com.bdhackers.aputui.auth.AuthScreen
import com.bdhackers.aputui.auth.authPageFailureText
import com.bdhackers.aputui.auth.AuthPageStatus
import com.bdhackers.aputui.auth.extractAuthCode
import com.bdhackers.aputui.auth.handleAuthRedirect
import com.bdhackers.aputui.auth.isAllowedAuthUrl
import com.bdhackers.aputui.auth.prepareAuthWebView
import com.bdhackers.aputui.auth.shouldBlockAuthUrl
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import com.bdhackers.aputui.ui.theme.boardPalette
import org.robolectric.Shadows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AuthScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun anExchangeFailureShowsPlainStepCopyWithoutCodes() {
        composeRule.setContent {
            ApuCompanionTheme {
                AuthScreen(
                    onCode = {},
                    onCancel = {},
                    error = "APU did not accept the sign-in. Try again.",
                )
            }
        }

        composeRule.onNodeWithText("APU did not accept the sign-in. Try again.").assertIsDisplayed()
        composeRule.onAllNodesWithText("HTTP", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("Exception", substring = true).assertCountEquals(0)
    }

    @Test
    fun thePageFailureNoticeOffersRetry() {
        var retries = 0
        composeRule.setContent {
            ApuCompanionTheme {
                AuthPageNotice(
                    message = authPageFailureText(AuthPageStatus.TimedOut),
                    onRetry = { retries += 1 },
                )
            }
        }

        composeRule.onNodeWithText(AUTH_TIMED_OUT_MESSAGE).assertIsDisplayed()
        composeRule.onNodeWithText("Retry").performClick()

        assertEquals(1, retries)
    }

    @Test
    fun aPageThatNeverLoadsShowsAPlainTimeoutWithRetry() {
        composeRule.setContent {
            ApuCompanionTheme {
                AuthScreen(
                    onCode = {},
                    onCancel = {},
                    timeoutMillis = 50L,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(AUTH_TIMED_OUT_MESSAGE)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithText("Retry").assertIsDisplayed()
    }

    @Test
    fun thirdPartyCookiesArePreparedBeforeThePageLoads() {
        val prepared = mutableListOf<WebView>()
        composeRule.setContent {
            ApuCompanionTheme {
                AuthScreen(
                    onCode = {},
                    onCancel = {},
                    prepareWebView = { webView ->
                        prepared += webView
                        assertNull(Shadows.shadowOf(webView).lastLoadedUrl)
                    },
                )
            }
        }

        assertEquals(1, prepared.size)
    }

    @Test
    fun preparingAWebViewEnablesThirdPartyCookiesWithoutThrowing() {
        val webView = WebView(ApplicationProvider.getApplicationContext())

        prepareAuthWebView(webView)
    }

    @Test
    fun theHeaderAndCancelSitAboveTheWebView() {
        composeRule.setContent {
            ApuCompanionTheme {
                AuthScreen(onCode = {}, onCancel = {}, timeoutMillis = 600_000L)
            }
        }

        val header = composeRule.onNodeWithTag(AUTH_HEADER_TAG).getUnclippedBoundsInRoot()
        val web = composeRule.onNodeWithTag(AUTH_WEBVIEW_TAG).getUnclippedBoundsInRoot()
        val cancel = composeRule.onNodeWithText("Cancel").getUnclippedBoundsInRoot()

        assertTrue(header.bottom.value <= web.top.value + 1f)
        assertTrue(cancel.bottom.value <= web.top.value + 1f)
        assertTrue((web.bottom - web.top).value > 0f)
    }

    @Test
    fun theHeaderHasAnOpaquePaperBackground() {
        var paper: Color? = null
        composeRule.setContent {
            ApuCompanionTheme {
                paper = boardPalette().paper
                AuthScreen(onCode = {}, onCancel = {}, timeoutMillis = 600_000L)
            }
        }

        val image = composeRule.onNodeWithTag(AUTH_HEADER_TAG).captureToImage()
        val pixel = image.toPixelMap()[2, 2]

        assertEquals(requireNotNull(paper).toArgb(), pixel.toArgb())
    }

    @Test
    fun retryWaitsAMomentAfterATimedOutPage() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ApuCompanionTheme {
                AuthScreen(
                    onCode = {},
                    onCancel = {},
                    timeoutMillis = 50L,
                    retryCooldownMillis = 300L,
                )
            }
        }

        composeRule.mainClock.advanceTimeBy(100)
        composeRule.waitForIdle()

        composeRule.onNodeWithText(AUTH_RETRY_WAIT_MESSAGE).assertIsDisplayed()
        composeRule.onNodeWithText("Retry").assertIsNotEnabled()

        composeRule.mainClock.advanceTimeBy(400)
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText(AUTH_RETRY_WAIT_MESSAGE).assertCountEquals(0)
        composeRule.onNodeWithText("Retry").assertIsEnabled()
    }

    @Test
    fun theFailedStateHidesTheChromiumPageAndShowsOnlyOurCopy() {
        composeRule.setContent {
            ApuCompanionTheme {
                AuthScreen(
                    onCode = {},
                    onCancel = {},
                    initialPage = AuthPageState(status = AuthPageStatus.Failed),
                )
            }
        }

        composeRule.onAllNodesWithTag(AUTH_PAGE_TAG).assertCountEquals(0)
        composeRule.onNodeWithText("Could not load the sign-in page. Check your connection and try again.")
            .assertIsDisplayed()
        listOf(
            APU_LOGIN_URL,
            "net::",
            "ERR_",
            "Webpage not available",
            "could not be loaded",
        ).forEach { raw ->
            composeRule.onAllNodesWithText(raw, substring = true).assertCountEquals(0)
        }
    }

    @Test
    fun retryAfterAFailureBringsThePageBack() {
        composeRule.setContent {
            ApuCompanionTheme {
                AuthScreen(
                    onCode = {},
                    onCancel = {},
                    initialPage = AuthPageState(status = AuthPageStatus.Failed),
                    retryCooldownMillis = 0L,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Retry").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Retry").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag(AUTH_PAGE_TAG).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText(
            "Could not load the sign-in page. Check your connection and try again.",
        ).assertCountEquals(0)
    }

    @Test
    fun redirectWithoutCodeDoesNotExchange() {
        var codes = 0
        val handled = handleAuthRedirect("https://apspace.apu.edu.my/?state=abc") { codes += 1 }

        assertFalse(handled)
        assertEquals(0, codes)
        assertNull(extractAuthCode("https://apspace.apu.edu.my/"))
    }

    @Test
    fun redirectWithCodeIsDecodedOnce() {
        var received: String? = null
        val handled = handleAuthRedirect("https://apspace.apu.edu.my/?code=code%20one") {
            received = it
        }

        assertTrue(handled)
        assertEquals("code one", received)
    }

    @Test
    fun loginUrlTargetsApuSsoWithObservedRedirect() {
        val uri = Uri.parse(APU_LOGIN_URL)
        assertEquals("auth.apu.edu.my", uri.host)
        assertEquals("https", uri.scheme)
        assertEquals("apspace.apu.edu.my", uri.getQueryParameter("redirect_url")?.let { Uri.parse(it).host })
        assertEquals("apspace", uri.getQueryParameter("app_name"))
    }

    @Test
    fun onlyHttpsApuHostsMayLoadInTheSignInWebView() {
        assertTrue(isAllowedAuthUrl("https://auth.apu.edu.my/login?endpoint=/attendance"))
        assertTrue(isAllowedAuthUrl("https://apspace.apu.edu.my/?code=one"))
        assertFalse(isAllowedAuthUrl("http://auth.apu.edu.my/login"))
        assertFalse(isAllowedAuthUrl("https://evil.example/?code=stolen"))
        assertFalse(isAllowedAuthUrl("https://evil-apu.edu.my/"))
        assertFalse(isAllowedAuthUrl(""))
    }

    @Test
    fun blockedUrlsAreRejectedForPagesAndSubresources() {
        assertTrue(shouldBlockAuthUrl("https://evil.example/app.js"))
        assertTrue(shouldBlockAuthUrl("http://auth.apu.edu.my/login"))
        assertTrue(shouldBlockAuthUrl(""))
        assertFalse(shouldBlockAuthUrl("https://auth.apu.edu.my/login"))
        assertFalse(shouldBlockAuthUrl("https://apspace.apu.edu.my/?code=one"))
        assertFalse(shouldBlockAuthUrl(null))
    }

    @Test
    fun theAllowlistCoversApuAndTheMicrosoftSignInHosts() {
        listOf(
            "https://auth.apu.edu.my/login?endpoint=/attendance",
            "https://apspace.apu.edu.my/?code=one",
            "https://login.microsoftonline.com/common/oauth2/v2.0/authorize",
            "https://sub.login.microsoftonline.com/common",
            "https://login.live.com/oauth20_authorize.srf",
            "https://aadcdn.msftauth.net/shared/1.0/content/css/login.css",
            "https://acctcdn.msftauth.net/shared/1.0/content/css/login.css",
            "https://secure.aadcdn.microsoftonline-p.com/ester/1.0/content/css/login.css",
        ).forEach { assertTrue(it, isAllowedAuthUrl(it)) }

        listOf(
            "https://evil.example/",
            "https://login.microsoftonline.com.evil.example/",
            "https://evil-apu.edu.my/",
            "https://notmicrosoftonline.com/",
            "http://login.microsoftonline.com/",
            "http://aadcdn.msftauth.net/login.css",
        ).forEach { assertFalse(it, isAllowedAuthUrl(it)) }
    }

    @Test
    fun subresourcesFromTheSignInHostsAreNotBlocked() {
        assertFalse(shouldBlockAuthUrl("https://aadcdn.msftauth.net/shared/login.js"))
        assertFalse(shouldBlockAuthUrl("https://login.microsoftonline.com/common/x"))
        assertTrue(shouldBlockAuthUrl("https://cdn.example/login.js"))
    }

    @Test
    fun codeFromAnUnrelatedHostIsNotAccepted() {
        assertNull(extractAuthCode("https://evil.example/?code=stolen"))
        assertNull(extractAuthCode("http://apspace.apu.edu.my/?code=stolen"))
    }
}
