package com.zjh.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val ZjhColors = darkColorScheme(
    primary = Color(0xFFFFC857),
    onPrimary = Color(0xFF2A1B00),
    primaryContainer = Color(0xFF5C4300),
    onPrimaryContainer = Color(0xFFFFE3A3),
    secondary = Color(0xFF7FD1AE),
    onSecondary = Color(0xFF00382A),
    background = Color(0xFF06140F),
    onBackground = Color(0xFFEAF5EF),
    surface = Color(0xFF0E241B),
    onSurface = Color(0xFFEAF5EF),
    surfaceVariant = Color(0xFF173528),
    onSurfaceVariant = Color(0xFFB9CDBF),
    error = Color(0xFFFF8A80),
)

@Composable
fun ZjhTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ZjhColors, content = content)
}
