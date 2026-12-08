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
