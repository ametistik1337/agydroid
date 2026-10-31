# Handoff Report: Floating Slash Command Autocomplete & PromptInputBar Integration

**Agent**: Milestone 1 Explorer 1 (Autocomplete Popup & Input Integration)  
**Date**: 2026-10-31T04:15:00Z  
**Target Codebase**: `/home/ametist1337/projects/agydroid`  
**Working Directory**: `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m1_1`

---

## 1. Observation

### 1.1 Existing Layout & IME Padding in MainActivity
- **File**: `app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt`
- **Lines 732-738**:
  ```kotlin
  ) { paddingValues ->
      Column(
          modifier = Modifier
              .fillMaxSize()
              .padding(paddingValues)
              .imePadding()
      ) {
  ```
- **Lines 850-869**:
  ```kotlin
  // Bottom bar with Buffer attachment and Model selector
  PromptInputBar(
      selectedModel = uiState.selectedModel,
      selectedEffort = uiState.selectedEffort,
      isStreaming = uiState.isStreaming,
      pendingAttachments = uiState.pendingAttachments,
      inputText = promptInputText,
      onInputTextChange = { promptInputText = it },
      onAttachClick = { showAttachmentSheet = true },
      onRemoveAttachment = { item -> viewModel.removePendingAttachment(item) },
      onClickAttachment = { item -> viewModel.setPreviewBufferItem(item) },
      onSendMessage = { prompt, attachments ->
          promptInputText = ""
          viewModel.sendMessage(prompt, attachments)
      },
      onCancelStreaming = { viewModel.cancelActiveRun() },
      onOpenModelSheet = { showModelPicker = true },
      focusRequester = focusRequester,
      modifier = Modifier.padding(12.dp)
  )
  ```
- Directly above `PromptInputBar`, `LazyColumn` has `modifier = Modifier.weight(1f).padding(horizontal = 16.dp)` (lines 789-794).
- The outer column uses `.imePadding()`. When the Android soft keyboard appears, the bottom of the Column is elevated by the exact height of the IME, moving `PromptInputBar` upward in real time without layout clipping.

### 1.2 PromptInputBar Internal Architecture
- **File**: `app/src/main/java/dev/borich/agydroid/ui/components/PromptInputBar.kt`
- **Lines 82-98**:
  - Accepts `inputText: String? = null` and `onInputTextChange: ((String) -> Unit)? = null`.
  - Maintains `var internalTextInput by remember { mutableStateOf("") }` and `val textInput = inputText ?: internalTextInput` (lines 102-103).
- **Lines 195-202**:
  - Currently root container is:
    ```kotlin
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    )
    ```
  - Inside this column:
    - Row of control chips: Model selection pill + `VoiceStatusBadge` (lines 214-263).
    - Row of actions: Attachment button (lines 271-287), `BasicTextField` (lines 290-313), Microphone button (lines 316-370), Send/Stop button (lines 375-410).

### 1.3 Drift Shell RS Tokens & Tactile Modifiers
- **File**: `app/src/main/java/dev/borich/agydroid/ui/theme/Theme.kt`
  - `DriftBg = Color(0xFF0A0B0E)` (panel: deep graphite, 0.97 opacity)
  - `DriftCard = Color(0xFF13151A)` (`colors.surface`: panels, cards)
  - `DriftCardHi = Color(0xFF191C24)` (`colors.surfaceVariant`: header bars, active segments)
  - `DriftBorder = Color(0xFF23262E)` (`colors.border`: 1px crisp borders)
  - `DriftText = Color(0xFFE8EAF0)` (`colors.textPrimary`: primary typography)
  - `DriftMuted = Color(0xFF7E8594)` (`colors.textMuted`: secondary labels, syntax hints)
  - `DriftAccent = Color(0xFF7AA2F7)` (`colors.accent`: nordic blue)
  - `GeminiAmber = Color(0xFFE0AF68)` (amber accent for parametric badges)
- **File**: `app/src/main/java/dev/borich/agydroid/ui/components/TactileModifiers.kt`
  - `Modifier.tactileClickable(pressedScale = 0.95f..0.98f)` implements Emil Kowalski spring compression:
    `spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)`.

