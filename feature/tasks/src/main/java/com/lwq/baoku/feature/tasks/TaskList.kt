package com.lwq.baoku.feature.tasks

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import kotlin.math.roundToInt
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
 * Rows are a fixed height on purpose: the drop target is
 * `startIndex + round(dragOffset / rowHeight)`, which is exact only if rows are
 * uniform. Titles are therefore single-line here and readable in full in the detail
 * view.
 *
 * The gesture block is created once per (size, rowHeight) — Compose does not rebuild
 * `pointerInput` on recomposition — so everything it reads after that (the row index,
 * the current list, the reorder callback) goes through `rememberUpdatedState`. Reading
 * them directly froze the start index at creation time and was exactly the bug that
 * made the floating bead drag skip its callback in round 28.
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

    var draggingIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    // Finger position inside the list's viewport, accumulated from the drag deltas rather than
    // read from `change.position`: the dragged row carries a translationY, so the pointer's
    // coordinate inside the (translated) node is not the visual position we need.
    var dragPointerY by remember { mutableFloatStateOf(0f) }
    val listState = rememberLazyListState()

    val latestTasks by rememberUpdatedState(tasks)
    val latestOnReorder by rememberUpdatedState(onReorder)

    val edgePx = with(LocalDensity.current) { DragEdgeHeight.toPx() }
    val maxScrollPx = with(LocalDensity.current) { DragEdgeMaxScroll.toPx() }

    // Auto-scroll while a drag is held near an edge.
    //
    // Two things have to happen together, which is why this is a frame loop rather than a
    // one-shot scroll: the list scrolls, and the drag offset is compensated by exactly that
    // amount. Without the compensation the dragged row scrolls away from the finger and the
    // drop target, which is derived from dragOffset, ends up somewhere the user never pointed
    // at. `scrollBy` returns how far it actually moved, so a list already at its end simply
    // consumes 0 and nothing drifts.
    LaunchedEffect(draggingIndex, listState) {
        if (draggingIndex < 0) return@LaunchedEffect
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
                if (consumed != 0f) dragOffset -= consumed
            }
            withFrameNanos { }
        }
    }

    LazyColumn(
        modifier = modifier,
        state = listState,
        contentPadding = contentPadding,
    ) {
        itemsIndexed(items = tasks, key = { _, task -> task.id }) { index, task ->
            val isDragging = index == draggingIndex
            val targetIndex = if (draggingIndex >= 0) {
                (draggingIndex + (dragOffset / rowHeightPx).roundToInt())
                    .coerceIn(0, tasks.lastIndex)
            } else {
                -1
            }
            // Rows the dragged one has passed slide one slot out of the way, so the
            // list shows the would-be result before the finger is lifted.
            val shiftPx = when {
                draggingIndex < 0 || isDragging -> 0f
                draggingIndex < index && index <= targetIndex -> -rowHeightPx
                targetIndex <= index && index < draggingIndex -> rowHeightPx
                else -> 0f
            }
            val animatedShift by animateFloatAsState(
                targetValue = shiftPx,
                animationSpec = LwqMotion.content(skin),
                label = "rowShift",
            )

            val latestIndex by rememberUpdatedState(index)

            TaskRow(
                task = task,
                onToggle = onToggle,
                onClick = onClick,
                selected = task.id == selectedId,
                dragging = isDragging,
                modifier = Modifier
                    .height(TaskRowHeight)
                    .zIndex(if (isDragging) 1f else 0f)
                    .graphicsLayer {
                        translationY = if (isDragging) dragOffset else animatedShift
                        if (isDragging) {
                            scaleX = 1.02f
                            scaleY = 1.02f
                        }
                    }
                    .pointerInput(tasks.size, rowHeightPx) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                draggingIndex = latestIndex
                                dragOffset = 0f
                                // Row top in viewport coordinates. Safe at start: the row has
                                // no translation yet.
                                val rowTop = listState.layoutInfo.visibleItemsInfo
                                    .firstOrNull { it.index == latestIndex }
                                    ?.offset?.toFloat() ?: 0f
                                dragPointerY = rowTop + rowHeightPx / 2f
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                dragOffset += amount.y
                                dragPointerY += amount.y
                            },
                            onDragEnd = {
                                val from = draggingIndex
                                // Capture the offset before clearing it: the drop target is
                                // derived from it, and resetting first would make every
                                // drag resolve to "same position" and never reorder.
                                val offset = dragOffset
                                val list = latestTasks
                                draggingIndex = -1
                                dragOffset = 0f
                                if (from in list.indices) {
                                    val to = (from + (offset / rowHeightPx).roundToInt())
                                        .coerceIn(0, list.lastIndex)
                                    if (to != from) {
                                        val remaining = list.toMutableList().apply { removeAt(from) }
                                        latestOnReorder(
                                            list[from].id,
                                            remaining.getOrNull(to - 1)?.id,
                                            remaining.getOrNull(to)?.id,
                                        )
                                    }
                                }
                            },
                            onDragCancel = {
                                draggingIndex = -1
                                dragOffset = 0f
                            },
                        )
                    },
            )
        }
    }
}
