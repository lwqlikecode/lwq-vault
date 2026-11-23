package com.lwq.baoku.core.designsystem.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import com.lwq.baoku.core.designsystem.LwqSkin

/**
 * Motion tokens, tuned to HyperOS's feel: short durations, decelerating curve, no bounce.
 *
 * Durations are skin-dependent on purpose. HyperOS settles noticeably later than Material,
 * so the Miuix branch runs the same choreography ~40% slower - same curve, same offsets,
 * only the clock differs. Every screen and overlay animation must come from here rather
 * than calling `tween(...)` with ad-hoc numbers.
 */
object LwqMotion {

    private const val PageEnterMillis = 220
    private const val PageExitMillis = 150
    private const val OverlayMillis = 180
    private const val ContentMillis = 200

    private const val MiuixScale = 1.4f

    /** Fast out, slow settle - the curve HyperOS uses for surface transitions. */
    val Easing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    private fun duration(base: Int, skin: LwqSkin): Int =
        if (skin == LwqSkin.Miuix) (base * MiuixScale).toInt() else base

    fun <T> pageEnter(skin: LwqSkin): FiniteAnimationSpec<T> =
        tween(duration(PageEnterMillis, skin), easing = Easing)

    fun <T> pageExit(skin: LwqSkin): FiniteAnimationSpec<T> =
        tween(duration(PageExitMillis, skin), easing = Easing)

    fun <T> overlay(skin: LwqSkin): FiniteAnimationSpec<T> =
        tween(duration(OverlayMillis, skin), easing = Easing)

    fun <T> content(skin: LwqSkin): FiniteAnimationSpec<T> =
        tween(duration(ContentMillis, skin), easing = Easing)
}
