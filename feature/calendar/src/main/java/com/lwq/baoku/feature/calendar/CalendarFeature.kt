package com.lwq.baoku.feature.calendar

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.lwq.baoku.core.featureapi.FeatureEntry
import com.lwq.baoku.core.featureapi.ToolEntry
import com.lwq.baoku.core.featureapi.taskDetailRoute
import com.lwq.baoku.core.featureapi.toolRoute
import java.time.LocalDate
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Months

/** Argument carrying an ISO date (`2026-11-28`) into the day view. */
const val CalendarDayArg = "date"

/** Route pattern of the day view under the main-bar tab. */
const val CalendarDayRoute = "calendar/day/{$CalendarDayArg}"

/** Route pattern of the day view under the toolbox entry. */
const val ToolboxCalendarDayRoute = "toolbox/calendar/day/{$CalendarDayArg}"

fun calendarDayRoute(date: LocalDate): String = "calendar/day/$date"
fun toolboxCalendarDayRoute(date: LocalDate): String = "toolbox/calendar/day/$date"

class CalendarFeature : FeatureEntry {
    override val id = "calendar"
    override val title = "日历"
    override val icon = MiuixIcons.Regular.Months
    override val order = 1

    // The day view takes the whole screen. Declared as the *pattern*, because that is what
    // `NavDestination.route` reports for a parameterised destination.
    override val immersiveRoutes = setOf(CalendarDayRoute)

    override fun registerGraph(builder: NavGraphBuilder, navController: NavHostController) {
        builder.composable(id) {
            CalendarScreen(onOpenDay = { navController.navigate(calendarDayRoute(it)) })
        }
        builder.calendarDayDestination(
            pattern = CalendarDayRoute,
            navController = navController,
            onOpenTask = { id -> navController.navigate(taskDetailRoute(id)) },
        )
    }
}

/**
 * The same calendar, reachable a second time from inside the toolbox.
 *
 * Two routes exist on purpose during the transition (`calendar` and `toolbox/calendar`): the
 * main-bar tab stays until the toolbox has proven itself, and Navigation will not let one route
 * be registered twice. The consequence is **two independent back stack entries** for what the
 * user thinks of as one screen — which is why the month being shown lives in
 * [CalendarMonthStore] and not in either destination's ViewModel.
 */
class CalendarTool : ToolEntry {
    override val id = "calendar"
    override val title = "日历"
    override val description = "月视图、日视图与系统日历"
    override val icon = MiuixIcons.Regular.Months
    override val order = 0

    /**
     * Both the entry page and the day view are sub-pages here: `toolbox/calendar` is pushed from
     * the grid and `toolbox/calendar/day/{date}` from it, so each one hides the bottom bar in
     * Compact and paints its own back action. The main-bar tab is a first-level page — its
     * `calendar` route stays out of the set, which is exactly the difference between the two
     * doors onto the same screen.
     */
    override val immersiveRoutes = setOf(toolRoute(id), ToolboxCalendarDayRoute)

    override fun registerGraph(builder: NavGraphBuilder, navController: NavHostController) {
        builder.composable(toolRoute(id)) {
            CalendarScreen(
                onOpenDay = { navController.navigate(toolboxCalendarDayRoute(it)) },
                onBack = { navController.popBackStack() },
            )
        }
        builder.calendarDayDestination(
            pattern = ToolboxCalendarDayRoute,
            navController = navController,
            onOpenTask = { id -> navController.navigate(taskDetailRoute(id)) },
        )
    }
}

/**
 * Registers a day view for whichever host is calling (main-bar tab or toolbox).
 *
 * Shared because the two hosts differ only in their route prefix; the screen itself is one
 * composable reading one store.
 *
 * [onOpenTask] is passed in rather than built here so both hosts route to the same target, and so
 * the route string stays the `core:feature-api` contract instead of a literal in this module:
 * `:feature:calendar` must not depend on `:feature:tasks`.
 */
private fun NavGraphBuilder.calendarDayDestination(
    pattern: String,
    navController: NavHostController,
    onOpenTask: (Long) -> Unit,
) {
    composable(
        route = pattern,
        arguments = listOf(navArgument(CalendarDayArg) { type = NavType.StringType }),
    ) { entry ->
        // A malformed argument can only come from a hand-crafted deep link, but falling back to
        // today beats an empty screen whose back button is the only working control.
        val date = entry.arguments?.getString(CalendarDayArg)
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: LocalDate.now()
        CalendarDayScreen(
            date = date,
            onBack = { navController.popBackStack() },
            onOpenTask = onOpenTask,
        )
    }
}
