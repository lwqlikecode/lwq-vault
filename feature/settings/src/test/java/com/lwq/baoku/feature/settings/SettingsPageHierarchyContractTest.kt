package com.lwq.baoku.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which settings pages are first-level and which are pushed sub-pages.
 *
 * `settings` is a main-bar tab: the bottom bar switches between it and its siblings and the
 * page offers no in-page back button. The theme page, the import/export page and the WebDAV
 * page are pushed from it, so they take the whole screen and offer their own way back. `:app`
 * turns exactly this set into `showBottomBar = mode == Compact && rawRoute !in immersiveRoutes`,
 * so the declared set is the only thing making a sub-page full-screen.
 *
 * Nothing in the compiler notices if that distinction collapses: both levels still render, and
 * the only visible symptoms are a sub-page with the bar left on (or a tab the user cannot leave
 * except with the system gesture). Hence these assertions pin the route strings and the set
 * itself, not just "is it non-empty".
 */
class SettingsPageHierarchyContractTest {

    private val feature = SettingsFeature()

    @Test
    fun theMainBarTabIsNotImmersive() {
        // A first-level page keeps the bottom bar, and its own route is the feature id.
        assertEquals("settings", feature.id)
        assertFalse(feature.immersiveRoutes.contains(feature.id))
    }

    @Test
    fun theThemePageKeepsItsImmersiveRoute() {
        // The theme page was the first sub-page here; later entries must not displace it.
        assertEquals("settings/theme", ThemeSettingsRoute)
        assertTrue(feature.immersiveRoutes.contains(ThemeSettingsRoute))
    }

    @Test
    fun theDataTransferPageIsImmersive() {
        assertEquals("settings/data-transfer", DataTransferRoute)
        assertTrue(feature.immersiveRoutes.contains(DataTransferRoute))
    }

    @Test
    fun theWebDavPageIsImmersive() {
        assertEquals("settings/webdav", WebDavSettingsRoute)
        assertTrue(feature.immersiveRoutes.contains(WebDavSettingsRoute))
    }

    @Test
    fun exactlyTheThreeSubPagesAreImmersive() {
        // Pinned as a set, not as a size: a fourth entry added without a test would otherwise
        // pass, and a sub-page dropped from the set would keep the bottom bar on a full-screen
        // page. Three distinct values also prove no two pages share a route.
        assertEquals(
            setOf(ThemeSettingsRoute, DataTransferRoute, WebDavSettingsRoute),
            feature.immersiveRoutes,
        )
        assertEquals(3, feature.immersiveRoutes.size)
    }

    @Test
    fun allSubPagesStayUnderTheSettingsPrefix() {
        // Each sub-page has to stay under the door it was pushed from, or the back stack
        // loses a level; `settings` itself must never carry the slash form.
        assertTrue(ThemeSettingsRoute.startsWith("settings/"))
        assertTrue(DataTransferRoute.startsWith("settings/"))
        assertTrue(WebDavSettingsRoute.startsWith("settings/"))
        assertFalse(feature.immersiveRoutes.contains("settings/"))
    }

    @Test
    fun theWebDavRouteIsNotAnAliasOfAnotherPage() {
        // The WebDAV page sits next to import/export and shares its icon, so a copy-paste that
        // left the old route string behind would open the wrong page while every other
        // assertion above still passed.
        assertNotEquals(DataTransferRoute, WebDavSettingsRoute)
        assertNotEquals(ThemeSettingsRoute, WebDavSettingsRoute)
        assertFalse(feature.immersiveRoutes.contains(WebDavSettingsRoute + "/"))
    }

    @Test
    fun everySubPageSitsExactlyOneSegmentUnderSettings() {
        // Each sub-page is pushed straight from the hub, so its route is one segment below
        // `settings`, never two. A route like `settings/webdav/edit` would push a third level the
        // hub knows nothing about while `rawRoute` still matched the declared string - every
        // assertion above would pass and the page would silently grow a back-stack level.
        listOf(ThemeSettingsRoute, DataTransferRoute, WebDavSettingsRoute).forEach { route ->
            val segments = route.split("/")
            assertEquals("settings/$route has the wrong depth", 2, segments.size)
            assertEquals("settings", segments.first())
            assertTrue("settings/$route has an empty tail", segments.last().isNotBlank())
        }
    }
}
