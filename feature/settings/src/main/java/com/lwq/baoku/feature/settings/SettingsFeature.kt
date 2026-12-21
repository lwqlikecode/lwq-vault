package com.lwq.baoku.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.LwqThemeMode
import com.lwq.baoku.core.designsystem.components.LwqIcon
import com.lwq.baoku.core.designsystem.components.LwqRadioRow
import com.lwq.baoku.core.designsystem.components.LwqScreenTitle
import com.lwq.baoku.core.designsystem.components.LwqSelectRow
import com.lwq.baoku.core.designsystem.components.LwqSettingsGroup
import com.lwq.baoku.core.designsystem.components.LwqSettingsRow
import com.lwq.baoku.core.designsystem.components.LwqSwitchRow
import com.lwq.baoku.core.designsystem.glass.LwqGlassSupport
import com.lwq.baoku.core.designsystem.hint
import com.lwq.baoku.core.designsystem.label
import com.lwq.baoku.core.designsystem.navigation.LwqNavBarStyle
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset
import com.lwq.baoku.core.designsystem.settings.LwqSettingsStore
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.featureapi.FeatureEntry
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Theme
import top.yukonga.miuix.kmp.icon.extended.UploadCloud

/** Route of the full-screen theme page; :app hides the bottom bar on it. */
const val ThemeSettingsRoute = "settings/theme"

/** Route of the full-screen import/export page; :app hides the bottom bar on it too. */
const val DataTransferRoute = "settings/data-transfer"

/** Route of the full-screen WebDAV page; :app hides the bottom bar on it as well. */
const val WebDavSettingsRoute = "settings/webdav"

class SettingsFeature : FeatureEntry {
    override val id = "settings"
    override val title = "设置"
    override val icon = MiuixIcons.Regular.Settings
    override val order = 9

    // The theme, import/export and WebDAV pages own the whole screen, so the bottom bar hides on
    // all three. Declared here (not in :app) so a second-level page never needs a
    // navigation-shell edit.
    override val immersiveRoutes = setOf(ThemeSettingsRoute, DataTransferRoute, WebDavSettingsRoute)

    override fun registerGraph(builder: NavGraphBuilder, navController: NavHostController) {
        builder.composable(id) {
            SettingsHomeScreen(
                onOpenTheme = { navController.navigate(ThemeSettingsRoute) },
                onOpenDataTransfer = { navController.navigate(DataTransferRoute) },
                onOpenWebDav = { navController.navigate(WebDavSettingsRoute) },
            )
        }
        builder.composable(ThemeSettingsRoute) {
            ThemeSettingsScreen(onBack = { navController.popBackStack() })
        }
        builder.composable(DataTransferRoute) {
            DataTransferScreen(onBack = { navController.popBackStack() })
        }
        builder.composable(WebDavSettingsRoute) {
            WebDavSettingsScreen(onBack = { navController.popBackStack() })
        }
    }
}

private val skinOptions = LwqSkin.entries
private val themeModeOptions = LwqThemeMode.entries

@Composable
fun SettingsHomeScreen(
    onOpenTheme: () -> Unit,
    onOpenDataTransfer: () -> Unit,
    onOpenWebDav: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(14.dp))
        LwqScreenTitle("设置")

        Spacer(Modifier.height(18.dp))
        LwqSettingsGroup(title = "外观") {
            LwqSettingsRow(
                title = "主题设置",
                subtitle = "皮肤、深浅模式、底栏与模糊",
                icon = MiuixIcons.Regular.Theme,
                onClick = onOpenTheme,
                trailing = { Chevron() },
            )
        }

        Spacer(Modifier.height(10.dp))
        ReminderPermissionsSection()

        Spacer(Modifier.height(10.dp))
        LwqSettingsGroup(title = "数据") {
            // One entry, not four rows: the four SAF actions moved to their own page so the
            // home hub stays a hub. Same shape as the theme entry above - icon, one line of
            // explanation, chevron - so a second-level page is recognisable before you open it.
            LwqSettingsRow(
                title = "导入导出",
                subtitle = "导出待办与语料，或从文件导入",
                icon = MiuixIcons.Regular.UploadCloud,
                onClick = onOpenDataTransfer,
                trailing = { Chevron() },
            )
            // Says what the page actually does: one manual run to a file on a WebDAV server,
            // tasks only. "云同步" alone reads like a background service that keeps data in
            // step on its own, which this is not.
            LwqSettingsRow(
                title = "WebDAV 云同步",
                subtitle = "手动把待办（含删除记录）推到你的 WebDAV 文件并合并",
                icon = MiuixIcons.Regular.UploadCloud,
                onClick = onOpenWebDav,
                trailing = { Chevron() },
            )
            // The system-calendar entry used to sit under a 后续接入 group here. It is not a
            // setting: the write target is picked per run in the calendar's own sheet, so the
            // action lives where the data is (toolbox -> 日历 -> 写入), not in the settings hub.
            // That group is gone now that WebDAV has a real page behind it.
        }

        Spacer(Modifier.height(LocalBottomBarInset.current + 16.dp))
    }
}

