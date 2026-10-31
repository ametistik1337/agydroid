# Handoff Report: UI/UX Architecture Survey & Drift Shell RS Integration

**Agent**: Survey Explorer 1 (UI/UX & Drift Shell RS)  
**Date**: 2026-10-31T04:07:30Z  
**Target Directory**: `/home/ametist1337/projects/agydroid`  
**Working Directory**: `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_survey_1`

---

## 1. Observation

### 1.1 Drift Shell RS Theme and Tokens
- **File**: `app/src/main/java/dev/borich/agydroid/ui/theme/Theme.kt`
- **Color Palette** (lines 26-36):
  ```kotlin
  val DriftBg = Color(0xFF0A0B0E)       // panel: deep graphite, 0.97 opacity
  val DriftCard = Color(0xFF13151A)     // card: panels, buttons, cards
  val DriftCardHi = Color(0xFF191C24)   // card_hi: nested cards, active segments
  val DriftBorder = Color(0xFF23262E)   // line: 1px crisp borders
  val DriftText = Color(0xFFE8EAF0)     // text: primary white/silver
  val DriftMuted = Color(0xFF7E8594)    // muted: secondary labels, hints
  val DriftAccent = Color(0xFF7AA2F7)   // accent: nordic blue accent
  val DriftOnAccent = Color(0xFF0A0B0E) // on_accent: dark text on accent
  val DriftDanger = Color(0xFFDC4646)   // danger: red for errors/stops
  val DriftFill = Color(0xFF2A2E39)
  ```
- **Geometry & Shape Standards**:
  - Small pills, controls, badges, buttons: `RoundedCornerShape(5.dp)` or `RoundedCornerShape(4.dp)`.
  - Content cards, input bar, dialogs: `RoundedCornerShape(8.dp)`.
  - Borders: `1.dp` crisp outline with `colors.border` (`DriftBorder`).
  - Active highlights: `1.dp` or `1.5.dp` outline with `colors.accent` (`DriftAccent`).
- **Tactile Physics**:
  - `TactileModifiers.kt`: `Modifier.tactileClickable(pressedScale = 0.95f)` utilizing Compose `Animatable` and `spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)`.

### 1.2 PromptInputBar Architecture
- **File**: `app/src/main/java/dev/borich/agydroid/ui/components/PromptInputBar.kt`
- **Component Inputs** (lines 83-98):
  - `selectedModel: String`, `selectedEffort: EffortLevel = EffortLevel.MEDIUM`, `isStreaming: Boolean`, `pendingAttachments: List<BufferItem>`
  - `inputText: String? = null`, `onInputTextChange: ((String) -> Unit)? = null`
  - `onSendMessage: (String, List<BufferItem>) -> Unit`, `onCancelStreaming: () -> Unit`, `onOpenModelSheet: () -> Unit`
- **Layout Structure**:
  - Line 195: `Column(modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(colors.surface).border(1.dp, colors.border, RoundedCornerShape(8.dp)))`
  - Lines 213-263: Upper control row with Model pill (`formatShortModelName(selectedModel)`) and `VoiceStatusBadge`.
  - Lines 266-410: Bottom input row containing attachment button (32x32dp, R=5dp), `BasicTextField` (lines 290-313), microphone button (32x32dp, R=5dp), and send/stop button (32x32dp, R=5dp).
- **MainActivity Placement**:
  - `MainActivity.kt` lines 851-869: `PromptInputBar` placed at bottom of main column inside Scaffold content with `Modifier.padding(12.dp)`.

### 1.3 Model Selection Bottom Sheet & Segmented Control Pattern
- **File**: `app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt`
- **Sheet Trigger & Layout** (lines 892-1041):
  - State flag: `var showModelPicker by remember { mutableStateOf(false) }` (line 191).
  - Component: `ModalBottomSheet` (lines 897-901) with `containerColor = colors.surface`.
  - **Reasoning Effort Reference Implementation** (lines 956-1037):
    - 3-level segmented selector with continuous spring sliding pill indicator:
      ```kotlin
      val effortTargetIndex = when (uiState.selectedEffort) {
          EffortLevel.LOW -> 0f
          EffortLevel.MEDIUM -> 1f
          EffortLevel.HIGH -> 2f
      }
      val animatedEffortIndex by animateFloatAsState(
          targetValue = effortTargetIndex,
          animationSpec = spring(
              dampingRatio = 0.75f,
              stiffness = Spring.StiffnessMediumLow
          ),
          label = "effortIndicatorOffset"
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
          } else { 0.dp }
          Box(modifier = Modifier.matchParentSize()) {
              Box(
                  modifier = Modifier
                      .offset(x = (segmentWidth + spacing) * animatedEffortIndex)
                      .width(segmentWidth)
                      .fillMaxHeight()
                      .clip(RoundedCornerShape(4.dp))
                      .background(colors.accent)
              )
          }
          // Segment tap targets...
      }
      ```
    - Model list (lines 1051-1120): `LazyColumn` of models with selection indicator.

