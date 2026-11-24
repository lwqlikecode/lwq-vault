package com.lwq.baoku.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import com.lwq.baoku.core.designsystem.components.LwqRadioRow
import com.lwq.baoku.core.designsystem.components.LwqScreenTitle
import com.lwq.baoku.core.designsystem.components.LwqSelectRow
import com.lwq.baoku.core.designsystem.components.LwqSettingsGroup
import com.lwq.baoku.core.designsystem.components.LwqSettingsRow
import com.lwq.baoku.core.designsystem.components.LwqSwitchRow
import com.lwq.baoku.core.designsystem.glass.LwqGlassSupport
import com.lwq.baoku.core.designsystem.navigation.LwqNavBarStyle
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset
import com.lwq.baoku.core.designsystem.settings.LwqSettingsStore
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.featureapi.FeatureEntry
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Alarm
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Theme
import top.yukonga.miuix.kmp.icon.extended.UploadCloud

/** Route of the full-screen theme page; :app hides the bottom bar on it. */
const val ThemeSettingsRoute = "settings/theme"

class SettingsFeature : FeatureEntry {
    override val id = "settings"
    override val title = "设置"
    override val icon = MiuixIcons.Regular.Settings
    override val order = 9

    // The theme page owns the whole screen, so the bottom bar hides on it. Declared
    // here (not in :app) so a second-level page never needs a navigation-shell edit.
    override val immersiveRoutes = setOf(ThemeSettingsRoute)

    override fun registerGraph(builder: NavGraphBuilder, navController: NavHostController) {
        builder.composable(id) {
            SettingsHomeScreen(onOpenTheme = { navController.navigate(ThemeSettingsRoute) })
        }
        builder.composable(ThemeSettingsRoute) {
            ThemeSettingsScreen(onBack = { navController.popBackStack() })
        }
    }
}

private val skinOptions = LwqSkin.entries
private val themeModeOptions = LwqThemeMode.entries

@Composable
fun SettingsHomeScreen(onOpenTheme: () -> Unit, modifier: Modifier = Modifier) {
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
        DataTransferSection()

        Spacer(Modifier.height(10.dp))
        LwqSettingsGroup(title = "后续接入") {
            LwqSettingsRow(
                title = "WebDAV 云同步",
                subtitle = "M5：配置地址、账号与冲突策略",
                icon = MiuixIcons.Regular.UploadCloud,
            )
            LwqSettingsRow(
                title = "提醒策略",
                subtitle = "M3：精确闹钟、通知动作与重复规则",
                icon = MiuixIcons.Regular.Alarm,
            )
            // The system-calendar entry used to sit here as an M4 placeholder. It is not a
            // setting: the write target is picked per run in the calendar's own sheet, so the
            // action lives where the data is (toolbox -> 日历 -> 写入), not in the settings hub.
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            val tokens = LocalLwqTokens.current
            MiuixIcon(
                MiuixIcons.Regular.Back,
                "返回",
                Modifier
                    .size(40.dp)
                    .clickable(onClick = onBack)
                    .padding(8.dp),
                tokens.colors.textPrimary,
            )
            Spacer(Modifier.size(6.dp))
            LwqScreenTitle("主题设置")
        }

        Spacer(Modifier.height(14.dp))
        LwqSettingsGroup(title = "主题风格") {
            val skin = LocalLwqSkin.current
            when (skin) {
                LwqSkin.Miuix -> LwqSelectRow(
                    title = "UI 引擎",
                    options = skinOptions.map { it.label() },
                    selectedIndex = skinOptions.indexOf(LwqSettingsStore.skin).coerceAtLeast(0),
                    onSelect = { LwqSettingsStore.setSkin(context, skinOptions[it]) },
                )

                LwqSkin.Material3 -> skinOptions.forEach { option ->
                    LwqRadioRow(
                        title = option.label(),
                        subtitle = option.hint(),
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

/** Trailing chevron for rows that open another page. */
@Composable
private fun Chevron() {
    val tokens = LocalLwqTokens.current
    MiuixIcon(
        MiuixIcons.Regular.ChevronForward,
        null,
        Modifier.size(18.dp),
        tokens.colors.textSecondary,
    )
}

private fun LwqSkin.label(): String = when (this) {
    LwqSkin.Material3 -> "Google Material 3"
    LwqSkin.Miuix -> "MiuiX"
}

private fun LwqSkin.hint(): String = when (this) {
    LwqSkin.Material3 -> "标准 Material Design 界面"
    LwqSkin.Miuix -> "类 HyperOS 风格界面"
}

private fun LwqThemeMode.label(): String = when (this) {
    LwqThemeMode.System -> "跟随系统主题"
    LwqThemeMode.Light -> "浅色"
    LwqThemeMode.Dark -> "深色"
}
