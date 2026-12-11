package com.bdhackers.aputui

import com.bdhackers.aputui.attendance.AttendanceRecord
import com.bdhackers.aputui.attendance.AttendanceSigner
import com.bdhackers.aputui.attendance.AttendanceSource
import com.bdhackers.aputui.attendance.AttendanceSummary
import com.bdhackers.aputui.attendance.SemesterSummary
import com.bdhackers.aputui.attendance.SubjectSummary
import com.bdhackers.aputui.attendance.lowestAttendanceStrip
import com.bdhackers.aputui.attendance.AttendanceViewModel
import com.bdhackers.aputui.attendance.SignState
import com.bdhackers.aputui.attendance.buildSummary
import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.SessionExpiredException
import com.bdhackers.aputui.auth.SessionStore
import com.bdhackers.aputui.auth.StoredSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AttendanceViewModelTest {
    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun cachedSummaryIsShownBeforeTheRefreshFinishes() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        val source = FakeSource(cached = cachedSummary, gate = gate)
        val viewModel = AttendanceViewModel(source, successSigner, signedInSession(), StandardTestDispatcher(testScheduler))

        runCurrent()

        val cached = viewModel.state.value
        assertEquals(cachedSummary, cached.summary)
        assertTrue(cached.summary!!.fromCache)
        assertTrue(cached.loading)
        assertTrue(cached.signedIn)
        assertFalse(cached.stale)
        assertNull(cached.error)
        assertEquals(1, source.refreshCalls)

        gate.complete(Unit)
        advanceUntilIdle()

        val fresh = viewModel.state.value
        assertEquals(freshSummary, fresh.summary)
        assertFalse(fresh.loading)
        assertFalse(fresh.summary!!.fromCache)
    }

    @Test
    fun failedRefreshKeepsTheCacheAndMarksItStale() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val source = FakeSource(cached = cachedSummary, fail = true)
        val viewModel = AttendanceViewModel(source, successSigner, signedInSession(), StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(cachedSummary, state.summary)
        assertTrue(state.stale)
        assertTrue(state.offline)
        assertFalse(state.loading)
        assertEquals("Couldn't refresh. Showing saved data.", state.error)
    }

    @Test
    fun failedRefreshWithCachedBelowHundredDataKeepsStripInputVisible() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val source = FakeSource(cached = belowHundredCachedSummary, fail = true)
        val viewModel = AttendanceViewModel(
            source,
            successSigner,
            signedInSession(),
            StandardTestDispatcher(testScheduler),
        )

        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.signedIn)
        assertEquals(belowHundredCachedSummary, state.summary)
        assertTrue(state.stale)
        assertTrue(state.offline)
        val strip = lowestAttendanceStrip(state.summary)
        assertEquals("2.0", strip?.semester)
        assertEquals("TEST301", strip?.module)
        assertEquals(3, strip?.attended)
        assertEquals(75.0, strip?.exactPercent ?: -1.0, 0.0)
    }

    @Test
    fun failedRefreshWithoutAnyCacheLeavesStripInputNull() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val source = FakeSource(cached = null, fail = true)
        val viewModel = AttendanceViewModel(
            source,
            successSigner,
            signedInSession(),
            StandardTestDispatcher(testScheduler),
        )

        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.signedIn)
        assertNull(state.summary)
        assertFalse(state.stale)
        assertTrue(state.offline)
        assertFalse(state.loading)
        assertNull(lowestAttendanceStrip(state.summary))
    }

    @Test
    fun zeroTotalClassesGivesNullPercentNotNaN() {
        val summary = buildSummary(
            listOf(
                AttendanceRecord("1", "CODE0", "Zero class subject", 0, 0),
                AttendanceRecord("2", "CODE1", "Another zero", 0, 0),
            ),
        )

        assertNull(summary.overallPercent)
        summary.semesters.forEach { semester ->
            assertNull(semester.percent)
            semester.subjects.forEach { subject -> assertNull(subject.percent) }
        }
    }

    @Test
    fun signSucceedsWhileTheSummaryRefreshFails() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val source = FakeSource(cached = cachedSummary, fail = true)
        var signedOtp: String? = null
        val signer = AttendanceSigner { otp ->
            signedOtp = otp
            Result.success(com.bdhackers.aputui.attendance.SignResult())
        }
        val viewModel = AttendanceViewModel(source, signer, signedInSession(), StandardTestDispatcher(testScheduler))

        advanceUntilIdle()
        assertTrue(viewModel.state.value.stale)
        assertTrue(viewModel.state.value.offline)

        viewModel.sign("123")
        advanceUntilIdle()

        assertEquals("123", signedOtp)
        assertTrue(viewModel.state.value.signState is SignState.Success)
        assertTrue(viewModel.state.value.stale)
    }

    @Test
    fun signRejectsAnEmptyOrNonThreeDigitOtp() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        var signCalls = 0
        val signer = AttendanceSigner {
            signCalls += 1
            Result.success(com.bdhackers.aputui.attendance.SignResult())
        }
        val viewModel = AttendanceViewModel(successSource, signer, signedInSession(), StandardTestDispatcher(testScheduler))

        viewModel.sign("")
        assertEquals(SignState.Error("Enter a 3-digit OTP."), viewModel.state.value.signState)
        viewModel.sign("12")
        assertEquals(SignState.Error("Enter a 3-digit OTP."), viewModel.state.value.signState)
        viewModel.sign("1234")
        assertEquals(SignState.Error("Enter a 3-digit OTP."), viewModel.state.value.signState)
        viewModel.sign("12a")
        assertEquals(SignState.Error("Enter a 3-digit OTP."), viewModel.state.value.signState)
        assertEquals(0, signCalls)
    }

    @Test
    fun otpSlotsKeepTheirPositionsWhenFilledOutOfOrder() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = AttendanceViewModel(successSource, successSigner, signedInSession(), StandardTestDispatcher(testScheduler))

        viewModel.onOtpChange("  7")
        assertEquals("  7", viewModel.state.value.otp)
        viewModel.onOtpChange("1 7")
        assertEquals("1 7", viewModel.state.value.otp)
        viewModel.onOtpChange("1")
        assertEquals("1  ", viewModel.state.value.otp)
        assertEquals(SignState.Idle, viewModel.state.value.signState)
    }

    @Test
    fun mockSignSucceedsWithoutCallingTheRealSigner() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        var realSignCalls = 0
        val signer = AttendanceSigner {
            realSignCalls += 1
            Result.failure(IllegalStateException("network"))
        }
        val viewModel = AttendanceViewModel(successSource, signer, signedInSession(), StandardTestDispatcher(testScheduler))

        viewModel.setMockSign(true)
        viewModel.sign("123")
        advanceUntilIdle()

        assertTrue(viewModel.state.value.signState is SignState.Success)
        assertEquals(0, realSignCalls)
    }

    @Test
    fun successfulSignInvalidatesAndRefreshesTheSummary() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val source = FakeSource(cached = null)
        val viewModel = AttendanceViewModel(
            source,
            successSigner,
            signedInSession(),
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()
        assertEquals(1, source.refreshCalls)

        viewModel.sign("123")
        advanceUntilIdle()

        assertEquals(1, source.invalidateCalls)
        assertEquals(2, source.refreshCalls)
        assertTrue(viewModel.state.value.signState is SignState.Success)
        assertEquals(freshSummary, viewModel.state.value.summary)
    }

    @Test
    fun failedSignDoesNotTouchTheSummary() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val source = FakeSource(cached = cachedSummary)
        val signer = AttendanceSigner { Result.failure(IllegalStateException("network")) }
        val viewModel = AttendanceViewModel(
            source,
            signer,
            signedInSession(),
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()

        viewModel.sign("123")
        advanceUntilIdle()

        assertEquals(0, source.invalidateCalls)
        assertEquals(1, source.refreshCalls)
        assertTrue(viewModel.state.value.signState is SignState.Error)
        assertEquals(freshSummary, viewModel.state.value.summary)
    }

    @Test
    fun signFeedbackPublishesBeforeTheAutomaticRefreshFinishes() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        val source = FakeSource(cached = null, gate = gate, gateFromRefreshCall = 2)
        val viewModel = AttendanceViewModel(
            source,
            successSigner,
            signedInSession(),
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()
        assertEquals(1, source.refreshCalls)

        viewModel.sign("123")
        runCurrent()

        assertTrue(viewModel.state.value.signState is SignState.Success)
        assertEquals(2, source.refreshCalls)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(freshSummary, viewModel.state.value.summary)
    }

    @Test
    fun signOutForgetsThePreviousStudentsSummary() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val source = FakeSource(cached = cachedSummary)
        val session = AuthSession().apply {
            signIn("token-test", "user-test")
            setApiKey("key-test")
        }
        val viewModel = AttendanceViewModel(
            source,
            successSigner,
            session,
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()
        assertTrue(viewModel.state.value.signedIn)

        viewModel.signOut()

        assertFalse(session.isSignedIn)
        assertNull(session.apiKey)
        assertFalse(viewModel.state.value.signedIn)
        assertNull(viewModel.state.value.summary)
        assertEquals(1, source.invalidateCalls)
    }

    @Test
    fun signOutDuringAnInFlightRefreshLeavesNoSummaryBehind() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        val source = FakeSource(cached = null, gate = gate, uncancellable = true)
        val viewModel = AttendanceViewModel(
            source,
            successSigner,
            signedInSession(),
            StandardTestDispatcher(testScheduler),
        )
        runCurrent()
        assertEquals(1, source.refreshCalls)

        viewModel.signOut()
        gate.complete(Unit)
        advanceUntilIdle()

        assertNull(viewModel.state.value.summary)
        assertFalse(viewModel.state.value.signedIn)
    }

    @Test
    fun hardRefreshInvalidatesTheCacheThenReloads() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        val source = FakeSource(cached = cachedSummary, gate = gate, gateFromRefreshCall = 2)
        val viewModel = AttendanceViewModel(
            source,
            successSigner,
            signedInSession(),
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()
        assertEquals(1, source.refreshCalls)
        assertEquals(freshSummary, viewModel.state.value.summary)

        viewModel.hardRefresh()
        runCurrent()

        assertEquals(1, source.invalidateCalls)
        assertEquals(2, source.refreshCalls)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(freshSummary, viewModel.state.value.summary)
    }

    @Test
    fun recordExistErrorBecomesGuidance() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val signer = AttendanceSigner {
            Result.failure(IllegalStateException("GraphQL error: Record exist"))
        }
        val viewModel = AttendanceViewModel(
            successSource,
            signer,
            signedInSession(),
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()

        viewModel.sign("123")
        advanceUntilIdle()

        assertEquals(
            SignState.Error("Attendance was already marked for this class."),
            viewModel.state.value.signState,
        )
    }

    @Test
    fun sessionExpiryOnRefreshSignsOutAndAsksForSignIn() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val source = FakeSource(cached = null, failWith = SessionExpiredException())
        val session = signedInSession()
        val viewModel = AttendanceViewModel(
            source,
            successSigner,
            session,
            StandardTestDispatcher(testScheduler),
        )

        advanceUntilIdle()

        assertFalse(viewModel.state.value.signedIn)
        assertFalse(session.isSignedIn)
        assertNull(viewModel.state.value.summary)
        assertEquals("Your session expired. Sign in again.", viewModel.state.value.error)
        assertFalse(viewModel.state.value.offline)
        assertEquals(1, source.invalidateCalls)
    }

    @Test
    fun sessionExpiryOnSignSignsOutAndAsksForSignIn() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val signer = AttendanceSigner { Result.failure(SessionExpiredException()) }
        val session = signedInSession()
        val viewModel = AttendanceViewModel(
            successSource,
            signer,
            session,
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()

        viewModel.sign("123")
        advanceUntilIdle()

        assertFalse(session.isSignedIn)
        assertFalse(viewModel.state.value.signedIn)
        assertNull(viewModel.state.value.summary)
        assertEquals(
            SignState.Error("Your session expired. Sign in again."),
            viewModel.state.value.signState,
        )
    }

    @Test
    fun sessionExpiryOnRefreshPreservesTheWebSession() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        var webClears = 0
        val session = AuthSession(onClear = { webClears += 1 }).apply {
            signIn("token-test", "user-test")
            setApiKey("key-test")
        }
        val source = FakeSource(cached = null, failWith = SessionExpiredException())
        val viewModel = AttendanceViewModel(
            source,
            successSigner,
            session,
            StandardTestDispatcher(testScheduler),
        )

        advanceUntilIdle()

        assertEquals(0, webClears)
        assertFalse(session.isSignedIn)
        assertNull(session.token)
        assertNull(session.apiKey)
        assertNull(session.userId)
        assertFalse(viewModel.state.value.signedIn)
        assertNull(viewModel.state.value.summary)
    }

    @Test
    fun sessionExpiryOnSignPreservesTheWebSession() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        var webClears = 0
        val session = AuthSession(onClear = { webClears += 1 }).apply {
            signIn("token-test", "user-test")
            setApiKey("key-test")
        }
        val signer = AttendanceSigner { Result.failure(SessionExpiredException()) }
        val viewModel = AttendanceViewModel(
            successSource,
            signer,
            session,
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()

        viewModel.sign("123")
        advanceUntilIdle()

        assertEquals(0, webClears)
        assertFalse(session.isSignedIn)
        assertNull(session.token)
        assertNull(session.apiKey)
        assertFalse(viewModel.state.value.signedIn)
        assertNull(viewModel.state.value.summary)
    }

    @Test
    fun signOutClearsTheWebSession() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        var webClears = 0
        val session = AuthSession(onClear = { webClears += 1 }).apply {
            signIn("token-test", "user-test")
            setApiKey("key-test")
        }
        val viewModel = AttendanceViewModel(
            successSource,
            successSigner,
            session,
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()
        assertTrue(viewModel.state.value.signedIn)

        viewModel.signOut()

        assertEquals(1, webClears)
        assertFalse(session.isSignedIn)
        assertNull(session.token)
        assertNull(session.apiKey)
        assertFalse(viewModel.state.value.signedIn)
        assertNull(viewModel.state.value.summary)
    }

    @Test
    fun clearExpiredSessionPreservesTheWebSession() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        var webClears = 0
        val session = AuthSession(onClear = { webClears += 1 }).apply {
            signIn("token-test", "user-test")
            setApiKey("key-test")
        }
        val source = FakeSource(cached = cachedSummary)
        val viewModel = AttendanceViewModel(
            source,
            successSigner,
            session,
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()
        assertTrue(viewModel.state.value.signedIn)
        assertEquals(freshSummary, viewModel.state.value.summary)

        viewModel.clearExpiredSession()

        assertEquals(0, webClears)
        assertFalse(session.isSignedIn)
        assertNull(session.token)
        assertNull(session.apiKey)
        assertNull(session.userId)
        assertFalse(viewModel.state.value.signedIn)
        assertNull(viewModel.state.value.summary)
        // Auth-exchange failure leaves no stale expiry wording on Attendance;
        // the Auth screen's own step message is the feedback there.
        assertNull(viewModel.state.value.error)
        assertEquals(1, source.invalidateCalls)
    }

    @Test
    fun restoredSessionShowsAttendanceWithoutSigningIn() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val session = AuthSession(
            StubSessionStore(StoredSession("token-test", "key-test", "user-test")),
        )
        val source = FakeSource(cached = null)
        val viewModel = AttendanceViewModel(
            source,
            successSigner,
            session,
            StandardTestDispatcher(testScheduler),
        )

        advanceUntilIdle()

        assertTrue(viewModel.state.value.signedIn)
        assertEquals(1, source.refreshCalls)
        assertEquals(freshSummary, viewModel.state.value.summary)
    }

    @Test
    fun signedOutStateSkipsRepositoryAndReportsSignBlocked() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val source = FakeSource(cached = cachedSummary)
        var signCalls = 0
        val signer = AttendanceSigner {
            signCalls += 1
            Result.success(com.bdhackers.aputui.attendance.SignResult())
        }
        val viewModel = AttendanceViewModel(source, signer, AuthSession(), StandardTestDispatcher(testScheduler))

        advanceUntilIdle()
        assertFalse(viewModel.state.value.signedIn)
        assertNull(viewModel.state.value.summary)
        assertEquals(0, source.refreshCalls)

        viewModel.sign("123")
        assertEquals(0, signCalls)
        assertEquals(SignState.Error("Sign in to sign attendance."), viewModel.state.value.signState)
    }
}

