package dev.borich.agydroid.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.borich.agydroid.R
import dev.borich.agydroid.model.EffortLevel
import dev.borich.agydroid.model.ExecutionMode
import dev.borich.agydroid.settings.AppSettings
import dev.borich.agydroid.ui.theme.LocalAppColors

@Composable
fun ConfigModalDialog(
    currentMode: ExecutionMode,
    currentEffort: EffortLevel,
    selectedModel: String,
    settings: AppSettings,
    mcpToolsCount: Int,
    onSelectMode: (ExecutionMode) -> Unit,
    onSelectEffort: (EffortLevel) -> Unit,
    onSelectVerbosity: (String) -> Unit = {},
    onToggleAllowNonWorkspace: () -> Unit,
    onToggleSandbox: () -> Unit,
    onToggleG1Credits: () -> Unit,
    onToggleNotifications: () -> Unit,
    onSelectToolPermission: (String) -> Unit,
    onSelectQueuedMessages: (String) -> Unit,
    onSelectPickerGrouping: (String) -> Unit,
    onOpenGeminiEditor: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp)
                .widthIn(max = 440.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surface)
                .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                .padding(14.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.accent.copy(alpha = 0.15f))
                            .border(1.dp, colors.accent.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "[CONFIG: /config /settings]",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.accent,
                            letterSpacing = 0.8.sp
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.surfaceVariant)
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .tactileClickable(pressedScale = 0.92f) { onDismiss() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = colors.textMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                // Section 1: Agent & Model Core
                ConfigSectionCard(title = "АГЕНТ И МОДЕЛЬ (AGENT & MODEL)") {
                    // Active Model Indicator
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Активная модель",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = colors.textMuted
                        )
                        Text(
                            text = selectedModel,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.accent
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    // Execution Mode
                    Text(
                        text = "Режим агента (agentMode)",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = colors.textMuted
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ExecutionMode.values().forEach { mode ->
                            val isSelected = mode == currentMode
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (isSelected) colors.accent.copy(alpha = 0.18f) else colors.surface)
                                    .border(
                                        1.dp,
                                        if (isSelected) colors.accent else colors.border,
                                        RoundedCornerShape(5.dp)
                                    )
                                    .tactileClickable(pressedScale = 0.95f) { onSelectMode(mode) }
                                    .padding(vertical = 6.dp, horizontal = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = mode.badgeText,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) colors.accent else colors.textPrimary
                                    )
                                    Text(
                                        text = mode.label,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 8.5.sp,
                                        color = colors.textMuted
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    // Reasoning Effort
                    Text(
                        text = "Уровень рассуждений (runningLightSpeed)",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = colors.textMuted
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val coinColor = Color(0xFFF59E0B)
                        EffortLevel.values().forEach { effort ->
                            val isSelected = effort == currentEffort
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (isSelected) coinColor.copy(alpha = 0.18f) else colors.surface)
                                    .border(
                                        1.dp,
                                        if (isSelected) coinColor else colors.border,
                                        RoundedCornerShape(5.dp)
                                    )
                                    .tactileClickable(pressedScale = 0.95f) { onSelectEffort(effort) }
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${effort.label} (${(effort.fraction * 100).toInt()}%)",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isSelected) coinColor else colors.textPrimary
                                )
                            }
                        }
                    }

                    if (onOpenGeminiEditor != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surface)
                                .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "Системные правила (GEMINI.md)",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = colors.textPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Глобальные и проектные инструкции",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 8.5.sp,
                                    color = colors.textMuted
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(colors.accent)
                                    .tactileClickable(pressedScale = 0.94f) {
                                        onOpenGeminiEditor()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Настроить",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.onAccent
                                )
                            }
                        }
                    }
                }

                // Section 2: Permissions & Policy
                ConfigSectionCard(title = "ПОЛИТИКА И ДОСТУП (PERMISSIONS & SECURITY)") {
                    // Root Shell Status Row
                    val rootStatus = remember { dev.borich.agydroid.root.RootShellManager.detectRoot(forceRefresh = true) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (rootStatus.isGranted) colors.accent.copy(alpha = 0.12f) else colors.surface)
                            .border(1.dp, if (rootStatus.isGranted) colors.accent.copy(alpha = 0.4f) else colors.border, RoundedCornerShape(5.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Root Shell (${rootStatus.provider.displayName})",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (rootStatus.isGranted) colors.accent else colors.textMuted
                            )
                            Text(
                                text = rootStatus.description,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                color = colors.textMuted
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (rootStatus.isGranted) Color(0xFF10B981).copy(alpha = 0.2f) else Color(0xFFDC4646).copy(alpha = 0.2f))
                                .border(1.dp, if (rootStatus.isGranted) Color(0xFF10B981) else Color(0xFFDC4646), RoundedCornerShape(3.dp))
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (rootStatus.isGranted) "ACTIVE" else "UNAVAILABLE",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (rootStatus.isGranted) Color(0xFF10B981) else Color(0xFFDC4646)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = "Политика выполнения тулов (toolPermission)",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = colors.textMuted
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val isAlways = settings.toolPermission == "always-proceed"
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (isAlways) colors.accent.copy(alpha = 0.18f) else colors.surface)
                                .border(1.dp, if (isAlways) colors.accent else colors.border, RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.95f) { onSelectToolPermission("always-proceed") }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "always-proceed",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isAlways) colors.accent else colors.textPrimary
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (!isAlways) colors.accent.copy(alpha = 0.18f) else colors.surface)
                                .border(1.dp, if (!isAlways) colors.accent else colors.border, RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.95f) { onSelectToolPermission("ask-user") }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "ask-user",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (!isAlways) colors.accent else colors.textPrimary
                            )
                        }
                    }

                    ConfigToggleRow(
                        title = "allowNonWorkspaceAccess",
                        subtitle = "Разрешить чтение/запись вне корня рабочей директории",
                        checked = settings.allowNonWorkspaceAccess,
                        onToggle = onToggleAllowNonWorkspace
                    )

                    ConfigToggleRow(
                        title = "enableTerminalSandbox",
                        subtitle = "Песочница и изоляция команд терминала",
                        checked = settings.enableTerminalSandbox,
                        onToggle = onToggleSandbox
                    )
                }

                // Section 3: Messages & Notifications
                ConfigSectionCard(title = "СООБЩЕНИЯ И УВЕДОМЛЕНИЯ (MESSAGES & NOTIFS)") {
                    Text(
                        text = "Детализация вывода (verbosity)",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = colors.textMuted
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "low" to "Low",
                            "medium" to "Medium",
                            "high" to "High"
                        ).forEach { (id, label) ->
                            val isSelected = settings.verbosity.equals(id, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (isSelected) colors.accent.copy(alpha = 0.18f) else colors.surface)
                                    .border(1.dp, if (isSelected) colors.accent else colors.border, RoundedCornerShape(5.dp))
                                    .tactileClickable(pressedScale = 0.95f) { onSelectVerbosity(id) }
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) colors.accent else colors.textPrimary
                                )
                            }
                        }
                    }

                    ConfigToggleRow(
                        title = "notifications",
                        subtitle = "Системное уведомление по завершении хода агента",
                        checked = settings.notifyOnCompletion,
                        onToggle = onToggleNotifications
                    )

                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Очередь сообщений (queuedMessages)",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = colors.textMuted
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val isImmediate = settings.queuedMessages == "send-immediately"
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (isImmediate) colors.accent.copy(alpha = 0.18f) else colors.surface)
                                .border(1.dp, if (isImmediate) colors.accent else colors.border, RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.95f) { onSelectQueuedMessages("send-immediately") }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "send-immediately",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isImmediate) colors.accent else colors.textPrimary
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (!isImmediate) colors.accent.copy(alpha = 0.18f) else colors.surface)
                                .border(1.dp, if (!isImmediate) colors.accent else colors.border, RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.95f) { onSelectQueuedMessages("queue") }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "queue",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (!isImmediate) colors.accent else colors.textPrimary
                            )
                        }
                    }
                }

                // Section 4: Context & Limits
                ConfigSectionCard(title = "КОНТЕКСТ И КВОТЫ (CONTEXT & LIMITS)") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "contextWindow",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = colors.textMuted
                        )
                        Text(
                            text = "1 048 576 токенов",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "compactionThreshold",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = colors.textMuted
                        )
                        Text(
                            text = "~750 000 токенов (75%)",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.accent
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "historySize",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = colors.textMuted
                        )
                        Text(
                            text = "${settings.historySize} ходов",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = colors.textPrimary
                        )
                    }

                    ConfigToggleRow(
                        title = "useG1Credits",
                        subtitle = "Автоматический переход на AI-кредиты при исчерпании квоты",
                        checked = settings.useG1Credits,
                        onToggle = onToggleG1Credits
                    )
                }

                // Section 5: MCP & UI Subsystem
                ConfigSectionCard(title = "MCP И ИНТЕРФЕЙС (SUBSYSTEMS & UI)") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "mcpServers",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = colors.textMuted
                        )
                        Text(
                            text = "Native, Stdio, SSE",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.accent
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "mcpToolsCount",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = colors.textMuted
                        )
                        Text(
                            text = "$mcpToolsCount tools",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Группировка каталога (pickerGrouping)",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = colors.textMuted
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val isGrouped = settings.pickerGrouping == "grouped"
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (isGrouped) colors.accent.copy(alpha = 0.18f) else colors.surface)
                                .border(1.dp, if (isGrouped) colors.accent else colors.border, RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.95f) { onSelectPickerGrouping("grouped") }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "grouped",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isGrouped) colors.accent else colors.textPrimary
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (!isGrouped) colors.accent.copy(alpha = 0.18f) else colors.surface)
                                .border(1.dp, if (!isGrouped) colors.accent else colors.border, RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.95f) { onSelectPickerGrouping("flat") }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "flat",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (!isGrouped) colors.accent else colors.textPrimary
                            )
                        }
                    }
                }

                // Close Button
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(5.dp))
                        .background(colors.accent)
                        .border(1.dp, colors.accent, RoundedCornerShape(5.dp))
                        .tactileClickable(pressedScale = 0.95f) { onDismiss() }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.close),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onAccent
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfigToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit
) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(5.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
            .tactileClickable(pressedScale = 0.97f) { onToggle() }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
            )
            Text(
                text = subtitle,
                fontSize = 9.5.sp,
                color = colors.textMuted,
                lineHeight = 12.sp
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (checked) colors.accent else colors.surfaceVariant)
                .border(1.dp, if (checked) colors.accent else colors.border, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

@Composable
private fun ConfigSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    val colors = LocalAppColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(colors.surfaceVariant)
            .border(1.dp, colors.border, RoundedCornerShape(6.dp))
            .padding(9.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(
                text = title,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                letterSpacing = 0.8.sp
            )
            content()
        }
    }
}
