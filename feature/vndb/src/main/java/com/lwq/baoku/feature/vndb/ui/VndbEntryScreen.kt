package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
        LwqCard(Modifier.fillMaxWidth()) {
            LwqText("账号", color = tokens.colors.textSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(tokens.spacing.xs))
            LwqText(
                text = accountLabel(session, hasStoredToken),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        LwqButton(
            onClick = onSearch,
            label = "搜索视觉小说",
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
        )
        LwqButton(
            onClick = onMine,
            label = "我的列表",
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
        )
        LwqButton(
            onClick = onAccount,
            label = "账号与 token",
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
        )
    }
}
