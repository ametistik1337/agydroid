package dev.borich.agydroid.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser
import dev.borich.agydroid.ui.theme.LocalAppColors

/**
 * Two-tone Monet Antigravity emblem with Android robot head cutout in the spirit of Drift Shell RS.
 * Uses EvenOdd fill rule so the cutout is genuinely transparent to any underlying background.
 */
@Composable
fun SuperswagAvatar(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = LocalAppColors.current.accent
) {
    val emblemPath = remember {
        PathParser.createPathFromPathData(
            "M144.248,149.062 c7.5,5.626 18.75,1.876 8.437,-8.437 -30.937,-30 -24.375,-112.5 -62.812,-112.5 -38.438,0 -31.875,82.5 -62.813,112.5 -11.25,11.25 0.938,14.063 8.438,8.437 29.062,-19.687 27.187,-54.375 54.375,-54.375 27.187,0 25.312,34.688 54.375,54.375 Z M77.5,69 A12.5,12.5 0 0,1 102.5,69 Z M81.5,56 L77.5,48.5 A1.2,1.2 0 0,1 79.5,47.5 L83.5,55 A1.2,1.2 0 0,1 81.5,56 Z M96.5,55 L100.5,47.5 A1.2,1.2 0 0,1 102.5,48.5 L98.5,56 A1.2,1.2 0 0,1 96.5,55 Z M83.5,62 m-1.4,0 a1.4,1.4 0 1,0 2.8,0 a1.4,1.4 0 1,0 -2.8,0 M96.5,62 m-1.4,0 a1.4,1.4 0 1,0 2.8,0 a1.4,1.4 0 1,0 -2.8,0"
        ).asComposePath().apply {
            fillType = PathFillType.EvenOdd
        }
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val px = size.toPx()
            val scaleFactor = (px / 180f) * 1.15f
            val offsetX = (px - 180f * scaleFactor) / 2f
            val offsetY = (px - 180f * scaleFactor) / 2f

            translate(left = offsetX, top = offsetY) {
                scale(scale = scaleFactor, pivot = Offset.Zero) {
                    drawPath(path = emblemPath, color = tint)
                }
            }
        }
    }
}
