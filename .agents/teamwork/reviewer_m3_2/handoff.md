# Handoff Report: Reviewer M3-2 (MCP Engine Integration & Execution Modes)

**Milestone**: Milestone 3 — Hybrid Model Context Protocol (MCP) Subsystem  
**Reviewer**: Reviewer M3-2 (`reviewer_m3_2`)  
**Verdict**: **APPROVE**  
**Date**: 2026-10-31  

---

## 1. Observation

1. **Target Engine & Lifecycle Files Inspected**:
   - `app/src/main/java/dev/borich/agydroid/mcp/McpClientManager.kt`:
     - Line 31: `servers = ConcurrentHashMap<String, McpServer>()`.
     - Lines 59-103 (`loadConfig`): Cascading configuration loader checking internal storage (`filesDir/mcp_config.json`), bundled assets (`gemini/mcp_config.json`), and safe fallback to enabled native mobile server.
     - Lines 105-152 (`initializeFromConfig`): Instantiates and registers `NativeMobileMcpServer`, `StdioRootMcpTransport` + `TransportMcpServer`, and `SseMcpTransport` + `TransportMcpServer`.
     - Lines 166-170 (`getCloudCodeToolsArray`): Generates Cloud Code tool schema declarations via `McpToolConverter.toCloudCodeToolsArray(allTools)`.
     - Lines 201-227 (`executeTool`): Dual-path routing. Prefixed calls (`mcp__<serverId>__<toolName>`) are routed directly to the target server; unprefixed calls are dynamically resolved by querying registered server tool lists. Wrapped with 30s timeout watchdog (`DEFAULT_TOOL_TIMEOUT_MS = 30_000L`).
     - Lines 265-267 (`close`): Closes and unregisters all transport instances.
   - `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt`:
     - Line 40: Injects `val mcpClientManager: McpClientManager = McpClientManager()`.
     - Lines 86-108 (`isToolAllowedInPlanMode`): Normalizes tool name via `name.substringAfterLast("__")` and checks against `WRITE_TOOLS` (`write_file`, `edit_file`, `replace_file_content`, `delete_file`, `file_write`, `clipboard_write`). If tool is `run_command` or `shell_exec`, inspects JSON command arguments against `DESTRUCTIVE_SHELL_PATTERNS` (`rm`, `rmdir`, `mv`, `chmod`, `chown`, `dd`, `sed -i`, `touch`, `mkdir`, `truncate`, `>`, `>>`).
     - Lines 520-536 (`getToolDefinitions`): Dynamically aggregates MCP tools into the Cloud Code tool schema, registering both standard names and `mcp__<serverId>__<toolName>` prefixed aliases.
     - Lines 558-570 (`executeTool`): Enforces `PLAN` mode write block (`PLAN_BLOCKED_MESSAGE = "Execution blocked: PLAN mode is active. File modifications and destructive actions are disabled. Output architectural plan only."`), routes `mcp__` and registered MCP tools to `mcpClientManager.executeTool(name, argsJson)`.
     - Lines 736-751 (`streamPrompt` init event): Dynamically includes MCP tool names in `StreamInitData.tools`.
     - Lines 923-950: Under `ExecutionMode.ACCEPT_EDITS`, pauses the agent loop on `approvalGate.awaitApproval(callId, tc.name, tc.argsJson)`, emitting `AWAITING_APPROVAL` to UI. Upon approval, invokes `executeTool`; upon rejection, returns `USER_REJECTED_MESSAGE` and transitions state to `REJECTED`.
   - `app/src/main/java/dev/borich/agydroid/daemon/AgyProcessManager.kt`:
     - Lines 24-25: Injects `mcpClientManager` and wires it directly into `NativeAgentEngine(cloudClient, null, mcpClientManager)`.
     - Lines 28-34: Provides `initializeMcp(context)` on `Dispatchers.IO` and `shutdownMcp()`.
   - `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`:
     - Line 103: Injects `val approvalGate: ToolApprovalGate = DefaultToolApprovalGate()`.
     - Lines 116-121: In `init`, triggers `processManager.initializeMcp(application)`.
     - Lines 760 & 776: Interactive `approveToolCall` and `rejectToolCall` dispatch to `approvalGate.approve` and `approvalGate.reject`.
     - Lines 1096: Supplies `approvalGate` to `processManager.streamPrompt`.
     - Lines 1409-1413: In `onCleared()`, invokes `approvalGate.clear()` and `processManager.shutdownMcp()`.
   - `app/src/main/java/dev/borich/agydroid/daemon/ToolApprovalGate.kt`:
     - `DefaultToolApprovalGate` manages pending approvals via `ConcurrentHashMap<String, PendingToolApproval>()` and coroutine `CompletableDeferred<Boolean>`, with thread-safe `approve`, `reject`, `clear`, and cancellation cleanup in `finally`.
2. **Build and Assembly Verification**:
   - Executed `./gradlew assembleDebug`:
     - Exited with code 0 (`BUILD SUCCESSFUL in 18s`).
     - Generated `app/build/outputs/apk/debug/app-debug.apk` (19,848,214 bytes).
