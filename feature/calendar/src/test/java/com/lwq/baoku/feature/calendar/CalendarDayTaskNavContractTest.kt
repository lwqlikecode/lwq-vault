package com.lwq.baoku.feature.calendar

import com.lwq.baoku.core.featureapi.TaskDetailRoutePattern
import com.lwq.baoku.core.featureapi.taskDetailRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The day view's target contract for opening a task.
 *
 * `:feature:calendar` must not depend on `:feature:tasks`, so the day view builds its navigation
 * target from the `core:feature-api` contract instead of importing the tasks graph. That makes the
 * route a **string agreed on by two modules**, and nothing in the compiler notices when one side
 * changes its literal: the day view would simply navigate to a route that does not exist.
 *
 * Hence the assertions below pin the concrete value, the pattern, and the agreement between them.
 */
class CalendarDayTaskNavContractTest {

    @Test
    fun detailRouteCarriesTheTaskId() {
        assertEquals("tasks/detail/7", taskDetailRoute(7L))
    }

    @Test
    fun detailRouteKeepsAZeroId() {
        // A defaulted id must not be swallowed into "tasks/detail" with a dangling separator.
        assertEquals("tasks/detail/0", taskDetailRoute(0L))
    }

    @Test
    fun detailPatternIsTheRegisteredTasksDestination() {
        assertEquals("tasks/detail/{taskId}", TaskDetailRoutePattern)
    }

    @Test
    fun aDayRowTapsIntoARouteUnderTheDetailPrefix() {
        // A row only knows its own id; whatever it builds has to land under the detail
        // destination and end on that id, not on a stale or truncated key.
        listOf(7L, 0L, 42L, Long.MAX_VALUE).forEach { id ->
            val route = taskDetailRoute(id)
            assertTrue(route.startsWith("tasks/detail/"))
            assertTrue(route.endsWith("/$id"))
        }
    }

    @Test
    fun thePatternPlaceholderFillsToExactlyTheBuiltRoute() {
        // The strong form of the same guard: if the pattern and the builder ever disagree about
        // the argument name or the separator, this fails on the first id.
        listOf(7L, 0L, 42L, Long.MAX_VALUE).forEach { id ->
            assertEquals(
                TaskDetailRoutePattern.replace("{taskId}", id.toString()),
                taskDetailRoute(id),
            )
        }
    }
}
