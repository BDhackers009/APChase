package com.bdhackers.aputui.exams

import androidx.compose.runtime.Composable
import com.bdhackers.aputui.ui.theme.BoardNotice
import com.bdhackers.aputui.ui.theme.BoardRow
import com.bdhackers.aputui.ui.theme.BoardSection
import com.bdhackers.aputui.ui.theme.BoardTone

const val EXAM_DAY_TITLE = "Exam day"
const val EXAM_ARRIVE = "Arrive before the published start time"
const val EXAM_ARRIVE_DETAIL = "Late entry is not allowed."
const val EXAM_BRING_LABEL = "Bring"
const val EXAM_LAPTOP = "Laptop and charging cable"
const val EXAM_STUDENT_ID = "Student ID card"
const val EXAM_STATIONERY = "Stationery"

val EXAM_BRING_ITEMS = listOf(EXAM_LAPTOP, EXAM_STUDENT_ID, EXAM_STATIONERY)

@Composable
fun ExamChecklistCard() {
    BoardSection(title = EXAM_DAY_TITLE)
    BoardNotice(
        message = EXAM_ARRIVE,
        detail = EXAM_ARRIVE_DETAIL,
        tone = BoardTone.Caution,
    )
    EXAM_BRING_ITEMS.forEach { item ->
        BoardRow(leading = EXAM_BRING_LABEL, value = item)
    }
}
