package com.bdhackers.aputui.attendance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bdhackers.aputui.BuildConfig
import com.bdhackers.aputui.ui.theme.BoardAction
import com.bdhackers.aputui.ui.theme.BoardActionVariant
import com.bdhackers.aputui.ui.theme.BoardBody
import com.bdhackers.aputui.ui.theme.BoardDisplay
import com.bdhackers.aputui.ui.theme.BoardEmpty
import com.bdhackers.aputui.ui.theme.BoardHeader
import com.bdhackers.aputui.ui.theme.BoardLabel
import com.bdhackers.aputui.ui.theme.BoardNotice
import com.bdhackers.aputui.ui.theme.BoardProgress
import com.bdhackers.aputui.ui.theme.BoardRule
import com.bdhackers.aputui.ui.theme.BoardScreen
import com.bdhackers.aputui.ui.theme.BoardSection
import com.bdhackers.aputui.ui.theme.BoardTone
import com.bdhackers.aputui.ui.theme.BoardTitle
import com.bdhackers.aputui.ui.theme.boardPalette
import androidx.compose.ui.window.Dialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttendanceScreen(
    state: AttendanceUiState,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onOtpChange: (String) -> Unit,
    onSign: () -> Unit,
    onRefresh: () -> Unit,
    onToggleMock: (Boolean) -> Unit,
    onHardRefresh: (() -> Unit)? = null,
) {
    PullToRefreshBox(
        isRefreshing = state.loading,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
    BoardScreen(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding(),
    ) {
        BoardHeader(
            title = "Attendance",
            note = freshnessNote(state),
            onHardRefresh = onHardRefresh,
        )

        if (!state.signedIn) {
            BoardNotice(
                message = state.error ?: "Sign in with your APU account to view attendance.",
            )
            BoardAction(
                label = "Sign in with APU",
                onClick = onSignIn,
                modifier = Modifier.fillMaxWidth(),
                variant = BoardActionVariant.Primary,
            )
            return@BoardScreen
        }

        val palette = boardPalette()
        var dialog by remember { mutableStateOf<SignDialogState?>(null) }
        LaunchedEffect(state.signState) {
            dialog = when (val sign = state.signState) {
                is SignState.Success -> {
                    val details = formatSignDetails(sign.detail, state.summary)
                    SignDialogState(
                        success = true,
                        message = "Your attendance is recorded for this class.",
                        rows = listOfNotNull(
                            details.subject?.let { "Subject" to it },
                            details.date?.let { "Date" to it },
                            details.time?.let { "Time" to it },
                            details.classType?.let { "Class" to it },
                        ),
                    )
                }
                is SignState.Error -> SignDialogState(
                    success = false,
                    message = sign.message.ifBlank { "The code was not accepted. Ask your lecturer for the current one." },
                    rows = emptyList(),
                )
                else -> null
            }
        }
        dialog?.let { result ->
            SignResultDialog(result = result, onDismiss = { dialog = null })
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(text = "Sign attendance", style = BoardLabel, color = palette.muted)
            Text(
                text = "3-digit code from your lecturer.",
                style = BoardBody,
                color = palette.muted,
            )
            OtpFields(otp = state.otp, onOtpChange = onOtpChange, onSign = onSign)

            BoardAction(
                label = if (state.signState is SignState.Submitting) "Signing..." else "Sign attendance",
                onClick = onSign,
                variant = BoardActionVariant.Primary,
                enabled = state.otp.length == OTP_LENGTH && state.otp.all { it.isDigit() } &&
                    state.signState !is SignState.Submitting,
                loading = state.signState is SignState.Submitting,
            )

            if (BuildConfig.DEBUG) {
                BoardAction(
                    label = if (state.mockSign) "Test sign: on" else "Test sign: off",
                    onClick = { onToggleMock(!state.mockSign) },
                    variant = BoardActionVariant.Quiet,
                )
            }
        }

        when (val sign = state.signState) {
            is SignState.Success -> BoardNotice(
                message = "Attendance marked for this class.",
                tone = BoardTone.Signal,
            )
            is SignState.Error -> BoardNotice(
                message = "Sign failed. " + sign.message,
                tone = BoardTone.Alert,
            )
            else -> Unit
        }

        BoardAction(
            label = "Sign out",
            onClick = onSignOut,
            variant = BoardActionVariant.Quiet,
        )

        if (state.loading) {
            BoardProgress(description = "Refreshing attendance")
            Text(
                text = "Refreshing attendance...",
                style = BoardBody,
                color = palette.muted,
            )
        }
        if (state.stale || state.offline || state.error != null) {
            BoardNotice(
                message = when {
                    state.offline && state.summary != null -> "Offline. Showing saved data."
                    state.error != null -> state.error.orEmpty()
                    else -> "Showing saved data. Refresh to update."
                },
                detail = state.error,
                tone = if (state.offline || state.error != null) BoardTone.Alert else BoardTone.Caution,
            )
        }

        state.summary?.let { SummaryContent(it) }
            ?: BoardEmpty(
                message = "No attendance data yet. Refresh to load.",
                actionLabel = "Refresh",
                onAction = onRefresh,
            )
    }
    }
}

