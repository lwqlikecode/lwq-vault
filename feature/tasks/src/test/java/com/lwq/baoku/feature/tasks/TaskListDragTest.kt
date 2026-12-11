package com.lwq.baoku.feature.tasks

import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The drag maths behind [TaskListContent], exercised without Compose.
 *
 * Every case here is a property the on-screen behaviour depends on: if a slot change does not pay
 * the row back its travel, the row under the finger jumps; if the neighbours are read from the
 * wrong list, the drop writes a position nobody asked for; if a cancelled drag still reports a
 * change, the list reorders itself on a gesture the user abandoned.
 */
class TaskListDragTest {

    private val rowHeight = 64f

    // --- moveItem -------------------------------------------------------------------------

    @Test
    fun moveItem_movesDownAndUpWithoutDisturbingTheRest() {
        val start = tasks(1, 2, 3, 4)

        assertEquals(listOf(2L, 3L, 1L, 4L), moveItem(start, 0, 2).map { it.id })
        assertEquals(listOf(1L, 4L, 2L, 3L), moveItem(start, 3, 1).map { it.id })
        // Nothing to do: same instance, so callers can tell "unchanged" apart from "reordered".
        assertSame(start, moveItem(start, 1, 1))
    }

    @Test
    fun moveItem_clampsIndicesIntoTheList() {
        val start = tasks(1, 2, 3)

        assertEquals(listOf(2L, 3L, 1L), moveItem(start, 0, 99).map { it.id })
        assertEquals(listOf(3L, 1L, 2L), moveItem(start, 2, -99).map { it.id })
    }

    // --- dragSlot -------------------------------------------------------------------------

    @Test
    fun dragSlot_needsHalfARowToChangeSlotAndClampsToTheEnds() {
        assertEquals(1, dragSlot(index = 1, offsetPx = 0.4f * rowHeight, rowHeightPx = rowHeight, lastIndex = 4))
        assertEquals(2, dragSlot(index = 1, offsetPx = 0.6f * rowHeight, rowHeightPx = rowHeight, lastIndex = 4))
        assertEquals(0, dragSlot(index = 1, offsetPx = -0.6f * rowHeight, rowHeightPx = rowHeight, lastIndex = 4))

        val far = 10f * rowHeight
        assertEquals(0, dragSlot(index = 0, offsetPx = -far, rowHeightPx = rowHeight, lastIndex = 3))
        assertEquals(3, dragSlot(index = 3, offsetPx = far, rowHeightPx = rowHeight, lastIndex = 3))
        // A single-row list can never move.
        assertEquals(0, dragSlot(index = 0, offsetPx = far, rowHeightPx = rowHeight, lastIndex = 0))
        // A degenerate row height must not divide by zero.
        assertEquals(2, dragSlot(index = 2, offsetPx = far, rowHeightPx = 0f, lastIndex = 3))
    }

    // --- settleDragSlot -------------------------------------------------------------------

    @Test
    fun settleDragSlot_paysTheRowBackForTheDistanceItsBaseMoved() {
        val start = tasks(1, 2, 3, 4)

        val down = settleDragSlot(start, index = 1, offsetPx = 0.8f * rowHeight, rowHeightPx = rowHeight)
        assertEquals(2, down.slot)
        assertEquals(listOf(1L, 3L, 2L, 4L), down.items.map { it.id })
        // The invariant: the row's absolute position is the same before and after it changes slot,
        // which is what keeps it under the finger instead of jumping a row.
        assertEquals(1 * rowHeight + 0.8f * rowHeight, down.slot * rowHeight + down.offsetPx, 0.001f)

        val up = settleDragSlot(down.items, index = 2, offsetPx = -0.7f * rowHeight, rowHeightPx = rowHeight)
        assertEquals(1, up.slot)
        assertEquals(listOf(1L, 2L, 3L, 4L), up.items.map { it.id })
        assertEquals(2 * rowHeight - 0.7f * rowHeight, up.slot * rowHeight + up.offsetPx, 0.001f)
    }

    @Test
    fun settleDragSlot_waitsUntilTheSlotIsEarned() {
        val start = tasks(1, 2, 3)

        val untouched = settleDragSlot(start, index = 1, offsetPx = 0.4f * rowHeight, rowHeightPx = rowHeight)
        assertEquals(1, untouched.slot)
        assertEquals(0.4f * rowHeight, untouched.offsetPx, 0.001f)
        assertSame(start, untouched.items)
    }

