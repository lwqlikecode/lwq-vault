package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqEmptyState
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.api.UlistEntry
import com.lwq.baoku.feature.vndb.api.userMessage
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.data.MineLoad
import com.lwq.baoku.feature.vndb.data.VndbOutcome
import com.lwq.baoku.feature.vndb.data.VndbRepository
import com.lwq.baoku.feature.vndb.domain.displayTitle
import com.lwq.baoku.feature.vndb.domain.voteToUi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

data class MineUiState(
    val loading: Boolean = false,
    val entries: List<UlistEntry> = emptyList(),
    val error: String? = null,
    val failedPage: Int? = null,
    val stale: Boolean = false,
)

class VndbMineViewModel(private val repository: VndbRepository) : ViewModel() {
    var state by mutableStateOf(
        MineUiState(
            entries = repository.mine.value,
            stale = repository.mineStale.value,
        ),
    )
        private set
    private var loadJob: Job? = null
    private var loadSequence = 0L
    private var loadedGeneration: Long? = null
    private var mutationReloadVersion: Long? = null
    private var loadStartedVersion = 0L
    private var lastSeenWriteVersion = repository.writeVersion.value
    private var lastSeenMineStale = repository.mineStale.value

    init {
        viewModelScope.launch {
            repository.mine.collect { entries ->
                state = state.copy(entries = entries)
            }
        }
        viewModelScope.launch {
            repository.mineStale.collect { stale ->
                val becameTrue = stale && !lastSeenMineStale
                lastSeenMineStale = stale
                state = state.copy(stale = stale)
                if (becameTrue) reloadForMutation(repository.writeVersion.value)
            }
        }
        viewModelScope.launch {
            repository.writeVersion.collect { version ->
                val changed = version != lastSeenWriteVersion
                lastSeenWriteVersion = version
                if (changed && needsReloadForVersion(version)) {
                    // 让当前写回先完成 mineAttempt 与续读清理，再启动列表重载。
                    yield()
                    if (needsReloadForVersion(version)) {
                        reloadForMutation(version)
                    }
                }
            }
        }
    }

    private fun needsReloadForVersion(version: Long): Boolean =
        repository.mineStale.value ||
            state.failedPage != null ||
            (state.loading && loadStartedVersion < version)

    fun onSessionChanged(generation: Long?, canRead: Boolean) {
        if (generation == null || !canRead) {
            clear()
            return
        }
        if (loadedGeneration != generation) {
            mutationReloadVersion = null
            refresh()
        }
    }

    fun refresh() {
        val current = repository.session.value as? AccountSession.LoggedIn
        if (current != null && current.account.access.canRead) {
            loadedGeneration = current.generation
        }
        startLoad(clearFailedPage = true) { repository.loadMine() }
    }

    fun retryFailedPage() {
        if (state.loading) return
        val page = state.failedPage ?: return
        val entries = state.entries
        startLoad(clearFailedPage = false) { repository.retryMine(entries, page) }
    }

    private fun reloadForMutation(version: Long) {
        if (mutationReloadVersion == version) return
        val current = repository.session.value as? AccountSession.LoggedIn ?: return
        if (!current.account.access.canRead || loadedGeneration != current.generation) return
        mutationReloadVersion = version
        refresh()
    }

    private fun startLoad(
        clearFailedPage: Boolean,
        load: suspend () -> VndbOutcome<MineLoad>,
    ) {
        loadJob?.cancel()
        val sequence = ++loadSequence
        val startedVersion = repository.writeVersion.value
        loadStartedVersion = startedVersion
        state = state.copy(
            loading = true,
            error = null,
            failedPage = if (clearFailedPage) null else state.failedPage,
        )
        loadJob = viewModelScope.launch {
            val outcome = load()
            if (sequence != loadSequence) return@launch
            if (outcome is VndbOutcome.Stale && repository.writeVersion.value != startedVersion) {
                state = state.copy(loading = false)
                // 加载期间版本已推进：本次 Stale 是发布作废了在途结果，按最新版本补发重载。
                reloadForMutation(repository.writeVersion.value)
                return@launch
            }
            state = when (outcome) {
                is VndbOutcome.Success -> when (val load = outcome.value) {
                    is MineLoad.Complete -> state.copy(
                        loading = false,
                        error = null,
                        failedPage = null,
                        stale = repository.mineStale.value,
                    )
                    is MineLoad.Partial -> state.copy(
                        loading = false,
                        error = load.error.userMessage(),
                        failedPage = load.failedPage,
                    )
                }
                is VndbOutcome.Failure -> state.copy(
                    loading = false,
                    error = outcome.error.userMessage(),
                    failedPage = if (clearFailedPage) null else state.failedPage,
                )
                VndbOutcome.Stale -> state.copy(loading = false)
            }
        }
    }

