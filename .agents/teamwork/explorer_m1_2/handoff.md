# Handoff Report: Milestone 1 Explorer 2 (/usage Telemetry Modal & Quota Display)

**Agent**: M1 Explorer 2  
**Date**: 2026-10-31T04:16:30Z  
**Target File**: `app/src/main/java/dev/borich/agydroid/ui/components/UsageModalDialog.kt`  
**Working Directory**: `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m1_2`  
**Project Root**: `/home/ametist1337/projects/agydroid`  

---

## 1. Observation

### 1.1 Drift Shell RS Design Tokens & Dialog Architecture
- **File**: `app/src/main/java/dev/borich/agydroid/ui/theme/Theme.kt`
  - Drift Shell RS palette:
    ```kotlin
    val DriftBg = Color(0xFF0A0B0E)       // panel: deep graphite
    val DriftCard = Color(0xFF13151A)     // card: panels, buttons, cards
    val DriftCardHi = Color(0xFF191C24)   // card_hi: nested cards, active segments
    val DriftBorder = Color(0xFF23262E)   // line: 1px crisp borders
    val DriftText = Color(0xFFE8EAF0)     // text: primary white/silver
    val DriftMuted = Color(0xFF7E8594)    // muted: secondary labels, hints
    val DriftAccent = Color(0xFF7AA2F7)   // accent: nordic blue accent
    val DriftOnAccent = Color(0xFF0A0B0E) // on_accent: dark text on accent
    val DriftDanger = Color(0xFFDC4646)   // danger: red for errors/stops
    val GeminiAmber = Color(0xFFE0AF68)   // amber for threshold warning
    ```
  - Standard geometry: Content card/dialog `RoundedCornerShape(8.dp)`, nested items/buttons `RoundedCornerShape(5.dp)` or `RoundedCornerShape(6.dp)`, border `1.dp` crisp line with `colors.border`.
- **File**: `app/src/main/java/dev/borich/agydroid/ui/components/RewindConfirmationDialog.kt` (lines 41–48):
  - Standard dialog implementation uses `androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss)` wrapping `Box` with `RoundedCornerShape(8.dp)`, `colors.surface` background, and `1.dp` `colors.border`.
- **File**: `app/src/main/java/dev/borich/agydroid/ui/components/TactileModifiers.kt` (lines 23–81):
  - Tactile physical spring modifier `Modifier.tactileClickable(pressedScale = 0.95f)` available for interactive buttons.

### 1.2 Account & Quota Telemetry Sources
- **File**: `app/src/main/java/dev/borich/agydroid/model/Models.kt` (lines 113–120):
  ```kotlin
  data class GoogleAccount(
      val email: String,
      val isActive: Boolean = false,
      val hasCredentials: Boolean = false,
      val addedAt: Long = System.currentTimeMillis(),
      val geminiQuota: String = "100%",
      val nonGeminiQuota: String = "100%"
  )
  ```
- **File**: `app/src/main/java/dev/borich/agydroid/daemon/AgyCloudCodeClient.kt` (lines 528–576):
  - `retrieveUserQuota()` posts to `v1internal:retrieveUserQuotaSummary`.
  - Parses `remainingFraction` for `Gemini` and non-Gemini (Claude) bucket groups, producing percentage strings (`geminiPct`, `nonGeminiPct`).
  - Automatically updates `accountManager.updateAccountQuota(activeEmail, geminiPct, nonGeminiPct)`.
- **File**: `app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt` (lines 607–666):
  - Active account display in drawer queries:
    ```kotlin
    val activeEmail = uiState.activeAccountEmail
    val activeAccount = uiState.accounts.find { it.email == activeEmail || it.isActive }
    val gemQuota = activeAccount?.geminiQuota ?: "100%"
    val nonGemQuota = activeAccount?.nonGeminiQuota ?: "100%"
    ```

### 1.3 Token Accounting & 1M Context Window Ceiling
- **Ceiling**: Google Gemini models (3.8, 2.5, 1.5 Pro/Flash) have a hard context ceiling of `1,048,576` tokens.
- **Threshold**: Background compaction is calibrated at `~750,000` to `800,000` tokens (~71.5% to 76.3% of capacity).
- **File**: `app/src/main/java/dev/borich/agydroid/daemon/AgyCloudCodeClient.kt` (lines 318–323):
  - Streams `usageMetadata` with `promptTokenCount` and `candidatesTokenCount`.
