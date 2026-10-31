# Handoff Report: Milestone 2 Explorer 3 (Tool Approval UI & ViewModel Gate Binding)

## 1. Observation

1. **`app/src/main/java/dev/borich/agydroid/model/Models.kt`**:
   - Lines 12–16:
     ```kotlin
     enum class ToolStatus {
         RUNNING,
         COMPLETED,
         ERROR
     }
     ```
     `ToolStatus` currently lacks `AWAITING_APPROVAL` and `REJECTED`.
   - Lines 43–50: `ToolCallInfo` has `val id: String = UUID.randomUUID().toString()`, `val name: String`, `val arguments: String`, `val output: String? = null`, `val status: ToolStatus = ToolStatus.RUNNING`.
   - Lines 122–135: `data class AgentSession` currently lacks `val executionMode: ExecutionMode = ExecutionMode.AUTO`.
   - Lines 199–212: `StreamStepUpdate` lacks an explicit `tool_call_id` parameter to bridge the SSE tool call id directly to `ToolCallInfo.id`.

2. **`app/src/main/java/dev/borich/agydroid/ui/components/ToolCard.kt`**:
   - Lines 338–341:
     ```kotlin
     @Composable
     fun ToolCard(
         tool: ToolCallInfo,
         modifier: Modifier = Modifier
     )
     ```
     Does not accept approval or rejection callbacks (`onApprove`, `onReject`).
   - Lines 387–411:
     `when (tool.status)` handles only `RUNNING` (progress indicator), `COMPLETED` (green check icon), and `ERROR` (red error icon).
   - Lines 539–548:
     Terminal status text only checks `tool.status == ToolStatus.RUNNING` ("Выполняется...").
   - Styling tokens from `Theme.kt`: `GeminiAmber` (`0xFFE0AF68`), `DriftAccent` (`0xFF7AA2F7`), `DriftOnAccent` (`0xFF0A0B0E`), `DriftDanger` (`0xFFDC4646`), `DriftCardHi` / `surfaceVariant` (`0xFF191C24`).

3. **`app/src/main/java/dev/borich/agydroid/ui/components/MessageCard.kt`**:
   - Lines 283–288:
     ```kotlin
     // Tool executions
     toolCalls.forEach { tool ->
         ToolCard(
             tool = tool,
             modifier = Modifier.padding(bottom = 6.dp)
         )
     }
     ```
     Does not accept or forward tool action callbacks to `ToolCard`.

4. **`app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt`**:
   - Lines 819–849: `MessageCard` is called in the `LazyColumn` items block without approval handlers.

5. **`app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`**:
   - Lines 694–701:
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
     `setExecutionMode` updates only in-memory `_uiState` and does not persist to `AgentSession` or `sessionRepository`.
   - Lines 1049–1071: `handleStreamEnvelope` receives `"step_update"` with `stepType == "tool_call"`. Tools are instantiated with `status = ToolStatus.RUNNING` or updated to `COMPLETED` on `"DONE"`. It has no handling for `AWAITING_APPROVAL` or `REJECTED`.

6. **Existing Contracts & Test Harness**:
   - `app/src/test/java/dev/borich/agydroid/contract/ExecutionModeContracts.kt`:
     Defines `interface ToolApprovalGate`:
     ```kotlin
     interface ToolApprovalGate {
         suspend fun awaitApproval(toolCallId: String, toolName: String, argsJson: String): Boolean
         fun approve(toolCallId: String)
         fun reject(toolCallId: String)
         fun getPendingCount(): Int
     }
     ```
   - `app/src/test/java/dev/borich/agydroid/harness/InMemoryToolApprovalGate.kt`:
     Demonstrates the pattern using `ConcurrentHashMap<String, PendingApproval>` and `CompletableDeferred<Boolean>`.
   - Command `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.ExecutionModeFeatureTest"` exited with code 0 (`BUILD SUCCESSFUL in 24s`).

---

## 2. Logic Chain

1. **Enum Expansion (Obs 1)**:
   In `ACCEPT_EDITS` mode, an agent tool call must pause before execution. To represent this in the UI and state models without ambiguous flags, `ToolStatus` must be expanded with `AWAITING_APPROVAL` and `REJECTED`.

