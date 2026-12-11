package com.lwq.baoku.feature.corpus

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lwq.baoku.core.data.model.CorpusEntry
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqDialogSheet
import com.lwq.baoku.core.designsystem.components.LwqEmptyState
import com.lwq.baoku.core.designsystem.components.LwqFab
import com.lwq.baoku.core.designsystem.components.LwqIconButton
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Favorites
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val StampFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

/**
 * The corpus list.
 *
 * One card per saved text, newest first, each with its own actions. There is no search,
 * no tag and no sort control: the feature's whole promise is "what you wrote is still
 * here, one line at a time", and each of those controls would be a second thing to
 * maintain before the first one is proven.
 *
 * The only clipboard interaction is **writing** — "复制" puts the entry back on the system
 * clipboard so it can be pasted elsewhere. Reading the clipboard is what Android 10+
 * restricts to the focused app or the default IME, and nothing here reads it.
 *
 * [onBack] is required because this screen has exactly one door: it is pushed from the toolbox
 * grid, so it is always a sub-page — the bottom bar is hidden here in Compact and the title row
 * carries the app's only visible way back. Making it non-optional is the point: a corpus list with
 * no back action would be a dead end that only the system gesture could leave.
 */
@Composable
fun CorpusScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val vm: CorpusViewModel = viewModel(factory = CorpusViewModel.factory(context.applicationContext))
    val entries by vm.entries.collectAsStateWithLifecycle()

    val tokens = LocalLwqTokens.current
    val inset = LocalBottomBarInset.current
    val zone = remember { ZoneId.systemDefault() }

    // Content and visibility are two variables on purpose: the entry being edited/deleted is
    // kept until the sheet has finished leaving (onExited), because collapsing them into
    // `editing != null` unmounts the editor the instant it closes — and a half-typed body goes
    // with it, so the next open reads as an empty 新增 rather than the row the user tapped.
    var editing by remember { mutableStateOf<CorpusEntry?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<CorpusEntry?>(null) }
    var deletingOpen by remember { mutableStateOf(false) }
    var clearOpen by remember { mutableStateOf(false) }
    // The count is snapshotted when 清空 is tapped: reading `entries.size` live would show
    // "0 条会全部删除" during the fade, because the table is already empty by then.
    var clearCount by remember { mutableStateOf(0) }
    var copiedId by remember { mutableStateOf<Long?>(null) }

    // The "已复制" label is a receipt, not a state: it goes away on its own.
    LaunchedEffect(copiedId) {
        if (copiedId != null) {
            delay(1500)
            copiedId = null
        }
    }

    val copyEntry: (CorpusEntry) -> Unit = { entry ->
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        manager?.setPrimaryClip(ClipData.newPlainText("语料库", entry.text))
        copiedId = entry.id
    }

    Box(modifier.fillMaxSize()) {
        // A LazyColumn, same choice as the task list: a corpus grows one saved line at a
        // time and is exactly the kind of list that ends up with hundreds of rows. A
        // scrolling Column would recompose every card on each change.
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp),
        ) {
            // Header/empty/footer carry explicit keys: without them LazyColumn assigns
            // positional keys, so an empty <-> non-empty switch reuses the same slots and the
            // header's own state (`entries.size` text, 清空 button) is thrown away and rebuilt.
            item(key = "corpus-header") {
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    LwqIconButton(
                        icon = MiuixIcons.Regular.Back,
                        onClick = onBack,
                        contentDescription = "返回",
                    )
                    Spacer(Modifier.width(8.dp))
                    LwqText(text = "语料库", fontSize = 27.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    if (entries.isNotEmpty()) {
                        LwqButton(
                            onClick = {
                                clearCount = entries.size
                                clearOpen = true
                            },
                            label = "清空",
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                LwqText(
                    text = if (entries.isEmpty()) {
                        "自己往里写，按条分开"
                    } else {
                        "${entries.size} 条 · 最新在最上面"
                    },
                    fontSize = 12.sp,
                    color = tokens.colors.textSecondary,
                )
                Spacer(Modifier.height(14.dp))
            }

            if (entries.isEmpty()) {
                // Its own key and its own animateItem: the empty state fades in/out instead of
                // being swapped in place with the first real row.
                item(key = "corpus-empty") {
                    Column(Modifier.animateItem()) {
                        LwqEmptyState(
                            title = "还没有语料",
                            subtitle = "把想留住的句子存进来，每一条都单独成条。",
                            icon = MiuixIcons.Regular.Favorites,
                        )
                    }
                }
            } else {
                // Card + its bottom gap live in one container so animateItem() moves the whole
                // row: a delete closes the gap instead of leaving a spacer behind, and an
                // insert makes room before the card appears.
                items(entries, key = { it.id }) { entry ->
                    Column(Modifier.animateItem()) {
                        CorpusCard(
                            entry = entry,
                            stamp = entry.createdAt.atZone(zone).format(StampFormat),
                            copied = copiedId == entry.id,
                            onCopy = { copyEntry(entry) },
                            onEdit = {
                                editing = entry
                                editorOpen = true
                            },
                            onDelete = {
                                deleting = entry
                                deletingOpen = true
                            },
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }

            // Room for the FAB plus the floating nav bar, so the last row is never under either.
            item(key = "corpus-footer") {
                Spacer(Modifier.height(inset + 96.dp))
            }
        }

        LwqFab(
            onClick = {
                editing = null
                editorOpen = true
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = inset + 24.dp),
            contentDescription = "新增语料",
        )
    }

    CorpusEditorSheet(
        visible = editorOpen,
        initial = editing,
        onDismiss = { editorOpen = false },
        onSave = { text, note ->
            val target = editing
            if (target == null) vm.add(text, note) else vm.update(target.id, text, note)
            editorOpen = false
        },
        // Only now is the row handed back: the editor's own fields are seeded from it, and the
        // sheet reads them for as long as it is on screen, exit animation included.
        onExited = { editing = null },
    )

    // Delete asks first: a corpus row is text the user cannot retype from memory.
    LwqDialogSheet(
        visible = deletingOpen && deleting != null,
        onDismiss = { deletingOpen = false },
        onExited = { deleting = null },
    ) {
        val pendingDelete = deleting
        if (pendingDelete != null) {
            LwqText(text = "删除这一条？", fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            LwqText(text = "删除后不可恢复。", fontSize = 12.sp, color = tokens.colors.textSecondary)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                LwqButton(onClick = { deletingOpen = false }, label = "取消")
                Spacer(Modifier.width(10.dp))
                LwqButton(
                    onClick = {
                        vm.delete(pendingDelete.id)
                        deletingOpen = false
                    },
                    label = "删除",
                )
            }
        }
    }

    LwqDialogSheet(
        visible = clearOpen,
        onDismiss = { clearOpen = false },
    ) {
        LwqText(text = "清空语料库？", fontSize = 17.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        LwqText(
            text = "$clearCount 条会全部删除，删除后不可恢复。",
            fontSize = 12.sp,
            color = tokens.colors.textSecondary,
        )
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            LwqButton(onClick = { clearOpen = false }, label = "取消")
            Spacer(Modifier.width(10.dp))
            LwqButton(
                onClick = {
                    vm.clearAll()
                    clearOpen = false
                },
                label = "清空",
            )
        }
    }
}

@Composable
private fun CorpusCard(
    entry: CorpusEntry,
    stamp: String,
    copied: Boolean,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    LwqCard {
        LwqText(text = entry.text, fontSize = 15.sp)
        if (entry.note.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            LwqText(text = entry.note, fontSize = 12.sp, color = tokens.colors.textSecondary)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LwqText(text = stamp, fontSize = 11.sp, color = tokens.colors.textSecondary)
            Spacer(Modifier.weight(1f))
            CardAction(if (copied) "已复制" else "复制", tokens.colors.primary, onCopy)
            Spacer(Modifier.width(4.dp))
            CardAction("编辑", tokens.colors.textSecondary, onEdit)
            Spacer(Modifier.width(4.dp))
            CardAction("删除", tokens.colors.danger, onDelete)
        }
    }
}

@Composable
private fun CardAction(label: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        LwqText(text = label, fontSize = 12.sp, color = color)
    }
}
