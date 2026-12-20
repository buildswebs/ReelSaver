package com.reelsaver.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.reelsaver.ThemeMode

val BrandRed = Color(0xFFE8294C)
val BrandRedDark = Color(0xFFFF5271)
val SuccessGreen = Color(0xFF2E7D32)
val SuccessGreenDark = Color(0xFF66BB6A)

private val LightColors = lightColorScheme(
    primary = BrandRed,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE4E9),
    onPrimaryContainer = Color(0xFF40000D),
    secondary = Color(0xFF6E5C63),
    secondaryContainer = Color(0xFFF3EFF6),
    onSecondaryContainer = Color(0xFF211820),
    background = Color.White,
    onBackground = Color(0xFF1A1A1A),
    surface = Color.White,
    onSurface = Color(0xFF1A1A1A),
    surfaceVariant = Color(0xFFF6F6F8),
    onSurfaceVariant = Color(0xFF66666E),
    outline = Color(0xFFE3E3E8),
    error = Color(0xFFB3261E),
    errorContainer = Color(0xFFFFECEA),
    onErrorContainer = Color(0xFF601410)
)

private val DarkColors = darkColorScheme(
    primary = BrandRedDark,
    onPrimary = Color(0xFF2B0008),
    primaryContainer = Color(0xFF5C1120),
    onPrimaryContainer = Color(0xFFFFD9DF),
    secondary = Color(0xFFD5C1C7),
    secondaryContainer = Color(0xFF2A2630),
    onSecondaryContainer = Color(0xFFEDE6EE),
    background = Color(0xFF111114),
    onBackground = Color(0xFFF2F2F5),
    surface = Color(0xFF111114),
    onSurface = Color(0xFFF2F2F5),
    surfaceVariant = Color(0xFF1D1D22),
    onSurfaceVariant = Color(0xFFAAAAAF),
    outline = Color(0xFF33333B),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF4A1815),
    onErrorContainer = Color(0xFFFFDAD6)
)

@Composable
fun ReelSaverTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (useDark) DarkColors else LightColors,
        content = content
    )
}
