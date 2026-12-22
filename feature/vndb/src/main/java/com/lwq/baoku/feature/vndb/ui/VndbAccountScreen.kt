package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.components.LwqTextField
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.api.userMessage
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.data.VndbOutcome
import com.lwq.baoku.feature.vndb.data.VndbRepository
import kotlinx.coroutines.launch

class VndbAccountViewModel(private val repository: VndbRepository) : ViewModel() {
    var tokenDraft by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var messageIsError by mutableStateOf(false)
        private set

    fun onTokenChange(value: String) {
        tokenDraft = value
        message = null
    }

    fun verify() {
        if (busy || tokenDraft.isBlank()) return
        busy = true
        message = null
        val draft = tokenDraft
        viewModelScope.launch {
            try {
                when (val result = repository.verifyAndSave(draft)) {
                    is VndbOutcome.Success -> {
                        tokenDraft = ""
                        message = "已保存"
                        messageIsError = false
                    }

                    VndbOutcome.Stale -> {
                        message = "账号已变化，请重新验证"
                        messageIsError = true
                    }

                    is VndbOutcome.Failure -> {
                        message = result.error.userMessage()
                        messageIsError = true
                    }
                }
            } finally {
                busy = false
            }
        }
    }

    fun clearToken() {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val removed = repository.clearAccount()
                message = if (removed) "已清除 token" else "本地凭据清除失败，内存会话已退出"
                messageIsError = !removed
            } finally {
                busy = false
            }
        }
    }
}

@Composable
fun VndbAccountScreen(repository: VndbRepository, onBack: () -> Unit) {
    val tokens = LocalLwqTokens.current
    val session by repository.session.collectAsStateWithLifecycle()
    val hasStoredToken by repository.hasStoredToken.collectAsStateWithLifecycle()
    val vm: VndbAccountViewModel = viewModel(
        key = "vndb-account",
        factory = VndbViewModelFactory { VndbAccountViewModel(repository) },
    )

    LaunchedEffect(repository) { repository.initialize() }

    VndbPage(title = "账号", onBack = onBack, maxWidth = 560.dp) {
        LwqCard {
            LwqText("当前账号", color = tokens.colors.textSecondary)
            Spacer(Modifier.height(tokens.spacing.xs))
            LwqText(accountLabel(session, hasStoredToken))
            when (val current = session) {
                is AccountSession.LoggedIn -> {
                    Spacer(Modifier.height(tokens.spacing.xs))
                    LwqText("用户 id：${current.account.auth.id}", color = tokens.colors.textSecondary)
                    val permissions = current.account.auth.permissions
                    LwqText(
                        "listread：${if ("listread" in permissions) "有" else "无"} · " +
                            "listwrite：${if ("listwrite" in permissions) "有" else "无"}",
                        color = tokens.colors.textSecondary,
                    )
                    LwqText(permissionLabel(current.account.access), color = tokens.colors.textSecondary)
                }
                AccountSession.LoggedOut -> Unit
            }
        }
        Spacer(Modifier.height(tokens.spacing.medium))
        LwqTextField(
            value = vm.tokenDraft,
            onValueChange = vm::onTokenChange,
            label = "VNDB API token",
            placeholder = "粘贴 token，仅用于验证与保存",
            enabled = !vm.busy,
            keyboardType = KeyboardType.Password,
            visualTransformation = PasswordVisualTransformation(),
        )
        Spacer(Modifier.height(tokens.spacing.medium))
        LwqButton(
            onClick = vm::verify,
            label = if (vm.busy) "验证中…" else "验证并保存",
            enabled = !vm.busy && vm.tokenDraft.isNotBlank(),
            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
        )
        vm.message?.let { text ->
            Spacer(Modifier.height(tokens.spacing.small))
            LwqText(
                text = text,
                color = if (vm.messageIsError) tokens.colors.danger else tokens.colors.textSecondary,
            )
        }
        Spacer(Modifier.height(tokens.spacing.medium))
        LwqButton(
            onClick = vm::clearToken,
            label = "清除 token",
            enabled = !vm.busy && (hasStoredToken || session is AccountSession.LoggedIn),
            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
        )
        Spacer(Modifier.height(tokens.spacing.small))
        LwqText(
            text = "token 只保存在本机的独立加密存储中，界面不会回显明文。",
            color = tokens.colors.textSecondary,
        )
    }
}
