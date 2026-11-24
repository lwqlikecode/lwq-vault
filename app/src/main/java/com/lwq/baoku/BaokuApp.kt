package com.lwq.baoku

import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.lwq.baoku.core.designsystem.LwqLayoutMode
import com.lwq.baoku.core.designsystem.LwqTheme
import com.lwq.baoku.core.designsystem.glass.lwqGlassSource
import com.lwq.baoku.core.designsystem.glass.rememberLwqGlassController
import com.lwq.baoku.core.designsystem.navigation.LwqNavBarStyle
import com.lwq.baoku.core.designsystem.navigation.LwqNavItem
import com.lwq.baoku.core.designsystem.navigation.LwqNavigationBar
import com.lwq.baoku.core.designsystem.navigation.LwqNavigationRail
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset
import com.lwq.baoku.core.designsystem.rememberLwqLayoutMode
import com.lwq.baoku.core.designsystem.settings.LwqSettingsStore
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.designsystem.theme.LwqMotion
import com.lwq.baoku.core.featureapi.FeatureEntry
import com.lwq.baoku.core.featureapi.FeaturePlacement
import com.lwq.baoku.core.featureapi.ToolEntry
import com.lwq.baoku.core.featureapi.ToolboxRoute
import com.lwq.baoku.feature.calendar.CalendarFeature
import com.lwq.baoku.feature.calendar.CalendarTool
import com.lwq.baoku.feature.settings.SettingsFeature
import com.lwq.baoku.feature.tasks.TasksFeature
import com.lwq.baoku.feature.toolbox.ToolboxFeature

/**
 * Tools assembled into the toolbox.
 *
 * `:app` is the only place allowed to know every module, so it is also the only place that can
 * pair a container with its contents. `ToolboxFeature` receives the list and never imports a
 * tool, which keeps `feature:calendar` depending on `core:*` alone.
 *
 * Adding a tool is: implement `ToolEntry` + add one line here.
 *
 * Declared **before** `featureRegistry` on purpose: top-level properties initialise in
 * declaration order, so reading it from the registry above would hand `ToolboxFeature` a null.
 */
private val toolEntries: List<ToolEntry> = listOf(
    CalendarTool(),
)

/**
 * Every feature registers here, once. Adding a feature module means adding one
 * line below - no existing screen, theme or navigation code is touched.
 * S6 replaces this hand-written list with DI multibinding.
 */
private val featureRegistry: List<FeatureEntry> = listOf(
    TasksFeature(),
    // Kept during the transition: the calendar is reachable both as its own tab and from
    // inside the toolbox. Whether the tab survives is undecided.
    CalendarFeature(),
    ToolboxFeature(toolEntries),
    SettingsFeature(),
).sortedBy { it.order }

