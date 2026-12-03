package com.xeq.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

private val XeqDark = darkColorScheme(
    primary = Color(0xFF6FE3C4),
    onPrimary = Color(0xFF00251C),
    secondary = Color(0xFF8CCDFF),
    onSecondary = Color(0xFF001E2C),
    background = Color(0xFF0E1213),
    onBackground = Color(0xFFE7EBEC),
    surface = Color(0xFF151A1B),
    onSurface = Color(0xFFE7EBEC),
    surfaceVariant = Color(0xFF1C2224),
    onSurfaceVariant = Color(0xFFB7BEC0),
    outline = Color(0xFF3C4548),
    error = Color(0xFFFF7A7A),
)

@Composable
fun XeqTheme(content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = XeqDark,
        typography = base.copy(
            titleMedium = base.titleMedium.copy(fontFamily = FontFamily.Monospace),
            labelSmall = base.labelSmall.copy(fontFamily = FontFamily.Monospace),
        ),
        content = content,
    )
}
