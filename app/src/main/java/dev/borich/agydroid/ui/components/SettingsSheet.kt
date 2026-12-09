package dev.borich.agydroid.ui.components

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.borich.agydroid.settings.AppLanguage
import dev.borich.agydroid.settings.AppSettings
import dev.borich.agydroid.settings.AppTheme
import dev.borich.agydroid.settings.GeminiRulesManager
import dev.borich.agydroid.settings.GeminiRulesManager.TargetScope
import dev.borich.agydroid.ui.theme.LocalAppColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    settings: AppSettings,
    onThemeChange: (AppTheme) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onLanguageChange: (AppLanguage) -> Unit,
    onNotifyOnCompletionChange: (Boolean) -> Unit,
    currentWorkspace: String = "/agents",
    onOpenGeminiEditor: (() -> Unit)? = null,
    onOpenGeminiEditorWithScope: ((TargetScope) -> Unit)? = null,
    onOpenMarketplace: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val isRussian = settings.language == AppLanguage.RU
    val colors = LocalAppColors.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.bg,
        scrimColor = Color.Black.copy(alpha = 0.70f),
        shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = colors.border)
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isRussian) "Настройки" else "Settings",
                        color = colors.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isRussian) "Параметры интерфейса и уведомлений" else "Interface & notification preferences",
                        color = colors.textMuted,
                        fontSize = 11.5.sp
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = if (isRussian) "Закрыть" else "Close",
                        tint = colors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // 1. Language Section
            SettingsSectionHeader(
                icon = Icons.Default.Translate,
                title = if (isRussian) "Язык интерфейса" else "Interface Language",
                subtitle = if (isRussian) "Выберите язык приложения" else "Choose application language"
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Sliding spring pill segmented selector (matching Drift Shell RS standard)
            val langTargetIndex = if (settings.language == AppLanguage.RU) 0f else 1f
            val animatedLangIndex by animateFloatAsState(
                targetValue = langTargetIndex,
                animationSpec = spring(
                    dampingRatio = 0.75f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "langIndicatorOffset"
            )

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                    .padding(3.dp)
            ) {
                val spacing = 4.dp
                val segmentCount = 2
                val segmentWidth = if (maxWidth > spacing) {
                    (maxWidth - spacing) / segmentCount
                } else 0.dp
                val animatedOffset = (segmentWidth.value * animatedLangIndex).dp + (spacing.value * animatedLangIndex).dp

                // Sliding spring pill background
                Box(
                    modifier = Modifier
                        .offset(x = animatedOffset)
                        .width(segmentWidth)
                        .height(38.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(colors.accent)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing)
                ) {
                    val isRu = settings.language == AppLanguage.RU
                    val ruTextColor by animateColorAsState(
                        targetValue = if (isRu) colors.onAccent else colors.textPrimary,
                        label = "ruTextColor"
                    )
                    val ruSubTextColor by animateColorAsState(
                        targetValue = if (isRu) colors.onAccent.copy(alpha = 0.75f) else colors.textMuted,
                        label = "ruSubTextColor"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .tactileClickable(pressedScale = 0.96f) { onLanguageChange(AppLanguage.RU) },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = "Русский",
                                color = ruTextColor,
                                fontSize = 13.sp,
                                fontWeight = if (isRu) FontWeight.Bold else FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "RU",
                                color = ruSubTextColor,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    val isEn = settings.language == AppLanguage.EN
                    val enTextColor by animateColorAsState(
                        targetValue = if (isEn) colors.onAccent else colors.textPrimary,
                        label = "enTextColor"
                    )
                    val enSubTextColor by animateColorAsState(
                        targetValue = if (isEn) colors.onAccent.copy(alpha = 0.75f) else colors.textMuted,
                        label = "enSubTextColor"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .tactileClickable(pressedScale = 0.96f) { onLanguageChange(AppLanguage.EN) },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = "English",
                                color = enTextColor,
                                fontSize = 13.sp,
                                fontWeight = if (isEn) FontWeight.Bold else FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "EN",
                                color = enSubTextColor,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // 2. Color Theme Section
            SettingsSectionHeader(
                icon = Icons.Default.Palette,
                title = if (isRussian) "Цветовая тема" else "Color Theme",
                subtitle = if (isRussian) "Тёмный, светлый или системный режим" else "Dark, light, or system appearance"
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Sliding spring pill segmented selector for Themes
            val themeTargetIndex = when (settings.theme) {
                AppTheme.DARK -> 0f
                AppTheme.LIGHT -> 1f
                AppTheme.SYSTEM -> 2f
            }
            val animatedThemeIndex by animateFloatAsState(
                targetValue = themeTargetIndex,
                animationSpec = spring(
                    dampingRatio = 0.75f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "themeIndicatorOffset"
            )

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                    .padding(3.dp)
            ) {
                val spacing = 4.dp
                val segmentCount = 3
                val segmentWidth = if (maxWidth > spacing * 2) {
                    (maxWidth - spacing * 2) / segmentCount
                } else 0.dp
                val animatedOffset = (segmentWidth.value * animatedThemeIndex).dp + (spacing.value * animatedThemeIndex).dp

                // Sliding spring pill background
                Box(
                    modifier = Modifier
                        .offset(x = animatedOffset)
                        .width(segmentWidth)
                        .height(38.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(colors.accent)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing)
                ) {
                    val themes = listOf(
                        Triple(AppTheme.DARK, if (isRussian) "Тёмная" else "Dark", Icons.Default.DarkMode),
                        Triple(AppTheme.LIGHT, if (isRussian) "Светлая" else "Light", Icons.Default.LightMode),
                        Triple(AppTheme.SYSTEM, if (isRussian) "Система" else "System", Icons.Default.BrightnessAuto)
                    )

                    themes.forEach { (theme, label, icon) ->
                        val isSelected = settings.theme == theme
                        val itemTextColor by animateColorAsState(
                            targetValue = if (isSelected) colors.onAccent else colors.textPrimary,
                            label = "themeText_${theme.name}"
                        )
                        val itemIconColor by animateColorAsState(
                            targetValue = if (isSelected) colors.onAccent else colors.textMuted,
                            label = "themeIcon_${theme.name}"
                        )

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.96f) { onThemeChange(theme) },
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = itemIconColor,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = label,
                                    color = itemTextColor,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Monet Dynamic Color Switch
            val isMonetSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                    .clickable(enabled = isMonetSupported) {
                        onDynamicColorChange(!settings.dynamicColor)
                    }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isRussian) "Синхронизация с Monet" else "Monet Dynamic Color",
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isMonetSupported) {
                            if (isRussian) "Палитра на основе системных обоев Material You (Android 12+)"
                            else "Color scheme derived from wallpaper (Material You, Android 12+)"
                        } else {
                            if (isRussian) "Не поддерживается (требуется Android 12+)"
                            else "Not supported on this Android version (< 12)"
                        },
                        color = colors.textMuted,
                        fontSize = 11.sp
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Switch(
                    checked = settings.dynamicColor && isMonetSupported,
                    onCheckedChange = { onDynamicColorChange(it) },
                    enabled = isMonetSupported,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = colors.onAccent,
                        checkedTrackColor = colors.accent,
                        uncheckedThumbColor = colors.textMuted,
                        uncheckedTrackColor = colors.surfaceVariant,
                        uncheckedBorderColor = colors.border
                    )
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            // 3. Notifications Section
            SettingsSectionHeader(
                icon = Icons.Default.Notifications,
                title = if (isRussian) "Уведомления" else "Notifications",
                subtitle = if (isRussian) "Системные оповещения об ответах" else "System alerts about responses"
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                    .clickable {
                        onNotifyOnCompletionChange(!settings.notifyOnCompletion)
                    }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isRussian) "Оповещение о завершении ответа" else "Response completion alert",
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isRussian) "Отправлять системное уведомление Android, когда агент закончил генерацию"
                        else "Send an Android system notification when the agent completes its reply",
                        color = colors.textMuted,
                        fontSize = 11.sp
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Switch(
                    checked = settings.notifyOnCompletion,
                    onCheckedChange = { onNotifyOnCompletionChange(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = colors.onAccent,
                        checkedTrackColor = colors.accent,
                        uncheckedThumbColor = colors.textMuted,
                        uncheckedTrackColor = colors.surfaceVariant,
                        uncheckedBorderColor = colors.border
                    )
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            // 4. Instructions (GEMINI.md) Section
            SettingsSectionHeader(
                icon = Icons.Default.Description,
                title = if (isRussian) "Инструкции GEMINI.md" else "GEMINI.md Instructions",
                subtitle = if (isRussian) "Глобальные и проектные правила для агента" else "Global and workspace instructions for agent"
            )

            Spacer(modifier = Modifier.height(10.dp))

            val globalInfo = remember { GeminiRulesManager.getFileInfo(TargetScope.GLOBAL) }
            val projectInfo = remember(currentWorkspace) { GeminiRulesManager.getFileInfo(TargetScope.PROJECT, currentWorkspace) }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isRussian) "Системные правила (GEMINI.md)" else "System instructions (GEMINI.md)",
                            color = colors.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (isRussian) "Постоянные директивы, код-стайл и ограничения агента"
                            else "Persistent guidelines, code conventions and limits",
                            color = colors.textMuted,
                            fontSize = 11.sp
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.accent)
                            .tactileClickable(pressedScale = 0.94f) {
                                onOpenGeminiEditor?.invoke()
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = null,
                                tint = colors.onAccent,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = if (isRussian) "Редактировать" else "Edit",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.onAccent
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Global Status Card
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.surfaceVariant)
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .tactileClickable(pressedScale = 0.95f) {
                                onOpenGeminiEditorWithScope?.invoke(TargetScope.GLOBAL) ?: onOpenGeminiEditor?.invoke()
                            }
                            .padding(8.dp)
                    ) {
                        Column {
                            Text(
                                text = "Глобальный (~/.gemini)",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = colors.textMuted
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (globalInfo.exists) "Существует (${globalInfo.formattedSize})" else "Не создан",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (globalInfo.exists) colors.accent else Color(0xFFF59E0B)
                            )
                        }
                    }

                    // Project Status Card
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.surfaceVariant)
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .tactileClickable(pressedScale = 0.95f) {
                                onOpenGeminiEditorWithScope?.invoke(TargetScope.PROJECT) ?: onOpenGeminiEditor?.invoke()
                            }
                            .padding(8.dp)
                    ) {
                        Column {
                            Text(
                                text = "Воркспейс (GEMINI.md)",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = colors.textMuted
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (projectInfo.exists) "Существует (${projectInfo.formattedSize})" else "Не создан",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (projectInfo.exists) colors.accent else Color(0xFFF59E0B)
                            )
                        }
                    }
                }
            }

            if (onOpenMarketplace != null) {
                Spacer(modifier = Modifier.height(20.dp))

                SettingsSectionHeader(
                    icon = Icons.Default.Extension,
                    title = if (isRussian) "Скиллы и плагины" else "Skills & Plugins",
                    subtitle = if (isRussian) "Каталог расширений и локальные модули" else "Extension marketplace & local modules"
                )

                Spacer(modifier = Modifier.height(10.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.surfaceVariant)
                        .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isRussian) "Магазин расширений" else "Marketplace",
                                color = colors.textPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (isRussian) "Каталог community-скиллов, MCP-интеграций и плагинов"
                                else "Catalog of community skills, MCP tools and plugins",
                                color = colors.textMuted,
                                fontSize = 11.sp
                            )
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.accent)
                                .tactileClickable(pressedScale = 0.94f) {
                                    onOpenMarketplace()
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isRussian) "Открыть" else "Open",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.onAccent
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsSectionHeader(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    val colors = LocalAppColors.current

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(colors.surfaceVariant)
                .border(1.dp, colors.border, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(15.dp)
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                color = colors.textMuted,
                fontSize = 11.sp
            )
        }
    }
}