2. **ToolCard Visuals & Tactile Controls (Obs 2)**:
   - When `tool.status == ToolStatus.AWAITING_APPROVAL`, the card must draw user focus. Using Compose `rememberInfiniteTransition` with an amber pulse (`GeminiAmber.copy(alpha = pulseAlpha)` from 0.35f to 1.0f) provides a tactile, non-intrusive attention signal.
   - The status icon in the header changes to `Icons.Default.Warning` (tinted `GeminiAmber`).
   - Action buttons ("Подтвердить" / "Отклонить") styled in Drift Shell RS (`DriftAccent` background with `DriftOnAccent` text for Approve; `surfaceVariant` background with `DriftDanger` text and border for Reject) must be rendered directly on the card with `tactileClickable(pressedScale = 0.95f)`.
   - Clicking "Подтвердить" invokes `onApprove(tool)`. Clicking "Отклонить" invokes `onReject(tool)`.
   - If `tool.status == ToolStatus.REJECTED`, the icon shows `Icons.Default.Block` in `DriftDanger`, and the terminal output notes "Отклонено пользователем".

3. **Event Correlation & UI Propagation (Obs 1, 3, 4, 5)**:
   - To match UI actions to background coroutine suspensions, `StreamStepUpdate` must carry `toolCallId`.
   - `MessageCard` passes `onApproveTool` and `onRejectTool` down to `ToolCard`.
   - `MainActivity` routes these callbacks to `viewModel.approveToolCall(tool.id)` and `viewModel.rejectToolCall(tool.id)`.

4. **ViewModel Gate Binding (Obs 5, 6)**:
   - `DefaultToolApprovalGate` resides in `dev.borich.agydroid.daemon` and manages `ConcurrentHashMap<String, PendingToolApproval>`.
   - When `NativeAgentEngine` encounters a tool call under `ExecutionMode.ACCEPT_EDITS`, it emits `step_update` with `state = "AWAITING_APPROVAL"`, then suspends on `approvalGate.awaitApproval(tc.id, tc.name, tc.argsJson)`.
   - `ChatViewModel.handleStreamEnvelope` marks the tool as `ToolStatus.AWAITING_APPROVAL` in `_uiState`.
   - Calling `approveToolCall(toolCallId)` updates UI `ToolStatus` to `RUNNING` and executes `approvalGate.approve(toolCallId)`, resuming the engine to call `executeTool()`.
   - Calling `rejectToolCall(toolCallId)` updates UI `ToolStatus` to `REJECTED` and executes `approvalGate.reject(toolCallId)`, resuming the engine with `false` to skip execution.
   - `cancelActiveRun()` invokes `approvalGate.clear()`, preventing coroutine leaks if the user stops the turn.

5. **Session Persistence (Obs 1, 5)**:
   - Adding `executionMode: ExecutionMode = ExecutionMode.AUTO` to `AgentSession` ensures that when `setExecutionMode(mode)` is invoked, it updates the session metadata and writes to `SessionRepository`.
   - `loadSessions()` and `switchSession()` restore the session's persisted `executionMode`.

---

## 3. Caveats

1. **Engine Correlation Parameter**:
   `NativeAgentEngine` (under Explorer M2-2 scope) must emit `step_update` with `state = "AWAITING_APPROVAL"` and include `toolCallId: String` in `StreamStepUpdate`. If `toolCallId` is omitted, the ViewModel will fallback to matching by tool name and status.
2. **Double-Click Idempotency**:
   `approvalGate.approve` and `approvalGate.reject` check `!pending.deferred.isCompleted` before completing, ensuring repeated taps on Approve/Reject are safe.
3. **No Code Written**:
   Per the Explorer role constraints, this report provides architectural blueprints, exact snippets, and file paths without modifying source files.

---

## 4. Conclusion & Concrete Code Blueprints

### 4.1. `app/src/main/java/dev/borich/agydroid/model/Models.kt`

