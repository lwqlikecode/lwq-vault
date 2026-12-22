package com.lwq.baoku.feature.vndb

import com.lwq.baoku.core.featureapi.ToolEntry
import com.lwq.baoku.core.featureapi.toolRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbToolRouteContractTest {
    private val tool: ToolEntry = VndbTool()

    @Test
    fun toolIdentityOrderAndIconMatchTheToolboxContract() {
        assertEquals("vndb", tool.id)
        assertEquals("VNDB", tool.title)
        assertEquals("搜索视觉小说，管理收藏与评分", tool.description)
        assertEquals(2, tool.order)
        assertNotNull(tool.icon)
        assertEquals("toolbox/vndb", toolRoute(tool.id))
    }

    @Test
    fun fiveRoutesAreExactlyTheImmersiveSetAndKeepPrefix() {
        assertEquals(
            setOf(
                "toolbox/vndb",
                "toolbox/vndb/search",
                "toolbox/vndb/mine",
                "toolbox/vndb/account",
                "toolbox/vndb/detail/{vnId}",
            ),
            tool.immersiveRoutes,
        )
        assertTrue(tool.immersiveRoutes.all { it.startsWith("toolbox/vndb") })
    }
}
