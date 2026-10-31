# Dispatch: Milestone 2 Worker (Agent Execution Modes & Tool Approval System)

## Objective
Implement Milestone 2 (F4, F5, F6, F7, F8) for agydroid based on Explorer M2-1, M2-2, and M2-3 handoff reports:
1. `Models.kt`: Add `AWAITING_APPROVAL` and `REJECTED` to `enum class ToolStatus`.
2. `ToolApprovalGate.kt`: Create production interface `dev.borich.agydroid.daemon.ToolApprovalGate` with:
   - `suspend fun awaitApproval(toolCallId: String, toolName: String, argsJson: String): Boolean`
   - `fun approve(toolCallId: String)`
   - `fun reject(toolCallId: String)`
3. `NativeAgentEngine.kt`:
   - Accept `executionMode: ExecutionMode = ExecutionMode.AUTO` and `approvalGate: ToolApprovalGate? = null` in `streamPrompt()`.
   - In `buildSystemPrompt()`: when mode is `PLAN`, append `<execution_mode name="PLAN">` directive instructing the model that write tools and file modifications are disabled, and to output architectural roadmap only.
   - In `executeTool()`: when mode is `PLAN`, intercept and block `write_file` and destructive shell commands (`rm`, `sed -i`, `echo >`, `mv`, etc.), returning:
     `"Execution blocked: PLAN mode is active. File modifications and destructive actions are disabled. Output architectural plan only."`
   - In ReAct tool loop (`while (turnCount < MAX_TOOL_TURNS)`): when mode is `ACCEPT_EDITS`, pause execution and call `approvalGate.awaitApproval(tc.id, tc.name, tc.argsJson)` before calling `executeTool()`. If approved, execute tool; if rejected, return `"Tool execution was rejected by user."` and mark status as `REJECTED`.
4. `AgyProcessManager.kt`:
   - Pass `executionMode` and `approvalGate` through to `agentEngine.streamPrompt()`.
5. `ChatViewModel.kt`:
   - Provide production `ToolApprovalGate` implementation using `ConcurrentHashMap<String, CompletableDeferred<Boolean>>`.
   - Implement `approveToolCall(toolCallId: String)` and `rejectToolCall(toolCallId: String)`.
   - In `sendMessage()`, pass current session's `executionMode` and `approvalGate` to `processManager.streamPrompt()`.
6. `ToolCard.kt`:
   - When `tool.status == ToolStatus.AWAITING_APPROVAL`, render an attention state (GeminiAmber outline / pulse) with tactile action buttons: "Approve" (Accent background, onAccent text) and "Reject" (Danger text / surfaceVariant bg).
   - Wire `onApprove: (ToolCallInfo) -> Unit` and `onReject: (ToolCallInfo) -> Unit` callbacks through `MessageCard.kt` to `MainActivity.kt`.
7. `MainActivity.kt`:
   - TopAppBar: Add compact active mode pill badge (`AUTO`, `PLAN`, `EDIT`) next to `agydroid` title with tactile click opening the Model/Mode selection sheet.
   - Model Selection Bottom Sheet: Add Drift Shell RS 3-segment spring sliding pill mode picker (Auto, Plan, Accept Edits) following lines 963-1044 reference spring pattern.
   - Wire tool card approve/reject callbacks to `viewModel.approveToolCall(id)` and `viewModel.rejectToolCall(id)`.

## Mandatory Reading
- ORIGINAL_REQUEST.md: /home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md
- PROJECT.md: /home/ametist1337/projects/agydroid/PROJECT.md
- Explorer M2-1 handoff: /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m2_1/handoff.md
- Explorer M2-2 handoff: /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m2_2/handoff.md
- Explorer M2-3 handoff: /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m2_3/handoff.md
- Test contract reference: `app/src/test/java/dev/borich/agydroid/contract/ExecutionModeContracts.kt` and `ExecutionModeFeatureTest.kt`

## Write Ownership (Exclusively Owned Files)
- `app/src/main/java/dev/borich/agydroid/model/Models.kt`
- `app/src/main/java/dev/borich/agydroid/daemon/ToolApprovalGate.kt`
- `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt`
- `app/src/main/java/dev/borich/agydroid/daemon/AgyProcessManager.kt`
- `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`
- `app/src/main/java/dev/borich/agydroid/ui/components/ToolCard.kt`
- `app/src/main/java/dev/borich/agydroid/ui/components/MessageCard.kt`
- `app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt`
- `app/src/main/res/values/strings.xml`

## Verification Requirements
- Worker MUST run `./gradlew assembleDebug` and verify exit code 0.
- Worker MUST run `./gradlew testDebugUnitTest` and verify all tests pass.
- Worker MUST document commands and results in `handoff.md`.

## Mandatory Integrity Warning
DO NOT CHEAT. All implementations must be genuine. DO NOT hardcode test results, create dummy/facade implementations, or circumvent the intended task. A teamwork_preview_auditor will independently verify your work. Integrity violations WILL be detected and your work WILL be rejected.
