package dev.borich.agydroid.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.borich.agydroid.ui.theme.LocalAppColors

/**
 * Minimalist agydroid vector logo emblem in the spirit of Drift Shell RS.
 * Scandinavian minimalism, terminal aesthetics, precision geometry, flat accent fill.
 */
@Composable
fun SuperswagAvatar(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = LocalAppColors.current.accent
) {
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val w = size.toPx()
            val cx = w / 2f
            val cy = w / 2f

            // Proportional geometry: outer radius ~38% of box, clean padding around tips
            val r0 = w * 0.38f
            val r1 = r0 * 0.375f
            val d1 = r1 * 0.70710678f // r1 / sqrt(2) for 45-deg notches
            val rIn = r0 * 0.18f      // inner aperture diamond radius

            val starPath = Path().apply {
                fillType = PathFillType.EvenOdd

                // Outer 4-point star aligned with axes
                moveTo(cx, cy - r0)          // North tip
                lineTo(cx + d1, cy - d1)     // NE notch
                lineTo(cx + r0, cy)          // East tip
                lineTo(cx + d1, cy + d1)     // SE notch
                lineTo(cx, cy + r0)          // South tip
                lineTo(cx - d1, cy + d1)     // SW notch
                lineTo(cx - r0, cy)          // West tip
                lineTo(cx - d1, cy - d1)     // NW notch
                close()

                // Inner aperture diamond
                moveTo(cx, cy - rIn)         // North inner tip
                lineTo(cx + rIn, cy)         // East inner tip
                lineTo(cx, cy + rIn)         // South inner tip
                lineTo(cx - rIn, cy)         // West inner tip
                close()
            }

            drawPath(path = starPath, color = tint)
        }
    }
}
