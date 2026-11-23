package com.lwq.baoku.feature.calendar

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
import top.yukonga.miuix.kmp.icon.extended.Months

class CalendarFeature : FeatureEntry {
    override val id = "calendar"
    override val title = "日历"
    override val icon = MiuixIcons.Regular.Months
    override val order = 1

    override fun registerGraph(builder: NavGraphBuilder, navController: NavHostController) {
        builder.composable(id) { CalendarScreen() }
    }
}

@Composable
fun CalendarScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        LwqCard {
            LwqText("日历（M2/M4 实现）")
            Spacer(Modifier.height(6.dp))
            LwqText("月视图 / 日视图 / 与系统日历的单向写入")
        }
        Spacer(Modifier.height(LocalBottomBarInset.current + 16.dp))
    }
}
