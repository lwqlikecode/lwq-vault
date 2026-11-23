package com.lwq.baoku.probe

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * M0 layout probe, three-tier breakpoints.
 *
 * Deliberately does NOT use WindowSizeClass's 840dp Expanded threshold: the
 * 854dp tablet-portrait case proves that dividing there starves the list pane.
 */
enum class LwqLayoutMode { Compact, Medium, Expanded }

private fun modeFor(widthDp: Int): LwqLayoutMode = when {
    widthDp < 600 -> LwqLayoutMode.Compact
    widthDp < 1000 -> LwqLayoutMode.Medium
    else -> LwqLayoutMode.Expanded
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MiuixTheme {
                val config = LocalConfiguration.current
                val widthDp = config.screenWidthDp
                val mode = modeFor(widthDp)
                val tasks = remember { (1..14).map { "待办事项 $it" } }
                var selected by remember { mutableIntStateOf(0) }
                var detailOpen by remember { mutableIntStateOf(-1) }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFFF6F6F8))
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                ) {
                    Row(Modifier.fillMaxSize()) {
                        if (mode == LwqLayoutMode.Expanded) {
                            RailPane()
                        }
                        Column(
                            modifier = Modifier
                                .weight(if (mode == LwqLayoutMode.Expanded) 1f else 1f)
                                .fillMaxHeight()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            ProbeHeader(
                                mode = mode,
                                widthDp = widthDp,
                                heightDp = config.screenHeightDp,
                                densityDpi = config.densityDpi,
                            )
                            Spacer(Modifier.height(8.dp))
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(tasks) { title ->
                                    val index = tasks.indexOf(title)
                                    TaskRow(
                                        title = title,
                                        selected = index == selected,
                                        onClick = {
                                            selected = index
                                            if (mode == LwqLayoutMode.Medium) detailOpen = index
                                        },
                                    )
                                }
                            }
                        }
                        if (mode == LwqLayoutMode.Expanded) {
                            DetailPane(
                                title = tasks.getOrElse(selected) { tasks.first() },
                                width = null,
                                modifier = Modifier.fillMaxHeight(),
                            )
                        }
                    }

                    if (mode == LwqLayoutMode.Medium && detailOpen >= 0) {
                        DetailPane(
                            title = tasks.getOrElse(detailOpen) { tasks.first() },
                            width = 380.dp,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight(),
                            onClose = { detailOpen = -1 },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProbeHeader(mode: LwqLayoutMode, widthDp: Int, heightDp: Int, densityDpi: Int) {
    Column {
        Text("lwq的宝库 · 布局探针 v2")
        Spacer(Modifier.height(4.dp))
        Text("mode = $mode")
        Text("${widthDp}dp × ${heightDp}dp @ ${densityDpi}dpi")
        Text(
            when (mode) {
                LwqLayoutMode.Compact -> "单栏（< 600dp）"
                LwqLayoutMode.Medium -> "单栏 + 右侧滑入详情（600–999dp）"
                LwqLayoutMode.Expanded -> "Rail + 双栏（≥ 1000dp）"
            },
        )
    }
}

@Composable
private fun RailPane() {
    Column(
        modifier = Modifier
            .width(76.dp)
            .fillMaxHeight()
            .background(Color(0xFFFFFFFF))
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RailItem("今天", selected = true)
        RailItem("计划")
        RailItem("重要")
        RailItem("搜索")
        RailItem("设置")
    }
}

@Composable
private fun RailItem(label: String, selected: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .background(
                    color = if (selected) Color(0xFF3A6DF0) else Color(0xFFEDEDF0),
                    shape = RoundedCornerShape(14.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(label.take(1))
        }
        Spacer(Modifier.height(2.dp))
        Text(label)
    }
}

@Composable
private fun TaskRow(title: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = if (selected) Color(0xFFE3EAFE) else Color(0xFFFFFFFF),
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title)
        Spacer(Modifier.weight(1f))
        Button(onClick = onClick) {
            Text(if (selected) "已选" else "选中")
        }
    }
}

@Composable
private fun DetailPane(
    title: String,
    width: androidx.compose.ui.unit.Dp?,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    val widthModifier = if (width != null) Modifier.width(width) else Modifier.width(420.dp)
    Column(
        modifier = modifier
            .then(widthModifier)
            .background(Color(0xFFFFFFFF))
            .padding(24.dp),
    ) {
        Text("详情")
        Spacer(Modifier.height(8.dp))
        Text(title)
        Spacer(Modifier.height(16.dp))
        Text("这块面板的出现条件由 LwqLayoutMode 决定，不直接读 WindowSizeClass。")
        if (onClose != null) {
            Spacer(Modifier.height(16.dp))
            Button(onClick = onClose) {
                Text("关闭面板")
            }
        }
    }
}