### 1.4 Slash Commands Contract in PROJECT.md
- **File**: `PROJECT.md` lines 68-79:
  ```kotlin
  data class SlashCommand(
      val command: String,          // e.g. "/usage"
      val description: String,      // e.g. "Показать телеметрию токенов и квоты"
      val isInstant: Boolean,       // true for /usage, /compact, /clear, /plan
      val syntaxHint: String? = null // e.g. "<objective>" for /goal
  )

  interface SlashCommandHandler {
      fun onSlashCommandSelected(command: SlashCommand, currentInput: String)
  }
  ```
- **File**: `PROJECT.md` lines 129-135:
  - Code Layout specifies:
    - `dev.borich.agydroid.model.SlashCommands.kt`
    - `dev.borich.agydroid.ui.components.SlashCommandAutocomplete.kt`

---

## 2. Logic Chain

1. **Triggering and Filtering Logic**:
   - *Observation*: `promptInputText` is held in `MainActivity.kt` and passed into `PromptInputBar` via `inputText` and `onInputTextChange`.
   - *Reasoning*:
     - When `textInput.startsWith("/")`, the user is typing or intending to type a slash command.
     - Extract query prefix: `val query = textInput.substringBefore(' ')`.
     - Filter commands: `SlashCommands.ALL.filter { it.command.startsWith(query, ignoreCase = true) }`.
     - Autocomplete popup should be visible if and only if `textInput.startsWith("/") && matchingCommands.isNotEmpty() && !textInput.contains(" ")`.
     - When user types `/goal ` (with space), matching commands list dismisses, and the input field is ready for `<objective>`.

2. **Floating Popup Placement Strategy (Avoiding Clipping & Layout Jitter)**:
   - *Observation*: `PromptInputBar` receives `modifier = Modifier.padding(12.dp)` from `MainActivity.kt`. `MainActivity.kt` wraps content in `Column(modifier = Modifier.fillMaxSize().padding(paddingValues).imePadding())`.
   - *Reasoning*:
     - If the autocomplete popup is placed inside the existing `PromptInputBar` card (which has `border(1.dp)` and `clip(8.dp)`), the suggestions would appear inside the input box rather than floating above it.
     - If the popup is placed in a separate overlay `Box` in `MainActivity.kt`, it requires complex z-index coordinate alignment with `PromptInputBar`.
     - **Optimal Solution**: In `PromptInputBar.kt`, convert the root container into an unclipped outer `Column(modifier = modifier.fillMaxWidth())`.
       - Child 1: `AnimatedVisibility` wrapping `SlashCommandAutocompletePopup(commands, onSelectCommand)`.
       - Child 2: Inner Card `Column(modifier = Modifier.fillMaxWidth().clip(8.dp).background(colors.surface).border(1.dp, colors.border, 8.dp)...)`.
     - *Advantage*: The popup automatically shares the exact horizontal margins (12.dp) and width of the input bar. Because the outer Column is inside `.imePadding()`, the popup floats naturally right above the input bar when the soft keyboard appears, with zero coordinate calculation and zero clipping.