    @Test
    fun draggingBackToTheStart_restoresTheOrderAndLeavesNoResidualOffset() {
        val start = tasks(1, 2, 3, 4)
        val drag = DragSim(start, id = 2, rowHeight = rowHeight)

        drag.by(0.9f * rowHeight) // earns slot 2
        assertEquals(2, drag.index)
        drag.by(-0.9f * rowHeight) // goes back to slot 1

        assertEquals(listOf(1L, 2L, 3L, 4L), drag.items.map { it.id })
        assertEquals(0f, drag.offset, 0.001f)
        // Nothing moved in the end, so the list must not be written at all.
        assertTrue(sameTaskOrder(start, drag.items))
    }

    @Test
    fun draggingAcrossManyRows_walksOneSlotAtATimeAndEndsWhereTheFingerIs() {
        val start = tasks(1, 2, 3, 4, 5, 6)
        val drag = DragSim(start, id = 1, rowHeight = rowHeight)

        repeat(4) { drag.by(0.9f * rowHeight) }

        assertEquals(4, drag.index)
        assertEquals(listOf(2L, 3L, 4L, 5L, 1L, 6L), drag.items.map { it.id })
        assertEquals(moveItem(start, 0, 4).map { it.id }, drag.items.map { it.id })
        // 3.6 rows of travel in, 3.6 rows down the list: the row never slipped relative to the finger.
        assertEquals(3.6f * rowHeight, drag.index * rowHeight + drag.offset, 0.001f)
    }

    @Test
    fun draggingPastTheEnd_keepsTheOrderAndLetsTheOffsetGrow() {
        val start = tasks(1, 2, 3)
        val drag = DragSim(start, id = 3, rowHeight = rowHeight)

        drag.by(2f * rowHeight)

        assertEquals(2, drag.index)
        assertEquals(listOf(1L, 2L, 3L), drag.items.map { it.id })
        assertEquals(2f * rowHeight, drag.offset, 0.001f)
    }

    // --- dragNeighbours -------------------------------------------------------------------

    @Test
    fun dragNeighbours_readsTheOrderOnScreen() {
        val moved = listOf(2L, 3L, 1L, 4L).map(::task)

        // In the middle: the row it was dropped under and the row it now sits above.
        assertEquals(DragNeighbours(beforeId = 3L, afterId = 4L), dragNeighbours(moved, 1))
        // Dropped at the very top: nothing before it.
        assertEquals(DragNeighbours(beforeId = null, afterId = 3L), dragNeighbours(moved, 2))
        // Dropped at the very bottom: nothing after it.
        assertEquals(DragNeighbours(beforeId = 1L, afterId = null), dragNeighbours(moved, 4))
        // A row that is not there, and a list with nothing to reorder.
        assertNull(dragNeighbours(moved, 99))
        assertNull(dragNeighbours(listOf(task(1)), 1))
    }

    // --- sameTaskOrder --------------------------------------------------------------------

    @Test
    fun sameTaskOrder_comparesIdsNotObjects() {
        val before = tasks(1, 2, 3)
        // Room hands back fresh objects after a write; an edited field is not a reorder.
        val sameIds = listOf(task(1, title = "renamed"), task(2), task(3))

        assertTrue(sameTaskOrder(before, sameIds))
        assertFalse(sameTaskOrder(before, tasks(2, 1, 3)))
        assertFalse(sameTaskOrder(before, tasks(1, 2)))
    }

    // --- helpers --------------------------------------------------------------------------

    private fun task(id: Long, title: String = "task $id"): Task = Task(
        id = id,
        title = title,
        notes = "",
        dueAt = null,
        allDay = false,
        importance = Importance.None,
        reminderAt = null,
        rrule = null,
        doneAt = null,
        sortOrder = id * 1024,
        createdAt = Instant.EPOCH,
        updatedAt = Instant.EPOCH,
    )

    private fun tasks(vararg ids: Long): List<Task> = ids.map { task(it) }

    /**
     * A drag driven the way [TaskListContent] drives it: offset in, one slot decision out.
     *
     * Deliberately the same three lines as the gesture callbacks, so a change to the invariant has
     * to be made in both places.
     */
    private class DragSim(start: List<Task>, private val id: Long, private val rowHeight: Float) {
        var items: List<Task> = start
            private set
        var offset: Float = 0f
            private set

        val index: Int get() = items.indexOfFirst { it.id == id }

        fun by(deltaY: Float) {
            offset += deltaY
            val moved = settleDragSlot(items, index, offset, rowHeight)
            items = moved.items
            offset = moved.offsetPx
        }
    }
}