- **Current State in `ChatUiState`** (`ChatViewModel.kt`, lines 42–67):
  - `ChatUiState` does not yet expose a structured `TokenAccounting` model. `lastUsage` from `StreamResult` is currently dropped in `handleStreamEnvelope`.

### 1.4 Build Status
- Ran `./gradlew assembleDebug`:
  - Result: `BUILD SUCCESSFUL in 911ms` (exit code 0). 38 tasks executed/up-to-date.

---

## 2. Logic Chain

1. **State Binding and Lifecycle**:
   - `UsageModalDialog` must be driven by `showUsageModal: Boolean` state in `MainActivity.kt`.
   - When the user selects `/usage` in `PromptInputBar` autocomplete or clicks a telemetry badge, `showUsageModal` is toggled to `true`.
   - Upon presentation, `UsageModalDialog` should trigger `LaunchedEffect(Unit) { onRefreshQuota() }` to ensure quotas are fresh from the Google Cloud Code API without blocking UI rendering.

2. **Data Contract (`TokenAccounting`)**:
   - Per `PROJECT.md` Contract §4, create data class:
     ```kotlin
     data class TokenAccounting(
         val promptTokens: Long = 0L,
         val candidateTokens: Long = 0L,
         val totalTokens: Long = 0L,
         val maxTokens: Long = 1_048_576L
     ) {
         val usageRatio: Float
             get() = if (maxTokens > 0) (totalTokens.toFloat() / maxTokens).coerceIn(0f, 1f) else 0f
         val percentage: Int
             get() = (usageRatio * 100).toInt()
         val isNearThreshold: Boolean
             get() = totalTokens >= 750_000L
     }
     ```
   - Connect `val tokenAccounting: TokenAccounting = TokenAccounting()` to `ChatUiState`.

3. **Visual Hierarchy & Drift Shell RS Implementation**:
   - **Dialog Frame**:
     - `Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false))`
     - `Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp).widthIn(max = 420.dp)`
     - Background: `colors.surface` (`DriftCard` 0xFF13151A), border: `1.dp, colors.border` (0xFF23262E), radius: `8.dp`.
   - **Header Row**:
     - Monospace tag: `[TELEMETRY: /usage]` (12.sp, bold, `colors.accent`, `letterSpacing = 0.8.sp`).
     - Close button: 28x28dp box with `RoundedCornerShape(5.dp)`, `colors.surfaceVariant` bg, `1.dp, colors.border`, `tactileClickable` with `Icons.Default.Close`.
   - **Active Account Card**:
     - Nested card with `RoundedCornerShape(6.dp)`, `colors.surfaceVariant` bg.
     - Monospace kicker: `АКТИВНЫЙ ПРОФИЛЬ` (9.sp, `colors.textMuted`).
     - Email text (13.sp, SemiBold, `colors.textPrimary`) + `АКТИВЕН` pill badge (`colors.accent.copy(alpha = 0.15f)` bg, `1.dp, colors.accent` border, 9.sp monospace accent text).
   - **API Quota Gauges (Gemini & Non-Gemini)**:
     - 2-column row:
       - Gemini card: `GEMINI` (9.sp monospace), `geminiQuota` (16.sp monospace, bold, `colors.accent`).
       - Non-Gemini card: `CLAUDE / ANTHROPIC` (9.sp monospace), `nonGeminiQuota` (16.sp monospace, bold, `colors.textPrimary`).
       - If quota `<= 1%`, highlight in `DriftDanger` (0xFFDC4646); if `<= 20%`, highlight in `GeminiAmber`.
   - **Live Token Stat Boxes**:
     - 3-column row with cards for `ВХОД (PROMPT)`, `ВЫХОД (GEN)`, `ИТОГО (TOTAL)`:
       - Monospace formatted numbers: e.g. `14 250`, `3 120`, `17 370`.
       - Highlighting `totalTokens` with `colors.accent`.
   - **1M Token Context Meter (Core Subsystem Visual)**:
     - Header: `КОНТЕКСТНОЕ ОКНО 1M` and `${totalTokens} / 1 048 576 (${percentage}%)`.
     - Progress Bar Track: `height(14.dp)`, `RoundedCornerShape(4.dp)`, background `DriftBg`, border `1.dp, colors.border`.
     - Animated Fill: `animateFloatAsState(targetValue = usageRatio, animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow))`.
       - Color transitions: `colors.accent` (< 71.5%) -> `GeminiAmber` (71.5% - 85%) -> `DriftDanger` (>= 85%).
     - Threshold Marker: Vertical bar at `thresholdRatio = 750_000f / 1_048_576f` (≈ 71.5%):
       - Distinct 1.5.dp vertical indicator line with label `▲ ~750k (порог сжатия)`.
     - Status Hint:
       - `< 750k`: `Свободно: X токенов (норма)` (`colors.textMuted`).
       - `>= 750k`: `⚠️ Достигнут порог сжатия! Авто-компактизация активна` (`GeminiAmber`).
   - **Session Metrics**:
     - Turns count: `messages.count { it.role == MessageRole.USER }`.
     - Messages count: `messages.size`.
     - Model pill: `formatShortModelName(selectedModel)`.
   - **Action Buttons (Bottom Row)**:
     - `"Сжать контекст (/compact)"`: Secondary button (`colors.surfaceVariant`, R=5dp, `tactileClickable`), calls `onCompactClick()`.
     - `"Закрыть"`: Primary button (`colors.accent`, R=5dp, `tactileClickable`), calls `onDismiss()`.