@Composable
private fun SummaryContent(summary: AttendanceSummary) {
    val palette = boardPalette()
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text = percentExactLabel(summary.overallPercent), style = BoardDisplay, color = palette.signal)
        Text(text = "Overall attendance", style = BoardLabel, color = palette.muted)
    }
    summary.semesters.forEachIndexed { index, semester ->
        BoardSection(
            index = (index + 1).toString().padStart(2, '0'),
            title = "Semester " + semester.semester,
            trailing = percentExactLabel(semester.percent),
        )
        if (semester.subjects.isEmpty()) {
            BoardEmpty("No subjects in this semester.")
        } else {
            semester.subjects.forEach { subject ->
                SummarySubjectRow(subject)
            }
        }
    }
}

@Composable
private fun SummarySubjectRow(subject: SubjectSummary) {
    val palette = boardPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(text = subject.displayName(), style = BoardBody.copy(fontWeight = FontWeight.SemiBold), color = palette.ink)
        Text(
            text = (subject.totalClasses - subject.absent).toString() + "/" +
                subject.totalClasses.toString() + " classes · " + percentLabel(subject.percent),
            style = BoardBody,
            color = palette.muted,
        )
    }
    BoardRule()
}

@Composable
private fun SignResultDialog(
    result: SignDialogState,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        SignResultBody(result = result, onDismiss = onDismiss)
    }
}

@Composable
internal fun SignResultBody(
    result: SignDialogState,
    onDismiss: () -> Unit,
) {
    val palette = boardPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(palette.paper)
            .padding(20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(if (result.success) palette.signal else palette.alert),
        ) {}
        Text(
            text = if (result.success) "Attendance marked" else "Sign failed",
            style = BoardTitle,
            color = palette.ink,
        )
        Text(text = result.message, style = BoardBody, color = palette.muted)
        result.rows.forEach { (label, value) ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = label, style = BoardLabel, color = palette.muted)
                Text(text = value, style = BoardBody, color = palette.ink)
            }
        }
        BoardRule()
        BoardAction(
            label = "Done",
            onClick = onDismiss,
            variant = BoardActionVariant.Quiet,
        )
    }
}

internal data class SignDialogState(
    val success: Boolean,
    val message: String,
    val rows: List<Pair<String, String>>,
)

@Composable
private fun OtpFields(
    otp: String,
    onOtpChange: (String) -> Unit,
    onSign: () -> Unit,
) {
    val palette = boardPalette()
    val focusRequesters = remember { List(OTP_LENGTH) { FocusRequester() } }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        for (index in 0 until OTP_LENGTH) {
            val digit = otp.getOrNull(index)?.takeIf { it != ' ' }?.toString().orEmpty()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(min = 56.dp)
                    .heightIn(min = 48.dp)
                    .clickable { focusRequesters[index].requestFocus() }
                    .border(1.dp, palette.muted, RoundedCornerShape(4.dp))
                    .semantics { contentDescription = "OTP digit " + (index + 1) },
                contentAlignment = Alignment.Center,
            ) {
                BasicTextField(
                    value = digit,
                    onValueChange = { raw ->
                        val typed = raw.filter { it.isDigit() }.takeLast(1)
                        val next = CharArray(OTP_LENGTH) { slot ->
                            otp.getOrNull(slot)?.takeIf { it != ' ' } ?: ' '
                        }
                        if (typed.isEmpty()) next[index] = ' ' else next[index] = typed.first()
                        onOtpChange(String(next))
                        if (typed.isNotEmpty() && index < OTP_LENGTH - 1) {
                            focusRequesters[index + 1].requestFocus()
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = if (index == OTP_LENGTH - 1) ImeAction.Done else ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(
                        onNext = { focusRequesters.getOrNull(index + 1)?.requestFocus() },
                        onDone = { if (otp.length == OTP_LENGTH && otp.all { it.isDigit() }) onSign() },
                    ),
                    cursorBrush = SolidColor(palette.signal),
                    textStyle = TextStyle(
                        color = palette.ink,
                        fontSize = 22.sp,
                        textAlign = TextAlign.Center,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .focusRequester(focusRequesters[index])
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown &&
                                event.key == Key.Backspace &&
                                digit.isEmpty() &&
                                index > 0
                            ) {
                                val next = CharArray(OTP_LENGTH) { slot ->
                                    otp.getOrNull(slot)?.takeIf { it != ' ' } ?: ' '
                                }
                                next[index - 1] = ' '
                                onOtpChange(String(next))
                                focusRequesters[index - 1].requestFocus()
                                true
                            } else {
                                false
                            }
                        }
                        .padding(horizontal = 10.dp),
                )
            }
        }
    }
}

/** The server sometimes has only a module code; a code is never shown as the subject name. */
internal fun SubjectSummary.displayName(): String =
    subject.takeIf { it.isNotBlank() && !it.equals(module, ignoreCase = true) }
        ?: "Subject name unavailable"

private fun percentLabel(value: Int?): String = percentExactLabel(value?.toDouble())

private fun percentExactLabel(value: Double?): String =
    value?.let { String.format(java.util.Locale.ENGLISH, "%.1f%%", it) } ?: "—"

private fun freshnessNote(state: AttendanceUiState): String = when {
    !state.signedIn -> "Sign-in required"
    state.loading -> "Refreshing..."
    state.stale || state.summary?.fromCache == true -> "Saved data"
    state.summary != null -> "Up to date"
    else -> "No attendance data yet"
}

private const val OTP_LENGTH = 3
