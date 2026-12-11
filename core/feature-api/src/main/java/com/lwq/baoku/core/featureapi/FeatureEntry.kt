package com.lwq.baoku.core.featureapi

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController

/**
 * Contract every feature module implements exactly once.
 *
 * `:app` collects all of them and builds the navigation graph, so shipping a new
 * feature is: new module + one class implementing this + one line adding it to the
 * registry. No existing screen gets edited, which is the whole point of splitting
 * features into modules.
 */
interface FeatureEntry {

    /** Stable id, also used as the navigation route. */
    val id: String

    /** Label shown in the rail / bottom bar. */
    val title: String

    /** Icon shown in the rail / bottom bar. */
    val icon: ImageVector

    /** Position in the navigation bar; lower comes first. */
    val order: Int

    /** Where this feature shows up in navigation. */
    val placement: FeaturePlacement get() = FeaturePlacement.Primary

    /**
     * Routes owned by this feature that take over the whole screen, hiding the bottom
     * bar while they are on top. Declared here rather than as a list inside `:app` so a
     * feature can add a detail page without editing the navigation shell.
     *
     * Use the route *pattern* for parameterised destinations (`"tasks/detail/{taskId}"`),
     * because that is what `NavDestination.route` reports.
     */
    val immersiveRoutes: Set<String> get() = emptySet()

    /** Register this feature's destinations into the app graph. */
    fun registerGraph(builder: NavGraphBuilder, navController: NavHostController)
}

enum class FeaturePlacement {
    /** Shown directly in the rail / bottom bar. */
    Primary,

    /** Reachable from the settings hub or programmatically. */
    Secondary,
}
