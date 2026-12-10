package com.bdhackers.aputui.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class BoardPalette(
    val paper: Color,
    val ink: Color,
    val muted: Color,
    val rule: Color,
    val wash: Color,
    val signal: Color,
    val signalInk: Color,
    val caution: Color,
    val alert: Color,
)

private val Paper = BoardPalette(
    paper = Color(0xFFF5F3ED),
    ink = Color(0xFF16170F),
    muted = Color(0xFF55584D),
    rule = Color(0xFFD7D5C8),
    wash = Color(0xFFEAE7DC),
    signal = Color(0xFF2C6349),
    signalInk = Color(0xFFFFFFFF),
    caution = Color(0xFF8A651A),
    alert = Color(0xFFA63B2A),
)

private val Ink = BoardPalette(
    paper = Color(0xFF0D100C),
    ink = Color(0xFFEDEFEA),
    muted = Color(0xFF969B8E),
    rule = Color(0xFF2B3028),
    wash = Color(0xFF181C16),
    signal = Color(0xFFC3EE48),
    signalInk = Color(0xFF0D100C),
    caution = Color(0xFFE8B95C),
    alert = Color(0xFFFF8B6B),
)

@Composable
fun boardPalette(): BoardPalette = if (isSystemInDarkTheme()) Ink else Paper

val BoardDisplay = TextStyle(
    fontSize = 44.sp,
    lineHeight = 46.sp,
    fontWeight = FontWeight.Bold,
    fontFeatureSettings = "tnum",
)

val BoardTitle = TextStyle(
    fontSize = 30.sp,
    lineHeight = 34.sp,
    fontWeight = FontWeight.Bold,
)

val BoardValue = TextStyle(
    fontSize = 19.sp,
    lineHeight = 24.sp,
    fontWeight = FontWeight.SemiBold,
    fontFeatureSettings = "tnum",
)

val BoardBody = TextStyle(fontSize = 15.sp, lineHeight = 21.sp)

val BoardLabel = TextStyle(
    fontSize = 13.sp,
    lineHeight = 18.sp,
    fontWeight = FontWeight.Medium,
)

val BoardSectionTitle = TextStyle(
    fontSize = 15.sp,
    lineHeight = 20.sp,
    fontWeight = FontWeight.SemiBold,
)

val BoardActionLabel = TextStyle(
    fontSize = 14.sp,
    lineHeight = 19.sp,
    fontWeight = FontWeight.SemiBold,
)

val BoardMono = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 14.sp,
    lineHeight = 19.sp,
)

val BoardMonoValue = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 16.sp,
    lineHeight = 20.sp,
)

enum class BoardTone { Signal, Caution, Alert, Neutral }

@Composable
fun BoardScreen(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = boardPalette()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(palette.paper)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

@Composable
fun BoardHeader(
    title: String,
    note: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionEnabled: Boolean = true,
    onHardRefresh: (() -> Unit)? = null,
) {
    val palette = boardPalette()
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = BoardTitle,
                color = palette.ink,
                modifier = Modifier.semantics { heading() },
            )
            Text(text = note, style = BoardLabel, color = palette.muted)
        }
        if (onHardRefresh != null) {
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.semantics { contentDescription = "More options" },
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = null,
                        tint = palette.ink,
                    )
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(text = "Hard refresh") },
                        onClick = {
                            menuOpen = false
                            onHardRefresh()
                        },
                    )
                }
            }
        }
        if (actionLabel != null && onAction != null) {
            BoardAction(
                label = actionLabel,
                onClick = onAction,
                variant = BoardActionVariant.Quiet,
                enabled = actionEnabled,
            )
        }
    }
}

@Composable
fun BoardSection(
    index: String? = null,
    title: String,
    trailing: String? = null,
) {
    val palette = boardPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (index != null) {
            Text(text = index, style = BoardMono, color = palette.signal)
        }
        Text(
            text = title,
            style = BoardSectionTitle,
            color = palette.ink,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (trailing != null) {
            Text(text = trailing, style = BoardMono, color = palette.muted)
        }
    }
    BoardRule()
}

@Composable
fun BoardRule() {
    val palette = boardPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(palette.rule),
    ) {}
}

/** Font scale above which BoardRow stacks its leading label over the value. Single source for Room rows and the BoardRow auto-stack. */
private const val STACK_ABOVE_FONT_SCALE = 1.3f