/** Vertical room the floating bar needs so content can scroll past it. */
private val FloatingBarInset = 120.dp
@Composable
fun BaokuApp() {
    val mode = rememberLwqLayoutMode()
    val navController = rememberNavController()
    val context = LocalContext.current
    LaunchedEffect(Unit) { LwqSettingsStore.restore(context) }

    val skin = LwqSettingsStore.skin
    val themeMode = LwqSettingsStore.themeMode
    val navBarStyle = LwqSettingsStore.navBarStyle
    val glassEnabled = LwqSettingsStore.glassEnabled
    // Also the graph's start destination; tab transitions to it need special handling
    // because popUpTo(start) makes Navigation report them as pops.
    val firstTabId = featureRegistry.first().id
    val backStackEntry by navController.currentBackStackEntryAsState()
    val rawRoute = backStackEntry?.destination?.route ?: firstTabId
    // A tool page (`toolbox/<id>`) belongs to the toolbox tab. Folding it here rather than
    // teaching every consumer about prefixes keeps one rule in one place: without the fold the
    // route matches no nav item, so the bead falls back to the first slot and **no tab at all**
    // looks selected.
    val currentId = if (rawRoute.startsWith("$ToolboxRoute/")) ToolboxRoute else rawRoute
    val navItems = featureRegistry
        .filter { it.placement == FeaturePlacement.Primary }
        .map { LwqNavItem(it.id, it.title, it.icon) }

    // Direction is recorded at click time. Deriving it inside the transition lambdas from
    // initialState/targetState is unreliable here: popUpTo(start) + restoreState collapses
    // the back stack to the start destination, so both routes can resolve to the same id.
    var forward by remember { mutableStateOf(true) }
    val onNavSelect: (LwqNavItem) -> Unit = { item ->
        forward = routeIndex(item.id) >= routeIndex(currentId)
        navController.navigateTo(item.id)
    }

    // Full-screen destinations: routes that take over the screen hide the bottom bar.
    // Aggregated from the registry - each feature declares its own, so adding a detail
    // page never means editing this file.
    val immersiveRoutes = remember { featureRegistry.flatMap { it.immersiveRoutes }.toSet() }
    // Match the **raw** route here, not the folded tab id. A tool's second-level page
    // (`toolbox/calendar/day/{date}`) folds to `toolbox`, which is never in the set, so
    // checking `currentId` would make every tool's `immersiveRoutes` silently inert - the tool
    // would hide the bottom bar for nobody and the declaration would be dead code.
    val showBottomBar = mode == LwqLayoutMode.Compact && rawRoute !in immersiveRoutes
    val floating = navBarStyle == LwqNavBarStyle.Floating

    // Animate the content inset together with the bar itself. Flipping it instantly made
    // the page's last rows jump while the bar was still animating in/out.
    val bottomInset by animateDpAsState(
        targetValue = if (showBottomBar && floating) FloatingBarInset else 0.dp,
        animationSpec = LwqMotion.content(skin),
        label = "bottomInset",
    )

    LwqTheme(skin = skin, themeMode = themeMode) {
        val tokens = LocalLwqTokens.current
        ApplySystemBarAppearance(isLight = tokens.colors.isLight)

        // Null unless the Miuix skin is active AND the user turned blur on AND the bar is
        // actually floating AND the device is API 33+. Requiring `floating` matters: in the
        // attached style nothing consumes the backdrop, and without this the source modifier
        // would keep recording the whole content layer every frame for no reason.
        // Everything below treats null as "no glass", so the Material branch, the blur-off
        // case and the attached bar render exactly as they did before this feature.
        val glass = rememberLwqGlassController(enabled = glassEnabled && floating)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(tokens.colors.background)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            // The container the floating capsule samples. It spans the full content area,
            // so the capsule's own rect falls inside it and scrolled rows genuinely pass
            // underneath instead of being covered by an opaque plate.
            //
            // The page background is repainted *inside* the recorded layer on purpose.
            // `layerBackdrop` only captures what is drawn below it in the modifier chain, so
            // a transparent container records just cards and text, leaving most of the layer
            // empty - the blur then mixes in that emptiness and the capsule turns grey. Dark
            // mode hid this (transparent reads as black, which is what the bar should look
            // like there); light mode exposed it immediately.
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .lwqGlassSource(glass)
                    .background(tokens.colors.background),
            ) {
                if (mode != LwqLayoutMode.Compact) {
                    LwqNavigationRail(
                        items = navItems,
                        currentId = currentId,
                        onSelect = onNavSelect,
                    )
                }

                Column(Modifier.weight(1f).fillMaxHeight()) {
                    CompositionLocalProvider(
                        LocalBottomBarInset provides bottomInset,
                    ) {
                        NavHost(
                            navController = navController,
                            startDestination = firstTabId,
                            modifier = Modifier.weight(1f),
                            enterTransition = {
                                slideInHorizontally(LwqMotion.pageEnter(skin)) { width ->
                                    if (forward) width / 5 else -width / 5
                                } + fadeIn(LwqMotion.pageEnter(skin))
                            },
                            exitTransition = {
                                slideOutHorizontally(LwqMotion.pageExit(skin)) { width ->
                                    if (forward) -width / 10 else width / 10
                                } + fadeOut(LwqMotion.pageExit(skin))
                            },
                            popEnterTransition = {
                                // Landing back on the first tab is a *tab switch*, not a
                                // "back": popUpTo(start) collapses the stack, so Navigation
                                // reports this as a pop even though the user simply jumped to
                                // the leftmost tab. The stock pop mapping then slides the new
                                // page in from the right, which reads as the animation running
                                // backwards. For that one case, follow the tab order instead.
                                val toFirstTab = targetState.destination.route == firstTabId
                                slideInHorizontally(LwqMotion.pageEnter(skin)) { width ->
                                    val sign = if (toFirstTab) {
                                        if (forward) 1 else -1
                                    } else {
                                        if (forward) -1 else 1
                                    }
                                    sign * width / 5
                                } + fadeIn(LwqMotion.pageEnter(skin))
                            },
                            popExitTransition = {
                                val toFirstTab = targetState.destination.route == firstTabId
                                slideOutHorizontally(LwqMotion.pageExit(skin)) { width ->
                                    val sign = if (toFirstTab) {
                                        if (forward) -1 else 1
                                    } else {
                                        if (forward) 1 else -1
                                    }
                                    sign * width / 10
                                } + fadeOut(LwqMotion.pageExit(skin))
                            },
                        ) {
                            featureRegistry.forEach { feature ->
                                feature.registerGraph(this, navController)
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = showBottomBar && !floating,
                        // The outgoing bar slides fully off-screen instead of fading in
                        // place: a half-transparent full-width bar sitting on top of the
                        // last card reads as a rendering glitch.
                        enter = fadeIn(LwqMotion.content(skin)) +
                            slideInVertically(LwqMotion.content(skin)) { it },
                        exit = fadeOut(LwqMotion.pageExit(skin)) +
                            slideOutVertically(LwqMotion.pageExit(skin)) { it },
                    ) {
                        LwqNavigationBar(
                            style = LwqNavBarStyle.Attached,
                            items = navItems,
                            currentId = currentId,
                            onSelect = onNavSelect,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = showBottomBar && floating,
                modifier = Modifier.fillMaxSize(),
                enter = fadeIn(LwqMotion.content(skin)) +
                    slideInVertically(LwqMotion.content(skin)) { it / 2 },
                exit = fadeOut(LwqMotion.pageExit(skin)) +
                    slideOutVertically(LwqMotion.pageExit(skin)) { it },
            ) {
                // The capsule fills the width and anchors itself horizontally, so vertical
                // placement comes from this overlay. The bottom padding is what the old
                // FloatingNavigationBar used to add internally (26dp above the navigation
                // inset); the glass bead is 3dp taller than the capsule on each side, so it
                // needs that room too.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 26.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    LwqNavigationBar(
                        style = LwqNavBarStyle.Floating,
                        items = navItems,
                        currentId = currentId,
                        onSelect = onNavSelect,
                        glass = glass,
                    )
                }
            }
        }
    }
}

/**
 * Keeps status/navigation bar icons readable against our own background instead of
 * inheriting whatever the system dark theme implies.
 */
@Composable
private fun ApplySystemBarAppearance(isLight: Boolean) {
    val view = LocalView.current
    SideEffect {
        val activity = view.context as? Activity ?: return@SideEffect
        WindowCompat.getInsetsController(activity.window, view).apply {
            isAppearanceLightStatusBars = isLight
            isAppearanceLightNavigationBars = isLight
        }
    }
}

private fun NavHostController.navigateTo(id: String) {
    navigate(id) {
        popUpTo(graph.startDestinationId) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** Index of a route in the registry, used only to decide slide direction. */
private fun routeIndex(route: String?): Int =
    featureRegistry.indexOfFirst { it.id == route }.coerceAtLeast(0)
