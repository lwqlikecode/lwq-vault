package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.VndbRoutes
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.userMessage
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.data.VndbOutcome
import com.lwq.baoku.feature.vndb.data.VndbRepository
import com.lwq.baoku.feature.vndb.data.WriteResult
import com.lwq.baoku.feature.vndb.domain.EditEvent
import com.lwq.baoku.feature.vndb.domain.EditState
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
import com.lwq.baoku.feature.vndb.domain.displayTitle
import com.lwq.baoku.feature.vndb.domain.groupTags
import com.lwq.baoku.feature.vndb.domain.reduceEdit
import com.lwq.baoku.feature.vndb.domain.secondaryTitle
import com.lwq.baoku.feature.vndb.domain.voteToUi
import kotlinx.coroutines.launch

class VndbDetailViewModel(
    private val repository: VndbRepository,
    private val vnId: String,
    private val detailLoader: suspend (String) -> VndbOutcome<VnDetail?> = repository::detail,
) : ViewModel() {
    var loadingPublic by mutableStateOf(true)
        private set
    var detail by mutableStateOf<VnDetail?>(null)
        private set
    var publicError by mutableStateOf<String?>(null)
        private set
    var loadingPersonal by mutableStateOf(false)
        private set
    var baselineError by mutableStateOf<String?>(null)
        private set
    var labelsError by mutableStateOf<String?>(null)
        private set
    var editState by mutableStateOf<EditState>(EditState.Closed)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var revealSpoilers by mutableStateOf(false)
        private set

    fun loadPublic() {
        if (!VndbRoutes.isValidVnId(vnId)) {
            loadingPublic = false
            publicError = "条目编号无效"
            return
        }
        loadingPublic = true
        publicError = null
        viewModelScope.launch {
            when (val outcome = detailLoader(vnId)) {
                is VndbOutcome.Success -> {
                    detail = outcome.value
                    loadingPublic = false
                    if (outcome.value == null) publicError = "条目不存在"
                }
                is VndbOutcome.Failure -> {
                    loadingPublic = false
                    publicError = outcome.error.userMessage()
                }
                VndbOutcome.Stale -> {
                    loadingPublic = false
                    publicError = "加载未完成，请重试"
                }
            }
        }
    }

    fun loadPersonal() {
        val current = repository.session.value as? AccountSession.LoggedIn ?: return
        if (!current.account.access.canRead) return
        loadingPersonal = true
        baselineError = null
        labelsError = null
        viewModelScope.launch {
            when (val labels = repository.loadLabels()) {
                is VndbOutcome.Success -> labelsError = null
                is VndbOutcome.Failure -> {
                    labelsError = labels.error.userMessage()
                    loadingPersonal = false
                    return@launch
                }
                VndbOutcome.Stale -> {
                    loadingPersonal = false
                    return@launch
                }
            }
            when (val baseline = repository.loadBaseline(vnId)) {
                is VndbOutcome.Success -> baselineError = null
                is VndbOutcome.Failure -> baselineError = baseline.error.userMessage()
                VndbOutcome.Stale -> Unit
            }
            loadingPersonal = false
        }
    }

    fun toggleSpoilers() {
        revealSpoilers = !revealSpoilers
    }

    fun openEdit() {
        val current = repository.session.value as? AccountSession.LoggedIn ?: return
        if (!current.account.access.canWrite) return
        // 过期基线可能早于上次已确认的写回：必须先重新读取，拒绝基于旧快照打开编辑。
        if (vnId in repository.staleVnIds.value) {
            message = "个人状态已过期，请先重新读取"
            return
        }
        val table = repository.labels.value
        if (table == null) {
            message = "标签表加载失败，请重试"
            return
        }
        val baselineLoaded = repository.baselines.value.containsKey(vnId)
        if (!baselineLoaded) {
            message = "个人收藏基线尚未就绪"
            return
        }
        val draft = draftFromBaseline(repository.baselines.value[vnId], table)
        editState = reduceEdit(editState, EditEvent.Start(draft))
        message = null
    }

    fun onDraftChanged(draft: FavoriteDraft) {
        editState = reduceEdit(editState, EditEvent.DraftChanged(draft))
        message = null
    }

    fun dismissEdit() {
        val state = editState
        if (state is EditState.Saving || state is EditState.Rereading) return
        if (state is EditState.RefreshFailed) repository.markBaselineStale(vnId)
        editState = reduceEdit(state, EditEvent.Dismiss)
    }

    fun onSheetExited() {
        if (editState is EditState.Succeeded) editState = reduceEdit(editState, EditEvent.ExitFinished)
    }

    fun save() {
        val state = editState
        val draft = when (state) {
            is EditState.Editing -> state.draft
            is EditState.Failed -> state.draft
            is EditState.AuthFailed -> state.draft
            else -> return
        }
        editState = reduceEdit(state, EditEvent.Save)
        viewModelScope.launch {
            when (val outcome = repository.patchAndReread(vnId, draft)) {
                is VndbOutcome.Success -> when (val result = outcome.value) {
                    is WriteResult.Committed -> {
                        editState = reduceEdit(editState, EditEvent.PatchAccepted)
                        editState = reduceEdit(editState, EditEvent.RereadSucceeded(result.baseline))
                        editState = reduceEdit(editState, EditEvent.ExitFinished)
                        message = "已保存"
                    }
                    WriteResult.NoChange -> {
                        editState = EditState.Editing(draft)
                        message = "没有可保存的更改"
                    }
                    WriteResult.Busy -> editState = EditState.Editing(draft)
                    WriteResult.WrittenUnverified -> {
                        editState = reduceEdit(editState, EditEvent.PatchAccepted)
                        editState = reduceEdit(editState, EditEvent.RereadFailed)
                    }
                    is WriteResult.Unconfirmed -> {
                        editState = reduceEdit(editState, EditEvent.PatchRejected(result.error))
                        message = result.error.userMessage()
                    }
                }
                is VndbOutcome.Failure -> {
                    editState = reduceEdit(editState, EditEvent.PatchRejected(outcome.error))
                    message = outcome.error.userMessage()
                }
                VndbOutcome.Stale -> editState = EditState.Closed
            }
        }
    }

    fun retryRead() {
        if (editState !is EditState.RefreshFailed) return
        editState = reduceEdit(editState, EditEvent.RetryRead)
        viewModelScope.launch {
            when (val outcome = repository.confirmReread(vnId)) {
                is VndbOutcome.Success -> if (outcome.value != null) {
                    editState = reduceEdit(editState, EditEvent.RereadSucceeded(outcome.value))
                    editState = reduceEdit(editState, EditEvent.ExitFinished)
                    message = "已重新读取"
                } else {
                    editState = reduceEdit(editState, EditEvent.RereadFailed)
                }
                is VndbOutcome.Failure -> editState = reduceEdit(editState, EditEvent.RereadFailed)
                VndbOutcome.Stale -> editState = EditState.Closed
            }
        }
    }
}

