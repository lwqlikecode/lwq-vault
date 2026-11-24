package com.lwq.baoku.feature.toolbox

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqEmptyState
import com.lwq.baoku.core.designsystem.components.LwqIcon
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.featureapi.ToolEntry
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.GridView

/**
 * The toolbox grid.
 *
 * Two columns rather than a list: a list of title + subtitle reads like a settings page, and
 * the point of this screen is to look like a shelf of small tools. Two columns also stay
 * honest when there are only two entries — a single column would leave a wide empty page with
 * two rows stranded at the top.
 *
 * Tools draw their own top bars once opened, so this screen deliberately provides none: a
 * calendar wants a month switcher exactly where a container's fixed title would go.
 */
@Composable
fun ToolboxScreen(
    tools: List<ToolEntry>,
    onOpenTool: (ToolEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalLwqTokens.current
    val inset = LocalBottomBarInset.current

    Column(modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LwqText(
                text = "工具箱",
                fontSize = 27.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            if (tools.isNotEmpty()) {
                LwqText(
                    text = "${tools.size} 个",
                    fontSize = 13.sp,
                    color = tokens.colors.textSecondary,
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        if (tools.isEmpty()) {
            LwqEmptyState(
                title = "工具箱是空的",
                subtitle = "还没有装配任何工具",
                icon = MiuixIcons.Regular.GridView,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 14.dp,
                    end = 14.dp,
                    top = 2.dp,
                    // Same contract as every other scrolling page: leave room for the floating
                    // bar rather than letting the last row sit underneath it.
                    bottom = inset + 24.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(tools, key = { it.id }) { tool ->
                    ToolCard(tool = tool, onClick = { onOpenTool(tool) })
                }
            }
        }
    }
}

@Composable
private fun ToolCard(tool: ToolEntry, onClick: () -> Unit) {
    val tokens = LocalLwqTokens.current
    LwqCard(modifier = Modifier.clickable(onClick = onClick)) {
        LwqIcon(
            icon = tool.icon,
            size = 26.dp,
            tint = tokens.colors.primary,
            contentDescription = null,
        )
        Spacer(Modifier.height(10.dp))
        LwqText(
            text = tool.title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(3.dp))
        LwqText(
            text = tool.description,
            fontSize = 12.sp,
            color = tokens.colors.textSecondary,
        )
    }
}