---

## 3. Caveats

1. **Initial / Empty Session State**:
   - On a newly created session before any model queries have executed, `tokenAccounting` values will be `0`. The UI must cleanly render `0 / 1 048 576 (0%)` without division-by-zero errors or broken progress layouts.
2. **Quota Latency**:
   - `retrieveUserQuota()` performs an HTTP roundtrip to Google Cloud Code. The dialog must display cached `GoogleAccount.geminiQuota` immediately without blocking, updating asynchronously when the call completes.
3. **No External Chart Dependencies**:
   - Do not add MPAndroidChart or third-party visualization libraries. Standard Jetpack Compose `Canvas` / `BoxWithConstraints` and `animateFloatAsState` spring transitions provide full 120fps fluid physics matching Drift Shell RS standards.

---

## 4. Conclusion & Recommended Code Architecture

### 4.1 Composable Blueprint (`UsageModalDialog.kt`)

```kotlin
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

                // 3. API Quotas (Gemini & Non-Gemini)
                val gemQuota = account?.geminiQuota ?: "100%"
                val nonGemQuota = account?.nonGeminiQuota ?: "100%"
                val gemVal = gemQuota.removeSuffix("%").trim().toIntOrNull() ?: 100
                val nonGemVal = nonGemQuota.removeSuffix("%").trim().toIntOrNull() ?: 100

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "ОСТАТОК КВОТЫ API",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        letterSpacing = 0.8.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Gemini Quota
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "GEMINI",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textMuted
                                )
                                Text(
                                    text = gemQuota,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = when {
                                        gemVal <= 1 -> DriftDanger
                                        gemVal <= 20 -> GeminiAmber
                                        else -> colors.accent
                                    }
                                )
                            }
                        }

                        // Non-Gemini / Claude Quota
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.surfaceVariant)
                                .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "CLAUDE / NON-GEM",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textMuted
                                )
                                Text(
                                    text = nonGemQuota,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = when {
                                        nonGemVal <= 1 -> DriftDanger
                                        nonGemVal <= 20 -> GeminiAmber
                                        else -> colors.textPrimary
                                    }
                                )
                            }
                        }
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
```

---

## 5. Verification Method

### 5.1 Static Verification & Build
Execute from `/home/ametist1337/projects/agydroid`:
```bash
./gradlew assembleDebug
```
- **Expected Outcome**: Exit code 0, 0 compiler errors.

### 5.2 Verification Checklist
1. **Layout & Styling**:
   - Verify modal frame uses `colors.surface` (`DriftCard`), `1.dp, colors.border` (`DriftBorder`), and `RoundedCornerShape(8.dp)`.
   - Verify headers, values, and telemetry tags use `FontFamily.Monospace`.
   - Verify buttons use `tactileClickable(pressedScale = 0.95f)`.
2. **1M Context Meter**:
   - Verify calculation uses `1_048_576L` ceiling.
   - Verify threshold marker is rendered at `~750k` (≈ 71.5%).
   - Verify `animateFloatAsState` spring transition executes smoothly without layout shifts.
3. **Quotas**:
   - Verify Gemini and Claude quota percentages update live from `AgyCloudCodeClient.retrieveUserQuota()`.
   - Verify quota values `<= 1%` trigger `DriftDanger` text highlight.

### 5.3 Invalidation Conditions
- If the context window size is hardcoded to a value different from `1,048,576` tokens.
- If third-party UI libraries are introduced instead of native Compose / Drift Shell RS tokens.