    fun clear() {
        loadJob?.cancel()
        loadSequence += 1
        loadedGeneration = null
        mutationReloadVersion = null
        state = MineUiState(
            entries = repository.mine.value,
            stale = repository.mineStale.value,
        )
    }
}

@Composable
fun VndbMineScreen(
    repository: VndbRepository,
    onBack: () -> Unit,
    onOpenDetail: (String) -> Unit,
    onAccount: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val session by repository.session.collectAsStateWithLifecycle()
    val vm: VndbMineViewModel = viewModel(
        key = "vndb-mine",
        factory = VndbViewModelFactory { VndbMineViewModel(repository) },
    )
    val current = session as? AccountSession.LoggedIn
    val canRead = current?.account?.access?.canRead == true
    LaunchedEffect(current?.generation, canRead) {
        vm.onSessionChanged(current?.generation, canRead)
    }

    VndbPage(title = "我的列表", onBack = onBack) {
        when {
            current == null -> {
                LwqEmptyState(title = "先到账号页登录", subtitle = "登录后可读取个人列表与标签")
                LwqButton(onClick = onAccount, label = "去账号页")
            }
            !current.account.access.canRead -> {
                LwqEmptyState(title = "token 缺少 listread 权限", subtitle = "请到账号页更换 token")
                LwqButton(onClick = onAccount, label = "去账号页")
            }
            vm.state.loading && vm.state.entries.isEmpty() -> {
                LwqText("加载中…", color = tokens.colors.textSecondary)
            }
            vm.state.error != null && vm.state.entries.isEmpty() -> {
                LwqText(vm.state.error!!, color = tokens.colors.danger)
                Spacer(Modifier.height(tokens.spacing.small))
                LwqButton(onClick = vm::refresh, label = "重试")
            }
            vm.state.entries.isEmpty() && vm.state.stale -> {
                LwqCard {
                    LwqText("列表已过期，请重新加载", color = tokens.colors.textSecondary)
                    Spacer(Modifier.height(tokens.spacing.xs))
                    LwqButton(onClick = vm::refresh, label = "重新加载")
                }
            }
            vm.state.entries.isEmpty() -> {
                LwqEmptyState(title = "列表还是空的", subtitle = "在作品详情页保存收藏后会出现在这里")
            }
            else -> {
                if (vm.state.loading) {
                    LwqText("正在刷新列表…", color = tokens.colors.textSecondary)
                    Spacer(Modifier.height(tokens.spacing.small))
                }
                if (vm.state.stale) {
                    LwqCard {
                        LwqText("列表已过期，请重新加载", color = tokens.colors.textSecondary)
                        Spacer(Modifier.height(tokens.spacing.xs))
                        LwqButton(
                            onClick = vm::refresh,
                            label = "重新加载",
                            enabled = !vm.state.loading,
                        )
                    }
                    Spacer(Modifier.height(tokens.spacing.small))
                }
                if (vm.state.error != null && vm.state.failedPage == null) {
                    LwqText(vm.state.error!!, color = tokens.colors.danger)
                    if (!vm.state.stale) {
                        Spacer(Modifier.height(tokens.spacing.xs))
                        LwqButton(onClick = vm::refresh, label = "重试")
                    }
                    Spacer(Modifier.height(tokens.spacing.small))
                }
                vm.state.entries.forEach { entry ->
                    LwqCard(modifier = Modifier.clickable { onOpenDetail(entry.id) }) {
                        VndbCover(
                            cover = entry.vn.image,
                            title = entry.vn.displayTitle(),
                            repository = repository,
                            modifier = Modifier.fillMaxWidth().height(120.dp),
                        )
                        Spacer(Modifier.height(tokens.spacing.small))
                        LwqText(entry.vn.displayTitle(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        LwqText(
                            "评分 ${voteToUi(entry.vote).ifEmpty { "未评分" }} · " +
                                entry.labels.joinToString(" / ") { it.label }.ifEmpty { "无标签" },
                            color = tokens.colors.textSecondary,
                        )
                    }
                    Spacer(Modifier.height(tokens.spacing.small))
                }
                if (vm.state.failedPage != null && !vm.state.loading) {
                    LwqText("加载失败，点击重试", color = tokens.colors.danger)
                    LwqButton(onClick = vm::retryFailedPage, label = "重试这一页")
                }
            }
        }
    }
}
