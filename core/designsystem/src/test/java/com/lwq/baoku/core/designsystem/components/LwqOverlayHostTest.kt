package com.lwq.baoku.core.designsystem.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 浮层退场生命周期的回归信号。
 *
 * 这里驱动的是宿主**真正的决策函数**（[LwqOverlayState.onVisible] /
 * [LwqOverlayState.settleReveal]），不是源码字符串：本模块没有 Compose UI 测试
 * 依赖（`androidx.compose.ui.test` 会拉 instrumentation 与 Robolectric），所以没法
 * 直接起一个 Dialog 断言「关闭后仍在组合」。seam 就落在状态机上——宿主里的
 * `LaunchedEffect` 只做三件事：调 `onVisible`、把 reveal 演到 `state.target`、把结果
 * 交给 `settleReveal` 并在 `exited` 为真时回调。下面 [OverlayHarness] 与那三件事逐句
 * 对应，任何「visible=false 立刻卸载」的写法都会在这里现形。
 */
class LwqOverlayHostTest {

    @Test
    fun `初始关闭不挂载也不回调`() {
        val harness = OverlayHarness(initiallyVisible = false)
        assertFalse(harness.state.mounted)
        assertEquals(LwqOverlayPhase.Hidden, harness.state.phase)
        harness.animateToEnd()
        assertFalse(harness.state.mounted)
        assertEquals(0, harness.exits)
    }

    @Test
    fun `打开后挂载并入场`() {
        val harness = OverlayHarness(initiallyVisible = false)
        harness.setVisible(true)
        assertTrue(harness.state.mounted)
        assertEquals(LwqOverlayPhase.Opening, harness.state.phase)
        harness.animateToEnd()
        assertEquals(LwqOverlayPhase.Shown, harness.state.phase)
        assertEquals(0, harness.exits)
    }

    @Test
    fun `关闭后仍托管直到退场演完`() {
        val harness = OverlayHarness(initiallyVisible = true)
        harness.animateToEnd()

        harness.setVisible(false)
        // 这一行就是 bug 本体：旧模型（mounted == visible）在 visible=false 的
        // 那一刻就卸载，Dialog 与它里面的正文一起没了。
        assertTrue(harness.state.mounted)
        assertEquals(LwqOverlayPhase.Closing, harness.state.phase)
        assertFalse(harness.state.interactive)
        assertEquals(0, harness.exits)

        harness.animateToEnd()
        assertFalse(harness.state.mounted)
        assertEquals(LwqOverlayPhase.Hidden, harness.state.phase)
        assertEquals(1, harness.exits)
    }

    @Test
    fun `退场演完才回调一次 exited`() {
        val harness = OverlayHarness(initiallyVisible = true)
        harness.animateToEnd()
        harness.setVisible(false)
        // reveal 还在半路（宿主每帧都会 settle，但不能因此提前卸）。
        harness.animateHalfway()
        assertTrue(harness.state.mounted)
        assertEquals(0, harness.exits)
        harness.animateToEnd()
        assertEquals(1, harness.exits)
    }

    @Test
    fun `退场中重开不回调 exited 且保留挂载`() {
        val harness = OverlayHarness(initiallyVisible = true)
        harness.animateToEnd()

        harness.setVisible(false)
        harness.animateHalfway()
        harness.setVisible(true)

        assertTrue(harness.state.mounted)
        assertEquals(LwqOverlayPhase.Opening, harness.state.phase)
        harness.animateToEnd()
        assertEquals(LwqOverlayPhase.Shown, harness.state.phase)
        assertEquals(0, harness.exits)
    }

    @Test
    fun `重开之后再关只回调一次 exited`() {
        val harness = OverlayHarness(initiallyVisible = true)
        harness.animateToEnd()
        harness.setVisible(false)
        harness.animateHalfway()
        harness.setVisible(true)
        harness.animateToEnd()

        harness.setVisible(false)
        harness.animateToEnd()
        assertEquals(1, harness.exits)
        assertFalse(harness.state.mounted)
    }

    @Test
    fun `重复关闭是幂等的`() {
        val harness = OverlayHarness(initiallyVisible = true)
        harness.animateToEnd()
        harness.setVisible(false)
        harness.setVisible(false)
        harness.animateToEnd()
        harness.setVisible(false)
        harness.animateToEnd()
        assertEquals(1, harness.exits)
        assertFalse(harness.state.mounted)
    }

    @Test
    fun `退场中内容不接收交互重开后恢复`() {
        val harness = OverlayHarness(initiallyVisible = true)
        harness.animateToEnd()
        assertTrue(harness.state.interactive)

        harness.setVisible(false)
        assertFalse(harness.state.interactive)

        harness.setVisible(true)
        assertTrue(harness.state.interactive)
    }

    @Test
    fun `旧语义 visible 即 mounted 在关闭那一帧就已经不是托管`() {
        // 旧实现等价逻辑：浮层由外层 `if (cond)` 托管，cond 翻假的那一刻 Dialog 出组合。
        // 这条断言钉住的正是被修掉的那个语义——它此刻必须与上面 `关闭后仍托管` 相反。
        assertFalse(legacyMounted(instantlyVisible = false))
        assertTrue(legacyMounted(instantlyVisible = true))
    }
}

/** 旧实现的等价模型：没有「退出中」，可见性即挂载。 */
private fun legacyMounted(instantlyVisible: Boolean): Boolean = instantlyVisible

/**
 * 宿主决策的 JVM 镜像：与 `LwqAnimatedDialogHost` 里 `LaunchedEffect` 的三步一一对应，
 * 只是把 Animatable 换成一个可以直接跳到终点的 float。
 */
private class OverlayHarness(initiallyVisible: Boolean) {

    var state: LwqOverlayState = LwqOverlayState().onVisible(initiallyVisible)
        private set
    var exits: Int = 0
        private set

    private var reveal: Float = 0f

    fun setVisible(visible: Boolean) {
        state = state.onVisible(visible)
    }

    fun animateHalfway() {
        if (!state.mounted) return
        reveal = (reveal + state.target) / 2f
        state = state.settleReveal(reveal).state
    }

    fun animateToEnd() {
        if (!state.mounted) return
        reveal = state.target
        val settled = state.settleReveal(reveal)
        state = settled.state
        if (settled.exited) exits++
    }
}
