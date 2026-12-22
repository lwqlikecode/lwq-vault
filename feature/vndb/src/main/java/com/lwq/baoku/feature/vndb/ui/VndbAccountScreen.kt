package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
        LwqCard(Modifier.fillMaxWidth()) {
            LwqText("账号", color = tokens.colors.textSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(tokens.spacing.xs))
            LwqText(
                text = accountLabel(session, hasStoredToken),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
            )
            val loggedIn = session as? AccountSession.LoggedIn
            if (loggedIn != null) {
                val account = loggedIn.account
                Spacer(Modifier.height(tokens.spacing.medium))
                LwqText("用户 ID：${account.auth.id}", color = tokens.colors.textSecondary)
                LwqText(
                    text = "listread：${if (account.access.canRead) "有" else "无"}",
                    color = tokens.colors.textSecondary,
                )
                LwqText(
                    text = "listwrite：${if (account.access.canWrite) "有" else "无"}",
                    color = tokens.colors.textSecondary,
                )
                LwqText(
                    text = "权限：${permissionLabel(account.access.canRead, account.access.canWrite)}",
                    color = tokens.colors.textSecondary,
                )
            }
        }
        LwqTextField(
            value = vm.tokenDraft,
            onValueChange = vm::onTokenChange,
            modifier = Modifier.fillMaxWidth(),
            label = "VNDB API token",
            placeholder = "粘贴 token，仅用于验证与保存",
            enabled = !vm.busy,
            keyboardType = KeyboardType.Password,
            visualTransformation = PasswordVisualTransformation(),
        )
        LwqButton(
            onClick = vm::verify,
            label = if (vm.busy) "验证中…" else "验证并保存",
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
            enabled = !vm.busy && vm.tokenDraft.isNotBlank(),
        )
        vm.message?.let { text ->
            LwqText(
                text = text,
                color = if (vm.messageIsError) tokens.colors.danger else tokens.colors.textSecondary,
            )
        }
        LwqButton(
            onClick = vm::clearToken,
            label = "清除 token",
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
            enabled = !vm.busy && (hasStoredToken || session is AccountSession.LoggedIn),
        )
        LwqText(
            text = "token 只保存在本机的独立加密存储中，界面不会回显明文。",
            color = tokens.colors.textSecondary,
        )
    }
}
