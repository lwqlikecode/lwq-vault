package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCheck
import com.lwq.baoku.core.designsystem.components.LwqDialogSheet
import com.lwq.baoku.core.designsystem.components.LwqRadioRow
import com.lwq.baoku.core.designsystem.components.LwqSettingsRow
import com.lwq.baoku.core.designsystem.components.LwqSheetHeader
import com.lwq.baoku.core.designsystem.components.LwqSheetPosition
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.components.LwqTextField
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.userMessage
import com.lwq.baoku.feature.vndb.domain.EditState
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
import com.lwq.baoku.feature.vndb.domain.PatchPlan
import com.lwq.baoku.feature.vndb.domain.StatusLabelIds
import com.lwq.baoku.feature.vndb.domain.buildPatch
import com.lwq.baoku.feature.vndb.domain.otherOptions
import com.lwq.baoku.feature.vndb.domain.statusOptions
import com.lwq.baoku.feature.vndb.domain.voteToUi
import com.lwq.baoku.feature.vndb.domain.writableLabelIds

fun draftFromBaseline(baseline: ListBaseline?, table: LabelTable): FavoriteDraft {
    val writable = writableLabelIds(table)
    val labels = baseline?.labels.orEmpty().map { it.id }
    val status = labels.firstOrNull { it in StatusLabelIds && it in writable }
    val others = labels.filter { it in writable && it !in StatusLabelIds }.toSet()
    return FavoriteDraft(statusId = status, otherIds = others, voteText = voteToUi(baseline?.vote))
}

private fun EditState.draft(): FavoriteDraft? = when (this) {
    is EditState.Editing -> draft
    is EditState.Saving -> draft
    is EditState.Failed -> draft
    is EditState.AuthFailed -> draft
    is EditState.Rereading -> draft
    is EditState.RefreshFailed -> draft
    EditState.Closed, is EditState.Succeeded -> null
}

private fun EditState.editable(): Boolean =
    this is EditState.Editing || this is EditState.Failed || this is EditState.AuthFailed

