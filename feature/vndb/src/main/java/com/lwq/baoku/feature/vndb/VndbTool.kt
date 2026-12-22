package com.lwq.baoku.feature.vndb

import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.lwq.baoku.core.featureapi.ToolEntry
import com.lwq.baoku.feature.vndb.data.VndbRepository
import com.lwq.baoku.feature.vndb.ui.VndbAccountScreen
import com.lwq.baoku.feature.vndb.ui.VndbDetailScreen
import com.lwq.baoku.feature.vndb.ui.VndbEntryScreen
import com.lwq.baoku.feature.vndb.ui.VndbMineScreen
import com.lwq.baoku.feature.vndb.ui.VndbSearchScreen
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Favorites

object VndbRuntime {
    @Volatile
    private var repository: VndbRepository? = null

    fun repository(context: Context): VndbRepository {
        repository?.let { return it }
        return synchronized(this) {
            repository ?: VndbRepository.create(context.applicationContext).also { repository = it }
        }
    }
}

class VndbTool : ToolEntry {
    override val id = "vndb"
    override val title = "VNDB"
    override val description = "搜索视觉小说，管理收藏与评分"
    override val icon = MiuixIcons.Regular.Favorites
    override val order = 2
    override val immersiveRoutes: Set<String> = VndbRoutes.immersiveRoutes

    override fun registerGraph(builder: NavGraphBuilder, navController: NavHostController) {
        builder.composable(VndbRoutes.Entry) {
            val repository = VndbRuntime.repository(LocalContext.current)
            VndbEntryScreen(
                repository = repository,
                onBack = { navController.popBackStack() },
                onSearch = { navController.navigate(VndbRoutes.Search) },
                onMine = { navController.navigate(VndbRoutes.Mine) },
                onAccount = { navController.navigate(VndbRoutes.Account) },
            )
        }
        builder.composable(VndbRoutes.Search) {
            val repository = VndbRuntime.repository(LocalContext.current)
            VndbSearchScreen(
                repository = repository,
                onBack = { navController.popBackStack() },
                onOpenDetail = { vnId -> navController.navigate(VndbRoutes.detail(vnId)) },
            )
        }
        builder.composable(VndbRoutes.Mine) {
            val repository = VndbRuntime.repository(LocalContext.current)
            VndbMineScreen(
                repository = repository,
                onBack = { navController.popBackStack() },
                onOpenDetail = { vnId -> navController.navigate(VndbRoutes.detail(vnId)) },
                onAccount = { navController.navigate(VndbRoutes.Account) },
            )
        }
        builder.composable(VndbRoutes.Account) {
            val repository = VndbRuntime.repository(LocalContext.current)
            VndbAccountScreen(
                repository = repository,
                onBack = { navController.popBackStack() },
            )
        }
        builder.composable(
            route = VndbRoutes.DetailPattern,
            arguments = listOf(navArgument("vnId") { type = NavType.StringType }),
        ) { entry ->
            val repository = VndbRuntime.repository(LocalContext.current)
            VndbDetailScreen(
                repository = repository,
                vnId = entry.arguments?.getString("vnId").orEmpty(),
                onBack = { navController.popBackStack() },
                onAccount = { navController.navigate(VndbRoutes.Account) },
            )
        }
    }
}
