package com.lwq.baoku.feature.tasks

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.lwq.baoku.core.data.dueBucket
import com.lwq.baoku.core.data.dueLabel
import com.lwq.baoku.core.data.model.DueBucket
import com.lwq.baoku.core.data.model.Importance
import com.lwq.baoku.core.data.model.Task
import com.lwq.baoku.core.designsystem.components.LwqCheck
import com.lwq.baoku.core.designsystem.components.LwqIcon
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.designsystem.theme.LwqMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Favorites

/** Every row is the same height, which is what makes the drag maths a division. */
internal val TaskRowHeight = 64.dp

/** How close to a viewport edge the finger must get before the list scrolls on its own. */
private val DragEdgeHeight = 72.dp

/**
 * Scroll speed at the very edge, per frame.
 *
 * Ramps linearly from zero at [DragEdgeHeight] to this at the edge itself, so a finger just
 * inside the zone nudges and a finger pinned to the edge moves — one fixed speed would make
 * precise drops near the edge impossible.
 */
private val DragEdgeMaxScroll = 14.dp

/**
 * How long a locally built order may outlive the write that justifies it.
 *
 * Releasing on the first matching emission is the normal path; this is only the way out when the
 * write did not land (a failed transaction, a filter the moved row no longer matches). Without a
 * bound, a single lost write would freeze the list on an order the database disagrees with and
 * every later external change would be hidden behind it.
 */
private const val ExternalOrderGraceMillis = 800L

/**
 * A row that has been let go, and the offset it was let go at.
 *
 * The dragged row's list position is already its final slot by the time this exists, so the only
 * thing left to animate is the finger's leftover travel. Kept out of the drag state on purpose:
 * the drag is over, but the row must not snap home.
 */
private data class DropAnimation(
    val id: Long,
    val startOffsetPx: Float,
    /** Tells two drops of the same row apart, so a stale settle cannot clear a newer one. */
    val serial: Long,
)

