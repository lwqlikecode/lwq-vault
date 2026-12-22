package com.lwq.baoku.feature.vndb.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.lwq.baoku.core.designsystem.LwqLayoutMode
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqIconButton
import com.lwq.baoku.core.designsystem.components.LwqScreenTitle
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.rememberLwqLayoutMode
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.api.CoverInfo
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.data.VndbRepository
import com.lwq.baoku.feature.vndb.domain.VndbAccess
import com.lwq.baoku.feature.vndb.domain.requiresMask
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back

fun accountLabel(session: AccountSession, hasStoredToken: Boolean): String =
    when (session) {
        AccountSession.LoggedOut -> if (hasStoredToken) "token 待验证" else "未登录"
        is AccountSession.LoggedIn -> {
            val access = session.account.access
            // 账号摘要与权限标签的“可读写/可读可写”词序按各自文案契约保留。
            val summary = when {
                !access.canRead -> "无读取权限"
                access.canWrite -> "可读写"
                else -> "只读"
            }
            "${session.account.auth.username} · $summary"
        }
    }

fun permissionLabel(access: VndbAccess): String = when {
    !access.canRead -> "无读取权限"
    access.canWrite -> "可读可写"
    else -> "只读"
}

fun editGateLabel(access: VndbAccess): String = when {
    !access.canRead -> "token 缺少 listread 权限"
    !access.canWrite -> "token 缺少 listwrite 权限"
    else -> ""
}

class VndbViewModelFactory<VM : ViewModel>(private val create: () -> VM) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
}

@Composable
fun VndbPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 720.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val layoutMode = rememberLwqLayoutMode()
    val horizontalSpacing =
        if (layoutMode == LwqLayoutMode.Compact) tokens.spacing.large else tokens.spacing.xlarge

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = horizontalSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = tokens.spacing.medium),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LwqIconButton(
                    icon = MiuixIcons.Regular.Back,
                    onClick = onBack,
                    size = 44.dp,
                    contentDescription = "返回",
                )
                Spacer(Modifier.width(tokens.spacing.small))
                LwqScreenTitle(text = title, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.padding(top = tokens.spacing.medium))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                content = content,
            )
        }
    }
}

@Composable
fun VndbCover(
    cover: CoverInfo?,
    title: String,
    repository: VndbRepository,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalLwqTokens.current
    val url = cover?.url
    val sensitive = cover.requiresMask()
    var revealed by remember(url) { mutableStateOf(!sensitive) }
    var attempt by remember(url) { mutableIntStateOf(0) }
    var bitmap by remember(url) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url, revealed, attempt) {
        if (url == null || !revealed) return@LaunchedEffect
        val bytes = repository.loadCover(url)
        bitmap = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        failed = bitmap == null
    }
    val shape = RoundedCornerShape(tokens.shapes.medium)
    Box(
        modifier = modifier
            .background(tokens.colors.surfaceVariant, shape)
            .border(1.dp, tokens.colors.hairline, shape),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (cover != null && url != null && sensitive && !revealed) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LwqText("敏感封面已遮罩", color = tokens.colors.textSecondary)
                Spacer(Modifier.height(tokens.spacing.xs))
                LwqButton(
                    onClick = { revealed = true },
                    label = "显示封面",
                    modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                )
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LwqText(if (failed) "封面加载失败" else "暂无封面", color = tokens.colors.textSecondary)
                if (failed) {
                    Spacer(Modifier.height(tokens.spacing.xs))
                    LwqButton(
                        onClick = {
                            failed = false
                            attempt += 1
                        },
                        label = "重试封面",
                        modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
                    )
                }
            }
        }
    }
}
