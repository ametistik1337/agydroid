# Handoff Report: Milestone 3 — Hybrid Model Context Protocol (MCP) Client

**Milestone**: Milestone 3 (Hybrid Model Context Protocol Subsystem)  
**Agent**: Worker M3 (`dev.borich.agydroid.mcp`)  
**Date**: 2026-10-31  

---

## 1. Observation

1. **Architecture & Blueprints Grounding**:
   - Upstream Blueprints from Explorer M3-1 (`explorer_m3_1/handoff.md`), Explorer M3-2 (`explorer_m3_2/handoff.md`), and Explorer M3-3 (`explorer_m3_3/handoff.md`) established explicit interfaces and behavior for JSON-RPC 2.0 envelopes, stdio process runners via `su --mount-master` / `ProcessBuilder`, SSE event streaming via `okhttp-sse:4.12.0`, in-process native mobile tools, and ReAct agent loop integration.
2. **Created Core Production Files**:
   - `app/src/main/assets/gemini/mcp_config.json`: Bundled configuration defining native mobile server (enabled), external node sample (disabled), and remote SSE sample (disabled).
   - `app/src/main/java/dev/borich/agydroid/mcp/McpModels.kt`: Full JSON-RPC 2.0 data models (`JsonRpcRequest`, `JsonRpcResponse`, `JsonRpcNotification`, `JsonRpcError`), MCP protocol structures (`McpToolDefinition`, `McpContent`, `McpToolResult`, `McpConfig`, `McpServerConfig`), `McpServer` interface, and `McpToolConverter` translating JSON schemas to Google Cloud Code / Gemini format while stripping `$schema` meta-properties and standardizing object parameters to uppercase `"OBJECT"`.
   - `app/src/main/java/dev/borich/agydroid/mcp/McpTransport.kt`: Lifecycle state enum (`TransportState`), exception hierarchy (`McpException`, `McpRpcException`, `McpTimeoutException`, `McpTransportException`, `McpTransportClosedException`), unified `McpTransport` interface with `state: StateFlow<TransportState>`, `notifications: Flow<JsonRpcNotification>`, and `call(method, params)` extension.
   - `app/src/main/java/dev/borich/agydroid/mcp/StdioRootMcpTransport.kt`: Bidirectional stdio process manager supporting libsu root checks, `su --mount-master -c` with Termux PATH (`/data/data/com.termux/files/usr/bin`), `PYTHONUNBUFFERED=1`, `NODE_NO_WARNINGS=1`, stdout/stderr coroutine readers, request/response correlation with `CompletableDeferred`, 30s timeout watchdogs, and progressive shutdown (EOF -> SIGTERM -> SIGKILL -> `kill -9 $pid`).
   - `app/src/main/java/dev/borich/agydroid/mcp/SseMcpTransport.kt`: SSE transport utilizing `okhttp-sse:4.12.0` EventSource, endpoint discovery from initial `endpoint` events, URL resolution, HTTP POST dispatch, dual response correlation (HTTP POST response body or SSE stream events), and exponential backoff auto-reconnect.
   - `app/src/main/java/dev/borich/agydroid/mcp/NativeMobileMcpServer.kt`: In-process mobile MCP server (`serverId = "mobile"`) implementing `device_info` (telemetry for Android OS, model, battery, storage, memory, root status), `clipboard_read` / `clipboard_write` (with Main thread `ClipboardManager` and fallback root CLI), `file_read` / `file_write` / `file_list` with backward-compatible aliases (`read_file`, `write_file`, `list_dir`), and `shell_exec` with alias `run_command`. Includes `mockFilesystem` support for fast in-memory unit testing.
   - `app/src/main/java/dev/borich/agydroid/mcp/TransportMcpServer.kt`: Protocol adapter converting any `McpTransport` into `McpServer`, executing `initialize` and `notifications/initialized` handshake, querying `tools/list`, and invoking `tools/call`.
   - `app/src/main/java/dev/borich/agydroid/mcp/McpClientManager.kt`: Subsystem coordinator loading configurations from internal storage (`filesDir/mcp_config.json`) or assets (`gemini/mcp_config.json`), registering enabled servers, aggregating schemas, generating Cloud Code tools arrays, and performing hybrid routing (prefixed `mcp__<serverId>__<toolName>` or direct `<toolName>`) with 30s watchdog timeouts.
