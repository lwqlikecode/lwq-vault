package com.lwq.baoku.feature.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lwq.baoku.core.data.model.Task
import com.lwq.baoku.core.data.model.TaskFilter
import com.lwq.baoku.core.designsystem.LwqLayoutMode
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.ListPaneWidth
import com.lwq.baoku.core.designsystem.components.BaBrandLogo
import com.lwq.baoku.core.designsystem.components.LwqChips
import com.lwq.baoku.core.designsystem.components.LwqEmptyState
import com.lwq.baoku.core.designsystem.components.LwqFab
import com.lwq.baoku.core.designsystem.components.LwqSearchField
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset
import com.lwq.baoku.core.designsystem.rememberLwqLayoutMode
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Tasks

/**
 * Task list.
 *
 * On [LwqLayoutMode.Expanded] this becomes two panes — the list keeps a fixed
 * [ListPaneWidth] and the detail fills the rest — so tapping a row must not navigate;
 * it just selects. On the narrower tiers the same tap pushes the detail destination.
 */
@Composable
fun TasksScreen(
    onOpenTask: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val vm: TaskListViewModel = viewModel(factory = TaskListViewModel.factory(context.applicationContext))
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()

    val mode = rememberLwqLayoutMode()
    val twoPane = mode == LwqLayoutMode.Expanded
    val focusManager = LocalFocusManager.current
    // The pane itself takes focus back when a sheet closes. Clearing focus alone is not
    // enough: the dialog's window owns input focus while it is up, and when it goes away
    // the window hands focus to the first focusable node - which is the search field, so
    // the keyboard reappeared over the list.
    val listFocus = remember { FocusRequester() }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    // The list is a create-only entry point (editing lives on the detail page), so the sheet's
    // `initial` is always null here. The 今天 default is snapshotted when the sheet opens, the
    // same way the task itself would be: reading `filter` live would rewrite the open editor
    // if the user switched tabs behind it.
    var editorOpen by remember { mutableStateOf(false) }
    var editorDefaultsToday by remember { mutableStateOf(false) }

    val openCreateSheet: () -> Unit = {
        editorDefaultsToday = filter == TaskFilter.Today
        editorOpen = true
    }

    // A request, not a teardown: the sheet plays its exit first and reports back through
    // onExited. Only the IME is dropped here — it belongs to the dialog window, so letting it
    // go now means the keyboard is already on its way down while the card fades.
    val closeSheet: () -> Unit = {
        editorOpen = false
        focusManager.clearFocus()
    }

    val onTaskClick: (Task) -> Unit = { task ->
        if (twoPane) selectedId = task.id else onOpenTask(task.id)
    }

    val listPane: @Composable (Modifier) -> Unit = { paneModifier ->
        TaskListPane(
            tasks = tasks,
            filter = filter,
            query = query,
            notice = notice,
            selectedId = if (twoPane) selectedId else null,
            onFilter = vm::setFilter,
            onQuery = vm::setQuery,
            // Completing a task is not a flag flip: a recurring row advances instead. The view
            // model is the one that knows how, so the row hands it the whole task.
            onToggle = { task -> vm.setDone(task, !task.isDone) },
            onClick = onTaskClick,
            onReorder = vm::reorder,
            onCreate = openCreateSheet,
            focusRequester = listFocus,
            modifier = paneModifier,
        )
    }

    Box(modifier.fillMaxSize()) {
        if (twoPane) {
            Row(Modifier.fillMaxSize()) {
                listPane(Modifier.width(ListPaneWidth.dp).fillMaxHeight())
                Box(
                    Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(LocalLwqTokens.current.colors.divider),
                )
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    val id = selectedId
                    if (id == null) {
                        LwqEmptyState(
                            title = "选一条待办",
                            subtitle = "右侧会显示它的详情",
                            icon = MiuixIcons.Regular.Tasks,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    } else {
                        // No back affordance: in two-pane mode the detail is not a
                        // navigation destination, it is the other half of this screen.
                        TaskDetailContent(
                            taskId = id,
                            onBack = null,
                            onDeleted = { selectedId = null },
                        )
                    }
                }
            }
        } else {
            listPane(Modifier.fillMaxSize())
        }
    }

    TaskEditorSheet(
        visible = editorOpen,
        initial = null,
        defaultDueToday = editorDefaultsToday,
        onDismiss = closeSheet,
        onSave = { draft ->
            vm.create(
                title = draft.title,
                notes = draft.notes,
                dueAt = draft.dueAt,
                allDay = draft.allDay,
                importance = draft.importance,
                reminderAt = draft.reminderAt,
                rrule = draft.rrule,
            )
            closeSheet()
        },
        // Focus comes back only here, once the dialog window has actually left the composition
        // (the host fires this a frame after unmounting). Asking for it while the window was
        // still up is how the request used to be swallowed and the keyboard reappeared over the
        // list instead of the pane.
        onExited = {
            focusManager.clearFocus()
            listFocus.requestFocus()
        },
    )
}

