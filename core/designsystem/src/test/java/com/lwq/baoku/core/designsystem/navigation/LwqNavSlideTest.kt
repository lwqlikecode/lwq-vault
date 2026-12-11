package com.lwq.baoku.core.designsystem.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class LwqNavSlideTest {

    private val tabRoutes = listOf("tasks", "calendar", "toolbox", "settings")

    @Test
    fun `push 任务详情页是前进`() {
        assertEquals(
            LwqNavSlide.Forward,
            lwqNavSlide("tasks", "tasks/detail/{taskId}", tabRoutes),
        )
    }

    @Test
    fun `pop 任务详情页回到任务是返回`() {
        assertEquals(
            LwqNavSlide.Back,
            lwqNavSlide("tasks/detail/{taskId}", "tasks", tabRoutes),
        )
    }

    @Test
    fun `tab 跳过中间项前进`() {
        assertEquals(
            LwqNavSlide.Forward,
            lwqNavSlide("tasks", "settings", tabRoutes),
        )
    }

    @Test
    fun `tab 跳过中间项后退`() {
        assertEquals(
            LwqNavSlide.Back,
            lwqNavSlide("settings", "tasks", tabRoutes),
        )
    }

    @Test
    fun `相邻 tab 前进`() {
        assertEquals(
            LwqNavSlide.Forward,
            lwqNavSlide("tasks", "calendar", tabRoutes),
        )
    }

    @Test
    fun `相邻 tab 后退`() {
        assertEquals(
            LwqNavSlide.Back,
            lwqNavSlide("calendar", "tasks", tabRoutes),
        )
    }

    @Test
    fun `同级 tab 重复点击是前进`() {
        assertEquals(
            LwqNavSlide.Forward,
            lwqNavSlide("tasks", "tasks", tabRoutes),
        )
    }

    @Test
    fun `进入工具箱工具页是前进`() {
        assertEquals(
            LwqNavSlide.Forward,
            lwqNavSlide("toolbox", "toolbox/calendar", tabRoutes),
        )
    }

    @Test
    fun `工具页回到工具箱网格是返回`() {
        assertEquals(
            LwqNavSlide.Back,
            lwqNavSlide("toolbox/calendar", "toolbox", tabRoutes),
        )
    }

    @Test
    fun `工具二级页跨级回到别的 tab 是返回`() {
        assertEquals(
            LwqNavSlide.Back,
            lwqNavSlide("toolbox/calendar/day/{date}", "tasks", tabRoutes),
        )
    }

    @Test
    fun `设置二级页返回设置是返回`() {
        assertEquals(
            LwqNavSlide.Back,
            lwqNavSlide("settings/theme", "settings", tabRoutes),
        )
    }

    @Test
    fun `首帧无来源按前进处理`() {
        assertEquals(
            LwqNavSlide.Forward,
            lwqNavSlide(null, "tasks", tabRoutes),
        )
    }

    @Test
    fun `一级页有序列表为空时一律前进`() {
        assertEquals(LwqNavSlide.Forward, lwqNavSlide(null, "tasks", emptyList()))
        assertEquals(LwqNavSlide.Forward, lwqNavSlide("tasks", "tasks", emptyList()))
        assertEquals(
            LwqNavSlide.Forward,
            lwqNavSlide("a/b", "tasks/detail/{taskId}", emptyList()),
        )
    }

    // 只对**同深度**成立：两端都不是一级页且深度相同时无法判断 push/pop，按前进处理。
    // 深度不同时按层级判断，见下面两个用例。
    @Test
    fun `两端都是未知 route 且同深度时按前进处理`() {
        assertEquals(
            LwqNavSlide.Forward,
            lwqNavSlide("unknown/one", "unknown/two", tabRoutes),
        )
    }

    @Test
    fun `符号方向`() {
        assertEquals(1, LwqNavSlide.Forward.sign)
        assertEquals(-1, LwqNavSlide.Back.sign)
    }

    // 两端都不是一级页，只能靠层级判断：深 -> 浅是返回。这也正是旧实现把目标当成
    // 「非一级页 = 前进」时判错的那条路径。
    @Test
    fun `工具二级页退回工具页是返回`() {
        assertEquals(
            LwqNavSlide.Back,
            lwqNavSlide("toolbox/calendar/day/{date}", "toolbox/calendar", tabRoutes),
        )
    }

    @Test
    fun `深层二级页退回浅层二级页是返回`() {
        assertEquals(
            LwqNavSlide.Back,
            lwqNavSlide("months/deep/a/b", "months/deep", tabRoutes),
        )
    }

    @Test
    fun `二级页进入更深一级是前进`() {
        assertEquals(
            LwqNavSlide.Forward,
            lwqNavSlide("toolbox/calendar", "toolbox/calendar/day/{date}", tabRoutes),
        )
    }

    @Test
    fun `同一二级页重复导航是前进`() {
        assertEquals(
            LwqNavSlide.Forward,
            lwqNavSlide("settings/theme", "settings/theme", tabRoutes),
        )
    }

    @Test
    fun `深度按斜杠分段计数`() {
        assertEquals(4, depthOf("toolbox/calendar/day/{date}"))
        assertEquals(1, depthOf("tasks"))
        assertEquals(2, depthOf("settings/theme"))
        assertEquals(4, depthOf("months/deep/a/b"))
    }

    // 空的一级页表是明确降级：连"哪些是一级页"都不知道，就不谈层级，一律前进。
    @Test
    fun `一级页表为空时深层退回浅层也不判深度`() {
        assertEquals(LwqNavSlide.Forward, lwqNavSlide("a/b/c", "a", emptyList()))
    }
}
