package com.lwq.baoku.core.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 皮肤枚举与明暗模式解析的契约。
 *
 * 断言只盯 JVM 上可观测的事实：枚举项、顺序、文案、valueOf 的旧名兼容，以及
 * [LwqThemeMode.resolveDark] 的真值表。设计色值与截图都不在这里——换色不该让这份
 * 契约变红，像素属于界面测试，这里守住的是主题选择的输入面。
 */
class LwqSkinContractTest {

    // ---- 枚举身份 -------------------------------------------------------------

    @Test
    fun `皮肤恰好三项且顺序固定`() {
        assertEquals(
            "枚举顺序就是设置页里皮肤的排列顺序，改序等于改排版",
            listOf(LwqSkin.Material3, LwqSkin.Miuix, LwqSkin.BlueArchive),
            LwqSkin.entries.toList(),
        )
    }

    @Test
    fun `皮肤项唯一`() {
        val names = LwqSkin.entries.map { it.name }
        assertEquals(
            "枚举项不得重名，否则 valueOf 与落盘还原都会出现歧义",
            names.size,
            names.toSet().size,
        )
    }

    @Test
    fun `BlueArchive 是第三项`() {
        assertEquals(2, LwqSkin.BlueArchive.ordinal)
        assertEquals(LwqSkin.BlueArchive, LwqSkin.entries[2])
        assertEquals(2, LwqSkin.entries.indexOf(LwqSkin.BlueArchive))
    }

    // ---- 选择器文案 -----------------------------------------------------------

    @Test
    fun `每个皮肤的 label 非空且互异`() {
        for (skin in LwqSkin.entries) {
            assertTrue("${skin.name} 的 label 要有可读文案", skin.label.isNotBlank())
        }

        val labels = LwqSkin.entries.map { it.label }
        assertEquals(
            "三块皮肤的 label 必须互不相同，选择器里才分得开",
            labels.size,
            labels.toSet().size,
        )
    }

    @Test
    fun `每个皮肤的 hint 非空且互异`() {
        for (skin in LwqSkin.entries) {
            assertTrue("${skin.name} 的 hint 要有可读文案", skin.hint.isNotBlank())
        }

        val hints = LwqSkin.entries.map { it.hint }
        assertEquals(
            "三块皮肤的 hint 必须互不相同，副标题不该出现重复",
            hints.size,
            hints.toSet().size,
        )
    }

    @Test
    fun `同一皮肤的 label 与 hint 不重样`() {
        for (skin in LwqSkin.entries) {
            assertNotEquals(
                "${skin.name} 的 hint 不该只是复读 label",
                skin.label,
                skin.hint,
            )
        }
    }

    // ---- 旧名兼容 -------------------------------------------------------------

    @Test
    fun `旧 name Material3 与 Miuix 以及第三皮肤 BlueArchive 的 valueOf 都能解析`() {
        assertEquals(LwqSkin.Material3, LwqSkin.valueOf("Material3"))
        assertEquals(LwqSkin.Miuix, LwqSkin.valueOf("Miuix"))
        assertEquals(LwqSkin.BlueArchive, LwqSkin.valueOf("BlueArchive"))
    }

    @Test
    fun `枚举名保持落盘时的字面量`() {
        // 磁盘里存的就是 name；名字一旦被改，旧数据就读不回来。
        assertEquals("Material3", LwqSkin.Material3.name)
        assertEquals("Miuix", LwqSkin.Miuix.name)
        assertEquals("BlueArchive", LwqSkin.BlueArchive.name)

        for (skin in LwqSkin.entries) {
            assertEquals("valueOf 与 name 必须互为往返", skin, LwqSkin.valueOf(skin.name))
        }
    }

    // ---- 明暗解析 -------------------------------------------------------------

    @Test
    fun `System 模式跟随系统深浅`() {
        assertFalse(LwqThemeMode.System.resolveDark(systemDark = false))
        assertTrue(LwqThemeMode.System.resolveDark(systemDark = true))
    }

    @Test
    fun `Light 模式无视系统始终为亮`() {
        assertFalse(LwqThemeMode.Light.resolveDark(systemDark = false))
        assertFalse(LwqThemeMode.Light.resolveDark(systemDark = true))
    }

    @Test
    fun `Dark 模式无视系统始终为暗`() {
        assertTrue(LwqThemeMode.Dark.resolveDark(systemDark = false))
        assertTrue(LwqThemeMode.Dark.resolveDark(systemDark = true))
    }
}
