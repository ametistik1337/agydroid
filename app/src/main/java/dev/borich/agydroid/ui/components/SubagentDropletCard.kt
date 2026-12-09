package dev.borich.agydroid.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.borich.agydroid.ui.theme.LocalAppColors

/**
 * Organic Droplet Card popping up above the active subagent chip in PromptInputBar.
 * Adheres to Kinetix UI principles: dark surface, subtle amber/accent highlights,
 * monospace rhythm, live status pulsing dot, log timeline with command icons, and cancellation controls.
 */
@Composable
fun SubagentDropletCard(
    task: AgentTaskInfo,
    onDismiss: () -> Unit,
    onCancelTask: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    val haptic = LocalHapticFeedback.current
    val displayName = task.title.trim().ifBlank { task.role.trim() }.ifBlank { task.name.trim() }.ifBlank { task.id.take(12) }.ifBlank { "subagent" }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                // Intercept clicks within the droplet card so they don't trigger outside dismissers
                detectTapGestures { }
            }
    ) {
        // Main rounded droplet container (RoundedCornerShape 14.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surface)
                .border(1.dp, colors.border, RoundedCornerShape(14.dp))
                .drawWithContent {
                    drawContent()
                    // Subtle accent hairline glow at top edge
                    drawRect(
                        color = colors.accent.copy(alpha = 0.18f),
                        size = Size(size.width, 2.dp.toPx())
                    )
                }
                .padding(12.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 1. Header: Status dot + Name + Status Badge + Close Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        // Pulsing Amber dot when running, Green dot when completed
                        if (task.isRunning) {
                            val infiniteTransition = rememberInfiniteTransition(label = "dropletPulse")
                            val pulseScale by infiniteTransition.animateFloat(
                                initialValue = 0.85f,
                                targetValue = 1.30f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(850, easing = FastOutSlowInEasing),
                                    repeatMode = RepeatMode.Reverse
                                ),
                                label = "pulseScale"
                            )
                            val pulseAlpha by infiniteTransition.animateFloat(
                                initialValue = 0.40f,
                                targetValue = 0.95f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(850, easing = FastOutSlowInEasing),
                                    repeatMode = RepeatMode.Reverse
                                ),
                                label = "pulseAlpha"
                            )

                            Box(
                                modifier = Modifier.size(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .graphicsLayer {
                                            scaleX = pulseScale
                                            scaleY = pulseScale
                                            alpha = pulseAlpha
                                        }
                                        .clip(CircleShape)
                                        .background(Color(0xFFF59E0B).copy(alpha = 0.35f))
                                )
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFF59E0B))
                                )
                            }
                        } else {
                            val dotColor = if (task.status.lowercase() == "completed") {
                                Color(0xFF10B981)
                            } else {
                                Color(0xFF6B7280)
                            }
                            Box(
                                modifier = Modifier
                                    .size(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                            }
                        }

                        Text(
                            text = displayName,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        // Status Badge
                        val isTaskCompleted = task.status.lowercase() == "completed"
                        val badgeColor = when {
                            task.isRunning -> Color(0xFFF59E0B)
                            isTaskCompleted -> Color(0xFF10B981)
                            task.status.lowercase() == "failed" -> Color(0xFFEF4444)
                            else -> colors.textMuted
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .background(badgeColor.copy(alpha = 0.12f))
                                .border(0.5.dp, badgeColor.copy(alpha = 0.45f), RoundedCornerShape(3.dp))
                                .padding(horizontal = 5.dp, vertical = 1.5.dp)
                        ) {
                            Text(
                                text = if (task.isRunning) "RUNNING" else task.status.uppercase(),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = badgeColor
                            )
                        }
                    }

                    // Close Button (Spring Shrink trigger)
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.surfaceVariant)
                            .border(0.5.dp, colors.border, RoundedCornerShape(4.dp))
                            .tactileClickable(pressedScale = 0.90f) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Закрыть",
                            tint = colors.textMuted,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                // 2. Prompt plaque
                if (task.prompt.isNotBlank()) {
                    val promptDisplay = if (task.prompt.length > 120) {
                        "${task.prompt.take(120)}..."
                    } else {
                        task.prompt
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.surfaceVariant.copy(alpha = 0.5f))
                            .border(0.5.dp, colors.border, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "> $promptDisplay",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = colors.textMuted,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // 3. Command and Logs timeline
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "КОМАНДЫ И ВЫПОЛНЕНИЕ",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textMuted,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            text = "${task.logs.size} СОБЫТИЙ",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp,
                            color = colors.accent,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (task.logs.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.surfaceVariant.copy(alpha = 0.35f))
                                .border(0.5.dp, colors.border, RoundedCornerShape(6.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (task.isRunning) "Выполнение команд в процессе..." else "Нет зарегистрированных логов",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                color = colors.textMuted
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 160.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            task.logs.forEach { logLine ->
                                val isTool = logLine.contains("tool", ignoreCase = true) ||
                                        logLine.contains("run_command", ignoreCase = true) ||
                                        logLine.contains("exec", ignoreCase = true) ||
                                        logLine.contains("bash", ignoreCase = true) ||
                                        logLine.contains("command", ignoreCase = true)
                                val isErr = logLine.contains("fail", ignoreCase = true) ||
                                        logLine.contains("error", ignoreCase = true) ||
                                        logLine.contains("terminated", ignoreCase = true) ||
                                        logLine.contains("cancel", ignoreCase = true)
                                val isComplete = logLine.contains("completed", ignoreCase = true) ||
                                        logLine.contains("success", ignoreCase = true) ||
                                        logLine.contains("finished", ignoreCase = true)

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(
                                            when {
                                                isErr -> Color(0xFFEF4444).copy(alpha = 0.08f)
                                                isComplete -> Color(0xFF10B981).copy(alpha = 0.08f)
                                                isTool -> colors.accent.copy(alpha = 0.07f)
                                                else -> colors.surfaceVariant.copy(alpha = 0.45f)
                                            }
                                        )
                                        .border(
                                            0.5.dp,
                                            when {
                                                isErr -> Color(0xFFEF4444).copy(alpha = 0.3f)
                                                isComplete -> Color(0xFF10B981).copy(alpha = 0.3f)
                                                isTool -> colors.accent.copy(alpha = 0.25f)
                                                else -> Color.Transparent
                                            },
                                            RoundedCornerShape(4.dp)
                                        )
                                        .padding(horizontal = 6.dp, vertical = 3.5.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        imageVector = when {
                                            isErr -> Icons.Default.Warning
                                            isComplete -> Icons.Default.Check
                                            isTool -> Icons.Default.Terminal
                                            else -> Icons.Default.Settings
                                        },
                                        contentDescription = null,
                                        tint = when {
                                            isErr -> Color(0xFFEF4444)
                                            isComplete -> Color(0xFF10B981)
                                            isTool -> colors.accent
                                            else -> colors.textMuted
                                        },
                                        modifier = Modifier
                                            .padding(top = 2.dp, end = 5.dp)
                                            .size(11.dp)
                                    )
                                    Text(
                                        text = logLine,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = when {
                                            isErr -> Color(0xFFEF4444)
                                            isTool -> colors.textPrimary
                                            else -> colors.textMuted
                                        },
                                        lineHeight = 13.5.sp
                                    )
                                }
                            }
                        }
                    }
                }

                // 4. Output / Result section (if available)
                if (!task.output.isNullOrBlank()) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "ВЫВОД / РЕЗУЛЬТАТ",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.accent,
                            letterSpacing = 0.8.sp
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.surfaceVariant)
                                .border(0.5.dp, colors.accent.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                                .padding(8.dp)
                        ) {
                            Text(
                                text = task.output,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                color = colors.textPrimary,
                                lineHeight = 14.sp
                            )
                        }
                    }
                }

                // 5. Stop Button (visible while running)
                if (task.isRunning) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFFEF4444).copy(alpha = 0.12f))
                            .border(1.dp, Color(0xFFEF4444).copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                            .tactileClickable(pressedScale = 0.96f) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onCancelTask?.invoke(task.id)
                                onDismiss()
                            }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = "Остановить субагента",
                                tint = Color(0xFFEF4444),
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "ОСТАНОВИТЬ СУБАГЕНТА",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFEF4444),
                                letterSpacing = 0.8.sp
                            )
                        }
                    }
                }
            }
        }

        // Droplet organic tail pointing down towards the subagent chip (at x = 28.dp)
        Box(
            modifier = Modifier
                .padding(start = 28.dp)
                .offset(y = (-1).dp)
                .size(width = 16.dp, height = 8.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePath = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(size.width, 0f)
                    lineTo(size.width / 2f, size.height)
                    close()
                }
                drawPath(path = strokePath, color = colors.border)
                val fillPath = Path().apply {
                    moveTo(1.2f, 0f)
                    lineTo(size.width - 1.2f, 0f)
                    lineTo(size.width / 2f, size.height - 1.5f)
                    close()
                }
                drawPath(path = fillPath, color = colors.surface)
            }
        }
    }
}
