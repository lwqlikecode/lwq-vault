package com.lwq.baoku

import android.app.Activity
import android.util.Log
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
import androidx.compose.runtime.remember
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
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.LwqTheme
import com.lwq.baoku.core.designsystem.components.baGeometricBackdrop
import com.lwq.baoku.core.designsystem.glass.lwqGlassSource
import com.lwq.baoku.core.designsystem.glass.rememberLwqGlassController
import com.lwq.baoku.core.designsystem.navigation.LwqNavBarStyle
import com.lwq.baoku.core.designsystem.navigation.LwqNavItem
import com.lwq.baoku.core.designsystem.navigation.LwqNavigationBar
import com.lwq.baoku.core.designsystem.navigation.LwqNavigationRail
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset
import com.lwq.baoku.core.designsystem.navigation.lwqNavSlide
import com.lwq.baoku.core.designsystem.navigation.sign
import com.lwq.baoku.core.designsystem.rememberLwqLayoutMode
import com.lwq.baoku.core.designsystem.settings.LwqSettingsStore
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.designsystem.theme.LwqMotion
import com.lwq.baoku.core.featureapi.FeatureEntry
import com.lwq.baoku.core.featureapi.FeaturePlacement
import com.lwq.baoku.core.featureapi.ToolEntry
import com.lwq.baoku.core.featureapi.ToolboxRoute
import com.lwq.baoku.core.reminder.taskReminders
import com.lwq.baoku.feature.calendar.CalendarFeature
import com.lwq.baoku.feature.calendar.CalendarTool
import com.lwq.baoku.feature.corpus.CorpusTool
import com.lwq.baoku.feature.settings.SettingsFeature
import com.lwq.baoku.feature.tasks.TasksFeature
import com.lwq.baoku.feature.toolbox.ToolboxFeature
import com.lwq.baoku.feature.vndb.VndbTool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    CorpusTool(),
    VndbTool(),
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

private const val DeepLinkTag = "BaokuApp"

/** Shares the reminder module's logcat tag so startup recovery shows up beside the receivers. */
private const val ReminderTag = "LwqReminder"

