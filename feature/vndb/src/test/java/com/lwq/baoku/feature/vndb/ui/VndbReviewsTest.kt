package com.lwq.baoku.feature.vndb.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VndbReviewsTest {
    @Test
    fun reviewsUrlIsBuiltOnlyForValidVnIds() {
        assertEquals("https://vndb.org/v105/reviews", vndbReviewsUrl("v105"))
        assertNull(vndbReviewsUrl("v105/../x"))
        assertNull(vndbReviewsUrl("105"))
        assertNull(vndbReviewsUrl("v"))
        assertNull(vndbReviewsUrl(""))
    }
}
