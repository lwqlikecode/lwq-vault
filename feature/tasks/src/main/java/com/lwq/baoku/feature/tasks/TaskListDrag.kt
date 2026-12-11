package com.lwq.baoku.feature.tasks

import com.lwq.baoku.core.data.model.Task
import kotlin.math.roundToInt

/**
 * The pure half of drag reordering: which slot a drag points at, and what the displayed order
 * does when the row reaches it.
 *
 * The list drags by **reordering its own local copy**, not by painting a vertical shift on the
 * neighbours. A shift is only a picture of the intended result — the rows never actually move,
 * so the instant the finger is lifted (or Room answers a frame or two later) there are two
 * disagreeing truths and the list jumps. Reordering for real, and paying the finger back exactly
 * the distance its row just travelled, leaves one truth and one invariant:
 *
 *     index * rowHeight + offset == slot * rowHeight + newOffset
 *
 * Every function here preserves it. Nothing in this file touches Compose, the repository or
 * Android, so the maths is testable on the JVM.
 */

/** Where a drag that started at [index] points right now, clamped into a list of [lastIndex]. */
internal fun dragSlot(index: Int, offsetPx: Float, rowHeightPx: Float, lastIndex: Int): Int {
    if (rowHeightPx <= 0f || lastIndex < 0) return index
    return (index + (offsetPx / rowHeightPx).roundToInt()).coerceIn(0, lastIndex)
}

/** One reorder step under the finger: the new order, the row's new index, its paid-off offset. */
internal data class DragSlotMove<T>(
    val items: List<T>,
    val slot: Int,
    val offsetPx: Float,
)

/**
 * Reorders [items] if the offset on the row at [index] has earned a new slot.
 *
 * Returns the same list instance and the same offset when it has not, so callers can write back
 * unconditionally and still know whether anything happened.
 */
internal fun <T> settleDragSlot(
    items: List<T>,
    index: Int,
    offsetPx: Float,
    rowHeightPx: Float,
): DragSlotMove<T> {
    if (index !in items.indices) return DragSlotMove(items, index, offsetPx)
    val slot = dragSlot(index, offsetPx, rowHeightPx, items.lastIndex)
    if (slot == index) return DragSlotMove(items, index, offsetPx)
    return DragSlotMove(
        items = moveItem(items, index, slot),
        slot = slot,
        // Exactly the distance the row's base just moved: subtracted because moving down means
        // the row's resting place is now lower on the screen than the finger's target was.
        offsetPx = offsetPx - (slot - index) * rowHeightPx,
    )
}

/** [items] with the entry at [from] moved to [to]; both indices are clamped into range. */
internal fun <T> moveItem(items: List<T>, from: Int, to: Int): List<T> {
    if (items.size < 2) return items
    val start = from.coerceIn(0, items.lastIndex)
    val end = to.coerceIn(0, items.lastIndex)
    if (start == end) return items
    // Removal first, then insert at `end`: the removal already shifted everything after
    // `start` left by one, which is what makes the same `end` correct in both directions.
    return items.toMutableList().apply { add(end, removeAt(start)) }
}

/**
 * The two neighbours `id` now sits between, in the form the repository's `reorder` wants them.
 *
 * `null` means "nothing to write": the row is not in [items], or it is the only one there.
 */
internal fun dragNeighbours(items: List<Task>, id: Long): DragNeighbours? {
    val at = items.indexOfFirst { it.id == id }
    if (at < 0 || items.size < 2) return null
    return DragNeighbours(
        beforeId = items.getOrNull(at - 1)?.id,
        afterId = items.getOrNull(at + 1)?.id,
    )
}

/** What the repository's reorder call names the neighbours of the moved row. */
internal data class DragNeighbours(val beforeId: Long?, val afterId: Long?)

/**
 * Whether two lists would render in the same order.
 *
 * Compared by id rather than by instance or content: the database hands back new `Task` objects
 * after a write, and a row's fields changing (a checkbox tick) is not a reorder.
 */
internal fun sameTaskOrder(a: List<Task>, b: List<Task>): Boolean {
    if (a.size != b.size) return false
    for (index in a.indices) {
        if (a[index].id != b[index].id) return false
    }
    return true
}
