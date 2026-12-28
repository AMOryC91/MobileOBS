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
    primary = Color(0xFF6C55F5), onPrimary = Color.White,
    primaryContainer = Color(0xFF332A75), onPrimaryContainer = Color(0xFFE4E0FF),
    secondaryContainer = Color(0xFF332A75), onSecondaryContainer = Color(0xFFE4E0FF),
    background = Color(0xFF0D0D1A), onBackground = Color(0xFFE7E8EC),
    surface = Color(0xFF151527), onSurface = Color(0xFFE7E8EC),
    surfaceVariant = Color(0xFF202038), onSurfaceVariant = Color(0xFFA3A7B3),
    surfaceContainer = Color(0xFF1A1A30), surfaceContainerHigh = Color(0xFF202038),
    surfaceContainerHighest = Color(0xFF282845),
    outline = Color(0xFF45456A), outlineVariant = Color(0xFF2E2E4C),
    error = Live, onError = Color.White,
)

@Composable
fun ObsTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = colors,
    shapes = Shapes(small = RoundedCornerShape(6.dp), medium = RoundedCornerShape(8.dp),
        large = RoundedCornerShape(10.dp)),
    content = content,
)