private fun signedInSession(): AuthSession = AuthSession().apply { signIn("token-test", "user-test") }

private val successSigner = AttendanceSigner { Result.success(com.bdhackers.aputui.attendance.SignResult()) }

private val belowHundredCachedSummary = AttendanceSummary(
    semesters = listOf(
        SemesterSummary(
            semester = "2.0",
            subjects = listOf(
                SubjectSummary(
                    module = "TEST301",
                    subject = "Synthetic attendance subject",
                    totalClasses = 4,
                    absent = 1,
                    percent = 75,
                ),
                SubjectSummary(
                    module = "TEST302",
                    subject = "Synthetic perfect subject",
                    totalClasses = 4,
                    absent = 0,
                    percent = 100,
                ),
            ),
            percent = 87.5,
        ),
    ),
    overallPercent = 87.5,
    fromCache = true,
)

private val cachedSummary = AttendanceSummary(
    semesters = listOf(com.bdhackers.aputui.attendance.SemesterSummary("1", emptyList(), 80.0)),
    overallPercent = 80.0,
    fromCache = true,
)

private val freshSummary = AttendanceSummary(
    semesters = listOf(com.bdhackers.aputui.attendance.SemesterSummary("1", emptyList(), 90.0)),
    overallPercent = 90.0,
)