```kotlin
// 1. Expand ToolStatus (Line 12)
enum class ToolStatus {
    RUNNING,
    COMPLETED,
    ERROR,
    AWAITING_APPROVAL,
    REJECTED
}

// 2. Add executionMode to AgentSession (Line 122)
data class AgentSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New Session",
    val model: String = "gemini-3.8-flash-medium",
    val effort: EffortLevel = EffortLevel.MEDIUM,
    val workspacePath: String = "/data/local/tmp",
    val conversationId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val promptTokens: Long = 0L,
    val candidateTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val sessionTurns: Int = 0,
    val executionMode: ExecutionMode = ExecutionMode.AUTO
)

// 3. Add toolCallId to StreamStepUpdate (Line 199)
data class StreamStepUpdate(
    @SerializedName("conversation_id") val conversationId: String? = null,
    @SerializedName("step_index") val stepIndex: Int? = null,
    @SerializedName("state") val state: String? = null,        // "ACTIVE", "DONE", "AWAITING_APPROVAL", "REJECTED"
    @SerializedName("step_type") val stepType: String? = null, // "agent_response", "user_input", "tool_call", etc.
    @SerializedName("text_delta") val textDelta: String? = null,
    @SerializedName("thinking_delta") val thinkingDelta: String? = null,
    @SerializedName("tool_call_id") val toolCallId: String? = null,
    @SerializedName("tool_name") val toolName: String? = null,
    @SerializedName("tool_args") val toolArgs: String? = null,
    @SerializedName("tool_output") val toolOutput: String? = null,
    @SerializedName("tool_summary") val toolSummary: String? = null,
    @SerializedName("duration_seconds") val durationSeconds: Double? = null,
    @SerializedName("usage") val usage: StreamUsage? = null
)
```

---

### 4.2. `app/src/main/java/dev/borich/agydroid/daemon/ToolApprovalGate.kt` (New File)

```kotlin
package dev.borich.agydroid.daemon

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

data class PendingToolApproval(
    val toolCallId: String,
    val toolName: String,
    val argsJson: String,
    val deferred: CompletableDeferred<Boolean> = CompletableDeferred()
)

interface ToolApprovalGate {
    suspend fun awaitApproval(toolCallId: String, toolName: String, argsJson: String): Boolean
    fun approve(toolCallId: String)
    fun reject(toolCallId: String)
    fun getPendingCount(): Int
    fun clear()
}

class DefaultToolApprovalGate : ToolApprovalGate {
    private val pendingCalls = ConcurrentHashMap<String, PendingToolApproval>()

    override suspend fun awaitApproval(toolCallId: String, toolName: String, argsJson: String): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        val pending = PendingToolApproval(toolCallId, toolName, argsJson, deferred)
        pendingCalls[toolCallId] = pending
        return try {
            deferred.await()
        } finally {
            pendingCalls.remove(toolCallId)
        }
    }

    override fun approve(toolCallId: String) {
        val pending = pendingCalls[toolCallId]
        if (pending != null && !pending.deferred.isCompleted) {
            pending.deferred.complete(true)
        }
    }

    override fun reject(toolCallId: String) {
        val pending = pendingCalls[toolCallId]
        if (pending != null && !pending.deferred.isCompleted) {
            pending.deferred.complete(false)
        }
    }

    override fun getPendingCount(): Int = pendingCalls.size

    override fun clear() {
        pendingCalls.values.forEach { pending ->
            if (!pending.deferred.isCompleted) {
                pending.deferred.complete(false)
            }
        }
        pendingCalls.clear()
    }
}
```

---

### 4.3. `app/src/main/java/dev/borich/agydroid/ui/components/ToolCard.kt`