### 1.4 TopAppBar Architecture
- **File**: `app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt` (lines 674-731):
  - `Scaffold.topBar`:
    - Menu `IconButton` (opens `ModalDrawerSheet` with sessions).
    - Title row: `SuperswagAvatar(modifier = Modifier.size(24.dp))`, `Text(text = "agydroid", fontSize = 18.sp, fontWeight = FontWeight.Bold)`.
    - New Chat button: 32x32dp, R=5dp, 1px border.

### 1.5 Tool Execution & Status Management
- **File**: `app/src/main/java/dev/borich/agydroid/ui/components/ToolCard.kt`
- **Tool Statuses** (line 64 & `Models.kt` line 12):
  ```kotlin
  enum class ToolStatus {
      RUNNING,
      COMPLETED,
      ERROR
  }
  ```
- **File**: `app/src/main/java/dev/borich/agydroid/ui/components/MessageCard.kt` (lines 283-288):
  - `toolCalls.forEach { tool -> ToolCard(tool = tool, modifier = Modifier.padding(bottom = 6.dp)) }`
- **File**: `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt` (lines 620-867):
  - Tools executed sequentially in while-loop (`turnCount < MAX_TOOL_TURNS`).
  - Emits `StreamStepUpdate(stepType = "tool_call", toolName = tc.name, state = "ACTIVE")`.
  - Executes tool: `executeTool(tc.name, tc.argsJson, defaultWorkspace)`.
  - Emits `StreamStepUpdate(state = "DONE", toolOutput = output)`.

### 1.6 Token Metrics & Quota Telemetry Sources
- **File**: `app/src/main/java/dev/borich/agydroid/daemon/AgyCloudCodeClient.kt`:
  - `usageMetadata` parsed at lines 319-323:
    ```kotlin
    val usage = respObj.getAsJsonObject("usageMetadata")
    val promptTok = usage?.get("promptTokenCount")?.asInt ?: 0
    val candTok = usage?.get("candidatesTokenCount")?.asInt ?: 0
    val totalTok = usage?.get("totalTokenCount")?.asInt ?: (promptTok + candTok)
    emit(SseEvent.Finished(finishReason, promptTok, candTok))
    ```
  - Quota endpoint: `retrieveUserQuota()` (lines 528-570) queries `$BASE_URL/v1internal:retrieveUserQuotaSummary`, updates active account's `geminiQuota` and `nonGeminiQuota`.
- **File**: `app/src/main/java/dev/borich/agydroid/model/Models.kt`:
  - `StreamUsage` (lines 195-200): `inputTokens`, `outputTokens`, `thinkingTokens`, `totalTokens`.
  - `GoogleAccount` (lines 113-120): `email`, `isActive`, `geminiQuota`, `nonGeminiQuota`.
- **File**: `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`:
  - `ChatUiState` (lines 42-67): Holds `accounts`, `activeAccountEmail`, `sessions`, `messages`.

---

## 2. Logic Chain

1. **R1: Floating Autocomplete for Slash Commands**
   - *Observation*: `PromptInputBar` receives `inputText` and `onInputTextChange` from `MainActivity` (lines 856-857), where `promptInputText` is maintained as a Compose state.
   - *Reasoning*:
     - When `promptInputText.startsWith("/")`, a floating popup must appear immediately above `PromptInputBar`.
     - Placing the popup as an `AnimatedVisibility` directly above the text input bar (anchored in the bottom section of `MainActivity.kt` or at the top of `PromptInputBar`) ensures it rises with the soft keyboard (`.imePadding()`) and stays visually connected to the prompt bar.
     - Styling must follow Drift Shell RS: `DriftCard` (0xFF13151A) background, `DriftBorder` (0xFF23262E) 1px border, R=8dp corner radius, tactile clickable list items (`pressedScale = 0.97f`).
     - Command specifications:
       - `/usage`: Instant command. Dismisses popup, triggers `/usage` telemetry modal.
       - `/compact`: Instant command. Dismisses popup, clears input, triggers context compaction.
       - `/clear`: Instant command. Dismisses popup, clears input, wipes conversation turns in current session while preserving session metadata.
       - `/plan`: Instant/Mode command. Sets execution mode to `PLAN` (and optionally inserts prompt or sets active mode).
       - `/goal`: Parametric command. Replaces input with `/goal ` and displays syntax hint.