3. **Drift Shell RS Styling Specification**:
   - *Observation*: Drift Shell RS requires dark graphite surfaces (`0xFF13151A`), 1px crisp borders (`0xFF23262E`), monospace telemetry headers, and spring tactile feedback.
   - *Reasoning*:
     - **Container**: `clip(RoundedCornerShape(8.dp))`, `background(colors.surface)`, `border(1.dp, colors.border, RoundedCornerShape(8.dp))`.
     - **Header**: Monospace banner `[SLASH COMMANDS]` with count indicator, background `colors.surfaceVariant` (`0xFF191C24`), height 28dp, 1px bottom border.
     - **Row Items**:
       - Command name: `fontFamily = FontFamily.Monospace`, `fontWeight = FontWeight.Bold`, `fontSize = 13.5.sp`, `color = colors.accent` (`0xFF7AA2F7`).
       - Syntax hint (for `/goal`): `fontFamily = FontFamily.Monospace`, `fontSize = 12.sp`, `color = colors.textMuted`.
       - Description: `fontSize = 11.5.sp`, `color = colors.textSecondary`, `maxLines = 1`, `overflow = TextOverflow.Ellipsis`.
       - Badges:
         - Instant (`/usage`, `/compact`, `/clear`, `/plan`): Pill with `background = colors.accent.copy(alpha = 0.12f)`, `border = 1.dp, colors.accent.copy(alpha = 0.35f)`, `text = "INSTANT"`, `color = colors.accent`.
         - Parametric (`/goal`): Pill with `background = GeminiAmber.copy(alpha = 0.12f)`, `border = 1.dp, GeminiAmber.copy(alpha = 0.35f)`, `text = "PROMPT"`, `color = GeminiAmber`.
       - Hairline item divider: `HorizontalDivider(thickness = 0.5.dp, color = colors.border.copy(alpha = 0.6f))`.
       - Tactile feedback: `Modifier.tactileClickable(pressedScale = 0.98f)`.

4. **Animation Dynamics**:
   - *Observation*: Emil Kowalski motion principles require lively physical springs over linear fades.
   - *Reasoning*:
     - Enter animation:
       `fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) + slideInVertically(initialOffsetY = { it / 3 }, animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow))`
     - Exit animation:
       `fadeOut(spring(stiffness = Spring.StiffnessMediumLow)) + slideOutVertically(targetOffsetY = { it / 3 }, animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow))`

5. **Tap Actions and Dispatch Behavior**:
   - *Observation*: R1 requires instant commands to execute directly on tap, while parametric commands populate the input bar with syntax hint.
   - *Reasoning*:
     - **`/usage`**: Instant tap. Clears input (`""`), invokes `onSlashCommand(command)`. In `MainActivity.kt`, triggers `showUsageModal = true`.
     - **`/compact`**: Instant tap. Clears input (`""`), invokes `onSlashCommand(command)`. In `MainActivity.kt`, triggers `viewModel.compactCurrentSession()`.
     - **`/clear`**: Instant tap. Clears input (`""`), invokes `onSlashCommand(command)`. In `MainActivity.kt`, triggers `viewModel.clearCurrentSessionMessages()`.
     - **`/plan`**: Instant tap. Clears input (`""`), invokes `onSlashCommand(command)`. In `MainActivity.kt`, triggers `viewModel.selectExecutionMode(ExecutionMode.PLAN)`.
     - **`/goal`**: Parametric tap. Populates input with `"/goal "`, requests focus on `BasicTextField` (`focusRequester.requestFocus()`), places cursor at index 6. When sent, `MainActivity` parses `/goal <objective>` and wraps prompt into goal mode.

---

## 3. Caveats

1. **Hardware Keyboard Navigation**:
   - On Android devices, soft keyboard touch taps are 99% of interactions. Full DPAD / arrow key navigation across the popup items would require attaching `Modifier.onPreviewKeyEvent` to `BasicTextField`. This can be added as an enhancement, but touch tap via `tactileClickable` is the primary and required mechanism for mobile.
2. **Cursor Positioning in BasicTextField**:
   - In Jetpack Compose, setting a `String` state to `"/goal "` moves the cursor to the end in modern Compose versions. If cursor retention is required when backspacing, using `TextFieldValue` is recommended if standard `String` binding does not maintain exact cursor offset.
3. **Compaction & Execution Mode dependencies**:
   - `/compact` depends on Milestone 4 (`CompactionEngine`), and `/plan` depends on Milestone 2 (`ExecutionMode`). In Milestone 1, placeholder methods `compactCurrentSession()` and `selectExecutionMode(mode)` can be stubbed or hooked to toasts/banners until M2/M4 land.

---

## 4. Conclusion & Concrete Code Implementation Plan

The implementation requires two new files and surgical edits to two existing files.

### 4.1 New File: `app/src/main/java/dev/borich/agydroid/model/SlashCommands.kt`

