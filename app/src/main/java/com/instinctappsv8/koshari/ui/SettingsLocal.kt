package com.instinctappsv8.koshari.ui

import androidx.compose.runtime.compositionLocalOf
import com.instinctappsv8.koshari.settings.AppSettings

/**
 * The current settings, available to every screen without threading them through each one.
 *
 * The default is a fresh AppSettings, so a preview or a test that composes a screen on its own
 * renders exactly what a user with default settings sees, and never crashes for want of a provider.
 */
val LocalSettings = compositionLocalOf { AppSettings() }
