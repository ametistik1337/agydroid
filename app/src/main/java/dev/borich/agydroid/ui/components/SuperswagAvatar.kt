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
 * Two-tone Monet Antigravity emblem with authentic Google Android robot head cutout in the spirit of Drift Shell RS.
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
            "M144.248,149.062 c7.5,5.626 18.75,1.876 8.437,-8.437 -30.937,-30 -24.375,-112.5 -62.812,-112.5 -38.438,0 -31.875,82.5 -62.813,112.5 -11.25,11.25 0.938,14.063 8.438,8.437 29.062,-19.687 27.187,-54.375 54.375,-54.375 27.187,0 25.312,34.688 54.375,54.375 Z M101.583,56.194 L105.565,49.297 C105.789,48.910 105.653,48.419 105.272,48.194 C104.891,47.969 104.394,48.100 104.175,48.487 L100.141,55.473 C97.063,54.067 93.599,53.284 89.873,53.284 C86.147,53.284 82.683,54.067 79.605,55.473 L75.571,48.487 C75.347,48.100 74.855,47.969 74.469,48.194 C74.082,48.419 73.951,48.910 74.176,49.297 L78.158,56.194 C71.292,59.915 66.641,66.864 65.873,75.000 L113.873,75.000 C113.105,66.864 108.454,59.914 101.583,56.194 Z M78.853,68.259 C77.740,68.259 76.841,67.355 76.841,66.248 C76.841,65.135 77.745,64.236 78.853,64.236 C79.966,64.236 80.864,65.140 80.864,66.248 C80.870,67.355 79.966,68.259 78.853,68.259 Z M100.888,68.259 C99.775,68.259 98.876,67.355 98.876,66.248 C98.876,65.135 99.780,64.236 100.888,64.236 C102.001,64.236 102.900,65.140 102.900,66.248 C102.905,67.355 102.001,68.259 100.888,68.259 Z"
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
