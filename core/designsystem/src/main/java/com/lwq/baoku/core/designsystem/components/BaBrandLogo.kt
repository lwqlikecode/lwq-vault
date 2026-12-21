package com.lwq.baoku.core.designsystem.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.R
import com.lwq.baoku.core.designsystem.theme.LocalLwqSkin
import com.lwq.baoku.core.designsystem.theme.LocalLwqTokens

/** The exported transparent PNG's pixel aspect ratio; the glyph is never stretched. */
private const val BrandLogoAspectRatio = 442f / 199f

/**
 * The single top-level brand mark for "lwq的宝库".
 *
 * The generated transparent PNG carries the wordmark, halo and cross as one asset; callers
 * bound it with their layout, and [ContentScale.Fit] plus the heading semantics keep it
 * uncropped and announced as the screen's primary title. The light branch stays fully
 * transparent. On the Blue Archive skin's deep-blue background the dark `#2B2B2B` glyph
 * would lose contrast, so that combination alone gets a small pale-blue rounded plate.
 *
 * Both branches share one outer box: `heightIn(max = 60.dp)` plus the asset's aspect ratio
 * come first, the plate only paints into it, and the padding applies to both so the glyph
 * itself is the same 50dp either way — the plate never changes the mark's height.
 */
@Composable
fun BaBrandLogo(
    modifier: Modifier = Modifier,
    contentDescription: String = "lwq的宝库",
) {
    val colors = LocalLwqTokens.current.colors
    val onDarkBlueArchive = LocalLwqSkin.current == LwqSkin.BlueArchive && !colors.isLight

    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        Image(
            painter = painterResource(R.drawable.ba_app_title),
            contentDescription = contentDescription,
            modifier = Modifier
                .heightIn(max = 60.dp)
                .aspectRatio(BrandLogoAspectRatio)
                .then(
                    if (onDarkBlueArchive) {
                        Modifier.background(
                            color = BaPalette.LightBlue,
                            shape = RoundedCornerShape(12.dp),
                        )
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 6.dp, vertical = 5.dp)
                .semantics { heading() },
            alignment = Alignment.CenterStart,
            contentScale = ContentScale.Fit,
        )
    }
}