```kotlin
// Updated signature
@Composable
fun ToolCard(
    tool: ToolCallInfo,
    modifier: Modifier = Modifier,
    onApprove: ((ToolCallInfo) -> Unit)? = null,
    onReject: ((ToolCallInfo) -> Unit)? = null
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    var isExpanded by rememberSaveable(tool.id) {
        mutableStateOf(tool.status == ToolStatus.AWAITING_APPROVAL)
    }

    val rotationAngle by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "arrowRotation"
    )

    // Attention pulse indicator for AWAITING_APPROVAL
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "amberPulse"
    )

    val isAwaiting = tool.status == ToolStatus.AWAITING_APPROVAL
    val borderColor = when (tool.status) {
        ToolStatus.AWAITING_APPROVAL -> GeminiAmber.copy(alpha = pulseAlpha)
        ToolStatus.REJECTED -> DriftDanger.copy(alpha = 0.65f)
        ToolStatus.ERROR -> DriftDanger.copy(alpha = 0.5f)
        else -> colors.border
    }
    val borderWidth = if (isAwaiting) 1.5.dp else 1.dp

    val compactDescription = ToolFormatter.buildCompactDescription(tool)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surface)
            .border(borderWidth, borderColor, RoundedCornerShape(8.dp))
    ) {
        // Compact Header Row
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .tactileClickable(pressedScale = 0.98f) { isExpanded = !isExpanded }
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Terminal,
                contentDescription = null,
                tint = if (isAwaiting) GeminiAmber else colors.accent,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = compactDescription,
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))

            when (tool.status) {
                ToolStatus.AWAITING_APPROVAL -> {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Ожидает подтверждения",
                        tint = GeminiAmber,
                        modifier = Modifier.size(15.dp)
                    )
                }
                ToolStatus.RUNNING -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 1.8.dp,
                        color = GeminiAmber
                    )
                }
                ToolStatus.COMPLETED -> {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = stringResource(R.string.tool_done),
                        tint = Color(0xFF10B981),
                        modifier = Modifier.size(15.dp)
                    )
                }
                ToolStatus.ERROR -> {
                    Icon(
                        imageVector = Icons.Default.Error,
                        contentDescription = stringResource(R.string.tool_error),
                        tint = DriftDanger,
                        modifier = Modifier.size(15.dp)
                    )
                }
                ToolStatus.REJECTED -> {
                    Icon(
                        imageVector = Icons.Default.Block,
                        contentDescription = "Отклонено",
                        tint = DriftDanger,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(6.dp))

            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = if (isExpanded) "Свернуть" else "Развернуть",
                tint = colors.textMuted,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(rotationAngle)
            )
        }

        // Action Buttons Row (visible when AWAITING_APPROVAL)
        if (isAwaiting) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Reject Button
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.surfaceVariant)
                        .border(1.dp, DriftDanger.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                        .tactileClickable(pressedScale = 0.95f) { onReject?.invoke(tool) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = null,
                            tint = DriftDanger,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Отклонить",
                            color = DriftDanger,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Approve Button
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.accent)
                        .tactileClickable(pressedScale = 0.95f) { onApprove?.invoke(tool) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = colors.onAccent,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Подтвердить",
                            color = colors.onAccent,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // Expanded Terminal Content
        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(...) + fadeIn(...),
            exit = shrinkVertically(...) + fadeOut(...)
        ) {
            Column(...) {
                // ... formatted invocation and full args ...
                if (!tool.output.isNullOrEmpty()) {
                    // text = tool.output
                } else if (tool.status == ToolStatus.RUNNING) {
                    Text(
                        text = "Выполняется...",
                        color = colors.textMuted,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontStyle = FontStyle.Italic
                    )
                } else if (tool.status == ToolStatus.AWAITING_APPROVAL) {
                    Text(
                        text = "Ожидает подтверждения пользователем...",
                        color = GeminiAmber,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontStyle = FontStyle.Italic
                    )
                } else if (tool.status == ToolStatus.REJECTED) {
                    Text(
                        text = "Отклонено пользователем",
                        color = DriftDanger,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontStyle = FontStyle.Italic
                    )
                }
            }
        }
    }
}
```

---

### 4.4. `app/src/main/java/dev/borich/agydroid/ui/components/MessageCard.kt`

```kotlin
// Updated signature (lines 69-78)
@Composable
fun MessageCard(
    message: ChatMessage,
    onToggleThinking: () -> Unit,
    onClickBufferItem: (BufferItem) -> Unit = {},
    onOpenBufferItemExternal: (BufferItem) -> Unit = {},
    onShareBufferItem: (BufferItem) -> Unit = {},
    onEditPrompt: ((String) -> Unit)? = null,
    onRequestRewind: ((ChatMessage) -> Unit)? = null,
    onApproveTool: ((ToolCallInfo) -> Unit)? = null,
    onRejectTool: ((ToolCallInfo) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    // ...
    // Lines 283-288: Forward callbacks to ToolCard
    toolCalls.forEach { tool ->
        ToolCard(
            tool = tool,
            onApprove = onApproveTool,
            onReject = onRejectTool,
            modifier = Modifier.padding(bottom = 6.dp)
        )
    }
}
```

---

### 4.5. `app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt`

```kotlin
// Lines 820-849: Connect callbacks to ViewModel
MessageCard(
    message = message,
    onToggleThinking = { viewModel.toggleThinkingCollapse(message.id) },
    onClickBufferItem = { item -> viewModel.setPreviewBufferItem(item) },
    onOpenBufferItemExternal = { item -> ... },
    onShareBufferItem = { item -> ... },
    onRequestRewind = { targetMsg -> rewindTargetMessage = targetMsg },
    onEditPrompt = { text -> promptInputText = text },
    onApproveTool = { tool -> viewModel.approveToolCall(tool.id) },
    onRejectTool = { tool -> viewModel.rejectToolCall(tool.id) },
    modifier = if (isHighlighted) ...
)
```

---

### 4.6. `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`

