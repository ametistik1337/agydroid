# Handoff Report: UI Mode Picker & TopAppBar Active Mode Badge (Milestone 2)

**Agent**: Explorer M2 1 (UI Mode Picker & TopAppBar Badge)  
**Date**: 2026-10-31T09:28:00Z  
**Target File**: `/home/ametist1337/projects/agydroid/app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt`  
**Working Directory**: `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m2_1`  

---

## 1. Observation

### 1.1 Existing Architecture & State
1. **ExecutionMode Model** (`app/src/main/java/dev/borich/agydroid/model/ExecutionMode.kt`):
   - Lines 3-7:
     ```kotlin
     enum class ExecutionMode(val id: String, val badgeText: String, val label: String) {
         AUTO("auto", "AUTO", "Авто"),
         PLAN("plan", "PLAN", "План"),
         ACCEPT_EDITS("accept-edits", "EDIT", "Подтверждение")
     }
     ```
2. **ViewModel State & Mutator** (`app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`):
   - Line 78: `val executionMode: ExecutionMode = ExecutionMode.AUTO` in `ChatUiState`.
   - Lines 694-701:
     ```kotlin
     fun setExecutionMode(mode: ExecutionMode) {
         _uiState.update {
             it.copy(
                 executionMode = mode,
                 accountBanner = "Режим агента: ${mode.label} (${mode.badgeText})"
             )
         }
     }
     ```
3. **Drift Shell RS Theme Tokens** (`app/src/main/java/dev/borich/agydroid/ui/theme/Theme.kt`):
   - Lines 32-33: `DriftAccent = Color(0xFF7AA2F7)`, `DriftOnAccent = Color(0xFF0A0B0E)`
   - Line 50: `GeminiPurple = Color(0xFFBB9AF7)`
   - Line 52: `GeminiAmber = Color(0xFFE0AF68)`
   - Line 29: `DriftBorder = Color(0xFF23262E)`
   - Shapes: R=5dp for badge/outer segmented container (`RoundedCornerShape(5.dp)`), R=4dp for sliding pill and segment buttons (`RoundedCornerShape(4.dp)`), R=8dp for outer cards.

### 1.2 TopAppBar Touchpoint in `MainActivity.kt`
- Lines 697-711:
  ```kotlin
  Row(
      modifier = Modifier
          .weight(1f)
          .padding(start = 6.dp),
      verticalAlignment = Alignment.CenterVertically
  ) {
      SuperswagAvatar(modifier = Modifier.size(24.dp))
      Spacer(modifier = Modifier.width(8.dp))
      Text(
          text = "agydroid",
          color = colors.textPrimary,
          fontSize = 18.sp,
          fontWeight = FontWeight.Bold
      )
  }
  ```
- Line 194: `var showModelPicker by remember { mutableStateOf(false) }` is in direct scope of `MainScreen`.

### 1.3 Model Selection Bottom Sheet Touchpoint in `MainActivity.kt`
- Lines 915-927:
  ```kotlin
  Text(
      text = stringResource(R.string.select_model_title),
      color = colors.textPrimary,
      fontSize = 18.sp,
      fontWeight = FontWeight.Bold
  )
  Text(
      text = stringResource(R.string.select_model_subtitle),
      color = colors.textMuted,
      fontSize = 12.sp,
      modifier = Modifier.padding(bottom = 14.dp)
  )
  ```
- Lines 963-1044: The existing Reasoning Effort segmented 3-level selector implementation serves as the canonical reference for the continuous spring sliding pill pattern:
  - Animation spec: `spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow)`
  - Track: `BoxWithConstraints` with `RoundedCornerShape(5.dp)`, `background(colors.surface)`, `border(1.dp, colors.border, RoundedCornerShape(5.dp))`, `padding(3.dp)`
  - Sliding pill: `offset(x = (segmentWidth + spacing) * animatedIndex)`, `width(segmentWidth)`, `clip(RoundedCornerShape(4.dp))`
  - Text color animation: `animateColorAsState` with `spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)`

---

## 2. Logic Chain

