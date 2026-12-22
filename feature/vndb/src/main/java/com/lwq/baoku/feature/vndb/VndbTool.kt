package com.lwq.baoku.feature.vndb

import android.content.Context
import android.util.Log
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
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Favorites

object VndbRuntime {
    private const val LogTag = "VndbRuntime"

    @Volatile
    private var repository: VndbRepository? = null

    /**
     * Owns initialization for the same process lifetime as the cached [repository].
     *
     * Entry and Account call `initialize()` from a LaunchedEffect that dies with their
     * composition. `/authinfo` is slow: opening Search/Mine/Detail while it is in flight used to
     * cancel the only attempt and leave a stored token logged out. This scope belongs to no
     * composition. SupervisorJob keeps one failure from cancelling other work; the handler only
     * reports an unexpected failure. CancellationException is not caught, so cancellation keeps
     * its coroutine meaning.
     */
    private val initScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
            Log.e(LogTag, "VNDB initialization failed", error)
        },
    )

    /**
     * One-shot guard: non-null once initialization has been launched for this shared repository.
     * It is set before the job starts and never cleared, so repeated acquisitions (including
     * recompositions) neither launch a duplicate attempt nor retry a failed one. The repository's
     * own `initialize()` keeps its mutex and failure semantics; Entry/Account still call it
     * directly, so an explicit later call can retry a failed attempt exactly as before.
     */
    @Volatile
    private var initJob: Job? = null

    fun repository(context: Context): VndbRepository {
        val cached = repository
        if (cached != null) {
            ensureInitialized(cached)
            return cached
        }
        return synchronized(this) {
            val shared = repository
                ?: VndbRepository.create(context.applicationContext).also { repository = it }
            ensureInitialized(shared)
            shared
        }
    }

    private fun ensureInitialized(shared: VndbRepository) {
        if (initJob != null) return
        synchronized(this) {
            if (initJob != null) return
            val job = initScope.launch(start = CoroutineStart.LAZY) {
                shared.initialize()
            }
            initJob = job
            job.start()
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
