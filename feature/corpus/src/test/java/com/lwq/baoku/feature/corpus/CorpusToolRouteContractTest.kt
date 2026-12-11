package com.lwq.baoku.feature.corpus

import com.lwq.baoku.core.featureapi.ToolboxRoute
import com.lwq.baoku.core.featureapi.toolRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The corpus has exactly one door, and it is a sub-page.
 *
 * `CorpusTool` declares no routes of its own, so its `immersiveRoutes` is entirely the
 * `ToolEntry` default. That default only hides the bottom bar in Compact — it cannot draw
 * anything. The visible back button comes from `CorpusScreen`, whose `onBack` is now a **required**
 * parameter, so the compiler already guarantees it exists and pops.
 *
 * What the default still decides is whether this full-screen sub-page is presented as one. If it
 * ever went back to `emptySet()`, everything would still compile, the back button would still be
 * there, and the actual regression would be subtler and worse: the bottom bar would reappear over
 * a pushed page that behaves like a tab. That mismatch is what these assertions make loud.
 */
class CorpusToolRouteContractTest {

    private val tool = CorpusTool()

    @Test
    fun theToolEntryPageIsImmersiveByDefault() {
        assertTrue(tool.immersiveRoutes.contains(toolRoute(tool.id)))
        assertEquals(setOf(toolRoute("corpus")), tool.immersiveRoutes)
    }

    @Test
    fun theEntryRouteCarriesTheToolboxPrefix() {
        assertEquals("toolbox/corpus", toolRoute(tool.id))
        tool.immersiveRoutes.forEach { route ->
            assertTrue("$route must stay under the toolbox prefix", route.startsWith("$ToolboxRoute/"))
        }
    }

    @Test
    fun theGridItselfIsNeverImmersive() {
        // The toolbox grid is a main-bar destination: the bottom bar must stay on it.
        assertFalse(tool.immersiveRoutes.contains(ToolboxRoute))
    }
}
