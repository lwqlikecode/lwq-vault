package com.lwq.baoku.feature.toolbox

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.lwq.baoku.core.featureapi.FeatureEntry
import com.lwq.baoku.core.featureapi.ToolEntry
import com.lwq.baoku.core.featureapi.ToolboxRoute
import com.lwq.baoku.core.featureapi.toolRoute
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.GridView

/**
 * The second-layer container: one main-bar slot that holds any number of small tools.
 *
 * It knows nothing about concrete tools — it takes a list and renders a grid. That is a
 * deliberate constraint, not a shortcut: if this class imported `CalendarTool`, then
 * `feature:calendar` would have to be a dependency of `feature:toolbox`, inverting the
 * "features never depend on each other" rule the whole module split rests on. Wiring happens
 * in `:app`, which is the only place allowed to know every module.
 *
 * @param tools assembled by `:app`; ordering is applied here so callers need not pre-sort.
 */
class ToolboxFeature(private val tools: List<ToolEntry>) : FeatureEntry {

    override val id: String = ToolboxRoute
    override val title = "工具箱"
    override val icon = MiuixIcons.Regular.GridView

    /** Third slot: 待办 0 · 日历 1 · 工具箱 2 · 设置 9. */
    override val order = 2

    /**
     * Aggregated from the tools so `:app`'s existing `featureRegistry.flatMap { it.immersiveRoutes }`
     * keeps working with no special case for the second layer.
     */
    override val immersiveRoutes: Set<String> = tools.flatMap { it.immersiveRoutes }.toSet()

    private val sortedTools = tools.sortedBy { it.order }

    override fun registerGraph(builder: NavGraphBuilder, navController: NavHostController) {
        builder.composable(id) {
            ToolboxScreen(
                tools = sortedTools,
                onOpenTool = { tool -> navController.navigate(toolRoute(tool.id)) },
            )
        }
        // Each tool registers its own `toolbox/<id>` destination and any secondary pages.
        sortedTools.forEach { it.registerGraph(builder, navController) }
    }
}