@Composable
fun BaokuApp(deepLinkDelivery: DeepLinkDelivery? = null) {
    val mode = rememberLwqLayoutMode()
    val navController = rememberNavController()
    val context = LocalContext.current
    LaunchedEffect(Unit) { LwqSettingsStore.restore(context) }

    // force-stop clears this package's alarms and the system sends no BOOT_COMPLETED to a
    // package it stopped, so nothing re-arms them when the user opens the app again; coming back
    // from the exact-alarm settings can also land in a process the system rebuilt meanwhile.
    // Both paths end here, so one pass per root composition - `Unit` keeps recomposition out.
    val appContext = context.applicationContext
    LaunchedEffect(Unit) {
        // The Room read and the alarm writes stay off the main thread, and scheduling goes
        // through the module's own seam instead of AlarmManager. Cancellation is this
        // composition going away, not a failed pass, so it is rethrown rather than logged.
        withContext(Dispatchers.IO) {
            try {
                taskReminders(appContext).rescheduleAll()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                Log.e(ReminderTag, "rescheduling reminders on start failed", error)
            }
        }
    }

    // The first delivery in this composition is the launching intent. `NavController` already
    // consumed it from `activity.intent` when the graph was created, so replaying it here would
    // open the detail destination twice on a cold start. Everything after it arrives through
    // `onNewIntent`, where Navigation looks at the intent no more - without this effect the link
    // is silently dropped and the list stays on screen.
    //
    // Safe to run early: effects start after composition applies, and `NavHost` assigns
    // `navController.graph` during composition, so the graph is always in place when
    // `handleDeepLink` matches the URI.
    val initialDeliveryId = remember { deepLinkDelivery?.id }
    LaunchedEffect(deepLinkDelivery) {
        val delivery = deepLinkDelivery ?: return@LaunchedEffect
        if (delivery.id == initialDeliveryId) return@LaunchedEffect
        // A false here is a real signal (unknown host, malformed argument), not noise, so it is
        // worth one line while diagnosing; nothing else is logged.
        if (!navController.handleDeepLink(delivery.intent)) {
            Log.d(DeepLinkTag, "unrouted deep link: ${delivery.intent.dataString}")
        }
    }

    val skin = LwqSettingsStore.skin
    val themeMode = LwqSettingsStore.themeMode
    val navBarStyle = LwqSettingsStore.navBarStyle
    val glassEnabled = LwqSettingsStore.glassEnabled
    // Also the graph's start destination, and the route assumed before the first frame.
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
    // Left-to-right order of the primary pages, which is all `lwqNavSlide` needs to compare two
    // tab routes. Derived from `navItems` so the transition direction and the bar can never
    // disagree about the order.
    val tabRoutes = navItems.map { it.id }

    // No direction flag is recorded here any more. Deriving it inside the transition lambdas
    // from initialState/targetState is the reliable form: `popUpTo(start)` + `restoreState`
    // collapses the back stack to the start destination, so a click-time flag and the actual
    // pop/push that Navigation performs do not always agree - the two pages then slid the same
    // way. `lwqNavSlide` reads the two routes and the tab order instead.
    val onNavSelect: (LwqNavItem) -> Unit = { item ->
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
    // the page's last rows jump while the bar was still animating in/out. The spec follows the
    // **direction** of travel so the inset and the bar share one clock: growing uses
    // `content`, shrinking uses `pageExit` - the same durations the floating bar's own
    // enter/exit use below. A mismatched spec left the inset still collapsing after the bar had
    // already left, and vice versa.
    val barVisible = showBottomBar && floating
    val bottomInset by animateDpAsState(
        targetValue = if (barVisible) FloatingBarInset else 0.dp,
        animationSpec = if (barVisible) LwqMotion.content(skin) else LwqMotion.pageExit(skin),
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
                    .background(tokens.colors.background)
                    // Only the Blue Archive skin paints the geometric backdrop, above the page
                    // colour and below every screen; Material and Miuix keep the plain ground.
                    // Static strokes: no animation, no pointer input, no inset change.
                    .then(
                        if (skin == LwqSkin.BlueArchive) {
                            Modifier.baGeometricBackdrop(dark = !tokens.colors.isLight)
                        } else {
                            Modifier
                        },
                    ),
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
                                val direction = lwqNavSlide(
                                    fromRoute = initialState.destination.route,
                                    toRoute = targetState.destination.route,
                                    tabRoutes = tabRoutes,
                                )
                                slideInHorizontally(LwqMotion.pageEnter(skin)) { width ->
                                    direction.sign * width / 5
                                } + fadeIn(LwqMotion.pageEnter(skin))
                            },
                            exitTransition = {
                                val direction = lwqNavSlide(
                                    fromRoute = initialState.destination.route,
                                    toRoute = targetState.destination.route,
                                    tabRoutes = tabRoutes,
                                )
                                slideOutHorizontally(LwqMotion.pageExit(skin)) { width ->
                                    -direction.sign * width / 10
                                } + fadeOut(LwqMotion.pageExit(skin))
                            },
                            // Enter/exit and their pop variants share one direction rule: the
                            // direction comes from the two routes, never from which lambda ran.
                            // Navigation reports a tab jump as a pop when `popUpTo(start)`
                            // collapses the stack, so "pop means backwards" is simply false
                            // here; `lwqNavSlide` orders two tab routes by the tab list and
                            // everything else by depth, so the pair slides the same way in both.
                            popEnterTransition = {
                                val direction = lwqNavSlide(
                                    fromRoute = initialState.destination.route,
                                    toRoute = targetState.destination.route,
                                    tabRoutes = tabRoutes,
                                )
                                slideInHorizontally(LwqMotion.pageEnter(skin)) { width ->
                                    direction.sign * width / 5
                                } + fadeIn(LwqMotion.pageEnter(skin))
                            },
                            popExitTransition = {
                                val direction = lwqNavSlide(
                                    fromRoute = initialState.destination.route,
                                    toRoute = targetState.destination.route,
                                    tabRoutes = tabRoutes,
                                )
                                slideOutHorizontally(LwqMotion.pageExit(skin)) { width ->
                                    -direction.sign * width / 10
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