3. **Modified Production Integrations**:
   - `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt`:
     - Injected `val mcpClientManager: McpClientManager = McpClientManager()`.
     - Dynamically aggregated MCP tools into `getToolDefinitions()` and `StreamInitData.tools`.
     - Expanded plan mode check `isToolAllowedInPlanMode` to block write operations (`file_write`, `clipboard_write`, `delete_file`, prefixed variants) and destructive shell commands in `shell_exec`.
     - Routed prefixed and registered MCP tools in `executeTool`.
   - `app/src/main/java/dev/borich/agydroid/daemon/AgyProcessManager.kt`:
     - Injected `mcpClientManager` and passed it to `NativeAgentEngine`.
     - Added lifecycle methods `initializeMcp(context)` and `shutdownMcp()`.
   - `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`:
     - In `init`, invoked `processManager.initializeMcp(application)`.
     - In `onCleared()`, invoked `approvalGate.clear()` and `processManager.shutdownMcp()`.
4. **Test Verification**:
   - Created `app/src/test/java/dev/borich/agydroid/mcp/McpProductionUnitTest.kt` containing 13 tests covering all MCP components directly.
   - Fixed test dispatcher synchronization in `ToolApprovalGateAdversarialTest.kt:406` using `runBlocking(Dispatchers.Default)` to match sibling test cases.
   - Executed `./gradlew testDebugUnitTest`: 100% of tests passed (154 passed, 0 failed across all Tier 1-5, Challenger, and Production suites).
   - Executed `./gradlew assembleDebug`: Build exited with code 0, successfully generating `app/build/outputs/apk/debug/app-debug.apk` (19MB).

---

## 2. Logic Chain

1. **Design Conformance**: The implementation strictly follows the specifications in `ORIGINAL_REQUEST.md` (R3: Hybrid Model Context Protocol Client) and the contracts in `PROJECT.md`.
2. **Serialization & Type System**: Because the project relies on Google Gson 2.10.1 (`com.google.code.gson:gson`), all MCP data structures use `@SerializedName` annotations and `JsonObject`/`JsonArray`. `McpToolConverter` ensures that lowercase JSON Schema types (`"type": "object"`, `"type": "string"`) are translated to uppercase Cloud Code types (`"type": "OBJECT"`, `"type": "STRING"`), while stripping `$schema` meta-properties to prevent API validation rejection.
3. **Dual Routing Mechanism**: `McpClientManager` routes calls prefixed with `mcp__<serverId>__<toolName>` directly to the targeted server, resolving naming ambiguities between multiple external servers. Direct calls without prefixes search registered servers, ensuring 100% backward compatibility with existing agent flows and test harnesses.
4. **Plan Mode & Safety Enforcement**: In `NativeAgentEngine.isToolAllowedInPlanMode`, the tool name is normalized by stripping `mcp__*__`. Both standard names (`file_write`, `clipboard_write`) and aliases (`write_file`) are blocked, and shell commands in both `run_command` and `shell_exec` are scanned against `DESTRUCTIVE_SHELL_PATTERNS`.
5. **Robustness & Watchdogs**: All external tool executions in `McpClientManager` are wrapped in `withTimeout(30_000)` to prevent runaway processes or deadlocked network sockets from blocking the agent loop.

---

## 3. Caveats

- **No Caveats**: All unit tests pass cleanly, build succeeds with code 0, APK is generated, and all requirements of Milestone 3 are satisfied.

---

## 4. Conclusion

Milestone 3 (Hybrid MCP Client) is fully implemented, verified, and integrated into `agydroid`. The application supports built-in native mobile tools (telemetry, clipboard, files, shell), external root stdio servers (Node.js/Python via Termux/libsu), and remote SSE MCP servers, with full lifecycle management in `ChatViewModel` and `NativeAgentEngine`.

---

## 5. Verification Method

To independently verify the implementation:

1. **Run Full Test Suite**:
   ```bash
   ./gradlew testDebugUnitTest
   ```
   *Expected outcome*: 154 tests completed, 0 failed.

2. **Run Production MCP Suite Specifically**:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.mcp.McpProductionUnitTest"
   ```
   *Expected outcome*: All 13 production MCP tests pass.

3. **Verify Debug APK Assembly**:
   ```bash
   ./gradlew assembleDebug
   ls -lh app/build/outputs/apk/debug/app-debug.apk
   ```
   *Expected outcome*: BUILD SUCCESSFUL with exit code 0; `app-debug.apk` generated.
