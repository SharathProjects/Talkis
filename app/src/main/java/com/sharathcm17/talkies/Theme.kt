package com.sharathcm17.talkies

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Marigold = Color(0xFFF4A62A)

private val dark = darkColorScheme(
    primary = Marigold, onPrimary = Color(0xFF241600), primaryContainer = Color(0xFF4A3208), onPrimaryContainer = Color(0xFFFFDDAE),
    secondary = Color(0xFFE3C08D), secondaryContainer = Color(0xFF3A2C12), onSecondaryContainer = Color(0xFFFFDDAE),
    background = Color(0xFF101513), onBackground = Color(0xFFE7ECE8), surface = Color(0xFF101513), onSurface = Color(0xFFE7ECE8),
    surfaceVariant = Color(0xFF26302C), onSurfaceVariant = Color(0xFFA9B5AF), outline = Color(0xFF5C6963), outlineVariant = Color(0xFF2C3733),
    surfaceContainerLow = Color(0xFF161D1A), surfaceContainer = Color(0xFF19211E), surfaceContainerHigh = Color(0xFF202A26), surfaceContainerHighest = Color(0xFF28332F),
)
private val light = lightColorScheme(
    primary = Color(0xFF8A5300), onPrimary = Color.White, primaryContainer = Color(0xFFFFDDAE), onPrimaryContainer = Color(0xFF2C1800),
    secondary = Color(0xFF6E5A3A), secondaryContainer = Color(0xFFFBE3C0), onSecondaryContainer = Color(0xFF2C1800),
    background = Color(0xFFF7F9F6), onBackground = Color(0xFF161D1A), surface = Color(0xFFF7F9F6), onSurface = Color(0xFF161D1A),
    surfaceVariant = Color(0xFFDDE5E0), onSurfaceVariant = Color(0xFF4A5751), outline = Color(0xFF78857F), outlineVariant = Color(0xFFD0D9D4),
    surfaceContainerLow = Color(0xFFF0F4F1), surfaceContainer = Color(0xFFEAF0EC), surfaceContainerHigh = Color(0xFFE4EBE7), surfaceContainerHighest = Color(0xFFDDE5E0),
)

@Composable
fun TalkiesTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (darkTheme) dark else light, content = content)