1. **TopAppBar Active Mode Badge (F6)**:
   - *Requirement*: Compact active mode pill badge next to `Text("agydroid")` displaying `AUTO`, `PLAN`, or `EDIT` with distinct colors (`AUTO` = accent, `PLAN` = purple, `EDIT` = amber). Tapping opens the Model/Mode selection sheet.
   - *Design*:
     - Placed inside `Row(modifier = Modifier.weight(1f).padding(start = 6.dp))` immediately after `Text("agydroid")`.
     - Container: `RoundedCornerShape(5.dp)` with 15% opacity background, 1px 60% opacity border, padding `horizontal = 7.dp, vertical = 2.dp`.
     - Tactile feedback: `tactileClickable(pressedScale = 0.92f) { showModelPicker = true }`.
     - Typography: `10.sp`, `FontWeight.Bold`, `FontFamily.Monospace`, `letterSpacing = 0.5.sp`.
     - Color mapping:
       - `AUTO`: `colors.accent`
       - `PLAN`: `GeminiPurple`
       - `ACCEPT_EDITS`: `GeminiAmber`

2. **3-Segment Mode Picker in Bottom Sheet (F5)**:
   - *Requirement*: 3-segment spring sliding pill mode picker in Model Selection bottom sheet supporting `AUTO` (Авто), `PLAN` (План), `ACCEPT_EDITS` (Подтверждение).
   - *Placement*: Insert directly after `select_model_subtitle` (line 926) before the conditional Reasoning Effort block (line 929). This ensures execution mode is always visible regardless of whether the selected model supports reasoning effort.
   - *Design*:
     - Enclosing Card: `RoundedCornerShape(8.dp)`, `background(colors.surfaceVariant)`, `border(1.dp, colors.border, RoundedCornerShape(8.dp))`, `padding(12.dp)`.
     - Header Row:
       - Title: "Режим агента" (`colors.textPrimary`, `13.sp`, `FontWeight.SemiBold`).
       - Status label: `${uiState.executionMode.label} (${uiState.executionMode.badgeText})` in the mode's thematic color (`colors.accent` / `GeminiPurple` / `GeminiAmber`), `12.sp`, `FontWeight.Bold`.
     - Segmented Track (`BoxWithConstraints`):
       - Container: `RoundedCornerShape(5.dp)`, `background(colors.surface)`, `border(1.dp, colors.border, RoundedCornerShape(5.dp))`, `padding(3.dp)`.
       - Target Index: `AUTO` -> `0f`, `PLAN` -> `1f`, `ACCEPT_EDITS` -> `2f`.
       - Spring Animation: `animateFloatAsState(targetValue = modeTargetIndex, animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow), label = "modeIndicatorOffset")`.
       - Sliding Pill Background: Animate color between `colors.accent`, `GeminiPurple`, and `GeminiAmber` using `animateColorAsState` for cohesive multi-mode feedback.
       - Interactive Segments: 3 items in a `Row` with `spacing = 4.dp`, each `weight(1f)`, `tactileClickable(pressedScale = 0.96f) { viewModel.setExecutionMode(mode) }`.
       - Text: `mode.label` ("Авто", "План", "Подтверждение"), `fontSize = 12.sp`, `fontWeight = FontWeight.SemiBold`, `maxLines = 1`, `overflow = TextOverflow.Ellipsis`.
       - Active Text Color: Animated to `colors.onAccent` when selected, `colors.textMuted` when unselected.

---

## 3. Caveats

- **Russian Text Length on Narrow Screens**:
  - The label "Подтверждение" has 13 characters. On standard ~360dp devices with sheet padding (40dp total) and card padding (24dp total), segment width is ~94dp. At `12.sp`, "Подтверждение" fits comfortably. `maxLines = 1` and `overflow = TextOverflow.Ellipsis` protect against overflow on unusually narrow densities (<320dp).
- **Import Requirements in `MainActivity.kt`**:
  - `dev.borich.agydroid.model.ExecutionMode` must be imported.
  - `dev.borich.agydroid.ui.theme.GeminiPurple` and `dev.borich.agydroid.ui.theme.GeminiAmber` must be imported.
- **Session Persistence**:
  - `viewModel.setExecutionMode(mode)` updates `_uiState.executionMode`. Session-level persistence is handled in coordination with `explorer_m2_3`.

---

## 4. Conclusion & Precise Code Blueprint

### 4.1 Imports to add to `MainActivity.kt`
```kotlin
import dev.borich.agydroid.model.ExecutionMode
import dev.borich.agydroid.ui.theme.GeminiPurple
import dev.borich.agydroid.ui.theme.GeminiAmber
```

