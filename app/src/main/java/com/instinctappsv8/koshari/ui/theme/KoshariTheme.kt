package com.instinctappsv8.koshari.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.instinctappsv8.koshari.settings.AppSettings
import com.instinctappsv8.koshari.settings.isDarkTheme
import com.instinctappsv8.koshari.settings.usesBlackBackground

/**
 * The app's colours, chosen by the user's theme setting (F-120).
 *
 * Three schemes, not four: AMOLED is the dark scheme with a true black background and surface, which
 * is the only thing that makes it different from dark. Keeping it a variant rather than a fourth
 * palette means the two cannot drift apart.
 */
private val LightScheme = lightColorScheme()
private val DarkScheme = darkColorScheme()
private val AmoledScheme = darkColorScheme(background = Color.Black, surface = Color.Black)

@Composable
fun KoshariTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val scheme = when {
        usesBlackBackground(settings.theme) -> AmoledScheme
        isDarkTheme(settings.theme, isSystemInDarkTheme()) -> DarkScheme
        else -> LightScheme
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
