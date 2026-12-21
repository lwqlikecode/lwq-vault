package com.lwq.baoku.core.designsystem.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.LwqThemeMode
import com.lwq.baoku.core.designsystem.navigation.LwqNavBarStyle
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 皮肤选择落盘后还能读回来，这一条承诺断言在 JVM 上。
 *
 * 这里走的是 Robolectric 提供的真 `Context` 与真 `SharedPreferences`（sdk 34），
 * 不替换存储实现：`setSkin` 写进去的是哪把键、restore 读出来的是哪个枚举名，
 * 都是磁盘上的事实。三条承诺分别由下面的用例守住：
 *
 * - 每个 [LwqSkin] 值都能往返，落盘键 `skin` 保存的是 `value.name`；
 * - 第三皮肤 BlueArchive 有独立用例，Material3 / Miuix 的往返不回归；
 * - 磁盘上出现不认识的别名时 restore 不崩，当前值原样保留；
 * - `skin` 与 `theme_mode` / `glass_enabled` 各占一把键，互不覆盖。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LwqSettingsStoreTest {

    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

        // 存储是进程级单例：先用公开 setter 把内存值拉回出厂态，再把磁盘清空，
        // 于是每个用例都从「内存默认值 + 磁盘空白」这块干净地面上起步。
        LwqSettingsStore.setSkin(context, LwqSkin.Miuix)
        LwqSettingsStore.setThemeMode(context, LwqThemeMode.System)
        LwqSettingsStore.setGlassEnabled(context, false)
        LwqSettingsStore.setNavBarStyle(context, LwqNavBarStyle.Floating)
        prefs.edit().clear().commit()
    }

    // ---- 落盘契约 -------------------------------------------------------------

    @Test
    fun `每个皮肤都能落盘并从磁盘还原`() {
        for (skin in LwqSkin.entries) {
            prefs.edit().clear().apply()

            LwqSettingsStore.setSkin(context, skin)
            assertEquals(
                "保存 $skin 时磁盘键 $KEY_SKIN 必须写枚举名",
                skin.name,
                storedSkin(),
            )

            // 把内存里的当前值挪到另一块皮肤，好让 restore 真的有东西可覆盖。
            val decoy = otherSkin(skin)
            LwqSettingsStore.setSkin(context, decoy)
            assertEquals(decoy, LwqSettingsStore.skin)

            // 磁盘改回原值，内存仍停在 decoy：restore 只能从磁盘取值。
            writeStoredSkin(skin.name)
            LwqSettingsStore.restore(context)

            assertEquals("restore 必须把 $skin 从磁盘读回来", skin, LwqSettingsStore.skin)
            assertEquals("restore 不该改写磁盘上的枚举名", skin.name, storedSkin())
        }
    }

    @Test
    fun `第三皮肤 BlueArchive 显式往返`() {
        LwqSettingsStore.setSkin(context, LwqSkin.BlueArchive)
        assertEquals(LwqSkin.BlueArchive, LwqSettingsStore.skin)
        assertEquals("BlueArchive", storedSkin())

        // 切回旧皮肤：内存与磁盘一起变成 Material3。
        LwqSettingsStore.setSkin(context, LwqSkin.Material3)
        assertEquals(LwqSkin.Material3, LwqSettingsStore.skin)
        assertEquals(LwqSkin.Material3.name, storedSkin())

        // 磁盘改回第三皮肤再 restore：第三皮肤要把当前值顶回来。
        writeStoredSkin(LwqSkin.BlueArchive.name)
        assertEquals(LwqSkin.BlueArchive.name, storedSkin())
        LwqSettingsStore.restore(context)

        assertEquals(LwqSkin.BlueArchive, LwqSettingsStore.skin)
    }

    @Test
    fun `Material3 与 Miuix 的往返不回归`() {
        // 出厂默认仍是 Miuix：空磁盘 restore 不该把皮肤改成别的。
        LwqSettingsStore.restore(context)
        assertEquals(LwqSkin.Miuix, LwqSettingsStore.skin)

        for (skin in listOf(LwqSkin.Material3, LwqSkin.Miuix)) {
            val decoy = otherSkin(skin)

            LwqSettingsStore.setSkin(context, skin)
            assertEquals("旧皮肤 $skin 落盘仍是枚举名", skin.name, storedSkin())

            LwqSettingsStore.setSkin(context, decoy)
            writeStoredSkin(skin.name)
            LwqSettingsStore.restore(context)

            assertEquals("旧皮肤 $skin 的往返不能回归", skin, LwqSettingsStore.skin)
        }
    }

    // ---- 不认识的别名 ---------------------------------------------------------

    @Test
    fun `未知皮肤别名 restore 不崩且保留当前值`() {
        LwqSettingsStore.setSkin(context, LwqSkin.Material3)
        writeStoredSkin("BlueArchiveFuture")

        LwqSettingsStore.restore(context)

        assertEquals(
            "未知别名必须被忽略，当前值原样保留",
            LwqSkin.Material3,
            LwqSettingsStore.skin,
        )
        assertEquals("restore 不该清掉或修正磁盘上的原值", "BlueArchiveFuture", storedSkin())

        // 大小写不符同样认不出来，当前值落在默认皮肤上也照样守住。
        LwqSettingsStore.setSkin(context, LwqSkin.Miuix)
        writeStoredSkin("MIUIX")
        LwqSettingsStore.restore(context)

        assertEquals(LwqSkin.Miuix, LwqSettingsStore.skin)
    }

    // ---- 各键互不干扰 ---------------------------------------------------------

    @Test
    fun `皮肤与 themeMode 和 glassEnabled 互不覆盖`() {
        val skin = LwqSkin.BlueArchive
        val mode = LwqThemeMode.Dark
        val glass = true

        LwqSettingsStore.setSkin(context, skin)
        assertEquals("写皮肤不该动 themeMode", LwqThemeMode.System, LwqSettingsStore.themeMode)
        assertEquals("写皮肤不该动 glassEnabled", false, LwqSettingsStore.glassEnabled)

        LwqSettingsStore.setThemeMode(context, mode)
        assertEquals("写 themeMode 不该动皮肤", skin, LwqSettingsStore.skin)

        LwqSettingsStore.setGlassEnabled(context, glass)
        assertEquals("写 glassEnabled 不该动皮肤", skin, LwqSettingsStore.skin)
        assertEquals("写 glassEnabled 不该动 themeMode", mode, LwqSettingsStore.themeMode)

        // 三项各占一把键：键名不串，值也都在。
        assertEquals(skin.name, prefs.getString(KEY_SKIN, null))
        assertEquals(mode.name, prefs.getString(KEY_THEME_MODE, null))
        assertEquals(glass, prefs.getBoolean(KEY_GLASS, false))

        // 内存三项全部改成别的值，磁盘改回原样后 restore 应各归各位。
        LwqSettingsStore.setSkin(context, LwqSkin.Material3)
        LwqSettingsStore.setThemeMode(context, LwqThemeMode.Light)
        LwqSettingsStore.setGlassEnabled(context, !glass)
        prefs.edit()
            .putString(KEY_SKIN, skin.name)
            .putString(KEY_THEME_MODE, mode.name)
            .putBoolean(KEY_GLASS, glass)
            .apply()

        LwqSettingsStore.restore(context)

        assertEquals(skin, LwqSettingsStore.skin)
        assertEquals(mode, LwqSettingsStore.themeMode)
        assertEquals(glass, LwqSettingsStore.glassEnabled)
    }

    // ---- 夹具 -----------------------------------------------------------------

    /**
     * 直接读磁盘，不经过 [LwqSettingsStore]：断言的是「存了什么字符串」这份契约，
     * 不是内存里的那个状态对象。
     */
    private fun storedSkin(): String? = prefs.getString(KEY_SKIN, null)

    private fun writeStoredSkin(raw: String) {
        prefs.edit().putString(KEY_SKIN, raw).apply()
    }

    /** 内存里挪去的那块皮肤，必须与本轮断言的那块不同，否则 restore 无从证明。 */
    private fun otherSkin(skin: LwqSkin): LwqSkin = LwqSkin.entries.first { it != skin }

    private companion object {
        /** 与 LwqSettingsStore 里私有的字面量对齐，测试盯的就是落盘事实。 */
        const val PREFS_FILE = "lwq_settings"
        const val KEY_SKIN = "skin"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_GLASS = "glass_enabled"
    }
}
