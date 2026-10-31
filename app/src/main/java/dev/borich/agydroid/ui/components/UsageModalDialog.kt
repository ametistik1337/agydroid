package dev.borich.agydroid.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.borich.agydroid.R
import dev.borich.agydroid.model.GoogleAccount
import dev.borich.agydroid.model.TokenAccounting
import dev.borich.agydroid.ui.theme.DriftBg
import dev.borich.agydroid.ui.theme.DriftDanger
import dev.borich.agydroid.ui.theme.GeminiAmber
import dev.borich.agydroid.ui.theme.LocalAppColors
import java.util.Locale

fun formatTokenCount(count: Long): String {
    return String.format(Locale.US, "%,d", count).replace(',', ' ')
}

@Composable
fun UsageModalDialog(
    account: GoogleAccount?,
    tokenAccounting: TokenAccounting,
    turnCount: Int,
    messageCount: Int,
    activeModel: String,
    onDismiss: () -> Unit,
    onCompactClick: (() -> Unit)? = null,
    onRefreshQuota: (() -> Unit)? = null
) {
    val colors = LocalAppColors.current

    LaunchedEffect(Unit) {
        onRefreshQuota?.invoke()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 420.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surface)
                .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 1. Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.accent.copy(alpha = 0.15f))
                                .border(1.dp, colors.accent.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "[TELEMETRY: /usage]",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.accent,
                                letterSpacing = 0.8.sp
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(28.dp)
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
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // 2. Active Google Account Card
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.surfaceVariant)
                        .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                        .padding(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "АКТИВНЫЙ ПРОФИЛЬ",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textMuted,
                                letterSpacing = 0.8.sp
                            )
                            if (account?.isActive == true) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(colors.accent.copy(alpha = 0.15f))
                                        .border(1.dp, colors.accent.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = "АКТИВЕН",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.accent
                                    )
                                }
                            }
                        }
                        Text(
                            text = account?.email ?: stringResource(R.string.no_account_selected),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // 3. API Quotas (4 Bars: Gemini 5h, Gemini Weekly, Other 5h, Other Weekly)
                val details = account?.quotaDetails ?: dev.borich.agydroid.model.QuotaDetails()

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.surfaceVariant)
                        .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                        .padding(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "ОСТАТОК КВОТЫ API",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            letterSpacing = 0.8.sp
                        )

                        // 1. Gemini 5-Hour
                        QuotaProgressBar(
                            title = "GEMINI · 5 ЧАСОВ",
                            bucket = details.gemini5h,
                            accentColor = colors.accent,
                            colors = colors
                        )

                        // 2. Gemini Weekly
                        QuotaProgressBar(
                            title = "GEMINI · НЕДЕЛЬНЫЙ",
                            bucket = details.geminiWeekly,
                            accentColor = colors.accent,
                            colors = colors
                        )

                        // 3. Other Models 5-Hour
                        QuotaProgressBar(
                            title = "ДРУГИЕ МОДЕЛИ · 5 ЧАСОВ",
                            bucket = details.other5h,
                            accentColor = Color(0xFF818CF8),
                            colors = colors
                        )

                        // 4. Other Models Weekly
                        QuotaProgressBar(
                            title = "ДРУГИЕ МОДЕЛИ · НЕДЕЛЬНЫЙ",
                            bucket = details.otherWeekly,
                            accentColor = Color(0xFF818CF8),
                            colors = colors
                        )
                    }
                }

                // 4. Live Token Metrics (Prompt, Gen, Total)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "ТОКЕНЫ СЕССИИ",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        letterSpacing = 0.8.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Prompt Tokens
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "ВХОД",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.sp,
                                    color = colors.textMuted
                                )
                                Text(
                                    text = formatTokenCount(tokenAccounting.promptTokens),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                            }
                        }

                        // Generated Tokens
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "ВЫХОД",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.sp,
                                    color = colors.textMuted
                                )
                                Text(
                                    text = formatTokenCount(tokenAccounting.candidateTokens),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                            }
                        }

                        // Total Tokens
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.accent.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "ИТОГО",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.sp,
                                    color = colors.accent
                                )
                                Text(
                                    text = formatTokenCount(tokenAccounting.totalTokens),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.accent
                                )
                            }
                        }
                    }
                }

                // 5. 1M Token Context Meter
                val ratio = tokenAccounting.usageRatio
                val animatedRatio by animateFloatAsState(
                    targetValue = ratio,
                    animationSpec = spring(
                        dampingRatio = 0.8f,
                        stiffness = Spring.StiffnessLow
                    ),
                    label = "contextMeterProgress"
                )
                val thresholdRatio = 750_000f / 1_048_576f // ~0.7153f

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.surfaceVariant)
                        .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                        .padding(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "КОНТЕКСТНОЕ ОКНО 1M",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary,
                                letterSpacing = 0.8.sp
                            )
                            Text(
                                text = "${formatTokenCount(tokenAccounting.totalTokens)} / 1 048 576 (${tokenAccounting.percentage}%)",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (tokenAccounting.isNearThreshold) GeminiAmber else colors.textMuted
                            )
                        }

                        // Progress bar track with threshold marker
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(14.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(DriftBg)
                                .border(1.dp, colors.border, RoundedCornerShape(4.dp))
                        ) {
                            val barWidth = maxWidth
                            val progressWidth = barWidth * animatedRatio
                            val thresholdOffset = barWidth * thresholdRatio

                            // Progress fill
                            val fillColor = when {
                                animatedRatio >= 0.85f -> DriftDanger
                                animatedRatio >= thresholdRatio -> GeminiAmber
                                else -> colors.accent
                            }

                            if (animatedRatio > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .width(progressWidth)
                                        .background(fillColor)
                                )
                            }

                            // 750k Threshold Marker Line
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .offset(x = thresholdOffset)
                                    .width(1.5.dp)
                                    .background(if (animatedRatio >= thresholdRatio) DriftDanger else GeminiAmber)
                            )
                        }

                        // Meter scale labels
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "0k",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                color = colors.textMuted
                            )
                            Text(
                                text = "▲ ~750k (порог сжатия)",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                color = if (tokenAccounting.isNearThreshold) DriftDanger else GeminiAmber
                            )
                            Text(
                                text = "1 048k",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                color = colors.textMuted
                            )
                        }

                        // Context status summary
                        val headroom = (1_048_576L - tokenAccounting.totalTokens).coerceAtLeast(0L)
                        Text(
                            text = if (tokenAccounting.isNearThreshold) {
                                "⚠️ Порог ~750k достигнут! Авто-компактизация активна."
                            } else {
                                "Свободно: ${formatTokenCount(headroom)} токенов (норма)."
                            },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = if (tokenAccounting.isNearThreshold) GeminiAmber else colors.textMuted
                        )
                    }
                }

                // 6. Session Metrics (Turns & Model)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.surfaceVariant)
                        .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "ХОДОВ: $turnCount  |  СООБЩЕНИЙ: $messageCount",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Модель: $activeModel",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = colors.textMuted
                            )
                        }
                    }
                }

                // 7. Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onCompactClick != null) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.95f) {
                                    onCompactClick()
                                    onDismiss()
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "/compact",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.accent)
                            .border(1.dp, colors.accent, RoundedCornerShape(5.dp))
                            .tactileClickable(pressedScale = 0.95f) { onDismiss() }
                            .padding(vertical = 10.dp),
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
}

@Composable
private fun QuotaProgressBar(
    title: String,
    bucket: dev.borich.agydroid.model.QuotaBucket,
    accentColor: Color,
    colors: dev.borich.agydroid.ui.theme.AppColors
) {
    val pct = bucket.percentage.coerceIn(0, 100)
    val animatedFrac by animateFloatAsState(
        targetValue = pct / 100f,
        animationSpec = spring(
            dampingRatio = 0.8f,
            stiffness = Spring.StiffnessLow
        ),
        label = "quotaBarProgress_$title"
    )

    val barColor = when {
        pct <= 1 -> DriftDanger
        pct <= 20 -> GeminiAmber
        else -> accentColor
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textMuted
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "$pct%",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = barColor
                )
                if (bucket.resetTime.isNotBlank()) {
                    Text(
                        text = "(${bucket.resetTime})",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp,
                        color = colors.textMuted
                    )
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(DriftBg)
                .border(1.dp, colors.border, RoundedCornerShape(4.dp))
        ) {
            val width = maxWidth * animatedFrac
            if (animatedFrac > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(width)
                        .background(barColor)
                )
            }
        }
    }
}