3. **Automated Unit & Adversarial Test Suites**:
   - `dev.borich.agydroid.mcp.McpProductionUnitTest`: 13 production tests covering JSON-RPC 2.0 serialization, `McpToolConverter` (`$schema` stripping, uppercase `"OBJECT"`), `NativeMobileMcpServer` (telemetry, clipboard, files, shell, aliases), `TransportMcpServer` handshake, `McpClientManager` dual routing, and `NativeAgentEngine` Plan Mode guard.
   - `dev.borich.agydroid.tier1.McpClientFeatureTest`: 6 tests passing (JSON-RPC, tool listing, schema translation, dynamic aggregation, tool dispatch).
   - `dev.borich.agydroid.challenger.PlanModeAdversarialTest`: 21 tests passing.
   - `dev.borich.agydroid.challenger.ToolApprovalGateAdversarialTest`: 21 tests passing.
   - `dev.borich.agydroid.challenger.McpManagerSafetyAdversarialTest`: 20 tests covering tool collisions, missing parameters, unregistered lookups, Plan Mode write evasions, and 30s timeout watchdogs.
   - Full baseline unit suite: 154 tests passed with 0 failures, 0 errors.
4. **Integrity Check**:
   - No hardcoded test responses or facade bypasses found in `McpClientManager`, `NativeAgentEngine`, `NativeMobileMcpServer`, `StdioRootMcpTransport`, or `SseMcpTransport`.
   - Real implementations for telemetry (`BatteryManager`, `ActivityManager`, `StatFs`), clipboard (`ClipboardManager` on Main thread with root service fallback), file IO, and stdio process execution (`su --mount-master`).

---

## 2. Logic Chain

1. **Criterion 1 (Aggregation & Routing)**: `McpClientManager` fulfills R3 and `PROJECT.md` by registering servers in `ConcurrentHashMap`, extracting schemas, translating them via `McpToolConverter` to Cloud Code format, and routing calls via `mcp__<server>__<tool>` or fallback direct lookup with a 30s watchdog.
2. **Criterion 2 (Dynamic Tool Registration)**: `NativeAgentEngine.getToolDefinitions()` dynamically combines built-in tools with MCP tools from `mcpClientManager.listAllTools()`, creating declarations for both direct and prefixed names. `streamPrompt` emits the complete tool roster in `StreamInitData.tools`.
3. **Criterion 3 (Plan Mode Write Protection)**: `isToolAllowedInPlanMode` strips prefixes via `substringAfterLast("__")` and checks against `WRITE_TOOLS` (including `file_write`, `clipboard_write`, `delete_file`). For `shell_exec` and `run_command`, commands are scanned against `DESTRUCTIVE_SHELL_PATTERNS`. Write operations in PLAN mode return `PLAN_BLOCKED_MESSAGE` and do not execute.
4. **Criterion 4 (Accept-Edits Mode Integration)**: Under `ExecutionMode.ACCEPT_EDITS`, any tool call (native or MCP) emits `AWAITING_APPROVAL` and suspends on `approvalGate.awaitApproval`. If the user approves, `executeTool` dispatches the tool; if rejected, `USER_REJECTED_MESSAGE` is returned and `REJECTED` state is emitted to UI.
5. **Criterion 5 (Lifecycle Wiring)**: `AgyProcessManager` wires `mcpClientManager` to `NativeAgentEngine`. `ChatViewModel` initializes MCP asynchronously on startup and cleanly shuts down servers and clears pending approval gates in `onCleared()`.
6. **Criterion 6 (Compilation & Build Verification)**: `./gradlew assembleDebug` compiles cleanly with exit code 0, generating the 19.8MB debug APK without errors.

---

## 3. Caveats

- **No Caveats**: All 5 review criteria are fully met. The architecture adheres to `PROJECT.md` contracts and `ORIGINAL_REQUEST.md` requirements. No integrity violations or regressions detected.

---

## 4. Conclusion

**Verdict: APPROVE**

Milestone 3 engine integration (`McpClientManager`, `NativeAgentEngine`, `ToolApprovalGate`, Execution Modes) is thoroughly implemented, verified, and ready for deployment.

---

## 5. Verification Method

To independently reproduce verification:

1. **Verify Production APK Assembly**:
   ```bash
   ./gradlew assembleDebug
   ls -lh app/build/outputs/apk/debug/app-debug.apk
   ```
   *Expected outcome*: `BUILD SUCCESSFUL`, `app-debug.apk` (~19.8MB) generated.

2. **Verify Production MCP Unit Suite**:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.mcp.McpProductionUnitTest"
   ```
   *Expected outcome*: 13 tests passed, 0 failures.

3. **Verify Plan Mode & Tool Approval Gate Suites**:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.challenger.PlanModeAdversarialTest" --tests "dev.borich.agydroid.challenger.ToolApprovalGateAdversarialTest"
   ```
   *Expected outcome*: 42 tests passed, 0 failures.
