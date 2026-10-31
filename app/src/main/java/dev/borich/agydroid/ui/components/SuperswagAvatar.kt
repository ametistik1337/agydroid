package dev.borich.agydroid.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.borich.agydroid.ui.theme.GeminiBlue
import dev.borich.agydroid.ui.theme.GeminiCyan
import dev.borich.agydroid.ui.theme.GeminiPurple

/**
 * Native angular Superswag emblem aligned upright like the Gemini star (rot = 0 deg, no curves).
 */
@Composable
fun SuperswagAvatar(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp
) {
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val w = size.toPx()
            val cx = w / 2f
            val cy = w / 2f

            // Radius scaled to view bounds (centered at cx, cy)
            val r0 = w * 0.46f        // outer tips radius (touches ~92% of box)
            val s = 0.41421356f       // sqrt(2) - 1 (superswag ratio)
            val r1 = r0 * s           // inner notches radius
            val r2 = r1 * s           // aperture notches radius
            val d1 = r1 * 0.70710678f // r1 / sqrt(2) (dx/dy of 45-deg notch)

            val starPath = Path().apply {
                fillType = PathFillType.EvenOdd

                // Outer Star: 4 tips aligned with axes (North, East, South, West)
                moveTo(cx, cy - r0)          // North tip
                lineTo(cx + d1, cy - d1)     // NE notch
                lineTo(cx + r0, cy)          // East tip
                lineTo(cx + d1, cy + d1)     // SE notch
                lineTo(cx, cy + r0)          // South tip
                lineTo(cx - d1, cy + d1)     // SW notch
                lineTo(cx - r0, cy)          // West tip
                lineTo(cx - d1, cy - d1)     // NW notch
                close()

                // Inner aperture cutout (native superswag aperture)
                moveTo(cx + d1, cy - d1)     // NE aperture tip
                lineTo(cx + r2, cy)          // East aperture notch
                lineTo(cx + d1, cy + d1)     // SE aperture tip
                lineTo(cx, cy + r2)          // South aperture notch
                lineTo(cx - d1, cy + d1)     // SW aperture tip
                lineTo(cx - r2, cy)          // West aperture notch
                lineTo(cx - d1, cy - d1)     // NW aperture tip
                lineTo(cx, cy - r2)          // North aperture notch
                close()
            }

            val gradient = Brush.linearGradient(
                colors = listOf(
                    GeminiCyan,
                    GeminiBlue,
                    GeminiPurple,
                    Color(0xFFEF4444)
                ),
                start = Offset(cx - r0, cy - r0),
                end = Offset(cx + r0, cy + r0)
            )

            drawPath(path = starPath, brush = gradient)
        }
    }
}