@Composable
fun BoardRow(
    modifier: Modifier = Modifier,
    leading: String,
    value: String,
    trailing: String? = null,
    mono: Boolean = false,
    leadingOnTop: Boolean? = null,
    leadingStyle: TextStyle = BoardLabel,
    leadingColor: Color? = null,
    valueStyle: TextStyle = BoardValue,
    valueMuted: Boolean = false,
    footerText: String? = null,
    actions: (@Composable () -> Unit)? = null,
) {
    val palette = boardPalette()
    val stackedLeading = leadingOnTop ?: (LocalDensity.current.fontScale > STACK_ABOVE_FONT_SCALE)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!stackedLeading) {
            Text(
                text = leading,
                style = leadingStyle,
                color = leadingColor ?: palette.muted,
                modifier = Modifier.widthIn(min = 64.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            if (stackedLeading) {
                Text(text = leading, style = leadingStyle, color = leadingColor ?: palette.muted)
            }
            Text(
                text = value,
                style = if (mono) BoardMonoValue else valueStyle,
                color = if (valueMuted) palette.muted else palette.ink,
            )
            if (trailing != null) {
                Text(text = trailing, style = BoardBody, color = palette.muted)
            }
            if (footerText != null) {
                Text(text = footerText, style = BoardBody, color = palette.muted)
            }
            if (actions != null) {
                Box(modifier = Modifier.padding(top = 6.dp)) { actions() }
            }
        }
    }
    BoardRule()
}

@Composable
fun BoardPill(text: String, tone: BoardTone) {
    val palette = boardPalette()
    val color = when (tone) {
        BoardTone.Signal -> palette.signal
        BoardTone.Caution -> palette.caution
        BoardTone.Alert -> palette.alert
        BoardTone.Neutral -> palette.muted
    }
    Text(
        text = text,
        style = BoardLabel,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

enum class BoardActionVariant { Primary, Quiet, Filter }

@Composable
fun BoardAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: BoardActionVariant = BoardActionVariant.Quiet,
    selected: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
    contentDescription: String? = null,
) {
    val palette = boardPalette()
    val description = contentDescription
    val active = enabled && !loading
    val filled = active && variant == BoardActionVariant.Primary
    val background = when {
        !active -> palette.wash
        filled -> palette.signal
        variant == BoardActionVariant.Filter -> palette.wash
        else -> palette.wash
    }
    val foreground = when {
        !active -> palette.muted
        filled -> palette.signalInk
        variant == BoardActionVariant.Filter && selected -> palette.signal
        variant == BoardActionVariant.Quiet -> palette.ink
        else -> palette.ink
    }
    val outline = when {
        variant == BoardActionVariant.Primary -> Color.Transparent
        !active -> palette.muted.copy(alpha = 0.35f)
        variant == BoardActionVariant.Filter && selected -> palette.signal
        variant == BoardActionVariant.Filter -> palette.muted
        variant == BoardActionVariant.Quiet -> palette.muted
        else -> Color.Transparent
    }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(background)
            .border(1.dp, outline, RoundedCornerShape(4.dp))
            .clickable(enabled = active, role = Role.Button, onClick = onClick)
            .then(
                if (description != null || loading || variant == BoardActionVariant.Filter) {
                    Modifier.semantics {
                        if (description != null) this.contentDescription = description
                        if (loading) stateDescription = "Busy"
                        if (variant == BoardActionVariant.Filter) this.selected = selected
                    }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = BoardActionLabel, color = foreground, textAlign = TextAlign.Center)
    }
}

@Composable
fun BoardProgress(description: String) {
    val palette = boardPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(palette.muted)
            .semantics { contentDescription = description },
    ) {}
}

@Composable
fun BoardNotice(
    message: String,
    detail: String? = null,
    tone: BoardTone = BoardTone.Neutral,
) {
    val palette = boardPalette()
    val color = when (tone) {
        BoardTone.Signal -> palette.signal
        BoardTone.Caution -> palette.caution
        BoardTone.Alert -> palette.alert
        BoardTone.Neutral -> palette.muted
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.wash)
            .border(1.dp, color)
            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.widthIn(min = 2.dp).height(40.dp).background(color)) {}
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = message, style = BoardBody, color = palette.ink)
            if (detail != null && detail != message) {
                Text(text = detail, style = BoardLabel, color = palette.muted)
            }
        }
    }
}

@Composable
fun APChaseMark(modifier: Modifier = Modifier) {
    val palette = boardPalette()
    Canvas(modifier = modifier.size(width = 64.dp, height = 22.dp)) {
        val ruleY = size.height - 2.dp.toPx()
        drawLine(
            color = palette.rule,
            start = Offset(0f, ruleY),
            end = Offset(size.width, ruleY),
            strokeWidth = 1.dp.toPx(),
        )
        val caretX = size.width * 0.62f
        val path = Path().apply {
            moveTo(caretX, ruleY - 6.dp.toPx())
            lineTo(caretX - 3.dp.toPx(), ruleY - 1.dp.toPx())
            lineTo(caretX + 3.dp.toPx(), ruleY - 1.dp.toPx())
            close()
        }
        drawPath(path = path, color = palette.signal)
    }
}

@Composable
fun BoardEmpty(
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val palette = boardPalette()
    Column {
        Text(
            text = message,
            style = BoardBody,
            color = palette.muted,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        if (actionLabel != null && onAction != null) {
            BoardAction(label = actionLabel, onClick = onAction, variant = BoardActionVariant.Quiet)
        }
    }
}
