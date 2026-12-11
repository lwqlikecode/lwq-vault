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

    /**
     * Short purpose note for the card's two-line description slot: what this tool is for.
     * Rendered at 12sp with an 18sp line height, clamped to exactly two lines with an ellipsis,
     * so keep it to a phrase — anything longer is cut off rather than shrinking the type.
     */
    val description: String

    /** Icon on the tool's card. */
    val icon: ImageVector

    /** Position in the grid; lower comes first. */
    val order: Int

    /**
     * Routes owned by this tool that take over the whole screen. Must use the
     * [toolRoute] prefix. The toolbox feature aggregates these into its own
     * `immersiveRoutes`, so `:app`'s existing aggregation keeps working unchanged.
     *
     * The tool's **first page** ([toolRoute] of [id]) is a sub-page of the toolbox, so its route is
     * in this set by default and the bottom bar stays hidden on it in Compact. The system back
     * gesture pops one page at a time, on the same `NavController` stack as everywhere else.
     *
     * **This contract only hides the bottom bar — it cannot put a button on the screen.** The
     * visible back action belongs to the tool's own screen, which takes an `onBack` and wires it to
     * `popBackStack()`. The default exists because the first page is full-screen and has no other
     * exit than the system gesture; hiding the bar without supplying that button is the mistake to
     * avoid, and every tool entry page has to supply one.
     *
     * Secondary pages the tool registers (for example `toolbox/<id>/day/{date}`) are added on top
     * of this default, not in place of it. [ToolboxRoute] itself is deliberately **not** included:
     * the grid is a main-bar destination and keeps the bottom bar.
     */
    val immersiveRoutes: Set<String> get() = setOf(toolRoute(id))

    /** Register this tool's destinations into the app graph. */
    fun registerGraph(builder: NavGraphBuilder, navController: NavHostController)
}
