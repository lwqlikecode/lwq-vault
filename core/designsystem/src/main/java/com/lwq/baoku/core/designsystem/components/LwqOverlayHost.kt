package com.lwq.baoku.core.designsystem.components

import android.view.Window
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.designsystem.theme.LwqMotion

/**
 * 浮层生命周期的四个阶段。
 *
 * [Hidden] 之外都算「托管中」：Dialog 留在组合里，内容持续可读。
 * 关键是 [Closing] —— 复用一个 `if (cond)` 立即卸载的浮层时，可见性一变
 * Dialog 就被移出组合，退场动画根本没有宿主可演，于是「关闭」永远是硬切。
 */
internal enum class LwqOverlayPhase { Hidden, Opening, Shown, Closing }

/**
 * 浮层的可见性状态机。**纯 Kotlin，没有任何 Compose 依赖**，所以宿主关于
 * 「什么时候卸、什么时候回调 onExited」的决策可以在 JVM 单测里被真正驱动，
 * 而不是靠读源码字符串猜。
 *
 * 不变量：
 * - 初次 `visible = false` 不挂载，也不会有 [settleReveal] 产生退场回调；
 * - 挂载后 `visible = false` 进入 [Closing]，Dialog 仍在，直到 reveal 归零；
 * - [Closing] 期间重新 `visible = true` 直接回到 [Opening]（取消退场），不卸载、不回调；
 * - 重复 `visible = false` 不会重新开一次退场。
 */
internal data class LwqOverlayState(
    val mounted: Boolean = false,
    val phase: LwqOverlayPhase = LwqOverlayPhase.Hidden,
) {

    /** 退场中内容一律不再接收交互：关闭中的「保存」「删除」点下去就是第二次写入。 */
    val interactive: Boolean
        get() = phase == LwqOverlayPhase.Opening || phase == LwqOverlayPhase.Shown

    fun onVisible(visible: Boolean): LwqOverlayState = when {
        visible -> when {
            // 第一次打开：挂载，从 reveal=0 演入场。
            !mounted -> LwqOverlayState(mounted = true, phase = LwqOverlayPhase.Opening)
            // 退场途中被重新打开：同一个 reveal 从当前值反向，Dialog 不销毁重建。
            phase == LwqOverlayPhase.Closing -> copy(phase = LwqOverlayPhase.Opening)
            else -> this
        }
        // 没挂载过：什么都不做（初次 false 不创建 Dialog，也不回调 onExited）。
        !mounted -> this
        // 已经在退场：重复关闭保持幂等，不会迟发第二个 onExited。
        phase == LwqOverlayPhase.Closing -> this
        else -> copy(phase = LwqOverlayPhase.Closing)
    }

    /**
     * reveal 动画停到 [reveal] 之后的状态推进。
     *
     * 退场只有真的落到 0 才卸载并回报 [LwqOverlaySettle.exited]；被重开打断的退场
     * 在 [onVisible] 里已经离开 [Closing]，这里只会是空操作。
     */
    fun settleReveal(reveal: Float): LwqOverlaySettle = when {
        phase == LwqOverlayPhase.Closing && reveal <= 0f ->
            LwqOverlaySettle(LwqOverlayState(), exited = true)
        phase == LwqOverlayPhase.Opening && reveal >= 1f ->
            LwqOverlaySettle(copy(phase = LwqOverlayPhase.Shown), exited = false)
        else -> LwqOverlaySettle(this, exited = false)
    }

    /** 打开或关闭时 reveal 要演到哪一端。 */
    val target: Float
        get() = if (phase == LwqOverlayPhase.Closing) 0f else 1f
}

internal class LwqOverlaySettle(val state: LwqOverlayState, val exited: Boolean)

/** 交给浮层内容的两件事：当前进度，以及是否还该接收交互。 */
internal data class LwqOverlayContent(val reveal: Float, val interactive: Boolean)

/**
 * 唯一动画宿主：负责「什么时候挂 Dialog、reveal 演到哪、什么时候卸」，
 * 各浮层只管自己的排版与视觉契约。
 *
 * 与各浮层解耦的只有两处窗口差异：DialogProperties（edge-to-edge 与否）与
 * [configureWindow]（Sheet 的 ADJUST_RESIZE 之类）；平台的 window dim 与系统栏
 * 图标外观在这里统一处理，两处不会漂。
 */
