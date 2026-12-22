package com.lwq.baoku.feature.vndb.ui

import android.graphics.Bitmap
import android.graphics.Color
import com.lwq.baoku.feature.vndb.api.CoverInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VndbCoverStateTest {
    private fun bitmap(): Bitmap =
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }

    private val url = "https://t.vndb.org/c/1.jpg"
    private val nonSensitive = CoverInfo(url, sexual = 1.0, violence = 0.0)
    private val sensitive = CoverInfo(url, sexual = 1.5, violence = 0.0)

    @Test
    fun sameUrlBecomingSensitiveDropsRevealAndIgnoresLateBitmap() {
        var state = CoverSessionState.from(nonSensitive)
        val oldRequest = requireNotNull(state.beginLoad())
        val oldBitmap = bitmap()
        state = state.complete(oldRequest, oldBitmap)
        assertEquals(CoverSlot.IMAGE, state.slot)

        state = state.updateCover(sensitive)

        assertFalse(state.revealed)
        assertNull(state.bitmap)
        assertEquals(CoverSlot.MASK, state.slot)
        assertNull("masked cover must not start loading", state.beginLoad())

        state = state.complete(oldRequest, oldBitmap)
        assertNull("late bitmap from the non-sensitive instance must be rejected", state.bitmap)
        assertEquals(CoverSlot.MASK, state.slot)

        state = state.reveal()
        val revealedRequest = requireNotNull(state.beginLoad())
        assertNotEquals(oldRequest, revealedRequest)
        assertEquals(CoverSlot.PLACEHOLDER, state.slot)
        state = state.complete(revealedRequest, oldBitmap)
        assertEquals(CoverSlot.IMAGE, state.slot)
    }

    @Test
    fun sensitiveCoverReturningToNonSensitiveNeedsAFreshLoad() {
        var state = CoverSessionState.from(sensitive)
        state = state.reveal()
        val request = requireNotNull(state.beginLoad())
        state = state.complete(request, bitmap())
        assertEquals(CoverSlot.IMAGE, state.slot)

        state = state.updateCover(nonSensitive)

        assertTrue(state.revealed)
        assertNull(state.bitmap)
        assertEquals(CoverSlot.PLACEHOLDER, state.slot)
        val nextRequest = requireNotNull(state.beginLoad())
        assertNotEquals(request, nextRequest)
        state = state.complete(request, bitmap())
        assertEquals("old sensitive image result must not satisfy the new instance", CoverSlot.PLACEHOLDER, state.slot)
        state = state.complete(nextRequest, bitmap())
        assertEquals(CoverSlot.IMAGE, state.slot)
    }

    @Test
    fun aDifferentSensitiveCoverStartsMaskedAndRejectsThePreviousResult() {
        var state = CoverSessionState.from(sensitive)
        state = state.reveal()
        val oldRequest = requireNotNull(state.beginLoad())
        state = state.complete(oldRequest, bitmap())
        assertEquals(CoverSlot.IMAGE, state.slot)

        val otherSensitive = CoverInfo("https://t.vndb.org/c/2.jpg", sexual = 2.0, violence = 1.0)
        state = state.updateCover(otherSensitive)

        assertFalse(state.revealed)
        assertNull(state.bitmap)
        assertEquals(CoverSlot.MASK, state.slot)
        assertNull(state.beginLoad())
        state = state.complete(oldRequest, bitmap())
        assertEquals(CoverSlot.MASK, state.slot)
        assertNull(state.bitmap)
    }

    @Test
    fun maskTakesPrecedenceEvenWhenAnOldBitmapIsStillAttached() {
        val maskedWithOldBitmap = CoverSessionState.from(sensitive).copy(bitmap = bitmap())

        assertFalse(maskedWithOldBitmap.revealed)
        assertNotNull(maskedWithOldBitmap.bitmap)
        assertEquals(CoverSlot.MASK, maskedWithOldBitmap.slot)
    }

    @Test
    fun retryStartsANewAttemptAndIgnoresTheEarlierOutcome() {
        val start = CoverSessionState.from(nonSensitive)
        val firstRequest = requireNotNull(start.beginLoad())
        val failed = start.complete(firstRequest, null)
        assertEquals(CoverSlot.FAILED, failed.slot)

        val retried = failed.retry()
        val retryRequest = requireNotNull(retried.beginLoad())

        assertEquals(1, retried.attempt)
        assertFalse(retried.failed)
        assertNotEquals(firstRequest, retryRequest)
        assertEquals(CoverSlot.PLACEHOLDER, retried.slot)
        assertEquals(
            "the first attempt's late result must be ignored",
            CoverSlot.PLACEHOLDER,
            retried.complete(firstRequest, bitmap()).slot,
        )
        assertEquals(CoverSlot.IMAGE, retried.complete(retryRequest, bitmap()).slot)
    }

    @Test
    fun missingOrBlankUrlNeverMasksOrLoads() {
        for (cover in listOf(null, CoverInfo(null, 2.0, 2.0), CoverInfo("  ", 2.0, 2.0))) {
            val state = CoverSessionState.from(cover)
            assertEquals(CoverSlot.PLACEHOLDER, state.slot)
            assertNull(state.beginLoad())
        }
    }
}
