package com.lwq.baoku.core.designsystem.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.glass.LwqGlassController
import com.lwq.baoku.core.designsystem.glass.LwqInnerShadow
import com.lwq.baoku.core.designsystem.glass.LwqLensSpec
import com.lwq.baoku.core.designsystem.glass.lwqGlassSurface
import com.lwq.baoku.core.designsystem.glass.lwqInnerShadow
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens
import com.lwq.baoku.core.designsystem.theme.LwqMotion
import com.lwq.baoku.core.designsystem.theme.LwqTokens
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon

/** Capsule height. The highlight ball is taller than this on purpose - see [BallSize]. */
private val CapsuleHeight = 58.dp

/**
 * Maximum width of one tab. The capsule is `tabWidth * items.size`, where `tabWidth` shrinks
 * below this value once the tabs would not otherwise fit — see the width calculation in
 * [MiuixFloatingNavBar].
 *
 * The capsule hugs its tabs rather than stretching edge to edge. With only a handful of tabs
 * a full-width pill leaves every slot floating in empty glass and the bar reads as one long
 * slab; sizing it to the content is what makes it look like a floating object again.
 */
private val TabWidth = 88.dp

/**
 * The liquid highlight that rides over the selected tab.
 *
 * Deliberately taller than the capsule so it rises above the pill's top and bottom edges,
 * which is what makes it read as a bead of glass sitting *on* the bar rather than a painted
 * selection rectangle. The parent must not clip its children for this to show.
 */
private val BallSize = 68.dp

/** Keeps the capsule off the screen edges even when its tabs would fill the whole width. */
private val NavBarHorizontalMargin = 16.dp

private val NavIconSize = 22.dp
private val NavLabelSize = 10.sp

/** Blur radius for the ball: tighter than the capsule, so the bead stays crisp. */
private val BallBlurRadius = 12.dp

/**
 * Release speed, in tabs per second, above which the bead keeps travelling on its own.
 *
 * Below this the drag is a deliberate placement — the user stopped where they meant to, and
 * adding momentum would drag the bead somewhere they did not ask for. 1.5 tabs/s is about a
 * fifth of a screen width per second: clearly a flick, not a nudge.
 */
private const val FlingThresholdTabsPerSecond = 1.5f

/**
 * Speed (tabs per second) at which the bead reaches full stretch.
 *
 * Calibrated so an ordinary drag saturates it: a finger crossing a tab in ~170ms is 6 tabs/s,
 * which is already typical rather than exceptional. The point is to make the stretch readable
 * at normal speed, not to reward only violent flicks.
 */
private const val FullStretchTabsPerSecond = 6f

/**
 * Floating navigation for the MIUIX skin: a glass capsule with a liquid highlight ball that
 * follows the finger and snaps to the nearest tab.
 *
 * Hand-built instead of delegating to Miuix's `FloatingNavigationBar`. Three reasons, all
 * verified in that component's source:
 *
 * 1. `FloatingNavigationBarItem` draws **no** selection indicator - selection is only an
 *    alpha on the icon tint - so the ball has to be drawn by us regardless.
 * 2. That component clips its capsule to the pill, which would cut off a ball that rises
 *    above the capsule edge.
 * 3. Its content sits in a padded `Row` we cannot interleave, and the layering we need is
 *    capsule -> ball -> icons.
 *
 * What we lose is only the press-alpha nuance (reimplemented here) and the squircle
 * background; the capsule shape, shadow and sizes are ours anyway.
 */
