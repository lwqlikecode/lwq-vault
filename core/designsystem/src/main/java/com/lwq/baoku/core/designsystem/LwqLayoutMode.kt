package com.lwq.baoku.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

/**
 * The app's own layout tiers.
 *
 * Deliberately not [androidx.compose.material3.windowsizeclass.WindowWidthSizeClass]:
 * its Expanded threshold (840dp) puts an 854dp tablet in portrait into a two-pane
 * layout whose list column ends up narrower than a phone's single column. Measured
 * on the real device, so the breakpoints live here and every screen reads only this.
 */
enum class LwqLayoutMode { Compact, Medium, Expanded }

fun lwqLayoutModeFor(widthDp: Int): LwqLayoutMode = when {
    widthDp < 600 -> LwqLayoutMode.Compact
    widthDp < 1000 -> LwqLayoutMode.Medium
    else -> LwqLayoutMode.Expanded
}

@Composable
fun rememberLwqLayoutMode(): LwqLayoutMode =
    lwqLayoutModeFor(LocalConfiguration.current.screenWidthDp)

/** Fixed width of the secondary list pane in [LwqLayoutMode.Expanded]. */
val ListPaneWidth = 400

/** Fixed width of the navigation rail on medium/large screens. */
val NavigationRailWidth = 76