```kotlin
// 1. Instantiate gate
val approvalGate: ToolApprovalGate = DefaultToolApprovalGate()

// 2. Gate approval methods
fun approveToolCall(toolCallId: String) {
    _uiState.update { state ->
        val updatedMessages = state.messages.map { msg ->
            val updatedTools = msg.toolCalls.map { tc ->
                if (tc.id == toolCallId) tc.copy(status = ToolStatus.RUNNING) else tc
            }
            msg.copy(toolCalls = updatedTools)
        }
        state.copy(messages = updatedMessages)
    }
    approvalGate.approve(toolCallId)
}

fun rejectToolCall(toolCallId: String) {
    _uiState.update { state ->
        val updatedMessages = state.messages.map { msg ->
            val updatedTools = msg.toolCalls.map { tc ->
                if (tc.id == toolCallId) tc.copy(
                    status = ToolStatus.REJECTED,
                    output = "Отклонено пользователем"
                ) else tc
            }
            msg.copy(toolCalls = updatedTools)
        }
        state.copy(messages = updatedMessages)
    }
    approvalGate.reject(toolCallId)
}

// 3. Persistent setExecutionMode
fun setExecutionMode(mode: ExecutionMode) {
    val currentId = _uiState.value.currentSessionId
    val updatedSessions = _uiState.value.sessions.map { s ->
        if (s.id == currentId) s.copy(executionMode = mode, updatedAt = System.currentTimeMillis()) else s
    }
    _uiState.update {
        it.copy(
            executionMode = mode,
            sessions = updatedSessions,
            accountBanner = "Режим агента: ${mode.label} (${mode.badgeText})"
        )
    }
    if (currentId != null) {
        viewModelScope.launch {
            val sessionToSave = updatedSessions.find { it.id == currentId }
            if (sessionToSave != null) {
                sessionRepository.updateSessionMetadata(sessionToSave)
            }
        }
    }
}

// 4. Session restoration in loadSessions() & switchSession()
// In loadSessions():
executionMode = activeSession.executionMode

// In switchSession(sessionId):
executionMode = session.executionMode

// 5. In handleStreamEnvelope:
if (stepType == "tool_call" && !step.toolName.isNullOrEmpty()) {
    val existingIndex = newTools.indexOfFirst {
        (step.toolCallId != null && it.id == step.toolCallId) ||
        (it.name == step.toolName && (it.status == ToolStatus.RUNNING || it.status == ToolStatus.AWAITING_APPROVAL))
    }
    val toolStatus = when (step.state) {
        "AWAITING_APPROVAL" -> ToolStatus.AWAITING_APPROVAL
        "DONE" -> ToolStatus.COMPLETED
        "REJECTED" -> ToolStatus.REJECTED
        else -> ToolStatus.RUNNING
    }
    if (existingIndex >= 0) {
        val existing = newTools[existingIndex]
        newTools[existingIndex] = existing.copy(
            output = (existing.output ?: "") + (step.toolOutput ?: ""),
            status = toolStatus,
            toolSummary = step.toolSummary ?: existing.toolSummary
        )
    } else {
        newTools.add(
            ToolCallInfo(
                id = step.toolCallId ?: UUID.randomUUID().toString(),
                name = step.toolName,
                arguments = step.toolArgs ?: "",
                output = step.toolOutput,
                status = toolStatus,
                toolSummary = step.toolSummary
            )
        )
    }
}

// 6. In cancelActiveRun():
approvalGate.clear()
```

---

## 5. Verification Method

1. **Unit & Integration Verification**:
   Run the full Tier 1 Execution Mode suite:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.ExecutionModeFeatureTest"
   ```
2. **Boundary & Corner Cases Verification**:
   Verify double-resolution idempotency and concurrent gate handling:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier2.BoundaryAndCornerCasesTest.testToolApprovalGateDoubleResolutionIsIdempotent"
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier2.BoundaryAndCornerCasesTest.testToolApprovalGateConcurrentCallsHandledIndependently"
   ```
3. **Compilation Check**:
   Ensure zero errors across the entire codebase:
   ```bash
   ./gradlew assembleDebug
   ```
4. **Invalidation Conditions**:
   - `ToolStatus` lacks `AWAITING_APPROVAL` or `REJECTED`, causing compile errors in `ToolCard`.
   - `ToolCard` does not pulse with `GeminiAmber` when awaiting approval.
   - `approveToolCall` or `rejectToolCall` fails to complete the corresponding `CompletableDeferred`.
   - `setExecutionMode` fails to persist across session switches.