2. **R1: /usage Telemetry Mini-Window / Modal**
   - *Observation*: `usageMetadata` already provides `promptTokenCount` and `candidatesTokenCount` in `AgyCloudCodeClient.kt` line 319, and `retrieveUserQuota()` already extracts `geminiPct` and `nonGeminiPct` into `GoogleAccount`.
   - *Reasoning*:
     - To display `/usage`, create `UsageModalDialog` (`ui/components/UsageModalDialog.kt` or in `MainActivity.kt`).
     - Design: Drift Shell RS mini-window dialog:
       - Header: Monospace tag `[TELEMETRY: /usage]`, close icon.
       - Active Profile Card: active Google email, active badge.
       - Token Metrics Section:
         - Prompt tokens (`promptTokenCount`)
         - Candidate / generation tokens (`candidatesTokenCount`)
         - Total session tokens (`totalTokenCount`)
         - Visual 1M Context Window meter: progress bar showing current tokens relative to 1,000,000 limit, with threshold marker at 750k-800k (75%-80% compaction boundary).
       - Session Metrics:
         - Total conversation turns count (`messages.count { it.role == MessageRole.USER }`).
         - Total message count.
       - Quota Cards:
         - Gemini quota (e.g. `98%`).
         - Non-Gemini / Claude quota (e.g. `85%`).

3. **R2: Agent Execution Modes (auto, plan, accept-edits)**
   - *Observation*: `MainActivity.kt` lines 956-1037 already implements a 3-segment spring sliding indicator for Reasoning Effort (`LOW`, `MEDIUM`, `HIGH`).
   - *Reasoning*:
     - Define `enum class ExecutionMode(val id: String, val label: String, val badgeText: String)`:
       - `AUTO("auto", "Auto", "AUTO")`: Autonomous execution of tools.
       - `PLAN("plan", "Plan", "PLAN")`: Read-only analysis and roadmap; blocks file writes.
       - `ACCEPT_EDITS("accept-edits", "Accept Edits", "EDIT")`: Interactively prompts user before executing tools.
     - Add `ExecutionMode` to `AgentSession` and `ChatUiState`.
     - In `MainActivity.kt` Model Selection bottom sheet (`showModelPicker`), insert an "Agent Execution Mode" card right above or below the Reasoning Effort card.
     - Use the identical 3-segment spring sliding pill architecture (R=5dp card, R=4dp sliding pill, animated index with `spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow)`).

4. **R2: TopAppBar Active Mode Pill Badge**
   - *Observation*: `MainActivity.kt` lines 694-708 contains the TopAppBar title row with `SuperswagAvatar` and `Text("agydroid")`.
   - *Reasoning*:
     - Insert a compact pill badge right after `Text("agydroid")`:
       - Shape: `RoundedCornerShape(5.dp)`, 1px border.
       - Content: Monospace font, bold 10.sp text: `AUTO`, `PLAN`, or `EDIT`.
       - Colors:
         - `AUTO`: `colors.accent.copy(alpha = 0.15f)` bg, `colors.accent` border & text.
         - `PLAN`: `GeminiPurple.copy(alpha = 0.15f)` bg, `GeminiPurple` border & text.
         - `EDIT`: `GeminiAmber.copy(alpha = 0.15f)` bg, `GeminiAmber` border & text.
       - Clickable: Tapping the badge opens the Model/Mode selection bottom sheet.

5. **R2: Tool Approval UI in `accept-edits` Mode**
   - *Observation*: `ToolCard.kt` displays tools based on `ToolStatus` (`RUNNING`, `COMPLETED`, `ERROR`). `MessageCard.kt` renders tool calls via `ToolCard`.
   - *Reasoning*:
     - Add `PENDING_APPROVAL` to `ToolStatus` (or handle approval callback in ViewModel/Engine).
     - When status is `PENDING_APPROVAL`:
       - Show an approval panel inside `ToolCard` (or as a bottom dialog / message action):
         - Target action & arguments preview.
         - Two tactile action buttons:
           - **Approve**: R=5dp, `colors.accent` container, `colors.onAccent` text, executes tool.
           - **Reject**: R=5dp, `colors.surfaceVariant` container, `DriftDanger` text, rejects tool with "Tool rejected by user".
       - In `NativeAgentEngine.kt`: when mode is `ACCEPT_EDITS`, pause execution loop and await approval signal before executing `executeTool`.

---

## 3. Caveats

- **Existing NativeAgentEngine Execution Loop**:
  - `NativeAgentEngine.kt` currently runs tools synchronously inside a flow collector loop (`while (turnCount < MAX_TOOL_TURNS)`). For `accept-edits` mode, the engine will need an asynchronous suspension point (e.g. `CompletableDeferred<Boolean>` or a channel) to await user UI confirmation.
- **Tokens in Session vs. Per-Turn**:
  - `StreamUsage` is currently emitted per-turn from SSE `usageMetadata`. To present cumulative or live context tokens in `/usage`, `ChatViewModel` or `NativeAgentEngine` should track `totalPromptTokens`, `totalCandidateTokens`, and current conversation token size.
