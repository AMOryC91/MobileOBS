package com.mobileobs.core

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val Live = Color(0xFFE5484D)
val Good = Color(0xFF3DD68C)
val Warn = Color(0xFFF5B83D)

private val colors = darkColorScheme(
    primary = Color(0xFFD9DCE3), onPrimary = Color(0xFF0B0C0F),
    primaryContainer = Color(0xFF3A3E48), onPrimaryContainer = Color(0xFFF4F5F8),
    secondaryContainer = Color(0xFF32353E), onSecondaryContainer = Color(0xFFF4F5F8),
    background = Color(0xFF000000), onBackground = Color(0xFFE9EAEE),
    surface = Color(0xFF111216), onSurface = Color(0xFFE9EAEE),
    surfaceVariant = Color(0xFF202228), onSurfaceVariant = Color(0xFFA4A8B2),
    surfaceContainer = Color(0xFF17181D), surfaceContainerHigh = Color(0xFF1D1F25),
    surfaceContainerHighest = Color(0xFF2A2D35),
    outline = Color(0xFF5A5E69), outlineVariant = Color(0xFF30333B),
    error = Live, onError = Color.White,
)

/** Единый фон приложения: чёрный, графит и мягкий серебряный блик. */
val ObsGradientColors = listOf(Color(0xFF2C2F37), Color(0xFF121317), Color(0xFF000000), Color(0xFF1B1D23))
val ObsGradientStops = listOf(0f, 0.35f, 0.75f, 1f)
val ObsGradient = Brush.linearGradient(
    *ObsGradientStops.zip(ObsGradientColors).toTypedArray(),
)

@Composable
fun ObsTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = colors,
    shapes = Shapes(small = RoundedCornerShape(6.dp), medium = RoundedCornerShape(8.dp),
        large = RoundedCornerShape(10.dp)),
    content = content,
)
