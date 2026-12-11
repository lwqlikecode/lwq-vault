package com.lwq.baoku.feature.tasks

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.navigation.navDeepLink
import com.lwq.baoku.core.featureapi.FeatureEntry
import com.lwq.baoku.core.featureapi.TaskDetailDeepLinkPattern
import com.lwq.baoku.core.featureapi.TaskDetailRoutePattern
import com.lwq.baoku.core.featureapi.taskDetailRoute
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Tasks

class TasksFeature : FeatureEntry {
    override val id = "tasks"
    override val title = "待办"
    override val icon = MiuixIcons.Regular.Tasks
    override val order = 0

    // The detail page owns the whole screen: the floating bar would otherwise cover
    // the editor's action rows and force a 120dp inset on a page that has nothing to
    // scroll past it.
    override val immersiveRoutes = setOf(TaskDetailRoutePattern)

    override fun registerGraph(builder: NavGraphBuilder, navController: NavHostController) {
        builder.composable(id) {
            TasksScreen(
                onOpenTask = { taskId -> navController.navigate(taskDetailRoute(taskId)) },
            )
        }
        builder.composable(
            route = TaskDetailRoutePattern,
            arguments = listOf(navArgument("taskId") { type = NavType.LongType }),
            deepLinks = listOf(navDeepLink { uriPattern = TaskDetailDeepLinkPattern }),
        ) { entry ->
            val taskId = entry.arguments?.getLong("taskId") ?: 0L
            TaskDetailScreen(
                taskId = taskId,
                onBack = { navController.popBackStack() },
            )
        }
    }
}
