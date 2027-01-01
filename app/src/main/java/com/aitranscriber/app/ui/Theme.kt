package com.aitranscriber.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp

private val Light = lightColorScheme(
    primary = Color(0xFF0F4C4A), onPrimary = Color.White,
    primaryContainer = Color(0xFFCFE6E2), onPrimaryContainer = Color(0xFF06302E),
    secondaryContainer = Color(0xFFCFE6E2), onSecondaryContainer = Color(0xFF06302E),
    error = Color(0xFFB8371F), onError = Color.White,
    background = Color(0xFFF8F9F7), onBackground = Color(0xFF18201F),
    surface = Color(0xFFF8F9F7), onSurface = Color(0xFF18201F),
    surfaceContainer = Color(0xFFEDF1EE), surfaceContainerHigh = Color(0xFFE6EBE8),
    surfaceVariant = Color(0xFFE1E8E5), onSurfaceVariant = Color(0xFF4D5A57),
    outline = Color(0xFF7B8885), outlineVariant = Color(0xFFCDD6D3),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8ED1C8), onPrimary = Color(0xFF033735),
    primaryContainer = Color(0xFF1D4F4C), onPrimaryContainer = Color(0xFFC6ECE6),
    secondaryContainer = Color(0xFF1D4F4C), onSecondaryContainer = Color(0xFFC6ECE6),
    error = Color(0xFFFF9C85), onError = Color(0xFF591505),
    background = Color(0xFF0F1413), onBackground = Color(0xFFE0E6E4),
    surface = Color(0xFF0F1413), onSurface = Color(0xFFE0E6E4),
    surfaceContainer = Color(0xFF1A2120), surfaceContainerHigh = Color(0xFF232B2A),
    surfaceVariant = Color(0xFF2B3533), onSurfaceVariant = Color(0xFFAAB8B4),
    outline = Color(0xFF85938F), outlineVariant = Color(0xFF3A4644),
)

/** Roomy lines: Devanagari and Gujarati reach further above and below than Latin letters. */
val TranscriptStyle = TextStyle(fontSize = 18.sp, lineHeight = 29.sp)

@Composable
fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = Typography(), content = content)