@Composable
private fun TaskListPane(
    tasks: List<Task>,
    filter: TaskFilter,
    query: String,
    /** A completion that wrote nothing, in words. `null` while there is nothing to say. */
    notice: String?,
    selectedId: Long?,
    onFilter: (TaskFilter) -> Unit,
    onQuery: (String) -> Unit,
    onToggle: (Task) -> Unit,
    onClick: (Task) -> Unit,
    onReorder: (Long, Long?, Long?) -> Unit,
    onCreate: () -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalLwqTokens.current
    val inset = LocalBottomBarInset.current
    val skin = LocalLwqSkin.current
    val filters = TaskFilter.entries

    Column(
        modifier = modifier
            .focusRequester(focusRequester)
            .focusable(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The one brand position in the app: the title row is composed once per layout
            // tier, so Compact, Medium's single pane and Expanded's left pane show one logo.
            when (skin) {
                LwqSkin.BlueArchive -> BaBrandLogo(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(max = 60.dp),
                    contentDescription = "lwq的宝库",
                )
                LwqSkin.Material3, LwqSkin.Miuix -> {
                    LwqText(
                        text = "待办",
                        fontSize = 27.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.weight(1f))
                }
            }
            if (tasks.isNotEmpty()) {
                if (skin == LwqSkin.BlueArchive) Spacer(Modifier.width(12.dp))
                LwqText(
                    text = "${tasks.count { !it.isDone }} 项",
                    fontSize = 13.sp,
                    color = tokens.colors.textSecondary,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        LwqSearchField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(10.dp))
        LwqChips(
            labels = filters.map { it.label },
            selectedIndex = filters.indexOf(filter),
            onSelect = { index -> onFilter(filters[index]) },
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(6.dp))
        // A completion that changed nothing must still be visible somewhere: the row is back to
        // its old state, so without this line the tap looks like it was ignored.
        if (notice != null) {
            LwqText(
                text = notice,
                fontSize = 12.sp,
                color = tokens.colors.danger,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }

        Box(Modifier.weight(1f)) {
            if (tasks.isEmpty()) {
                LwqEmptyState(
                    title = emptyTitle(filter, query.isNotBlank()),
                    subtitle = emptySubtitle(filter, query.isNotBlank()),
                    icon = MiuixIcons.Regular.Tasks,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                TaskListContent(
                    tasks = tasks,
                    selectedId = selectedId,
                    onToggle = onToggle,
                    onClick = onClick,
                    onReorder = onReorder,
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        // Keeps the last row clear of both the FAB and the floating bar;
                        // the list itself still fills the pane so rows scroll underneath.
                        bottom = inset + 96.dp,
                    ),
                )
            }
            LwqFab(
                onClick = onCreate,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = inset + 20.dp),
                contentDescription = "新建待办",
            )
        }
    }
}

private fun emptyTitle(filter: TaskFilter, searching: Boolean): String = when {
    searching -> "没有匹配的待办"
    filter == TaskFilter.Completed -> "还没有完成的事项"
    filter == TaskFilter.Important -> "没有标记为重要的待办"
    filter == TaskFilter.Today -> "今天没有待办"
    filter == TaskFilter.Scheduled -> "还没有安排时间的待办"
    else -> "还没有待办"
}

private fun emptySubtitle(filter: TaskFilter, searching: Boolean): String = when {
    searching -> "换个词试试"
    filter == TaskFilter.Completed -> "完成后会出现在这里"
    filter == TaskFilter.Today -> "点右下角的 + 新建一条"
    else -> "点右下角的 + 开始"
}
