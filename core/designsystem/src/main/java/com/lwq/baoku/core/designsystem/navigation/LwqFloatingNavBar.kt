package com.lwq.baoku.core.designsystem.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.glass.LwqGlassController
import com.lwq.baoku.core.designsystem.glass.lwqGlassSurface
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
 * Width of one tab, and therefore the whole capsule: `TabWidth * items.size`.
 *
 * The capsule hugs its tabs rather than stretching edge to edge. With only a handful of tabs
 * a full-width pill leaves every slot floating in empty glass and the bar reads as one long
 * slab; sizing it to the content is what makes it look like a floating object again. The
 * width is capped at the available space in [MiuixFloatingNavBar], so adding features can
 * never push it off screen.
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

    val selectedIndex = items.indexOfFirst { it.id == currentId }.coerceAtLeast(0)

    // Continuous position in "tab index" units. Animatable on purpose: its own mutex makes
    // animateTo cancel a running settle, and snapTo cancel a settle that a drag interrupts,
    // so no separate job juggling is needed.
    val ball = remember { Animatable(selectedIndex.toFloat()) }

    var dragging by remember { mutableStateOf(false) }
    var dragPx by remember { mutableFloatStateOf(0f) }
    var stretch by remember { mutableFloatStateOf(0f) }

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
        // Hug the tabs, but never wider than the screen allows.
        val capsuleWidth = minOf(
            TabWidth * items.size,
            maxWidth - NavBarHorizontalMargin * 2,
        )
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
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            dragPx += dragAmount
                            // Low-pass the per-event delta: raw deltas jitter, and the streak
                            // should hold its direction for a beat after the finger slows.
                            stretch = (stretch * 0.55f + (dragAmount / slot) * 0.9f)
                                .coerceIn(-1f, 1f)
                        },
                        onDragEnd = {
                            val released = (ball.value + dragPx / slot).coerceIn(0f, lastIndex)
                            val target = released.roundToInt().coerceIn(0, items.size - 1)
                            scope.launch {
                                // Hand the drag's end position to the Animatable before clearing
                                // the drag offset, so the ball does not jump back to where it was
                                // when the finger touched down.
                                ball.snapTo(released)
                                dragging = false
                                dragPx = 0f
                                ball.animateTo(target.toFloat(), LwqMotion.content<Float>(LwqSkin.Miuix))
                            }
                            if (items[target].id != latestCurrentId) latestOnSelect(items[target])
                        },
                        onDragCancel = {
                            scope.launch {
                                val target = (ball.value + dragPx / slot).coerceIn(0f, lastIndex)
                                ball.snapTo(target)
                                dragging = false
                                dragPx = 0f
                                ball.animateTo(target.roundToInt().toFloat(), LwqMotion.content<Float>(LwqSkin.Miuix))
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
                        scaleX = 1f + abs(stretch) * 0.20f
                        scaleY = 1f - abs(stretch) * 0.10f
                    }
                    // Cast onto the capsule. On a light page the bead and the capsule are both
                    // near-white, so this shadow - not colour - is what proves the bead is a
                    // raised object. Inside graphicsLayer so it stretches with the bead.
                    .shadow(6.dp, CircleShape, clip = false)
                    .background(ballFallback(tokens), CircleShape)
                    .lwqGlassSurface(
                        controller = glass,
                        shape = CircleShape,
                        tint = ballTint(tokens),
                        blurRadius = BallBlurRadius,
                    )
                    // Painted over the blur+tint, so the bead reads as lit from above.
                    .background(ballSheen(tokens), CircleShape)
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
 * smear rather than a bead of glass. The difference in tint is the only thing separating
 * them, since the library gives us no refraction.
 */
private fun ballTint(tokens: LwqTokens): Color =
    if (tokens.colors.isLight) {
        Color.White.copy(alpha = 0.90f)
    } else {
        Color.White.copy(alpha = 0.30f)
    }

/** Top-lit sheen painted over the blur, so the bead catches light like a raised volume. */
private fun ballSheen(tokens: LwqTokens): Brush =
    Brush.verticalGradient(
        colors = if (tokens.colors.isLight) {
            listOf(Color.White.copy(alpha = 0.55f), Color.Transparent)
        } else {
            listOf(Color.White.copy(alpha = 0.22f), Color.Transparent)
        },
    )

/** Hairline rim: the only cue that the bead has an edge at all on a dark capsule. */
private fun ballEdge(tokens: LwqTokens): Color =
    if (tokens.colors.isLight) {
        Color.White.copy(alpha = 0.85f)
    } else {
        Color.White.copy(alpha = 0.28f)
    }
