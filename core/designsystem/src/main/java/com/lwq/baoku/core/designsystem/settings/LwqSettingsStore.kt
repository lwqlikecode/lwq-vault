package com.lwq.baoku.core.designsystem.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.LwqThemeMode
import com.lwq.baoku.core.designsystem.navigation.LwqNavBarStyle

/**
 * Process-wide observable settings, persisted in one SharedPreferences file.
 *
 * Deliberately not a ViewModel yet: the skeleton only needs "change it in Settings ->
 * repaint immediately", and observable values do exactly that. S6 moves this behind
 * DataStore + DI together with the rest of the settings.
 */
object LwqSettingsStore {

    private const val PREFS = "lwq_settings"
    private const val KEY_NAV_BAR_STYLE = "nav_bar_style"
    private const val KEY_SKIN = "skin"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_GLASS = "glass_enabled"

    var navBarStyle by mutableStateOf(LwqNavBarStyle.Floating)
        private set

    var skin by mutableStateOf(LwqSkin.Miuix)
        private set

    var themeMode by mutableStateOf(LwqThemeMode.System)
        private set

    /**
     * Liquid glass on the floating bar.
     *
     * Off by default. The blur is a per-frame GPU pipeline (record the content layer, blur
     * it, composite it), and the accepted baseline is the plain opaque capsule. Shipping it
     * on would put every device on a path nobody has watched for scroll jank yet, and would
     * remove the plain look as a reference to compare against. Opt-in keeps the old
     * rendering one switch away and keeps the first release honest about what is verified.
     */
    var glassEnabled by mutableStateOf(false)
        private set

    fun restore(context: Context) {
        val prefs = prefs(context)
        prefs.getString(KEY_NAV_BAR_STYLE, null)?.let { saved ->
            runCatching { LwqNavBarStyle.valueOf(saved) }.onSuccess { navBarStyle = it }
        }
        prefs.getString(KEY_SKIN, null)?.let { saved ->
            runCatching { LwqSkin.valueOf(saved) }.onSuccess { skin = it }
        }
        prefs.getString(KEY_THEME_MODE, null)?.let { saved ->
            runCatching { LwqThemeMode.valueOf(saved) }.onSuccess { themeMode = it }
        }
        glassEnabled = prefs.getBoolean(KEY_GLASS, false)
    }

    fun setNavBarStyle(context: Context, value: LwqNavBarStyle) {
        navBarStyle = value
        prefs(context).edit().putString(KEY_NAV_BAR_STYLE, value.name).apply()
    }

    fun setSkin(context: Context, value: LwqSkin) {
        skin = value
        prefs(context).edit().putString(KEY_SKIN, value.name).apply()
    }

    fun setThemeMode(context: Context, value: LwqThemeMode) {
        themeMode = value
        prefs(context).edit().putString(KEY_THEME_MODE, value.name).apply()
    }

    fun setGlassEnabled(context: Context, value: Boolean) {
        glassEnabled = value
        prefs(context).edit().putBoolean(KEY_GLASS, value).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