@Composable
fun VndbDetailScreen(
    repository: VndbRepository,
    vnId: String,
    onBack: () -> Unit,
    onAccount: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val session by repository.session.collectAsStateWithLifecycle()
    var showReviews by remember { mutableStateOf(false) }
    val baselines by repository.baselines.collectAsStateWithLifecycle()
    val labels by repository.labels.collectAsStateWithLifecycle()
    val staleIds by repository.staleVnIds.collectAsStateWithLifecycle()
    val vm: VndbDetailViewModel = viewModel(
        key = "vndb-detail-$vnId",
        factory = VndbViewModelFactory { VndbDetailViewModel(repository, vnId) },
    )
    val current = session as? AccountSession.LoggedIn
    LaunchedEffect(vnId) { vm.loadPublic() }
    LaunchedEffect(current?.generation) {
        if (current?.account?.access?.canRead == true) vm.loadPersonal()
    }
    val baseline = baselines[vnId]
    val baselineLoaded = baselines.containsKey(vnId)

    VndbPage(title = "详情", onBack = onBack) {
        when {
            vm.loadingPublic -> LwqText("加载中…", color = tokens.colors.textSecondary)
            vm.publicError != null -> {
                LwqText(vm.publicError!!, color = tokens.colors.danger)
                Spacer(Modifier.height(tokens.spacing.small))
                LwqButton(onClick = vm::loadPublic, label = "重试")
            }
            vm.detail == null -> {
                LwqText("加载未完成，请重试", color = tokens.colors.textSecondary)
                Spacer(Modifier.height(tokens.spacing.small))
                LwqButton(onClick = vm::loadPublic, label = "重试")
            }
            else -> {
                val detail = vm.detail!!
                val displayTitle = detail.displayTitle()
                VndbCover(
                    cover = detail.image,
                    title = displayTitle,
                    repository = repository,
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                )
                Spacer(Modifier.height(tokens.spacing.medium))
                LwqText(displayTitle)
                secondaryTitle(displayTitle, detail.alttitle)?.let {
                    LwqText(it, color = tokens.colors.textSecondary)
                }
                LwqText(
                    "评分 ${detail.rating ?: "暂无"} · ${detail.votecount ?: 0} 人评分" +
                        (detail.released?.let { " · $it" } ?: ""),
                    color = tokens.colors.textSecondary,
                )
                detail.lengthMinutes?.let { LwqText("时长约 $it 分钟", color = tokens.colors.textSecondary) }
                if (detail.developers.isNotEmpty()) {
                    LwqText("制作：${detail.developers.joinToString(" / ")}", color = tokens.colors.textSecondary)
                }
                detail.description?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(tokens.spacing.medium))
                    LwqText(it)
                }
                Spacer(Modifier.height(tokens.spacing.medium))
                VndbGallery(detail.screenshots, displayTitle, repository)
                Spacer(Modifier.height(tokens.spacing.medium))
                val groups = groupTags(detail.tags)
                if (groups.visible.isNotEmpty()) {
                    LwqText("标签", color = tokens.colors.textSecondary)
                    groups.visible.forEach { tag -> LwqText(tag.name) }
                }
                if (groups.spoiler.isNotEmpty()) {
                    LwqButton(
                        onClick = vm::toggleSpoilers,
                        label = if (vm.revealSpoilers) {
                            "收起剧透标签（${groups.spoiler.size}）"
                        } else {
                            "含剧透标签（${groups.spoiler.size}）"
                        },
                    )
                    if (vm.revealSpoilers) {
                        groups.spoiler.forEach { tag -> LwqText(tag.name, color = tokens.colors.textSecondary) }
                    }
                }
                Spacer(Modifier.height(tokens.spacing.large))
                LwqCard {
                    LwqText("个人收藏", color = tokens.colors.textSecondary)
                    when {
                        current == null -> {
                            LwqText("登录后可查看个人收藏与评分")
                            Spacer(Modifier.height(tokens.spacing.xs))
                            LwqButton(onClick = onAccount, label = "去账号页")
                        }
                        !current.account.access.canRead -> {
                            LwqText("token 缺少 listread 权限", color = tokens.colors.danger)
                            Spacer(Modifier.height(tokens.spacing.xs))
                            LwqButton(onClick = onAccount, label = "去账号页")
                        }
                        vm.loadingPersonal -> LwqText("个人状态加载中…", color = tokens.colors.textSecondary)
                        vm.labelsError != null -> {
                            LwqText("标签表加载失败：${vm.labelsError}", color = tokens.colors.danger)
                            LwqButton(onClick = vm::loadPersonal, label = "重试个人状态")
                        }
                        vm.baselineError != null -> {
                            LwqText(vm.baselineError!!, color = tokens.colors.danger)
                            LwqButton(onClick = vm::loadPersonal, label = "重试个人状态")
                        }
                        !baselineLoaded -> LwqText("个人状态尚未加载", color = tokens.colors.textSecondary)
                        else -> {
                            if (baseline == null) {
                                LwqText("尚未加入列表")
                            } else {
                                LwqText("评分 ${voteToUi(baseline.vote).ifEmpty { "未评分" }}")
                                LwqText(
                                    "标签 ${baseline.labels.joinToString(" / ") { it.label }.ifEmpty { "无" }}",
                                    color = tokens.colors.textSecondary,
                                )
                            }
                            if (vnId in staleIds) {
                                LwqText("个人状态已过期，请重新读取", color = tokens.colors.danger)
                                LwqButton(onClick = vm::loadPersonal, label = "重新读取个人状态")
                            }
                            if (!current.account.access.canWrite) {
                                Spacer(Modifier.height(tokens.spacing.xs))
                                LwqText(editGateLabel(current.account.access), color = tokens.colors.textSecondary)
                            } else {
                                Spacer(Modifier.height(tokens.spacing.small))
                                LwqButton(
                                    onClick = vm::openEdit,
                                    label = "编辑收藏",
                                    enabled = baselineLoaded && labels != null && vnId !in staleIds,
                                    modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                                )
                            }
                        }
                    }
                    vm.message?.let { LwqText(it, color = tokens.colors.textSecondary) }
                }
                Spacer(Modifier.height(tokens.spacing.medium))
                LwqCard {
                    LwqText("评论", color = tokens.colors.textSecondary)
                    LwqText("评测与评论由 VNDB 网站提供")
                    Spacer(Modifier.height(tokens.spacing.small))
                    LwqButton(onClick = { showReviews = true }, label = "查看评论")
                }
            }
        }
    }
    if (showReviews) {
        VndbReviewsDialog(vnId = vnId, onDismiss = { showReviews = false })
    }
    VndbEditSheet(
        visible = vm.editState !is EditState.Closed && vm.editState !is EditState.Succeeded,
        state = vm.editState,
        baseline = baseline,
        table = labels,
        onDraftChanged = vm::onDraftChanged,
        onSave = vm::save,
        onRetryRead = vm::retryRead,
        onDismiss = vm::dismissEdit,
        onExited = vm::onSheetExited,
    )
}
