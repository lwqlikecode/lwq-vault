package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.data.VndbRepository

@Composable
fun VndbEntryScreen(
    repository: VndbRepository,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onMine: () -> Unit,
    onAccount: () -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val session by repository.session.collectAsStateWithLifecycle()
    val hasStoredToken by repository.hasStoredToken.collectAsStateWithLifecycle()

    LaunchedEffect(repository) { repository.initialize() }

    VndbPage(title = "VNDB", onBack = onBack) {
        LwqCard {
            LwqText("账号", color = tokens.colors.textSecondary)
            Spacer(Modifier.height(tokens.spacing.xs))
            LwqText(accountLabel(session, hasStoredToken))
        }
        Spacer(Modifier.height(tokens.spacing.medium))
        LwqButton(
            onClick = onSearch,
            label = "搜索视觉小说",
            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
        )
        Spacer(Modifier.height(tokens.spacing.small))
        LwqButton(
            onClick = onMine,
            label = "我的列表",
            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
        )
        Spacer(Modifier.height(tokens.spacing.small))
        LwqButton(
            onClick = onAccount,
            label = "账号与 token",
            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
        )
    }
}
