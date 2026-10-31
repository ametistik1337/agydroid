package dev.borich.agydroid.ui.components

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.borich.agydroid.settings.AppLanguage
import dev.borich.agydroid.settings.AppSettings
import dev.borich.agydroid.settings.AppTheme
import dev.borich.agydroid.ui.theme.BorderDark
import dev.borich.agydroid.ui.theme.GeminiBlue
import dev.borich.agydroid.ui.theme.GeminiCyan
import dev.borich.agydroid.ui.theme.GeminiPurple
import dev.borich.agydroid.ui.theme.LocalAppColors
import dev.borich.agydroid.ui.theme.TextMuted
import dev.borich.agydroid.ui.theme.TextPrimary
import dev.borich.agydroid.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    settings: AppSettings,
    onThemeChange: (AppTheme) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onLanguageChange: (AppLanguage) -> Unit,
    onNotifyOnCompletionChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val isRussian = settings.language == AppLanguage.RU
    val colors = LocalAppColors.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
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
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isRussian) "Параметры интерфейса и уведомлений" else "Interface & notification preferences",
                        color = colors.textMuted,
                        fontSize = 12.sp
                    )
                }

                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = if (isRussian) "Закрыть" else "Close",
                        tint = colors.textSecondary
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LanguageOptionCard(
                    title = "Русский",
                    sub = "RU",
                    isSelected = settings.language == AppLanguage.RU,
                    modifier = Modifier.weight(1f),
                    onClick = { onLanguageChange(AppLanguage.RU) }
                )
                LanguageOptionCard(
                    title = "English",
                    sub = "EN",
                    isSelected = settings.language == AppLanguage.EN,
                    modifier = Modifier.weight(1f),
                    onClick = { onLanguageChange(AppLanguage.EN) }
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            // 2. Color Theme Section
            SettingsSectionHeader(
                icon = Icons.Default.Palette,
                title = if (isRussian) "Цветовая тема" else "Color Theme",
                subtitle = if (isRussian) "Тёмный, светлый или системный режим" else "Dark, light, or system appearance"
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ThemeOptionCard(
                    title = if (isRussian) "Тёмная" else "Dark",
                    icon = Icons.Default.DarkMode,
                    isSelected = settings.theme == AppTheme.DARK,
                    modifier = Modifier.weight(1f),
                    onClick = { onThemeChange(AppTheme.DARK) }
                )
                ThemeOptionCard(
                    title = if (isRussian) "Светлая" else "Light",
                    icon = Icons.Default.LightMode,
                    isSelected = settings.theme == AppTheme.LIGHT,
                    modifier = Modifier.weight(1f),
                    onClick = { onThemeChange(AppTheme.LIGHT) }
                )
                ThemeOptionCard(
                    title = if (isRussian) "Система" else "System",
                    icon = Icons.Default.BrightnessAuto,
                    isSelected = settings.theme == AppTheme.SYSTEM,
                    modifier = Modifier.weight(1f),
                    onClick = { onThemeChange(AppTheme.SYSTEM) }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Monet Dynamic Color Switch
            val isMonetSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            val monetContainerBorder by animateColorAsState(
                targetValue = if (settings.dynamicColor) GeminiCyan.copy(alpha = 0.5f) else colors.border,
                animationSpec = tween(200),
                label = "monetBorder"
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceVariant)
                    .border(1.dp, monetContainerBorder, RoundedCornerShape(14.dp))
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
                        fontSize = 14.sp,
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
                        fontSize = 11.5.sp
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Switch(
                    checked = settings.dynamicColor && isMonetSupported,
                    onCheckedChange = { onDynamicColorChange(it) },
                    enabled = isMonetSupported,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = GeminiCyan,
                        uncheckedThumbColor = colors.textMuted,
                        uncheckedTrackColor = colors.surface
                    )
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            // 3. Notifications Section
            SettingsSectionHeader(
                icon = Icons.Default.Notifications,
                title = if (isRussian) "Уведомления" else "Notifications",
                subtitle = if (isRussian) "Системные оповещения об ответах" else "System alerts about responses"
            )

            Spacer(modifier = Modifier.height(10.dp))

            val notifyContainerBorder by animateColorAsState(
                targetValue = if (settings.notifyOnCompletion) GeminiPurple.copy(alpha = 0.5f) else colors.border,
                animationSpec = tween(200),
                label = "notifyBorder"
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceVariant)
                    .border(1.dp, notifyContainerBorder, RoundedCornerShape(14.dp))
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
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isRussian) "Отправлять системное уведомление Android, когда агент закончил генерацию"
                        else "Send an Android system notification when the agent completes its reply",
                        color = colors.textMuted,
                        fontSize = 11.5.sp
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Switch(
                    checked = settings.notifyOnCompletion,
                    onCheckedChange = { onNotifyOnCompletionChange(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = GeminiPurple,
                        uncheckedThumbColor = colors.textMuted,
                        uncheckedTrackColor = colors.surface
                    )
                )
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
                .size(32.dp)
                .clip(CircleShape)
                .background(GeminiBlue.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = GeminiCyan,
                modifier = Modifier.size(17.dp)
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 14.5.sp,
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

@Composable
private fun LanguageOptionCard(
    title: String,
    sub: String,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = LocalAppColors.current
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) GeminiCyan else colors.border,
        animationSpec = tween(200),
        label = "langBorder"
    )

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) GeminiCyan.copy(alpha = 0.12f) else colors.surfaceVariant)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (isSelected) GeminiCyan else colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
            )
            Text(
                text = sub,
                color = colors.textMuted,
                fontSize = 11.sp
            )
        }
        if (isSelected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = GeminiCyan,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun ThemeOptionCard(
    title: String,
    icon: ImageVector,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = LocalAppColors.current
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) GeminiCyan else colors.border,
        animationSpec = tween(200),
        label = "themeBorder"
    )

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) GeminiCyan.copy(alpha = 0.12f) else colors.surfaceVariant)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isSelected) GeminiCyan else colors.textMuted,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = title,
            color = if (isSelected) GeminiCyan else colors.textPrimary,
            fontSize = 12.5.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}
