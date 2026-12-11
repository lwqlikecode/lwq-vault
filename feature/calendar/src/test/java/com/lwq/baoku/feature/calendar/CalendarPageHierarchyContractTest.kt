package com.lwq.baoku.feature.calendar

import com.lwq.baoku.core.featureapi.ToolboxRoute
import com.lwq.baoku.core.featureapi.toolRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which calendar pages are first-level pages and which are pushed sub-pages.
 *
 * The same [CalendarScreen] is reachable through two doors, and the two doors are **not** the same
 * level: `calendar` is a main-bar tab (bottom bar switches between it and its siblings, no in-page
 * back button), while `toolbox/calendar` is pushed from the toolbox grid (bottom bar hidden in
 * Compact, left back button, system back pops one level).
 *
 * Nothing in the compiler notices if that distinction collapses: both doors still render, so the
 * only visible symptom would be a first-level page that hides the bottom bar — i.e. a tab the user
 * cannot leave except with the system gesture. Hence these assertions pin the route sets, which is
 * what `:app` turns into `showBottomBar`.
 *
 * Note the two sets are checked against each other deliberately: a tool that "helpfully" included
 * the main-bar route would pass a naive "is the tool immersive" check and still break the tab.
 */
class CalendarPageHierarchyContractTest {

    private val feature = CalendarFeature()
    private val tool = CalendarTool()

    @Test
    fun theMainBarTabIsNotImmersive() {
        // A first-level page keeps the bottom bar; only its day view takes the screen.
        assertFalse(feature.immersiveRoutes.contains("calendar"))
        assertEquals(setOf(CalendarDayRoute), feature.immersiveRoutes)
    }

    @Test
    fun theMainBarDayViewIsImmersive() {
        assertTrue(feature.immersiveRoutes.contains(CalendarDayRoute))
        assertEquals("calendar/day/{date}", CalendarDayRoute)
    }

    @Test
    fun theToolEntryPageIsImmersive() {
        // CalendarTool has a second page, so it **overrides** this set explicitly — the default
        // implementation is not what runs here. The pinned fact is that the explicit declaration
        // includes the entry page `toolbox/calendar` alongside the day view; the default would
        // have contributed the same route, but only for tools that declare nothing.
        assertTrue(tool.immersiveRoutes.contains(toolRoute(tool.id)))
        assertEquals("toolbox/calendar", toolRoute("calendar"))
    }

    @Test
    fun theToolDeclaresBothItsPagesAndNeverTheMainBarRoute() {
        assertEquals(
            setOf(toolRoute(tool.id), ToolboxCalendarDayRoute),
            tool.immersiveRoutes,
        )
        assertTrue(tool.immersiveRoutes.contains(ToolboxCalendarDayRoute))
        assertFalse(tool.immersiveRoutes.contains(ToolboxRoute))
        assertFalse(tool.immersiveRoutes.contains("calendar"))
    }

    @Test
    fun theTwoDayViewsStayUnderTheirOwnDoor() {
        // Two destinations for one screen is the documented cost of having two doors; each day
        // view has to stay under the prefix it was pushed from, or the back stack loses a level.
        assertTrue(CalendarDayRoute.startsWith("calendar/"))
        assertTrue(ToolboxCalendarDayRoute.startsWith("toolbox/calendar/"))
        assertFalse(CalendarDayRoute.startsWith(ToolboxRoute))
    }
}
