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
 * Two-tone Monet Antigravity emblem with official Android robot head cutout in the spirit of Drift Shell RS.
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
            "M144.248,149.062 c7.5,5.626 18.75,1.876 8.437,-8.437 -30.937,-30 -24.375,-112.5 -62.812,-112.5 -38.438,0 -31.875,82.5 -62.813,112.5 -11.25,11.25 0.938,14.063 8.438,8.437 29.062,-19.687 27.187,-54.375 54.375,-54.375 27.187,0 25.312,34.688 54.375,54.375 Z M110.477,55.493 l4.806,-8.323 c0.283,-0.486 0.113,-1.108 -0.373,-1.391 c-0.486,-0.283 -1.108,-0.113 -1.391,0.373 L108.871,54.271 c-3.709,-1.696 -7.893,-2.646 -12.383,-2.646 c-4.489,0.000 -8.674,0.950 -12.383,2.646 L79.232,46.152 c-0.283,-0.486 -0.905,-0.656 -1.391,-0.373 c-0.486,0.283 -0.656,0.905 -0.373,1.391 l4.806,8.323 C74.606,58.795 68.873,66.258 68.873,75.000 h42.000 c0.000,-8.742 -5.733,-16.205 -13.966,-19.507 Z M78.293,62.233 c1.278,0.000 2.318,1.040 2.318,2.318 c0.000,1.278 -1.040,2.318 -2.318,2.318 c-1.278,0.000 -2.318,-1.040 -2.318,-2.318 c0.000,-1.278 1.040,-2.318 2.318,-2.318 Z M101.453,62.233 c1.278,0.000 2.318,1.040 2.318,2.318 c0.000,1.278 -1.040,2.318 -2.318,2.318 c-1.278,0.000 -2.318,-1.040 -2.318,-2.318 c0.000,-1.278 1.040,-2.318 2.318,-2.318 Z"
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
