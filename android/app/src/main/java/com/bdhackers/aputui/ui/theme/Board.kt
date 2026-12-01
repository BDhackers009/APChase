package com.bdhackers.aputui.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
    muted = Color(0xFF66685E),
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
    fontSize = 12.sp,
    lineHeight = 16.sp,
    fontWeight = FontWeight.Medium,
)

val BoardMono = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 13.sp,
    lineHeight = 18.sp,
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
) {
    val palette = boardPalette()
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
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
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                style = BoardLabel,
                color = if (actionEnabled) palette.signal else palette.muted,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(enabled = actionEnabled, role = Role.Button, onClick = onAction)
                    .padding(horizontal = 10.dp),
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
            style = BoardLabel,
            color = palette.muted,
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

@Composable
fun BoardRow(
    modifier: Modifier = Modifier,
    leading: String,
    value: String,
    trailing: String? = null,
    mono: Boolean = false,
) {
    val palette = boardPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = leading,
            style = BoardLabel,
            color = palette.muted,
            modifier = Modifier.widthIn(min = 64.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = value,
                style = if (mono) BoardMono else BoardValue,
                color = palette.ink,
            )
            if (trailing != null) {
                Text(text = trailing, style = BoardBody, color = palette.muted)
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
        color = boardPalette().ink,
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
fun BoardButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
) {
    val palette = boardPalette()
    val background = if (primary && enabled) palette.signal else palette.wash
    val foreground = if (primary && enabled) palette.signalInk else palette.ink
    Text(
        text = label,
        style = BoardLabel,
        color = if (enabled) foreground else palette.muted,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (enabled) background else palette.wash)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
    )
}

@Composable
fun BoardProgress(description: String) {
    val palette = boardPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp)
            .background(palette.rule)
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
fun BoardEmpty(message: String) {
    val palette = boardPalette()
    Text(
        text = message,
        style = BoardBody,
        color = palette.muted,
        modifier = Modifier.padding(vertical = 12.dp),
    )
}
