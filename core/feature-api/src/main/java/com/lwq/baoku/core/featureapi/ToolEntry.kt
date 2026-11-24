package com.lwq.baoku.core.featureapi

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController

/** Route of the toolbox grid itself. */
const val ToolboxRoute = "toolbox"

/**
 * Route of one tool's entry page.
 *
 * Tools never register a bare route of their own. Every route under the toolbox carries the
 * prefix, because the graph is flat: a tool called `settings` would otherwise collide with the
 * real settings feature. Secondary pages must extend this same prefix
 * (`toolbox/<id>/detail`).
 */
fun toolRoute(id: String): String = "$ToolboxRoute/$id"

/**
 * The second layer of the extension model: a small capability that lives *inside* the toolbox
 * rather than occupying a slot in the main navigation bar.
 *
 * Why this exists next to [FeatureEntry]: the main bar cannot hold more than a handful of
 * icons, and most future additions are small, unrelated utilities (a calendar, a calculator, a
 * unit converter…). Those should not each cost a Gradle module, a navigation slot and two
 * registrations. A tool costs exactly one implementation plus one line in `:app`.
 *
 * **`:feature:toolbox` knows nothing about any concrete tool.** It receives a `List<ToolEntry>`
 * and renders a grid. That is what keeps `feature:calendar` depending only on `core:*` instead
 * of having to depend on the toolbox — the existing "features never depend on each other" rule
 * survives untouched. Do not shortcut this by having the toolbox import the tools.
 */
interface ToolEntry {

    /** Unique inside the toolbox. Also the route segment under [ToolboxRoute]. */
    val id: String

    /** Label on the tool's card. */
    val title: String

    /** One line under the title: what this tool is for. */
    val description: String

    /** Icon on the tool's card. */
    val icon: ImageVector

    /** Position in the grid; lower comes first. */
    val order: Int

    /**
     * Routes owned by this tool that take over the whole screen. Must use the
     * [toolRoute] prefix. The toolbox feature aggregates these into its own
     * `immersiveRoutes`, so `:app`'s existing aggregation keeps working unchanged.
     */
    val immersiveRoutes: Set<String> get() = emptySet()

    /** Register this tool's destinations into the app graph. */
    fun registerGraph(builder: NavGraphBuilder, navController: NavHostController)
}
