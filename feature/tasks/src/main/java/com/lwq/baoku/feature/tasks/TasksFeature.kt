package com.lwq.baoku.feature.tasks

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.lwq.baoku.core.designsystem.components.LwqCard
import com.lwq.baoku.core.designsystem.components.LwqText
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset
import com.lwq.baoku.core.featureapi.FeatureEntry
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Tasks

class TasksFeature : FeatureEntry {
    override val id = "tasks"
    override val title = "待办"
    override val icon = MiuixIcons.Regular.Tasks
    override val order = 0

    override fun registerGraph(builder: NavGraphBuilder, navController: NavHostController) {
        builder.composable(id) { TasksScreen() }
    }
}

@Composable
fun TasksScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        LwqCard {
            LwqText("待办（M2 实现）")
            Spacer(Modifier.height(6.dp))
            LwqText("列表 / 详情 / 重要度 / 截止时间 / 拖拽排序")
        }
        // Keeps the last item clear of the floating bar; the scroll view itself still
        // fills the screen so content passes underneath while scrolling.
        Spacer(Modifier.height(LocalBottomBarInset.current + 16.dp))
    }
}
