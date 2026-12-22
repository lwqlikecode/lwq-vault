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
import com.lwq.baoku.feature.vndb.domain.voteToUi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

data class MineUiState(
    val loading: Boolean = false,
    val entries: List<UlistEntry> = emptyList(),
    val error: String? = null,
    val failedPage: Int? = null,
)

class VndbMineViewModel(private val repository: VndbRepository) : ViewModel() {
    var state by mutableStateOf(MineUiState())
        private set
    private var loadJob: Job? = null

    fun refresh() {
        loadJob?.cancel()
        state = state.copy(loading = true, error = null, failedPage = null)
        loadJob = viewModelScope.launch {
            state = when (val outcome = repository.loadMine()) {
                is VndbOutcome.Success -> when (val load = outcome.value) {
                    is MineLoad.Complete -> MineUiState(entries = load.entries)
                    is MineLoad.Partial -> MineUiState(
                        entries = load.entries,
                        error = load.error.userMessage(),
                        failedPage = load.failedPage,
                    )
                }
                is VndbOutcome.Failure -> MineUiState(error = outcome.error.userMessage())
                VndbOutcome.Stale -> MineUiState()
            }
        }
    }

    fun retryFailedPage() {
        // retryMine 会消费仓库的续页上下文；重入点击不得取消或覆盖正在进行的第一次重试。
        if (state.loading) return
        val page = state.failedPage ?: return
        val entries = state.entries
        loadJob?.cancel()
        state = state.copy(loading = true, error = null)
        loadJob = viewModelScope.launch {
            state = when (val outcome = repository.retryMine(entries, page)) {
                is VndbOutcome.Success -> when (val load = outcome.value) {
                    is MineLoad.Complete -> MineUiState(entries = load.entries)
                    is MineLoad.Partial -> MineUiState(
                        entries = load.entries,
                        error = load.error.userMessage(),
                        failedPage = load.failedPage,
                    )
                }
                is VndbOutcome.Failure -> state.copy(loading = false, error = outcome.error.userMessage())
                VndbOutcome.Stale -> MineUiState()
            }
        }
    }

    fun clear() {
        loadJob?.cancel()
        state = MineUiState()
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
    val stale by repository.mineStale.collectAsStateWithLifecycle()
    val vm: VndbMineViewModel = viewModel(
        key = "vndb-mine",
        factory = VndbViewModelFactory { VndbMineViewModel(repository) },
    )
    val current = session as? AccountSession.LoggedIn
    LaunchedEffect(current?.generation) {
        if (current?.account?.access?.canRead == true) vm.refresh()
        else vm.clear()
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
            vm.state.entries.isEmpty() -> {
                LwqEmptyState(title = "列表还是空的", subtitle = "在作品详情页保存收藏后会出现在这里")
            }
            else -> {
                if (stale) {
                    LwqCard {
                        LwqText("列表已过期，请重新加载", color = tokens.colors.textSecondary)
                        Spacer(Modifier.height(tokens.spacing.xs))
                        LwqButton(onClick = vm::refresh, label = "重新加载")
                    }
                    Spacer(Modifier.height(tokens.spacing.small))
                }
                vm.state.entries.forEach { entry ->
                    LwqCard(modifier = Modifier.clickable { onOpenDetail(entry.id) }) {
                        VndbCover(
                            cover = entry.vn.image,
                            title = entry.vn.title,
                            repository = repository,
                            modifier = Modifier.fillMaxWidth().height(120.dp),
                        )
                        Spacer(Modifier.height(tokens.spacing.small))
                        LwqText(entry.vn.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        LwqText(
                            "评分 ${voteToUi(entry.vote).ifEmpty { "未评分" }} · " +
                                entry.labels.joinToString(" / ") { it.label }.ifEmpty { "无标签" },
                            color = tokens.colors.textSecondary,
                        )
                    }
                    Spacer(Modifier.height(tokens.spacing.small))
                }
                if (vm.state.failedPage != null) {
                    LwqText("加载失败，点击重试", color = tokens.colors.danger)
                    LwqButton(onClick = vm::retryFailedPage, label = "重试这一页")
                }
            }
        }
    }
}
