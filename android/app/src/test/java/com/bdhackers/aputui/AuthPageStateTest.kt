package com.bdhackers.aputui

import com.bdhackers.aputui.auth.AUTH_TIMED_OUT_MESSAGE
import com.bdhackers.aputui.auth.AuthPageState
import com.bdhackers.aputui.auth.AuthPageStatus
import com.bdhackers.aputui.auth.AuthStep
import com.bdhackers.aputui.auth.authPageFailureText
import com.bdhackers.aputui.auth.describeAuthFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AuthPageStateTest {
    @Test
    fun aPageThatStaysLoadingTimesOut() {
        val state = AuthPageState().timedOut()

        assertEquals(AuthPageStatus.TimedOut, state.status)
    }

    @Test
    fun aLoadedPageDoesNotTimeOut() {
        val state = AuthPageState().finished().timedOut()

        assertEquals(AuthPageStatus.Ready, state.status)
    }

    @Test
    fun aLatePageRecoversAfterTheTimeoutWasShown() {
        val state = AuthPageState().timedOut().finished()

        assertEquals(AuthPageStatus.Ready, state.status)
    }

    @Test
    fun aFailureIsNotErasedByATimeoutCheck() {
        val state = AuthPageState().failed().timedOut()

        assertEquals(AuthPageStatus.Failed, state.status)
    }

    @Test
    fun aPageOnAForeignHostNeverBecomesReady() {
        assertEquals(
            AuthPageStatus.Loading,
            AuthPageState().finishedFor("https://evil.example/").status,
        )
        assertEquals(
            AuthPageStatus.Loading,
            AuthPageState().finishedFor(null).status,
        )
        assertEquals(
            AuthPageStatus.Ready,
            AuthPageState().finishedFor("https://login.microsoftonline.com/common").status,
        )
        assertEquals(
            AuthPageStatus.Ready,
            AuthPageState().finishedFor("https://auth.apu.edu.my/login").status,
        )
    }

    @Test
    fun aBlockedMainFrameNavigationShowsAFailure() {
        assertEquals(
            AuthPageStatus.Failed,
            AuthPageState().afterBlockedNavigation(isForMainFrame = true).status,
        )
        assertEquals(
            AuthPageStatus.Loading,
            AuthPageState().afterBlockedNavigation(isForMainFrame = false).status,
        )
    }

    @Test
    fun aStaleFinishDoesNotClearAFailure() {
        assertEquals(AuthPageStatus.Failed, AuthPageState().failed().finished().status)
        assertEquals(
            AuthPageStatus.Failed,
            AuthPageState().failed().finishedFor("https://auth.apu.edu.my/").status,
        )
    }

    @Test
    fun retryStartsAFreshAttemptInTheLoadingState() {
        val retried = AuthPageState().timedOut().retry()

        assertEquals(AuthPageStatus.Loading, retried.status)
        assertEquals(1, retried.attempt)
    }

    @Test
    fun failureCopyIsPlainAndNamesNoCodes() {
        assertEquals(AUTH_TIMED_OUT_MESSAGE, authPageFailureText(AuthPageStatus.TimedOut))
        assertEquals(
            describeAuthFailure(AuthStep.PageLoad),
            authPageFailureText(AuthPageStatus.Failed),
        )

        listOf(AuthPageStatus.TimedOut, AuthPageStatus.Failed).forEach { status ->
            val text = authPageFailureText(status)
            assertFalse(text, text.contains("HTTP"))
            assertFalse(text, text.contains("ERR_"))
            assertFalse(text, text.contains("Exception"))
        }
    }
}
