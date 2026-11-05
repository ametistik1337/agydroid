package dev.borich.agydroid.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.borich.agydroid.ui.theme.GeminiAmber
import dev.borich.agydroid.ui.theme.LocalAppColors

/**
 * Compact peeking tab / badge ("выкающая капля") attached directly to the top edge of PromptInputBar.
 * Contains only 1-2 words (active subagent name / task) and an activity indicator dot.
 * Clicking opens TasksModalDialog for full controls, logs, and cancellation.
 */
@Composable
fun ActiveSubagentDockCard(
    tasks: List<AgentTaskInfo>,
    verbosity: String = "medium",
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
    onCancelTask: (String) -> Unit = {}
) {
    val colors = LocalAppColors.current
    val activeTask = tasks.firstOrNull {
        it.isRunning && it.type == "subagent" && it.id != "native_loop" && it.name != "NativeAgentEngine" && it.name != "Основной агент"
    }

    AnimatedVisibility(
        visible = activeTask != null,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut()
    ) {
        if (activeTask != null) {
            val tabShape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 0.dp, bottomEnd = 0.dp)
            val displayName = activeTask.name.ifBlank { activeTask.role }.take(18)

            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp),
                contentAlignment = Alignment.BottomStart
            ) {
                Box(
                    modifier = Modifier
                        .offset(y = 1.dp)
                        .clip(tabShape)
                        .background(colors.surface)
                        .border(1.dp, colors.border, tabShape)
                        .tactileClickable(pressedScale = 0.94f) { onClick() }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Amber activity dot
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(GeminiAmber)
                        )

                        Spacer(modifier = Modifier.width(6.dp))

                        // 1-2 words subagent name
                        Text(
                            text = displayName,
                            color = colors.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )

                        Spacer(modifier = Modifier.width(4.dp))

                        // Short verbosity indicator
                        Text(
                            text = "(${verbosity.take(3)})",
                            color = colors.textMuted,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}