- **Plan Mode Enforcement**:
  - Plan mode requires dual enforcement: (1) Prompt instruction in `buildSystemPrompt()`, and (2) programmatic guard in `NativeAgentEngine.executeTool()` rejecting `write_file` and destructive shell commands.

---

## 4. Conclusion & Actionable Blueprint

The agydroid codebase is cleanly architected and fully ready for integrating R1 and R2. The exact implementation plan consists of:

### 4.1 Files to Modify & Touchpoints

1. **`app/src/main/java/dev/borich/agydroid/model/Models.kt`**:
   - Add `enum class ExecutionMode { AUTO, PLAN, ACCEPT_EDITS }`.
   - Update `enum class ToolStatus { RUNNING, COMPLETED, ERROR, PENDING_APPROVAL }`.
   - Add `val executionMode: ExecutionMode = ExecutionMode.AUTO` to `AgentSession`.
   - Add `val lastUsage: StreamUsage? = null` and `val executionMode: ExecutionMode = ExecutionMode.AUTO` to `ChatUiState`.

2. **`app/src/main/java/dev/borich/agydroid/ui/components/PromptInputBar.kt`**:
   - Add floating slash command autocomplete popup above the input bar:
     - Detects `textInput.startsWith("/")`.
     - Displays Drift Shell RS suggestions list: `/usage`, `/compact`, `/clear`, `/plan`, `/goal`.
     - Executes instant commands on tap; inserts syntax hint for parametric commands (`/goal <objective>`).

3. **`app/src/main/java/dev/borich/agydroid/ui/components/UsageModalDialog.kt`** (New File):
   - Standalone Drift Shell RS mini-window/modal dialog:
     - Active Google account & status badge.
     - Live token metrics: `promptTokenCount`, `candidatesTokenCount`, `totalTokenCount`.
     - 1M token context bar with ~750k-800k threshold indicator.
     - Session turn count & message count.
     - Gemini & Non-Gemini quota percentages.

4. **`app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt`**:
   - **TopAppBar** (line 708): Add compact mode pill badge (`AUTO`, `PLAN`, `EDIT`) next to `agydroid` title with tactile click to open selector sheet.
   - **Model Selection Sheet** (line 920): Add Drift Shell RS 3-segment execution mode picker with continuous spring sliding pill indicator.
   - **Usage Modal State**: Add `var showUsageModal by remember { mutableStateOf(false) }`.
   - **Slash Command Handler**: Wire `/usage` to open modal, `/clear` to clear messages, `/compact` to trigger compaction, `/plan` to toggle plan mode.

5. **`app/src/main/java/dev/borich/agydroid/ui/components/ToolCard.kt`**:
   - Add `PENDING_APPROVAL` status rendering:
     - Amber pulse / attention indicator.
     - "Approve" (Accent) and "Reject" (Danger) buttons.
     - Callbacks `onApprove: (ToolCallInfo) -> Unit` and `onReject: (ToolCallInfo) -> Unit`.

6. **`app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`**:
   - Add `selectExecutionMode(mode: ExecutionMode)`.
   - Add `clearCurrentSessionMessages()`.
   - Add `compactCurrentSession()`.
   - Wire `StreamUsage` persistence into `ChatUiState.lastUsage`.
   - Provide `approveTool(toolId: String)` and `rejectTool(toolId: String)`.

7. **`app/src/main/res/values/strings.xml`**:
   - Add localized Russian strings for slash commands, mode picker, usage metrics, and tool approvals.

---

## 5. Verification Method

To independently verify this survey and future implementations:

1. **Static Architecture & Layout Verification**:
   - Confirm file existence and syntax:
     ```bash
     cd /home/ametist1337/projects/agydroid
     ./gradlew assembleDebug
     ```
   - Verify 0 compile errors.

2. **Visual & Interactive Touchpoint Checks**:
   - Inspect `PromptInputBar.kt`: verify `BasicTextField` accepts prefix `/` and popup renders with `AnimatedVisibility`.
   - Inspect `MainActivity.kt`: verify TopAppBar contains mode badge pill and Model Selection bottom sheet contains the 3-segment mode picker.
   - Inspect `ToolCard.kt`: verify `PENDING_APPROVAL` displays Approve / Reject action buttons.
   - Inspect `UsageModalDialog.kt`: verify all telemetry metrics (tokens, quotas, turns, 1M context bar) are bound to `LocalAppColors` and live state.

3. **Invalidation Conditions**:
   - Failure of `./gradlew assembleDebug`.
   - Hardcoded or slop UI (e.g. rounded 100dp non-Drift pills, foreign palettes not in `Theme.kt`, missing tactile modifiers).
