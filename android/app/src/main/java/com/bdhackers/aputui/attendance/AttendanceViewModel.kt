package com.bdhackers.aputui.attendance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.viewModelScope
import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.SessionExpiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class SignState {
    object Idle : SignState()
    object Submitting : SignState()
    data class Success(val detail: SignResult? = null) : SignState()
    data class Error(val message: String) : SignState()
}

data class AttendanceUiState(
    val signedIn: Boolean = false,
    val summary: AttendanceSummary? = null,
    val loading: Boolean = false,
    val stale: Boolean = false,
    val offline: Boolean = false,
    val error: String? = null,
    val otp: String = "",
    val signState: SignState = SignState.Idle,
    val mockSign: Boolean = false,
)

class AttendanceViewModel(
    private val source: AttendanceSource,
    private val signer: AttendanceSigner,
    private val session: AuthSession,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _state = MutableStateFlow(AttendanceUiState())
    val state: StateFlow<AttendanceUiState> = _state.asStateFlow()
    private var loadJob: Job? = null
    private var signJob: Job? = null
    private val mockSigner = AttendanceSigner {
        delay(MOCK_SIGN_DELAY_MS)
        Result.success(SignResult())
    }

    init {
        load()
    }

    fun refresh() {
        if (loadJob?.isActive == true) return
        load()
    }

    fun hardRefresh() = refresh()

    fun onOtpChange(value: String) {
        val slots = CharArray(OTP_LENGTH) { index ->
            value.getOrNull(index)?.takeIf { it.isDigit() } ?: ' '
        }
        _state.update { it.copy(otp = String(slots), signState = SignState.Idle) }
    }

    fun signOut() {
        session.clear()
        signJob?.cancel()
        loadJob?.cancel()
        source.invalidateSummary()
        _state.value = AttendanceUiState()
    }

    fun setMockSign(enabled: Boolean) {
        _state.update { it.copy(mockSign = enabled, signState = SignState.Idle, error = null) }
    }

    fun sign(otp: String) {
        if (!isValidOtp(otp)) {
            _state.update { it.copy(signState = SignState.Error("Enter a 3-digit OTP.")) }
            return
        }
        if (!session.isSignedIn) {
            _state.update { it.copy(signedIn = false, signState = SignState.Error("Sign in to sign attendance.")) }
            return
        }
        if (signJob?.isActive == true) return
        signJob = viewModelScope.launch {
            _state.update { it.copy(signState = SignState.Submitting) }
            val result = try {
                withContext(workDispatcher) {
                    if (_state.value.mockSign) mockSigner.sign(otp) else signer.sign(otp)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            val failure = result.exceptionOrNull()
            if (failure is SessionExpiredException) {
                expireSession(SignState.Error(SESSION_EXPIRED_MESSAGE))
                return@launch
            }
            val succeeded = result.isSuccess
            _state.update { current ->
                current.copy(
                    signState = result.fold(
                        onSuccess = { SignState.Success(it) },
                        onFailure = { SignState.Error(signErrorMessage(it.message)) },
                    ),
                )
            }
            // The dialog is already showing; the summary refresh happens behind it.
            if (succeeded) refreshAfterSign()
        }
    }

    private fun refreshAfterSign() {
        loadJob?.cancel()
        source.invalidateSummary()
        load()
    }

    private fun expireSession(signState: SignState = SignState.Idle) {
        session.clear()
        source.invalidateSummary()
        _state.update {
            it.copy(
                signedIn = false,
                summary = null,
                loading = false,
                stale = false,
                offline = false,
                error = SESSION_EXPIRED_MESSAGE,
                signState = signState,
            )
        }
    }

    private fun load() {
        loadJob = viewModelScope.launch {
            if (!session.isSignedIn) {
                _state.update {
                    it.copy(signedIn = false, loading = false, summary = null, stale = false, offline = false, error = null)
                }
                return@launch
            }
            _state.update { it.copy(signedIn = true, loading = true, error = null, offline = false) }

            val cached = try {
                withContext(workDispatcher) { source.cachedSummary() }
            } catch (_: Exception) {
                null
            }
            if (cached != null) {
                _state.update { it.copy(summary = cached, stale = false) }
            }

            try {
                val fresh = withContext(workDispatcher) { source.refreshSummary() }
                _state.update {
                    it.copy(summary = fresh, loading = false, stale = false, offline = false, error = null)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (expired: SessionExpiredException) {
                expireSession()
                return@launch
            } catch (_: Exception) {
                _state.update { current ->
                    val hasData = current.summary != null
                    current.copy(
                        loading = false,
                        stale = hasData,
                        offline = true,
                        error = if (hasData) {
                            "Couldn't refresh. Showing saved data."
                        } else {
                            "Couldn't load attendance. Check your connection and try again."
                        },
                    )
                }
            }
        }
    }

    companion object {
        private const val OTP_LENGTH = 3
        private const val MOCK_SIGN_DELAY_MS = 700L
        private const val SESSION_EXPIRED_MESSAGE = "Your session expired. Sign in again."

        private fun isValidOtp(otp: String): Boolean =
            otp.length == OTP_LENGTH && otp.all { it.isDigit() }

        fun factory(
            source: AttendanceSource,
            signer: AttendanceSigner,
            session: AuthSession,
            workDispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { AttendanceViewModel(source, signer, session, workDispatcher) }
        }
    }
}
