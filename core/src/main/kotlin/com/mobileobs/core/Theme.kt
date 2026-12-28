package com.mobileobs.core

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val Live = Color(0xFFE5484D)
val Good = Color(0xFF3DD68C)
val Warn = Color(0xFFF5B83D)

private val colors = darkColorScheme(
    primary = Color(0xFF8B7CF6), onPrimary = Color.White,
    primaryContainer = Color(0xFF332C5C), onPrimaryContainer = Color(0xFFE4E0FF),
    secondaryContainer = Color(0xFF332C5C), onSecondaryContainer = Color(0xFFE4E0FF),
    background = Color(0xFF111216), onBackground = Color(0xFFE7E8EC),
    surface = Color(0xFF191B21), onSurface = Color(0xFFE7E8EC),
    surfaceVariant = Color(0xFF23262E), onSurfaceVariant = Color(0xFFA3A7B3),
    surfaceContainer = Color(0xFF1F2128), surfaceContainerHigh = Color(0xFF23262E),
    surfaceContainerHighest = Color(0xFF2B2E37),
    outline = Color(0xFF464A56), outlineVariant = Color(0xFF2C2F38),
    error = Live, onError = Color.White,
)

@Composable
fun ObsTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = colors,
    shapes = Shapes(small = RoundedCornerShape(6.dp), medium = RoundedCornerShape(8.dp),
        large = RoundedCornerShape(10.dp)),
    content = content,
)
