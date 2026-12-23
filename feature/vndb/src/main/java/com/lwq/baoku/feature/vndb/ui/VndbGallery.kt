package com.lwq.baoku.feature.vndb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lwq.baoku.core.designsystem.components.LwqButton
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.feature.vndb.api.CoverInfo
import com.lwq.baoku.feature.vndb.api.VnScreenshot
import com.lwq.baoku.feature.vndb.data.VndbRepository

@Composable
fun VndbGallery(
    screenshots: List<VnScreenshot>,
    title: String,
    repository: VndbRepository,
) {
    val tokens = LocalLwqTokens.current
    var expanded by remember { mutableStateOf<VnScreenshot?>(null) }

    LwqText("预览 CG（${screenshots.size}）", color = tokens.colors.textSecondary)
    if (screenshots.isEmpty()) {
        LwqText("暂无预览 CG", color = tokens.colors.textSecondary)
        return
    }
    Spacer(Modifier.height(tokens.spacing.small))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(tokens.spacing.small)) {
        items(screenshots) { shot ->
            VndbCover(
                cover = shot.tileCover(),
                title = title,
                repository = repository,
                modifier = Modifier.width(220.dp).height(124.dp),
                contentScale = ContentScale.Crop,
                maskedLabel = "敏感 CG 已遮罩",
                revealLabel = "显示 CG",
                failedLabel = "CG 加载失败",
                retryLabel = "重试 CG",
                placeholderLabel = "暂无预览 CG",
                onClick = { expanded = shot },
            )
        }
    }

    expanded?.let { shot ->
        Dialog(
            onDismissRequest = { expanded = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(tokens.colors.surface)
                    .padding(tokens.spacing.large),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    VndbCover(
                        cover = shot.fullCover(),
                        title = title,
                        repository = repository,
                        modifier = Modifier.fillMaxWidth().height(520.dp),
                        contentScale = ContentScale.Fit,
                        maskedLabel = "敏感 CG 已遮罩",
                        revealLabel = "显示 CG",
                        failedLabel = "CG 加载失败",
                        retryLabel = "重试 CG",
                        placeholderLabel = "暂无预览 CG",
                    )
                    Spacer(Modifier.height(tokens.spacing.medium))
                    LwqButton(onClick = { expanded = null }, label = "关闭预览")
                }
            }
        }
    }
}

private fun VnScreenshot.tileCover(): CoverInfo = CoverInfo(
    url = thumbnail ?: url,
    sexual = sexual,
    violence = violence,
)

private fun VnScreenshot.fullCover(): CoverInfo = CoverInfo(
    url = url,
    sexual = sexual,
    violence = violence,
)
