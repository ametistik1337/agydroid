package dev.borich.agydroid.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.borich.agydroid.ui.theme.LocalAppColors

/**
 * Empty chat screen built according to Drift Shell RS design specification:
 * Pure terminal minimalism, centered layout, no bulky cards or nested containers,
 * crisp 1px borders, monospace typography, and spring tactile feedback on hints.
 */
@Composable
fun EmptyChatState(
    modifier: Modifier = Modifier,
    onSelectHint: (String) -> Unit = {}
) {
    val colors = LocalAppColors.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // Minimal monochrome emblem (36dp, R_SMALL=5dp)
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(colors.surface)
                .border(1.dp, colors.border, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center
        ) {
            SuperswagAvatar(
                size = 20.dp,
                tint = colors.textMuted
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Monospace terminal wordmark
        Text(
            text = "antigravity",
            color = colors.textPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            letterSpacing = (-0.3).sp
        )

        Spacer(modifier = Modifier.height(4.dp))

        // Minimalist status line
        Text(
            text = "сеанс готов к работе",
            color = colors.textMuted,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace
        )

        Spacer(modifier = Modifier.height(20.dp))

        // Compact prompt pills (R_SMALL = 5dp, 1px line border)
        val hints = listOf(
            "написать код скрипта или утилиты",
            "найти ошибку в кодовой базе",
            "объяснить архитектуру и логи"
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            hints.forEach { hint ->
                DriftTerminalHintChip(
                    hint = hint,
                    onClick = { onSelectHint(hint) }
                )
            }
        }
    }
}

/**
 * Minimalist prompt chip with spring tactile feedback (Emil Kowalski / Drift Shell RS standard).
 */
@Composable
private fun DriftTerminalHintChip(
    hint: String,
    onClick: () -> Unit
) {
    val colors = LocalAppColors.current
    val chipShape = RoundedCornerShape(5.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = 0.75f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "chipScale"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(chipShape)
            .background(colors.surface)
            .border(1.dp, colors.border, chipShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = ">",
            color = colors.accent,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = hint,
            color = colors.textPrimary,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