```kotlin
package dev.borich.agydroid.model

data class SlashCommand(
    val command: String,          // e.g. "/usage"
    val description: String,      // e.g. "Показать телеметрию токенов и квоты"
    val isInstant: Boolean,       // true for /usage, /compact, /clear, /plan
    val syntaxHint: String? = null // e.g. "<objective>" for /goal
)

interface SlashCommandHandler {
    fun onSlashCommandSelected(command: SlashCommand, currentInput: String)
}

object SlashCommands {
    val USAGE = SlashCommand(
        command = "/usage",
        description = "Телеметрия токенов, контекст 1M и квоты",
        isInstant = true
    )
    val COMPACT = SlashCommand(
        command = "/compact",
        description = "Ручное сжатие контекста диалога",
        isInstant = true
    )
    val CLEAR = SlashCommand(
        command = "/clear",
        description = "Очистить сообщения сессии без потери метаданных",
        isInstant = true
    )
    val PLAN = SlashCommand(
        command = "/plan",
        description = "Переключить режим агента на План (read-only)",
        isInstant = true
    )
    val GOAL = SlashCommand(
        command = "/goal",
        description = "Автономное выполнение глубокой цели",
        isInstant = false,
        syntaxHint = "<objective>"
    )

    val ALL = listOf(USAGE, COMPACT, CLEAR, PLAN, GOAL)

    fun filter(query: String): List<SlashCommand> {
        val clean = query.trim()
        if (clean.isEmpty() || clean == "/") return ALL
        val prefix = clean.substringBefore(' ')
        return ALL.filter { it.command.startsWith(prefix, ignoreCase = true) }
    }
}
```

### 4.2 New File: `app/src/main/java/dev/borich/agydroid/ui/components/SlashCommandAutocomplete.kt`

```kotlin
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.borich.agydroid.model.SlashCommand
import dev.borich.agydroid.ui.theme.GeminiAmber
import dev.borich.agydroid.ui.theme.LocalAppColors

@Composable
fun SlashCommandAutocompletePopup(
    commands: List<SlashCommand>,
    onSelectCommand: (SlashCommand) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
    ) {
        // Monospace Drift-Shell header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Terminal,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(12.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "SLASH COMMANDS",
                color = colors.textMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${commands.size}",
                color = colors.accent,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }

        HorizontalDivider(thickness = 1.dp, color = colors.border)

        // Commands list
        commands.forEachIndexed { index, command ->
            SlashCommandItem(
                command = command,
                onClick = { onSelectCommand(command) }
            )
            if (index < commands.size - 1) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = colors.border.copy(alpha = 0.6f)
                )
            }
        }
    }
}

@Composable
private fun SlashCommandItem(
    command: SlashCommand,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .tactileClickable(pressedScale = 0.98f) { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = command.command,
                    color = colors.accent,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp
                )
                if (command.syntaxHint != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = command.syntaxHint,
                        color = colors.textMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = command.description,
                color = colors.textSecondary,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Badge: INSTANT vs PROMPT
        if (command.isInstant) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.accent.copy(alpha = 0.12f))
                    .border(1.dp, colors.accent.copy(alpha = 0.35f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "INSTANT",
                    color = colors.accent,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(GeminiAmber.copy(alpha = 0.12f))
                    .border(1.dp, GeminiAmber.copy(alpha = 0.35f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "PROMPT",
                    color = GeminiAmber,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
```

### 4.3 Modifications in `PromptInputBar.kt`
- Add parameter: `onSlashCommand: ((SlashCommand) -> Unit)? = null`
- Calculate filtered commands:
  ```kotlin
  val matchingCommands = remember(textInput) {
      if (textInput.startsWith("/")) {
          SlashCommands.filter(textInput)
      } else {
          emptyList()
      }
  }
  val isAutocompleteVisible = textInput.startsWith("/") && matchingCommands.isNotEmpty() && !textInput.contains(" ")
  ```