@Composable
internal fun MiuixFloatingNavBar(
    items: List<LwqNavItem>,
    currentId: String,
    onSelect: (LwqNavItem) -> Unit,
    modifier: Modifier = Modifier,
    glass: LwqGlassController? = null,
) {
    if (items.isEmpty()) return

    val tokens = LocalLwqTokens.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    // Everything the drag's pointerInput block reads must come through rememberUpdatedState:
    // that block is rebuilt only when its keys change, so a captured `currentId` would stay
    // frozen at whatever it was when the block was created. Concretely, launching on the
    // first tab left the gesture convinced it was still there, so dragging back to that tab
    // skipped onSelect entirely - the ball moved and the page did not.
    val latestCurrentId by rememberUpdatedState(currentId)
    val latestOnSelect by rememberUpdatedState(onSelect)
    // Same trap as `currentId`: the gesture block is keyed on `items.size`, so a list whose
    // contents change without changing length would be read from the moment the block was
    // built. Reading the list through this keeps the selection honest.
    val latestItems by rememberUpdatedState(items)

    val selectedIndex = items.indexOfFirst { it.id == currentId }.coerceAtLeast(0)

    // Continuous position in "tab index" units. Animatable on purpose: its own mutex makes
    // animateTo cancel a running settle, and snapTo cancel a settle that a drag interrupts,
    // so no separate job juggling is needed.
    val ball = remember { Animatable(selectedIndex.toFloat()) }

    var dragging by remember { mutableStateOf(false) }
    var dragPx by remember { mutableFloatStateOf(0f) }

    // Drag speed in px/s (low-passed), and `stretch` = its normalised magnitude 0..1, which is
    // what the bead's scale reads. Velocity rather than per-event delta on purpose: a slow long
    // drag and a fast short one move the finger the same distance per frame only if the speed
    // matches, and it is speed that should stretch the bead — the delta alone makes a gentle
    // wiggle look as violent as a flick.
    var dragVelocity by remember { mutableFloatStateOf(0f) }
    var stretch by remember { mutableFloatStateOf(0f) }
    var lastEventTime by remember { mutableLongStateOf(0L) }

    // Fling: release with speed and the bead keeps travelling before it settles. Exponential
    // rather than spline-based: `splineBasedDecay` does not resolve against this BOM's
    // animation-core, and the difference at this scale (a few tabs) is not perceptible — what
    // matters is that the bead coasts and then settles instead of stopping dead under the
    // finger. Friction is high because the unit here is *tabs*, not pixels: the same multiplier
    // that feels right for a scrolling list would let the bead coast for seconds.
    val flingDecay = remember { exponentialDecay<Float>(frictionMultiplier = 4f) }

    // Refraction ramp for the bead: 0 = flat glass, 1 = fully bent. Tied to the drag so a
    // resting bead runs no shader at all — the lens returns `content.eval(coord)` unchanged
    // once refractionHeight reaches 0, so the idle cost is a single texture fetch.
    // Mirroring the drag rather than a separate press state also means the bend releases at
    // exactly the moment the bead springs back, which is what sells it as liquid.
    val lensProgress = remember { Animatable(0f) }
    LaunchedEffect(dragging) {
        lensProgress.animateTo(
            targetValue = if (dragging) 1f else 0f,
            animationSpec = LwqMotion.content<Float>(LwqSkin.Miuix),
        )
    }

    // Settle after a tap (or after the drag's own snap, which lands on the same value).
    LaunchedEffect(selectedIndex) {
        if (!dragging) {
            ball.animateTo(selectedIndex.toFloat(), LwqMotion.content<Float>(LwqSkin.Miuix))
        }
    }

    // Release the liquid stretch once the finger is up.
    LaunchedEffect(dragging) {
        if (!dragging) {
            animate(
                initialValue = stretch,
                targetValue = 0f,
                animationSpec = LwqMotion.content<Float>(LwqSkin.Miuix),
            ) { value, _ -> stretch = value }
        }
    }

    val pill = RoundedCornerShape(tokens.shapes.pill)
    val ballPx = with(density) { BallSize.toPx() }
    val lastIndex = (items.size - 1).toFloat()

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        // Hug the tabs, but never wider than the screen allows — and narrow the *slots* rather
        // than pushing the capsule past its ceiling.
        //
        // The old form was `min(TabWidth * n, available)`, which at four tabs exceeds the
        // ceiling (4 × 88dp = 352dp vs 341dp available) and silently degenerates into the
        // edge-to-edge slab that was rejected in round 26. Capping the per-tab width instead
        // keeps the pill reading as a pill at any count.
        //
        // At three tabs this is exactly the old behaviour (88dp < 341/3), so the established
        // geometry — ball centres, snap points, glass width — does not move.
        val available = maxWidth - NavBarHorizontalMargin * 2
        val tabWidth = minOf(TabWidth, available / items.size)
        val capsuleWidth = tabWidth * items.size
        val slotWidthPx = with(density) { capsuleWidth.toPx() } / items.size

        Box(
            modifier = Modifier
                .width(capsuleWidth)
                .height(CapsuleHeight)
                .pointerInput(items.size, slotWidthPx) {
                    val slot = if (items.size <= 1) 1f else slotWidthPx
                    detectHorizontalDragGestures(
                        onDragStart = {
                            dragging = true
                            dragPx = 0f
                            dragVelocity = 0f
                            lastEventTime = 0L
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            dragPx += dragAmount
                            // Speed rather than the raw delta: a slow long drag and a fast short
                            // one can deliver the same px per event, and only one of them should
                            // stretch the bead. The first event has no previous timestamp, so it
                            // borrows one frame's worth.
                            val now = change.uptimeMillis
                            val dtMs = if (lastEventTime == 0L) 16L else (now - lastEventTime).coerceIn(1L, 64L)
                            val isFirst = lastEventTime == 0L
                            lastEventTime = now
                            val instant = dragAmount / dtMs * 1000f
                            // First event takes the instant value outright: seeding the filter
                            // with zero means a one-event flick (which is exactly what a hard
                            // throw is) reports 40% of its real speed and slips under the fling
                            // threshold. Measured: 44px in one event came out as 275px/s instead
                            // of ~690, so the bead snapped back instead of coasting.
                            dragVelocity = if (isFirst) instant else dragVelocity * 0.5f + instant * 0.5f
                            stretch = (abs(dragVelocity) / (slot * FullStretchTabsPerSecond)).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            val released = (ball.value + dragPx / slot).coerceIn(0f, lastIndex)
                            val flingTabsPerSecond = dragVelocity / slot
                            scope.launch {
                                // Hand the drag's end position to the Animatable before clearing
                                // the drag offset, so the ball does not jump back to where it was
                                // when the finger touched down.
                                ball.snapTo(released)
                                dragging = false
                                dragPx = 0f
                                if (abs(flingTabsPerSecond) >= FlingThresholdTabsPerSecond) {
                                    ball.animateDecay(flingTabsPerSecond, flingDecay)
                                    // Decay carries no bounds of its own; clamp before snapping so
                                    // a hard flick cannot park the bead outside the bar.
                                    ball.snapTo(ball.value.coerceIn(0f, lastIndex))
                                }
                                val settled = ball.value.roundToInt().coerceIn(0, latestItems.size - 1)
                                ball.animateTo(settled.toFloat(), LwqMotion.content<Float>(LwqSkin.Miuix))
                                val item = latestItems[settled]
                                if (item.id != latestCurrentId) latestOnSelect(item)
                            }
                        },
                        onDragCancel = {
                            // A cancelled drag is *not* a selection: the system took the pointer
                            // away (a parent scroll, a call, the window losing the gesture), so
                            // the page behind never changed. Hand the drag's end position to the
                            // Animatable first - same handover as onDragEnd, otherwise the bead
                            // jumps back to where the finger touched down - then carry it to the
                            // tab that is actually current. Settling on `released.roundToInt()`
                            // used to park the bead on the neighbouring tab while the page stayed
                            // put, which looks like a selection that silently failed.
                            scope.launch {
                                val released = (ball.value + dragPx / slot).coerceIn(0f, lastIndex)
                                ball.snapTo(released)
                                dragging = false
                                dragPx = 0f
                                val current = latestItems
                                    .indexOfFirst { it.id == latestCurrentId }
                                    .coerceAtLeast(0)
                                ball.animateTo(current.toFloat(), LwqMotion.content<Float>(LwqSkin.Miuix))
                            }
                        },
                    )
                },
        ) {
            // 1) Capsule. Opaque fallback first: on the very first frame the backdrop has no
            //    recorded layer yet and drawBackdrop draws nothing at all.
            Box(
                Modifier
                    .matchParentSize()
                    .shadow(12.dp, pill, clip = false)
                    .background(tokens.colors.surface, pill)
                    .lwqGlassSurface(
                        controller = glass,
                        shape = pill,
                        tint = glassTint(tokens),
                        lens = CapsuleLens,
                    )
                    // Glass-only surface cues. Blur alone is invisible whenever the page
                    // behind the bar is empty - a blurred black page is still black, which
                    // made the switch look like a no-op (measured: #141414 vs #1C1C1C, a 3%
                    // luminance step). A lit top edge and a rim give the surface a texture
                    // that does not depend on what happens to be behind it.
                    .then(
                        if (glass != null) {
                            Modifier
                                .background(capsuleSheen(tokens), pill)
                                // Thickness: blur says what is behind, the inner rim says how
                                // much glass sits between you and it.
                                .lwqInnerShadow(pill) { capsuleInnerShadow(tokens) }
                                .border(1.dp, capsuleRim(tokens), pill)
                        } else {
                            Modifier
                        },
                    ),
            )

            // 2) Liquid highlight. Sits above the capsule but below the icons.
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .offset {
                        val dragged = if (dragging && slotWidthPx > 0f) dragPx / slotWidthPx else 0f
                        val pos = (ball.value + dragged).coerceIn(0f, lastIndex)
                        val center = pos * slotWidthPx + slotWidthPx / 2f
                        IntOffset((center - ballPx / 2f).roundToInt(), 0)
                    }
                    .size(BallSize)
                    .graphicsLayer {
                        // Liquid: stretch along the travel direction, squeeze across it, so the
                        // bead reads as a volume being dragged rather than a disc sliding.
                        // Amplitude went up with the move to speed-driven stretch: a normal drag
                        // now reaches 1.0 and visibly lengthens the bead, where the old
                        // delta-based value sat near 0.2 unless the finger was thrown.
                        scaleX = 1f + stretch * 0.35f
                        scaleY = 1f - stretch * 0.15f
                    }
                    // Cast onto the capsule. On a light page the bead and the capsule are both
                    // near-white, so this shadow - not colour - is what proves the bead is a
                    // raised object. Inside graphicsLayer so it stretches with the bead.
                    .shadow(6.dp, CircleShape, clip = false)
                    .background(ballFallback(tokens), CircleShape)
                    .lwqGlassSurface(
                        controller = glass,
                        shape = CircleShape,
                        tint = ballTint(tokens, lensProgress.value),
                        // The bead sharpens as it is squeezed. A 12dp blur on a 68dp bead smears
                        // its own backdrop into flat grey, and displacement of a flat grey field
                        // is invisible — the lens had nothing legible left to move. This is the
                        // same "get out of the way" rule the tint and sheen follow, applied to
                        // the blur: at full drag the bead is nearly clear and the bend reads.
                        blurRadius = BallBlurRadius * (1f - 0.75f * lensProgress.value),
                        lens = ballLens(lensProgress.value),
                    )
                    // Painted over the blur+tint, so the bead reads as lit from above.
                    .background(ballSheen(tokens, lensProgress.value), CircleShape)
                    .then(
                        if (glass != null) {
                            Modifier.lwqInnerShadow(CircleShape) {
                                ballInnerShadow(tokens, lensProgress.value)
                            }
                        } else {
                            Modifier
                        },
                    )
                    // The library's own edge highlight is tuned for card-sized surfaces and
                    // all but vanishes on a 68dp disc; this is what actually separates the bead
                    // from the capsule behind it.
                    .border(0.9.dp, ballEdge(tokens), CircleShape),
            )

            // 3) Icons + labels, evenly divided, so every tab centre is predictable from the
            //    capsule width alone - no per-item onGloballyPositioned bookkeeping needed.
            Row(Modifier.fillMaxSize()) {
                items.forEach { item ->
                    val selected = item.id == currentId
                    val contentColor by animateColorAsState(
                        targetValue = if (selected) tokens.colors.primary else tokens.colors.textSecondary,
                        animationSpec = LwqMotion.content(LwqSkin.Miuix),
                        label = "navItemColor",
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .selectable(
                                selected = selected,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                                onClick = { onSelect(item) },
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        MiuixIcon(
                            imageVector = item.icon,
                            contentDescription = item.label,
                            modifier = Modifier.size(NavIconSize),
                            tint = contentColor,
                        )
                        Spacer(Modifier.height(1.dp))
                        BasicText(
                            text = item.label,
                            style = TextStyle(
                                fontSize = NavLabelSize,
                                color = contentColor,
                                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                            ),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Colour laid over the capsule's blur.
 *
 * Light mode frosts towards white, which is what makes content behind the capsule read as
 * "seen through glass". Kept deliberately below 0.5: the page is #F7F7F7 and its cards are
 * #FFFFFF, so a heavier white wash flattens both to pure white and the highlight bead -
 * which is whiter still - has nothing left to stand out against.
 *
 * Dark mode only lifts a little: a strong white wash over a black page turns the capsule
 * into a flat grey slab and kills the depth it is there to create.
 */
/**
 * Lens parameters for the drag bead, scaled by [progress] (0 at rest, 1 mid-drag).
 *
 * Null at rest on purpose: it keeps the modifier chain identical while nothing moves, and
 * the surface falls back to plain blur+tint. Both lengths scale with progress so the bend
 * grows in rather than snapping on, and reaches zero again as the bead settles.
 */
private fun ballLens(progress: Float): LwqLensSpec? {
    if (progress <= 0.01f) return null
    return LwqLensSpec(
        // Proportions follow the reference implementation (10dp band / 14dp displacement on a
        // 56dp bead): the band covers roughly the outer third of the radius, and the
        // displacement stays below half of it. Going past that is measurable, not just
        // aesthetic — a 40dp displacement on a 34dp radius samples clean past the surface, the
        // bead fills with whatever plain backdrop sits beside it, and the drag looks *less*
        // like glass, not more.
        refractionHeight = 12.dp * progress,
        refractionAmount = 14.dp * progress,
        depthEffect = true,
        // Dispersion (7 taps) was measured on this device and turned off.
        //
        // Same gesture, same bead position, 0.5 vs 0: mean pixel difference 0.07/255, maximum
        // 8.7, and only 3 of 9900 sampled pixels moved by more than 6. Seven texture fetches
        // per pixel bought nothing the eye can find. The reason is structural, not a tuning
        // miss: dispersion scales with `x*y` inside the surface, so it peaks in the corners —
        // which is exactly where refraction has already displaced the sample farthest, so the
        // split lands on already-smeared pixels, and on a white page all seven taps read back
        // the same white.
        //
        // The capability stays in `LwqLensSpec` (and the dispersed shader with it) for the day
        // a coloured backdrop makes it pay; the bead runs the single-tap shader.
        chromaticAberration = 0f,
    )
}

/**
 * Lens parameters for the capsule itself, held constant (no press ramp).
 *
 * The reference implementation's bottom bar uses a 24dp band. That is too much here: this
 * capsule is only 58dp tall, so a 24dp band would leave 10dp of flat glass between two bent
 * edges — i.e. the "wave" look. 12dp keeps the middle flat and confines the bend to a rim
 * that reads as thickness.
 *
 * `depthEffect` is off: the radial term is what makes a small round bead look convex, but on
 * a surface 4.5× wider than it is tall it bends the long edges towards the centre and the
 * capsule starts to look like it is bulging in the middle.
 *
 * A press ramp (12→20dp while dragging) was implemented and then removed: measured on both
 * themes, the capsule's right half changed by 0.08/255 mean and 1.0 max, with zero pixels
 * over 6. Widening the band only changes *which* pixels get displaced, and what sits behind
 * this half of the bar is flat card — displacing flat white still yields flat white. The bead
 * reads because it happens to sit on a line of text. **Refraction needs spatial frequency in
 * the backdrop, not just a wider band.** Don't re-add this without a backdrop that has text
 * under the capsule.
 */
private val CapsuleLens = LwqLensSpec(
    refractionHeight = 12.dp,
    refractionAmount = 10.dp,
    depthEffect = false,
    chromaticAberration = 0f,
)

internal fun glassTint(tokens: LwqTokens): Color =
    if (tokens.colors.isLight) {
        // A *dark* wash, not white. The blur of a #F7F7F7 page is #F7F7F7, so any white tint
        // pushes the capsule towards #FFFFFF - which is exactly the plain fill it is supposed
        // to be distinguishable from. Sinking it a little puts the glass below pure white and
        // keeps the sheen free to lift the top edge back.
        Color.Black.copy(alpha = 0.03f)
    } else {
        // Mirror image: black page, so lift instead of sink.
        Color.White.copy(alpha = 0.06f)
    }

/**
 * Top-lit band across the glass capsule.
 *
 * The two skins need opposite treatments, and it took a pixel measurement to see it:
 *
 * - Dark: the blur of a black page is black, so the capsule has to be built out of light -
 *   a broad gradient rising from the fill colour to a lit top edge. Uniform fill = plain,
 *   graded fill = glass.
 * - Light: the blur of an #F7F7F7 page is already brighter than anything worth adding, and
 *   a white sheen simply cancels the slight sink that distinguishes glass from the pure
 *   white plain fill. So light keeps only a thin specular line at the very top and leaves
 *   the body to the tint.
 */
private fun capsuleSheen(tokens: LwqTokens): Brush =
    if (tokens.colors.isLight) {
        Brush.verticalGradient(
            0.0f to Color.White.copy(alpha = 0.55f),
            0.12f to Color.White.copy(alpha = 0.06f),
            1.0f to Color.Transparent,
        )
    } else {
        Brush.verticalGradient(
            0.0f to Color.White.copy(alpha = 0.34f),
            0.45f to Color.White.copy(alpha = 0.10f),
            1.0f to Color.Transparent,
        )
    }

/** 1dp glass rim: on a light page this, not the fill, is what separates glass from plain. */
private fun capsuleRim(tokens: LwqTokens): Color =
    if (tokens.colors.isLight) {
        Color.Black.copy(alpha = 0.14f)
    } else {
        Color.White.copy(alpha = 0.20f)
    }

/** Opaque fill for the ball, shown while the backdrop is not ready or glass is off. */
private fun ballFallback(tokens: LwqTokens): Color =
    if (tokens.colors.isLight) Color.White else Color(0xFF3C3C3C)

/**
 * The ball is markedly denser than the capsule.
 *
 * This is not a taste knob: both surfaces sample the *same* backdrop with the same kernel,
 * so a ball tinted like the capsule would blend into it completely and read as a painted
 * smear rather than a bead of glass.
 *
 * It opens up as the lens ramps in. The tint is laid *over* the refracted result, so a
 * bead opaque enough to separate from the capsule on a near-white page (0.90 in light
 * mode) also hides the very displacement the lens is producing. Squeezed liquid being
 * clearer is the right reading anyway.
 */
private fun ballTint(tokens: LwqTokens, lensProgress: Float = 0f): Color {
    val alpha = if (tokens.colors.isLight) {
        // Down to 0.30 at full drag. Measured, not guessed: at 0.50 the bead still read as a
        // white disc with a smudge on one edge, because a half-opaque white wash over an
        // already-white page leaves only ~50% of the displacement visible. Clearing it out
        // is what turns the bead from "white circle" into "lens".
        0.90f - 0.60f * lensProgress
    } else {
        0.30f - 0.18f * lensProgress
    }
    return Color.White.copy(alpha = alpha.coerceIn(0.05f, 1f))
}

/**
 * Top-lit sheen painted over the blur, so the bead catches light like a raised volume.
 *
 * Faded out as the lens ramps in: the sheen sits *above* the glass, and at full strength it
 * washes out exactly the band the refraction is bending.
 */
private fun ballSheen(tokens: LwqTokens, lensProgress: Float = 0f): Brush {
    val strength = (1f - 0.6f * lensProgress).coerceIn(0.4f, 1f)
    return Brush.verticalGradient(
        colors = if (tokens.colors.isLight) {
            listOf(Color.White.copy(alpha = 0.55f * strength), Color.Transparent)
        } else {
            listOf(Color.White.copy(alpha = 0.22f * strength), Color.Transparent)
        },
    )
}

/**
 * Thickness cue for the capsule: a soft dark band just inside the rim.
 *
 * The offset is **negative** in y, which puts the surviving crescent along the *bottom*
 * edge. That direction is the whole point: [capsuleSheen] already lights the top edge, and
 * an inner shadow that also lands on top cancels it out. Measured on the first attempt
 * (offset +5dp): the band inside the top rim fell from #64 to #58 — a 5% step, invisible.
 * Light on top and thickness at the bottom is also how a real pane reads.
 *
 * Kept much weaker in light mode: there the capsule is a barely-sunk white plate, and a
 * strong dark rim turns it into a grey tube. In dark mode the surface is already low
 * contrast, so the same treatment is what stops it reading as a flat sticker.
 */
private fun capsuleInnerShadow(tokens: LwqTokens): LwqInnerShadow = LwqInnerShadow(
    radius = 12.dp,
    offset = DpOffset(0.dp, -6.dp),
    color = if (tokens.colors.isLight) {
        Color.Black.copy(alpha = 0.14f)
    } else {
        Color.Black.copy(alpha = 0.50f)
    },
)

/**
 * Thickness cue for the bead, faded out as the lens takes over.
 *
 * Same bottom-edge direction as the capsule, for the same reason: the bead's sheen is on
 * top. The two cues also fight over meaning — a dark bottom rim says "thick", refraction
 * says "being squeezed thin" — so the rim fades to 40% during a drag and leaves the
 * refraction as the thing the eye reads.
 */
private fun ballInnerShadow(tokens: LwqTokens, lensProgress: Float): LwqInnerShadow = LwqInnerShadow(
    radius = 9.dp,
    offset = DpOffset(0.dp, -5.dp),
    color = if (tokens.colors.isLight) {
        Color.Black.copy(alpha = 0.20f)
    } else {
        Color.Black.copy(alpha = 0.55f)
    },
    alpha = (1f - 0.6f * lensProgress).coerceIn(0.2f, 1f),
)

/** Hairline rim: the only cue that the bead has an edge at all on a dark capsule. */
private fun ballEdge(tokens: LwqTokens): Color =
    if (tokens.colors.isLight) {
        Color.White.copy(alpha = 0.85f)
    } else {
        Color.White.copy(alpha = 0.28f)
    }
