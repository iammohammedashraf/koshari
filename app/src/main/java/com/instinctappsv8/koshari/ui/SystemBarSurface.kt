package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The one place the app keeps its content out from under the system bars (issue 121, item 53).
 *
 * The app targets SDK 36, so the window is edge-to-edge on Android 15 and up: the platform draws the
 * app behind the status bar and the navigation bar and expects the app to inset its own content. The
 * shell's Scaffold insets the two tab screens, but every screen opened over the shell returns before
 * the Scaffold is composed, so nothing above them applied insets and their surface ran under the
 * status bar and behind the navigation bar.
 *
 * The padding sits at the root so it covers the shell and every route alike, and the insets are
 * consumed as well as applied: the Scaffold, the navigation bar and the forms that handle the
 * keyboard themselves would otherwise apply the same insets a second time. The Surface fills the
 * window, so the bars sit over the theme's own background rather than over bare content.
 *
 * @param insets the insets to keep clear. The system bars are the default; a test passes its own so
 *   the behaviour is asserted rather than assumed.
 */
@Composable
fun SystemBarSurface(
    insets: WindowInsets = WindowInsets.systemBars,
    content: @Composable () -> Unit,
) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(insets)
                .consumeWindowInsets(insets),
        ) {
            content()
        }
    }
}
