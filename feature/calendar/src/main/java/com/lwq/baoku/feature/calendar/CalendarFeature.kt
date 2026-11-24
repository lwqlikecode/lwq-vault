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
import com.lwq.baoku.core.featureapi.ToolEntry
import com.lwq.baoku.core.featureapi.toolRoute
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

/**
 * The same calendar, reachable a second time from inside the toolbox.
 *
 * Two routes exist on purpose during the transition (`calendar` and `toolbox/calendar`): the
 * main-bar tab stays until the toolbox has proven itself, and Navigation will not let one route
 * be registered twice. The consequence is **two independent back stack entries** for what the
 * user thinks of as one screen.
 *
 * Hard rule that follows: any calendar state (current month, selected day, scroll position)
 * must live in a ViewModel or the data layer, keyed off the data — **never** in a `remember`
 * inside this screen. Today [CalendarScreen] is a placeholder with no state, which is the only
 * reason it is safe to share; the moment it grows state, that rule binds.
 */
class CalendarTool : ToolEntry {
    override val id = "calendar"
    override val title = "日历"
    override val description = "月视图、日视图与系统日历"
    override val icon = MiuixIcons.Regular.Months
    override val order = 0

    override fun registerGraph(builder: NavGraphBuilder, navController: NavHostController) {
        builder.composable(toolRoute(id)) { CalendarScreen() }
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
