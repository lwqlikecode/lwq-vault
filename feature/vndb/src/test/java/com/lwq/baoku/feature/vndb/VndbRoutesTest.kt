package com.lwq.baoku.feature.vndb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbRoutesTest {
    @Test
    fun fiveRoutesSharePrefixAndDetailIsParameterized() {
        assertEquals("toolbox/vndb", VndbRoutes.Entry)
        assertEquals("toolbox/vndb/search", VndbRoutes.Search)
        assertEquals("toolbox/vndb/mine", VndbRoutes.Mine)
        assertEquals("toolbox/vndb/account", VndbRoutes.Account)
        assertEquals("toolbox/vndb/detail/{vnId}", VndbRoutes.DetailPattern)
        val expected = setOf(
            "toolbox/vndb",
            "toolbox/vndb/search",
            "toolbox/vndb/mine",
            "toolbox/vndb/account",
            "toolbox/vndb/detail/{vnId}",
        )
        assertEquals(expected, VndbRoutes.immersiveRoutes)
        assertEquals("toolbox/vndb/detail/v17", VndbRoutes.detail("v17"))
        assertTrue(VndbRoutes.immersiveRoutes.all { it.startsWith("toolbox/vndb") })
    }

    @Test
    fun vnIdValidationRejectsEmptyTraversalAndWrongPrefix() {
        assertTrue(VndbRoutes.isValidVnId("v17"))
        assertTrue(VndbRoutes.isValidVnId("v123456"))
        listOf("", "17", "V17", "v", "v17/../x", "v17?x=1", "v17 ").forEach {
            assertFalse("must reject $it", VndbRoutes.isValidVnId(it))
        }
    }
}