@Composable
internal fun LwqAnimatedDialogHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    properties: DialogProperties,
    onExited: () -> Unit = {},
    configureWindow: ((Window) -> Unit)? = null,
    content: @Composable (LwqOverlayContent) -> Unit,
) {
    val tokens = LocalLwqTokens.current
    val skin = LocalLwqSkin.current
    // 回调必须是「最新那一版」：退场动画跑完之前调用方可能已经重组过，
    // 拿着旧的 lambda 去清数据或者去 dismiss 都会打到过期状态上。
    val dismiss by rememberUpdatedState(onDismiss)
    val exitedCallback by rememberUpdatedState(onExited)

    // 首帧就把状态与入参对齐，否则 visible 初值为 true 时要等一次后端写才能挂上 Dialog。
    var state by remember { mutableStateOf(LwqOverlayState().onVisible(visible)) }
    val reveal = remember { Animatable(0f) }
    // 退场动画落地后挂起的一笔回调。它不是立刻发出的：调用方通常要在 onExited 里交回
    // 焦点、收键盘、清编辑缓冲，那些动作必须发生在 Dialog 真的离开窗口之后，否则焦点请求
    // 会被还在的对话框窗口吞掉。
    var exitedPending by remember { mutableStateOf(false) }

    LaunchedEffect(visible) {
        // 任何一次可见性变化都撤销上一笔待发回调：退场途中被重开时绝不能补发 onExited，
        // 那会把刚重开的浮层按「已经关掉」再清一次。
        exitedPending = false
        state = state.onVisible(visible)
        if (!state.mounted) return@LaunchedEffect
        if (state.target == 1f) {
            if (state.phase != LwqOverlayPhase.Shown) {
                reveal.animateTo(1f, LwqMotion.overlay(skin))
            }
            state = state.settleReveal(reveal.value).state
        } else {
            // 退场被重开打断时这个协程会被取消：动画停在当前值，下面的 settle/exit 都不会执行。
            reveal.animateTo(0f, LwqMotion.overlay(skin))
            val settled = state.settleReveal(reveal.value)
            state = settled.state
            if (settled.exited) exitedPending = true
        }
    }

    // 等一帧再回调：这一刻 `state.mounted == false` 已经提交，Dialog 出了组合；再等一次
    // 帧回调，让窗口真的拆掉，底下的页面才拿得回焦点。这一帧里被重开的话，上面的
    // LaunchedEffect 会以新的 visible 重启，本协程随之取消，回调不会发出。
    LaunchedEffect(exitedPending, state.mounted) {
        if (!exitedPending || state.mounted) return@LaunchedEffect
        withFrameNanos { }
        if (state.mounted || !exitedPending) return@LaunchedEffect
        exitedPending = false
        exitedCallback()
    }

    if (!state.mounted) return

    Dialog(onDismissRequest = dismiss, properties = properties) {
        val view = LocalView.current
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            // 平台自带的 dim 与这里画在内容里的 scrim 是两条时钟，叠加时主界面会在
            // 关闭后亮闪一下。全局只留 scrim 这一层暗。
            window.setDimAmount(0f)
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = tokens.colors.isLight
                isAppearanceLightNavigationBars = tokens.colors.isLight
            }
            configureWindow?.invoke(window)
        }
        content(LwqOverlayContent(reveal = reveal.value, interactive = state.interactive))
    }
}

/**
 * 退场中把内容的指针事件吞掉。
 *
 * 只吞内容，不吞蒙层：蒙层上的点击只是又一次 `onDismiss`，幂等；而内容里的
 * 「保存」「删除」在关闭动画途中再点一次，就是第二次写入数据库。重开之后
 * [interactive] 回到 true，交互立刻恢复。
 */
internal fun Modifier.lwqOverlayGuard(interactive: Boolean): Modifier = then(
    if (interactive) {
        Modifier
    } else {
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
        }
    },
)