private val successSource = object : AttendanceSource {
    override fun cachedSummary(): AttendanceSummary? = null
    override suspend fun refreshSummary(): AttendanceSummary = freshSummary
}

private class StubSessionStore(var saved: StoredSession? = null) : SessionStore {
    override fun load(): StoredSession? = saved
    override fun save(session: StoredSession) {
        saved = session
    }
    override fun clear() {
        saved = null
    }
}

private class FakeSource(
    private var cached: AttendanceSummary?,
    private val fresh: AttendanceSummary = freshSummary,
    private val gate: CompletableDeferred<Unit>? = null,
    private val gateFromRefreshCall: Int = 1,
    private val fail: Boolean = false,
    private val failWith: Exception? = null,
    private val uncancellable: Boolean = false,
) : AttendanceSource {
    var refreshCalls = 0
        private set
    var invalidateCalls = 0
        private set

    override fun cachedSummary(): AttendanceSummary? = cached

    override fun invalidateSummary() {
        invalidateCalls += 1
        cached = null
    }

    override suspend fun refreshSummary(): AttendanceSummary {
        refreshCalls += 1
        failWith?.let { throw it }
        if (fail) throw IllegalStateException("network")
        if (refreshCalls >= gateFromRefreshCall) {
            if (uncancellable) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { gate?.await() }
            } else {
                gate?.await()
            }
        }
        return fresh
    }
}