@Composable
fun ThemeSettingsScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        SettingsPageHeader(title = "主题设置", onBack = onBack)

        Spacer(Modifier.height(14.dp))
        LwqSettingsGroup(title = "主题风格") {
            val skin = LocalLwqSkin.current
            when (skin) {
                LwqSkin.Miuix -> LwqSelectRow(
                    title = "UI 引擎",
                    options = skinOptions.map { it.label },
                    selectedIndex = skinOptions.indexOf(LwqSettingsStore.skin).coerceAtLeast(0),
                    onSelect = { LwqSettingsStore.setSkin(context, skinOptions[it]) },
                )

                LwqSkin.Material3 -> skinOptions.forEach { option ->
                    LwqRadioRow(
                        title = option.label,
                        subtitle = option.hint,
                        selected = LwqSettingsStore.skin == option,
                        onClick = { LwqSettingsStore.setSkin(context, option) },
                    )
                }

                LwqSkin.BlueArchive -> skinOptions.forEach { option ->
                    LwqRadioRow(
                        title = option.label,
                        subtitle = option.hint,
                        selected = LwqSettingsStore.skin == option,
                        onClick = { LwqSettingsStore.setSkin(context, option) },
                    )
                }
            }
            LwqSwitchRow(
                title = "启用悬浮底栏",
                subtitle = "屏幕底部使用悬浮导航栏",
                checked = LwqSettingsStore.navBarStyle == LwqNavBarStyle.Floating,
                onCheckedChange = { floating ->
                    LwqSettingsStore.setNavBarStyle(
                        context,
                        if (floating) LwqNavBarStyle.Floating else LwqNavBarStyle.Attached,
                    )
                },
            )
            LwqSwitchRow(
                title = "启用模糊",
                subtitle = when {
                    skin != LwqSkin.Miuix -> "仅 MIUIX 引擎支持液态玻璃"
                    !LwqGlassSupport.available ->
                        LwqGlassSupport.unavailableReason ?: "当前系统不支持背景模糊"
                    LwqSettingsStore.glassEnabled -> "悬浮底栏采样并虚化下方内容"
                    else -> "悬浮底栏使用纯色背景"
                },
                checked = LwqSettingsStore.glassEnabled,
                enabled = skin == LwqSkin.Miuix && LwqGlassSupport.available,
                onCheckedChange = { LwqSettingsStore.setGlassEnabled(context, it) },
            )
        }

        Spacer(Modifier.height(10.dp))
        LwqSettingsGroup(title = "外观") {
            LwqSelectRow(
                title = "主题模式",
                icon = MiuixIcons.Regular.Theme,
                options = themeModeOptions.map { it.label() },
                selectedIndex = themeModeOptions.indexOf(LwqSettingsStore.themeMode).coerceAtLeast(0),
                onSelect = { LwqSettingsStore.setThemeMode(context, themeModeOptions[it]) },
            )
        }

        Spacer(Modifier.height(LocalBottomBarInset.current + 16.dp))
    }
}

/** Back row + page title shared by the second-level settings pages. */
@Composable
internal fun SettingsPageHeader(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val tokens = LocalLwqTokens.current
        LwqIcon(
            icon = MiuixIcons.Regular.Back,
            modifier = Modifier
                .size(44.dp)
                .clickable(onClick = onBack)
                // Center the unchanged 24dp glyph inside the 44dp hit target.
                .wrapContentSize(Alignment.Center)
                .padding(8.dp),
            size = 24.dp,
            tint = tokens.colors.textPrimary,
            contentDescription = "返回",
        )
        Spacer(Modifier.size(6.dp))
        LwqScreenTitle(title)
    }
}

/**
 * Trailing chevron for rows that open another page. `internal`, not private: the reminder
 * section is its own file and draws the same chevron.
 */
@Composable
internal fun Chevron() {
    val tokens = LocalLwqTokens.current
    LwqIcon(
        icon = MiuixIcons.Regular.ChevronForward,
        size = 18.dp,
        tint = tokens.colors.textSecondary,
    )
}

private fun LwqThemeMode.label(): String = when (this) {
    LwqThemeMode.System -> "跟随系统主题"
    LwqThemeMode.Light -> "浅色"
    LwqThemeMode.Dark -> "深色"
}