- Wrap root in:
  ```kotlin
  Column(modifier = modifier.fillMaxWidth()) {
      AnimatedVisibility(
          visible = isAutocompleteVisible,
          enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) + slideInVertically(
              initialOffsetY = { it / 3 },
              animationSpec = spring(
                  dampingRatio = Spring.DampingRatioLowBouncy,
                  stiffness = Spring.StiffnessMediumLow
              )
          ),
          exit = fadeOut(spring(stiffness = Spring.StiffnessMediumLow)) + slideOutVertically(
              targetOffsetY = { it / 3 },
              animationSpec = spring(
                  dampingRatio = Spring.DampingRatioNoBouncy,
                  stiffness = Spring.StiffnessMediumLow
              )
          )
      ) {
          SlashCommandAutocompletePopup(
              commands = matchingCommands,
              onSelectCommand = { cmd ->
                  if (cmd.isInstant) {
                      updateTextInput("")
                      onSlashCommand?.invoke(cmd)
                  } else {
                      val filled = "${cmd.command} "
                      updateTextInput(filled)
                      focusRequester?.requestFocus()
                      onSlashCommand?.invoke(cmd)
                  }
              },
              modifier = Modifier.padding(bottom = 8.dp)
          )
      }

      // Existing input bar card:
      Column(
          modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(8.dp))
              .background(colors.surface)
              .border(1.dp, colors.border, RoundedCornerShape(8.dp))
              .padding(horizontal = 12.dp, vertical = 8.dp)
      ) {
          ...
      }
  }
  ```

### 4.4 Modifications in `MainActivity.kt`
- Connect `onSlashCommand`:
  ```kotlin
  PromptInputBar(
      selectedModel = uiState.selectedModel,
      selectedEffort = uiState.selectedEffort,
      isStreaming = uiState.isStreaming,
      pendingAttachments = uiState.pendingAttachments,
      inputText = promptInputText,
      onInputTextChange = { promptInputText = it },
      onSlashCommand = { cmd ->
          when (cmd.command) {
              "/usage" -> {
                  promptInputText = ""
                  showUsageModal = true
              }
              "/compact" -> {
                  promptInputText = ""
                  viewModel.compactCurrentSession()
              }
              "/clear" -> {
                  promptInputText = ""
                  viewModel.clearCurrentSessionMessages()
              }
              "/plan" -> {
                  promptInputText = ""
                  viewModel.selectExecutionMode(ExecutionMode.PLAN)
              }
              "/goal" -> {
                  // Text already populated as "/goal "
              }
          }
      },
      ...
  )
  ```
- In `onSendMessage`:
  ```kotlin
  onSendMessage = { prompt, attachments ->
      promptInputText = ""
      val effectivePrompt = if (prompt.startsWith("/goal ", ignoreCase = true)) {
          val objective = prompt.removePrefix("/goal ").trim()
          "[GOAL: $objective]\nВыполни автономно и с глубокой проверкой."
      } else {
          prompt
      }
      viewModel.sendMessage(effectivePrompt, attachments)
  }
  ```

---

## 5. Verification Method

To independently verify the implementation:

1. **Compilation Check**:
   ```bash
   cd /home/ametist1337/projects/agydroid
   ./gradlew assembleDebug
   ```
   *Expected result*: Build successful with 0 errors.

2. **Source Code Inspection**:
   - Verify `dev/borich/agydroid/model/SlashCommands.kt` exists and defines `SlashCommand`, `SlashCommands.ALL`, and `filter()`.
   - Verify `dev/borich/agydroid/ui/components/SlashCommandAutocomplete.kt` exists with `SlashCommandAutocompletePopup`, `SlashCommandItem`, and Drift Shell RS styling (`0xFF13151A`, `0xFF23262E`, R=8dp).
   - Verify `PromptInputBar.kt` wraps autocomplete in `AnimatedVisibility` inside an unclipped outer `Column` directly above the input card.

3. **Behavioral Invalidation Conditions**:
   - Popup appearing when text does not start with `/`.
   - Popup overlapping the input card or getting clipped inside the input card border.
   - Popup remaining hidden under the soft keyboard instead of floating above it via `.imePadding()`.
   - Instant commands failing to clear the input or failing to trigger `/usage`, `/compact`, `/clear`, `/plan`.
   - `/goal` failing to populate `"/goal "` or dropping cursor focus.