@Composable
fun VndbEditSheet(
    visible: Boolean,
    state: EditState,
    baseline: ListBaseline?,
    table: LabelTable?,
    onDraftChanged: (FavoriteDraft) -> Unit,
    onSave: () -> Unit,
    onRetryRead: () -> Unit,
    onDismiss: () -> Unit,
    onExited: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val retained = remember { mutableStateOf<Pair<EditState, FavoriteDraft>?>(state.draft()?.let { state to it }) }
    // 必须在提前返回之前进入组合：首次以 Closed 组合时没有草稿，只有这个效果能把随后打开的草稿带进 retained。
    LaunchedEffect(state) {
        state.draft()?.let { retained.value = state to it }
    }
    val shown = retained.value ?: return
    val currentDraft = state.draft()
    val draft = currentDraft ?: shown.second
    val effectiveState = when (state) {
        EditState.Closed, is EditState.Succeeded -> shown.first
        else -> state
    }
    val enabled = effectiveState.editable()
    val plan = if (table == null) PatchPlan.Invalid else buildPatch(baseline, draft, table)
    val inFlight = effectiveState is EditState.Saving || effectiveState is EditState.Rereading

    LwqDialogSheet(
        visible = visible,
        onDismiss = { if (!inFlight) onDismiss() },
        position = LwqSheetPosition.Bottom,
        onExited = onExited,
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                LwqSheetHeader(title = "编辑收藏")
                Spacer(Modifier.height(tokens.spacing.small))
                if (baseline == null) {
                    LwqText("保存会把该作品加入列表。", color = tokens.colors.textSecondary)
                    Spacer(Modifier.height(tokens.spacing.xs))
                }
                LwqText(
                    "清空标签与评分不等于移出列表，首版没有移出功能；Voted 由服务端维护。",
                    color = tokens.colors.textSecondary,
                )
                Spacer(Modifier.height(tokens.spacing.medium))
                LwqText("收藏状态", color = tokens.colors.textSecondary)
                if (table != null) {
                    statusOptions(table).forEach { option ->
                        val selected = draft.statusId == option.id
                        Box(
                            modifier = Modifier.fillMaxWidth().then(
                                if (enabled) {
                                    Modifier
                                } else {
                                    Modifier.clearAndSetSemantics {
                                        contentDescription = option.label
                                        role = Role.RadioButton
                                        toggleableState = ToggleableState(selected)
                                        disabled()
                                    }
                                },
                            ),
                        ) {
                            LwqRadioRow(
                                title = option.label,
                                selected = selected,
                                onClick = {
                                    if (enabled) {
                                        onDraftChanged(draft.copy(statusId = if (selected) null else option.id))
                                    }
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(tokens.spacing.medium))
                LwqText("其他标签", color = tokens.colors.textSecondary)
                if (table != null) {
                    otherOptions(table).forEach { option ->
                        val checked = option.id in draft.otherIds
                        val toggle = {
                            if (enabled) {
                                onDraftChanged(
                                    draft.copy(
                                        otherIds = if (checked) draft.otherIds - option.id else draft.otherIds + option.id,
                                    ),
                                )
                            }
                        }
                        LwqSettingsRow(
                            title = option.label,
                            onClick = if (enabled) toggle else null,
                            trailing = {
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                        .then(
                                            if (enabled) {
                                                Modifier.clickable { toggle() }
                                            } else {
                                                Modifier.clearAndSetSemantics {
                                                    contentDescription = option.label
                                                    role = Role.Checkbox
                                                    toggleableState = ToggleableState(checked)
                                                    disabled()
                                                }
                                            },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    LwqCheck(checked = checked, onCheckedChange = { if (enabled) toggle() })
                                }
                            },
                        )
                    }
                }
                Spacer(Modifier.height(tokens.spacing.medium))
                LwqTextField(
                    value = draft.voteText,
                    onValueChange = { if (enabled) onDraftChanged(draft.copy(voteText = it)) },
                    label = "评分（1.0–10.0，可留空）",
                    placeholder = "例如 8.5",
                    keyboardType = KeyboardType.Decimal,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (draft.voteText.isNotBlank() && plan == PatchPlan.Invalid) {
                    Spacer(Modifier.height(tokens.spacing.xs))
                    LwqText("评分需为 1.0–10.0，最多一位小数", color = tokens.colors.danger)
                }
                if (plan == PatchPlan.NoChange) {
                    Spacer(Modifier.height(tokens.spacing.xs))
                    LwqText("没有可保存的更改", color = tokens.colors.textSecondary)
                }
                when (effectiveState) {
                    is EditState.Failed -> LwqText("写入未确认：${effectiveState.error.userMessage()}", color = tokens.colors.danger)
                    is EditState.AuthFailed -> LwqText("${effectiveState.error.userMessage()}；已保存 token 仍保留，请到账号页处理", color = tokens.colors.danger)
                    is EditState.RefreshFailed -> LwqText("已写入，但状态读取失败；请只重新读取，不要重复保存。", color = tokens.colors.danger)
                    else -> Unit
                }
                Spacer(Modifier.height(tokens.spacing.medium))
                Column(Modifier.fillMaxWidth()) {
                    LwqButton(
                        onClick = onDismiss,
                        label = "关闭",
                        enabled = !inFlight,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                    )
                    Spacer(Modifier.height(tokens.spacing.xs))
                    LwqButton(
                        onClick = onSave,
                        label = if (inFlight) "保存中…" else "保存",
                        enabled = enabled && plan is PatchPlan.Ready,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                    )
                    if (effectiveState is EditState.RefreshFailed) {
                        LwqButton(
                            onClick = onRetryRead,
                            label = "重新读取",
                            enabled = true,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                        )
                    }
                }
            }
        }
    }
}
