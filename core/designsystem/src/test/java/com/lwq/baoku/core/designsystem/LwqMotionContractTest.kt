package com.lwq.baoku.core.designsystem

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TweenSpec
import com.lwq.baoku.core.designsystem.theme.LwqMotion
import org.junit.Assert.assertEquals
import org.junit.Test

class LwqMotionContractTest {
    private val specs: List<(LwqSkin) -> FiniteAnimationSpec<Float>> = listOf(
        { skin -> LwqMotion.pageEnter(skin) },
        { skin -> LwqMotion.pageExit(skin) },
        { skin -> LwqMotion.overlay(skin) },
        { skin -> LwqMotion.content(skin) },
    )

    @Test
    fun `BA 沿用基础动效而 MIUIX 使用慢时钟`() {
        specs.forEachIndexed { index, factory ->
            val materialDuration = (factory(LwqSkin.Material3) as TweenSpec<*>).durationMillis
            val baDuration = (factory(LwqSkin.BlueArchive) as TweenSpec<*>).durationMillis
            val miuixDuration = (factory(LwqSkin.Miuix) as TweenSpec<*>).durationMillis

            assertEquals("第 $index 组动效的 BA 时长应等于基础时长", materialDuration, baDuration)
            assertEquals(
                "第 $index 组动效的 MIUIX 时长应保持 1.4 倍",
                (materialDuration * 1.4f).toInt(),
                miuixDuration,
            )
        }
    }
}