### 4.2 TopAppBar Badge Snippet (Replace lines 697-711)
```kotlin
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SuperswagAvatar(modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "agydroid",
                            color = colors.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(modifier = Modifier.width(8.dp))

                        // Active Execution Mode Pill Badge in TopAppBar (F6)
                        val activeMode = uiState.executionMode
                        val modeColor = when (activeMode) {
                            ExecutionMode.AUTO -> colors.accent
                            ExecutionMode.PLAN -> GeminiPurple
                            ExecutionMode.ACCEPT_EDITS -> GeminiAmber
                        }
                        val modeBadgeShape = RoundedCornerShape(5.dp)
                        Box(
                            modifier = Modifier
                                .clip(modeBadgeShape)
                                .background(modeColor.copy(alpha = 0.15f))
                                .border(1.dp, modeColor.copy(alpha = 0.6f), modeBadgeShape)
                                .tactileClickable(pressedScale = 0.92f) {
                                    showModelPicker = true
                                }
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = activeMode.badgeText,
                                color = modeColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 0.5.sp
                            )
                        }
                    }
```

### 4.3 3-Segment Mode Picker Snippet (Insert after line 926, right after subtitle)
```kotlin
                    // Agent Execution Mode Selector Card (Drift Shell RS 3-segment spring sliding pill, F5)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surfaceVariant)
                            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Режим агента",
                                color = colors.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            val activeModeColor = when (uiState.executionMode) {
                                ExecutionMode.AUTO -> colors.accent
                                ExecutionMode.PLAN -> GeminiPurple
                                ExecutionMode.ACCEPT_EDITS -> GeminiAmber
                            }
                            Text(
                                text = "${uiState.executionMode.label} (${uiState.executionMode.badgeText})",
                                color = activeModeColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Segmented 3-mode selector with continuous spring sliding pill indicator
                        val modeTargetIndex = when (uiState.executionMode) {
                            ExecutionMode.AUTO -> 0f
                            ExecutionMode.PLAN -> 1f
                            ExecutionMode.ACCEPT_EDITS -> 2f
                        }
                        val animatedModeIndex by animateFloatAsState(
                            targetValue = modeTargetIndex,
                            animationSpec = spring(
                                dampingRatio = 0.75f,
                                stiffness = Spring.StiffnessMediumLow
                            ),
                            label = "modeIndicatorOffset"
                        )

                        val slidingPillColor = when (uiState.executionMode) {
                            ExecutionMode.AUTO -> colors.accent
                            ExecutionMode.PLAN -> GeminiPurple
                            ExecutionMode.ACCEPT_EDITS -> GeminiAmber
                        }
                        val animatedPillColor by animateColorAsState(
                            targetValue = slidingPillColor,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            ),
                            label = "modePillColor"
                        )

                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.surface)
                                .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                                .padding(3.dp)
                        ) {
                            val spacing = 4.dp
                            val segmentCount = 3
                            val segmentWidth = if (maxWidth > spacing * (segmentCount - 1)) {
                                (maxWidth - spacing * (segmentCount - 1)) / segmentCount
                            } else {
                                0.dp
                            }

                            // Continuous spring sliding pill indicator
                            Box(modifier = Modifier.matchParentSize()) {
                                Box(
                                    modifier = Modifier
                                        .offset(x = (segmentWidth + spacing) * animatedModeIndex)
                                        .width(segmentWidth)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(animatedPillColor)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(spacing)
                            ) {
                                val modes = listOf(
                                    ExecutionMode.AUTO,
                                    ExecutionMode.PLAN,
                                    ExecutionMode.ACCEPT_EDITS
                                )
                                modes.forEach { mode ->
                                    val isSelected = mode == uiState.executionMode
                                    val animatedTextColor by animateColorAsState(
                                        targetValue = if (isSelected) colors.onAccent else colors.textMuted,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMediumLow
                                        ),
                                        label = "modeTextColor"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(4.dp))
                                            .tactileClickable(pressedScale = 0.96f) {
                                                viewModel.setExecutionMode(mode)
                                            }
                                            .padding(vertical = 7.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = mode.label,
                                            color = animatedTextColor,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
```

---

## 5. Verification Method

1. **Static Compilation**:
   ```bash
   cd /home/ametist1337/projects/agydroid
   ./gradlew compileDebugKotlin
   ```
   Must compile with 0 errors.

2. **Unit Test Suite**:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.ExecutionModeFeatureTest"
   ```
   Must pass 100%.

3. **Interactive & Visual Touchpoint Verification**:
   - Inspect TopAppBar: Verify mode badge displays `AUTO`, `PLAN`, or `EDIT` next to title with tactile click opening model sheet.
   - Inspect Model Selection Sheet: Verify 3-segment mode picker renders at top with fluid spring sliding pill and updates `uiState.executionMode`.
