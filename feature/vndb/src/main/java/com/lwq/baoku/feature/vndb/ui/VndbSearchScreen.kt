package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqEmptyState
import com.lwq.baoku.core.designsystem.components.LwqIconButton
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.components.LwqTextField
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.userMessage
import com.lwq.baoku.feature.vndb.data.VndbOutcome
import com.lwq.baoku.feature.vndb.data.VndbRepository
import com.lwq.baoku.feature.vndb.domain.displayTitle
import com.lwq.baoku.feature.vndb.domain.secondaryTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close

data class SearchUiState(
    val query: String = "",
    val loading: Boolean = false,
    val results: List<VnSummary>? = null,
    val error: String? = null,
)

class SearchController(
    private val scope: CoroutineScope,
    private val debounceMs: Long,
    private val search: suspend (String) -> VndbOutcome<List<VnSummary>>,
) {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state
    private var timer: Job? = null
    private var request: Job? = null
    private var sequence = 0L

    fun onQueryChange(raw: String) {
        timer?.cancel()
        request?.cancel()
        val current = ++sequence
        val query = raw.trim()
        // 非空查询从进入防抖起就是加载态，避免 300ms 防抖窗口落入“三空”空白页。
        _state.value = SearchUiState(query = raw, loading = query.isNotEmpty())
        if (query.isEmpty()) return
        timer = scope.launch {
            delay(debounceMs)
            if (current != sequence) return@launch
            start(query, current)
        }
    }

    fun retry() {
        val query = _state.value.query.trim()
        if (query.isEmpty()) return
        timer?.cancel()
        request?.cancel()
        start(query, ++sequence)
    }

    fun clear() {
        sequence += 1
        timer?.cancel()
        request?.cancel()
        _state.value = SearchUiState()
    }

    private fun start(query: String, current: Long) {
        _state.update { it.copy(loading = true, results = null, error = null) }
        request = scope.launch {
            when (val outcome = search(query)) {
                is VndbOutcome.Success -> if (current == sequence) {
                    _state.update { it.copy(loading = false, results = outcome.value, error = null) }
                }
                is VndbOutcome.Failure -> if (current == sequence) {
                    _state.update { it.copy(loading = false, results = null, error = outcome.error.userMessage()) }
                }
                VndbOutcome.Stale -> if (current == sequence) {
                    // 公开结果被丢弃时只结束加载并给出可重试提示，不把丢弃说成账号过期。
                    _state.update { it.copy(loading = false, results = null, error = "加载未完成，请重试") }
                }
            }
        }
    }
}

class VndbSearchViewModel(repository: VndbRepository) : ViewModel() {
    private val controller = SearchController(viewModelScope, debounceMs = 300, search = repository::search)
    val state: StateFlow<SearchUiState> = controller.state
    fun onQueryChange(value: String) = controller.onQueryChange(value)
    fun retry() = controller.retry()
    fun clear() = controller.clear()
}

@Composable
fun VndbSearchScreen(repository: VndbRepository, onBack: () -> Unit, onOpenDetail: (String) -> Unit) {
    val tokens = LocalLwqTokens.current
    val vm: VndbSearchViewModel = viewModel(
        key = "vndb-search",
        factory = VndbViewModelFactory { VndbSearchViewModel(repository) },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    VndbPage(title = "搜索", onBack = onBack) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LwqTextField(
                value = state.query,
                onValueChange = vm::onQueryChange,
                modifier = Modifier.weight(1f),
                placeholder = "输入关键词搜索",
                imeAction = ImeAction.Search,
                onImeAction = vm::retry,
            )
            if (state.query.isNotEmpty()) {
                Spacer(Modifier.width(tokens.spacing.xs))
                LwqIconButton(
                    icon = MiuixIcons.Regular.Close,
                    onClick = vm::clear,
                    size = 44.dp,
                    iconSize = 20.dp,
                    contentDescription = "清除搜索",
                )
            }
        }
        Spacer(Modifier.height(tokens.spacing.medium))
        when {
            state.query.isBlank() && state.results == null -> {
                LwqText("输入关键词搜索", color = tokens.colors.textSecondary)
            }
            state.loading -> LwqText("加载中…", color = tokens.colors.textSecondary)
            state.error != null -> {
                LwqText(state.error!!, color = tokens.colors.danger)
                Spacer(Modifier.height(tokens.spacing.small))
                LwqButton(onClick = vm::retry, label = "重试")
            }
            state.results != null && state.results!!.isEmpty() -> {
                LwqEmptyState(title = "未找到相关作品", subtitle = "换一个关键词再试")
            }
            state.results != null -> {
                state.results!!.forEach { vn ->
                    val displayTitle = vn.displayTitle()
                    LwqCard(modifier = Modifier.clickable { onOpenDetail(vn.id) }) {
                        VndbCover(
                            cover = vn.image,
                            title = displayTitle,
                            repository = repository,
                            modifier = Modifier.fillMaxWidth().height(140.dp),
                        )
                        Spacer(Modifier.height(tokens.spacing.small))
                        LwqText(
                            text = displayTitle,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        secondaryTitle(displayTitle, vn.alttitle)?.let {
                            LwqText(it, color = tokens.colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        LwqText(
                            text = "评分 ${vn.rating ?: "暂无"} · ${vn.votecount ?: 0} 人评分",
                            color = tokens.colors.textSecondary,
                        )
                    }
                    Spacer(Modifier.height(tokens.spacing.small))
                }
            }
        }
    }
}
