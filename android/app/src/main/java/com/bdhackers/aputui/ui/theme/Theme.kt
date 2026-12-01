package com.bdhackers.aputui.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

@Composable
fun ApuCompanionTheme(content: @Composable () -> Unit) {
    val palette = boardPalette()
    val colors = if (!isSystemInDarkTheme()) {
        lightColorScheme(
            primary = palette.signal,
            onPrimary = palette.signalInk,
            background = palette.paper,
            onBackground = palette.ink,
            surface = palette.paper,
            onSurface = palette.ink,
            surfaceVariant = palette.wash,
            onSurfaceVariant = palette.muted,
            outline = palette.rule,
        )
    } else {
        darkColorScheme(
            primary = palette.signal,
            onPrimary = palette.signalInk,
            background = palette.paper,
            onBackground = palette.ink,
            surface = palette.paper,
            onSurface = palette.ink,
            surfaceVariant = palette.wash,
            onSurfaceVariant = palette.muted,
            outline = palette.rule,
        )
    }
    MaterialTheme(colorScheme = colors, typography = Typography(), content = content)
}