@Composable
internal fun TaskRow(
    task: Task,
    onToggle: (Task) -> Unit,
    onClick: (Task) -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    dragging: Boolean = false,
) {
    val tokens = LocalLwqTokens.current
    val shape = RoundedCornerShape(tokens.shapes.medium)
    val bucket = task.dueBucket()
    val due = task.dueLabel()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                color = when {
                    // Lifted row reads brighter than the rest: at 1.015 scale the drag was
                    // technically animating but visually indistinguishable from a scroll.
                    dragging -> tokens.colors.elevated
                    selected -> tokens.colors.primaryContainer
                    else -> tokens.colors.surface
                },
                shape = shape,
            )
            .clickable(onClick = { onClick(task) })
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LwqCheck(
            checked = task.isDone,
            onCheckedChange = { onToggle(task) },
        )
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            LwqText(
                text = task.title,
                fontSize = 15.sp,
                fontWeight = if (task.isDone) FontWeight.Normal else FontWeight.Medium,
                color = if (task.isDone) tokens.colors.textSecondary else tokens.colors.textPrimary,
                style = if (task.isDone) {
                    TextStyle(textDecoration = TextDecoration.LineThrough)
                } else {
                    null
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (due.isNotEmpty() || task.notes.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (due.isNotEmpty()) {
                        LwqText(
                            text = due,
                            fontSize = 12.sp,
                            color = when (bucket) {
                                // A late task must not look like a merely scheduled one,
                                // and "today" is the only bucket that needs an accent.
                                DueBucket.Overdue -> tokens.colors.danger
                                DueBucket.Today -> tokens.colors.primary
                                else -> tokens.colors.textSecondary
                            },
                        )
                    }
                    if (due.isNotEmpty() && task.notes.isNotEmpty()) {
                        LwqText("  ·  ", fontSize = 12.sp, color = tokens.colors.textSecondary)
                    }
                    if (task.notes.isNotEmpty()) {
                        LwqText(
                            text = task.notes.lineSequence().first().trim(),
                            fontSize = 12.sp,
                            color = tokens.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (task.importance != Importance.None) {
            Spacer(Modifier.width(8.dp))
            LwqIcon(
                icon = MiuixIcons.Regular.Favorites,
                size = 15.dp,
                tint = if (task.importance == Importance.High) {
                    tokens.colors.primary
                } else {
                    tokens.colors.textSecondary.copy(alpha = 0.55f)
                },
            )
        }
    }
}

/**
 * The task list, with long-press drag reordering.
 *
 * Rows are a fixed height on purpose: the drop target is `index + round(offset / rowHeight)`,
 * which is exact only if rows are uniform. Titles are therefore single-line here and readable in
 * full in the detail view.
 *
 * A drag does not paint a shift on the neighbours — it *reorders the list it is showing*. The
 * dragged row's base position therefore changes for real, and the moment it does, its offset is
 * reduced by exactly that distance (see [settleDragSlot]), so the row under the finger does not
 * move on the frame it changes slot. Everything else follows from that single invariant: the
 * neighbours slide because `Modifier.animateItem` sees their placement change, the drop only has
 * the finger's leftover travel left to settle, and by the time the row is let go the list already
 * shows the result the database is about to be asked for.
 *
 * The one thing the local order must not do is outlive its write silently, so it is handed back
 * to `tasks` as soon as Room emits the same order — or after [ExternalOrderGraceMillis] if it
 * never does.
 *
 * The gesture block is created once per (rowHeight, listState) — Compose does not rebuild
 * `pointerInput` on recomposition — so everything it reads after that (the row's id, the current
 * list, the reorder callback) goes through state or `rememberUpdatedState`. Reading a captured
 * plain value froze the start index at creation time and was exactly the bug that made the
 * floating bead drag skip its callback in round 28.
 */
@Composable
internal fun TaskListContent(
    tasks: List<Task>,
    selectedId: Long?,
    onToggle: (Task) -> Unit,
    onClick: (Task) -> Unit,
    onReorder: (id: Long, beforeId: Long?, afterId: Long?) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val skin = LocalLwqSkin.current
    val rowHeightPx = with(LocalDensity.current) { TaskRowHeight.toPx() }

    // The order the finger has built, or `null` while the repository owns the order. Non-null
    // means "the list is showing something the database has not confirmed yet".
    var localTasks by remember { mutableStateOf<List<Task>?>(null) }
    // What a cancel has to put back: the order the drag started from.
    var dragStartTasks by remember { mutableStateOf<List<Task>>(emptyList()) }
    // Identity, not index. The index of the dragged row changes under the finger the moment the
    // list reorders, so an index would stop matching its own row halfway through the drag.
    var activeDragId by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    // Finger position inside the list's viewport, accumulated from the drag deltas rather than
    // read from `change.position`: the dragged row carries a translationY, so the pointer's
    // coordinate inside the (translated) node is not the visual position we need.
    var dragPointerY by remember { mutableFloatStateOf(0f) }
    var drop by remember { mutableStateOf<DropAnimation?>(null) }
    var dropSerial by remember { mutableLongStateOf(0L) }
    val listState = rememberLazyListState()

    val latestTasks by rememberUpdatedState(tasks)
    val latestOnReorder by rememberUpdatedState(onReorder)

    val edgePx = with(LocalDensity.current) { DragEdgeHeight.toPx() }
    val maxScrollPx = with(LocalDensity.current) { DragEdgeMaxScroll.toPx() }

    val displayed = localTasks ?: tasks

    // Keyed by the drop, not by the row: `Animatable` is created during composition, so the very
    // first frame of the settle already draws the offset the row was released at. Snapping it to
    // the start value from inside an effect instead would paint one frame at zero first.
    val dropOffset = remember(drop?.serial) {
        Animatable(drop?.startOffsetPx ?: 0f)
    }
    LaunchedEffect(drop?.serial, skin) {
        val settling = drop ?: return@LaunchedEffect
        dropOffset.animateTo(0f, LwqMotion.content(skin))
        if (drop?.serial == settling.serial) drop = null
    }

    // Hands the order back to the database.
    LaunchedEffect(localTasks, tasks, activeDragId, drop) {
        val local = localTasks ?: return@LaunchedEffect
        // While the finger is down, or while the drop is still settling, the local order is the
        // one the user is looking at — this is not the moment to reconcile anything.
        if (activeDragId != null || drop != null) return@LaunchedEffect
        if (!sameTaskOrder(local, tasks)) {
            // Room has not caught up. Its answer normally arrives first and restarts this
            // effect, which is why the wait is keyed on `tasks` rather than polled.
            delay(ExternalOrderGraceMillis)
            if (localTasks !== local) return@LaunchedEffect
        }
        localTasks = null
    }

    // One reorder step: if the offset has earned the row a new slot, the list moves and the
    // offset is paid back by exactly what the row's base position gained.
    val reconcileSlot: () -> Unit = {
        val id = activeDragId
        val list = localTasks
        if (id != null && list != null) {
            val from = list.indexOfFirst { it.id == id }
            val moved = settleDragSlot(list, from, dragOffset, rowHeightPx)
            if (moved.items !== list) {
                localTasks = moved.items
                dragOffset = moved.offsetPx
            }
        }
    }

    // Auto-scroll while a drag is held near an edge.
    //
    // Two things have to happen together, which is why this is a frame loop rather than a
    // one-shot scroll: the list scrolls, and the drag offset is compensated by exactly that
    // amount. Without the compensation the dragged row scrolls away from the finger and the
    // drop target ends up somewhere the user never pointed at. `scrollBy` returns how far it
    // actually moved, so a list already at its end simply consumes 0 and nothing drifts.
    // A scroll can also earn the row a new slot, so the same step runs afterwards.
    LaunchedEffect(activeDragId, listState) {
        if (activeDragId == null) return@LaunchedEffect
        while (isActive) {
            val viewport = listState.layoutInfo.viewportSize.height.toFloat()
            val step = when {
                viewport <= 0f -> 0f
                dragPointerY < edgePx -> -maxScrollPx * ((edgePx - dragPointerY) / edgePx)
                dragPointerY > viewport - edgePx ->
                    maxScrollPx * ((dragPointerY - (viewport - edgePx)) / edgePx)
                else -> 0f
            }
            if (step != 0f) {
                val consumed = listState.scrollBy(step)
                if (consumed != 0f) {
                    dragOffset -= consumed
                    reconcileSlot()
                }
            }
            withFrameNanos { }
        }
    }

    LazyColumn(
        modifier = modifier,
        state = listState,
        contentPadding = contentPadding,
    ) {
        items(items = displayed, key = { it.id }) { task ->
            val rowId = task.id
            val isDragging = rowId == activeDragId
            val isSettling = rowId == drop?.id
            val lifted = isDragging || isSettling
            val latestRowId = rememberUpdatedState(rowId)
            // Read inside `graphicsLayer` so the scale animates without recomposing the row.
            val lift = animateFloatAsState(
                targetValue = if (lifted) 1.02f else 1f,
                animationSpec = LwqMotion.content(skin),
                label = "rowLift",
            )

            TaskRow(
                task = task,
                onToggle = onToggle,
                onClick = onClick,
                selected = rowId == selectedId,
                dragging = isDragging,
                modifier = Modifier
                    // The neighbours move because their placement really changed, not because a
                    // shift was painted over them. The lifted row opts out: its movement is the
                    // drag offset, and animating placement on top of it would count the travel
                    // twice. `null` means "no placement animation" — toggling the modifier
                    // itself would restructure the item mid-gesture.
                    .animateItem(placementSpec = if (isDragging) null else LwqMotion.content(skin))
                    .height(TaskRowHeight)
                    // Above its neighbours while it is lifted and while it settles home; a
                    // dropping row that fell behind the others would look like it was inserted
                    // rather than landed.
                    .zIndex(if (lifted) 1f else 0f)
                    .graphicsLayer {
                        translationY = when {
                            isDragging -> dragOffset
                            isSettling -> dropOffset.value
                            else -> 0f
                        }
                        scaleX = lift.value
                        scaleY = lift.value
                    }
                    .pointerInput(rowHeightPx, listState) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                // A new gesture owns the offsets. Letting the previous drop's
                                // effect run would clear this drag's state or, worse, leave the
                                // last drop's residual offset on a row that is no longer lifting.
                                drop = null
                                val base = localTasks ?: latestTasks
                                dragStartTasks = base
                                localTasks = base
                                dragOffset = 0f
                                activeDragId = latestRowId.value
                                // Row top in viewport coordinates. Safe at start: the row has
                                // no translation yet.
                                val from = base.indexOfFirst { it.id == latestRowId.value }
                                val rowTop = listState.layoutInfo.visibleItemsInfo
                                    .firstOrNull { it.index == from }
                                    ?.offset?.toFloat() ?: 0f
                                dragPointerY = rowTop + rowHeightPx / 2f
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                dragOffset += amount.y
                                dragPointerY += amount.y
                                reconcileSlot()
                            },
                            onDragEnd = {
                                val id = activeDragId
                                val settledOrder = localTasks
                                if (id != null && settledOrder != null) {
                                    dropSerial += 1
                                    // The row is already rendered at its final slot; what is
                                    // left is the finger's last bit of travel, settled to zero.
                                    drop = DropAnimation(id, dragOffset, dropSerial)
                                    if (!sameTaskOrder(dragStartTasks, settledOrder)) {
                                        // Neighbours come from the list on screen, so the write
                                        // is "put it between what it is between now".
                                        dragNeighbours(settledOrder, id)?.let { neighbours ->
                                            latestOnReorder(
                                                id,
                                                neighbours.beforeId,
                                                neighbours.afterId,
                                            )
                                        }
                                    }
                                }
                                activeDragId = null
                                dragOffset = 0f
                            },
                            onDragCancel = {
                                val id = activeDragId
                                if (id != null) {
                                    // A cancel writes nothing: the list goes back to the order
                                    // the drag started in, and only the residual offset is
                                    // animated out (by `animateItem` and by the drop offset).
                                    localTasks = dragStartTasks
                                    dropSerial += 1
                                    drop = DropAnimation(id, dragOffset, dropSerial)
                                }
                                activeDragId = null
                                dragOffset = 0f
                            },
                        )
                    },
            )
        }
    }
}
