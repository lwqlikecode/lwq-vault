package com.lwq.baoku.feature.corpus

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.lwq.baoku.core.featureapi.ToolEntry
import com.lwq.baoku.core.featureapi.toolRoute
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Favorites

/**
 * The corpus: a local, hand-written collection of short texts.
 *
 * This replaced the original M7 plan (an automatic clipboard history). The real device
 * answered that question in four probe rounds: Android 10+ hands clipboard change
 * notifications only to the focused app or the default IME, so a normal app cannot sync
 * "every copy" in the background — HyperOS additionally drops the broadcast wake-up for
 * a cached process. What is left is a library the user fills on purpose, which is what
 * this tool is. No clipboard listener, no permissions, no network.
 */
class CorpusTool : ToolEntry {

    override val id = "corpus"
    override val title = "语料库"
    override val description = "一条条存下想留住的句子"
    override val icon = MiuixIcons.Regular.Favorites

    /** After the calendar, which is order 0. */
    override val order = 1

    override fun registerGraph(builder: NavGraphBuilder, navController: NavHostController) {
        builder.composable(toolRoute(id)) {
            // The grid pushes this page, so it is a sub-page and has to offer the way back itself.
            // `immersiveRoutes` is the ToolEntry default: `toolbox/corpus` is already immersive,
            // which is what hides the bottom bar here in Compact.
            CorpusScreen(onBack = { navController.popBackStack() })
        }
    }
}
