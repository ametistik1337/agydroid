# Project: agydroid Google Antigravity Subsystems Port

## Architecture
agydroid is a native Android AI agent running Google Antigravity subsystems natively on Android using Jetpack Compose, Drift Shell RS design language, and direct Google Cloud Code SSE API (`v1internal:streamGenerateContent`).

### Subsystem Boundaries & Data Flow
1. **Presentation & UI (`dev.borich.agydroid.ui`)**:
   - `MainActivity.kt`: TopAppBar with active mode pill badge, Model & Mode Selection bottom sheet, ChatScaffold.
   - `PromptInputBar.kt`: Drift Shell RS text input with floating slash commands autocomplete popup (`/usage`, `/compact`, `/clear`, `/plan`, `/goal`).
   - `UsageModalDialog.kt`: Monospace telemetry mini-window displaying active Google account, token counts, 1M context bar, session turns, and API quotas.
   - `ToolCard.kt`: Tool rendering with `AWAITING_APPROVAL` interactive Approve/Reject buttons for `ACCEPT_EDITS` mode.
2. **Agent Engine & Execution Modes (`dev.borich.agydroid.daemon`)**:
   - `NativeAgentEngine.kt`: ReAct agentic execution loop (`while (turnCount < MAX_TOOL_TURNS)`), tool execution, system prompt generation.
   - `ToolApprovalGate.kt`: Asynchronous gate pausing agent loop via coroutine `CompletableDeferred` during `ACCEPT_EDITS` mode until user confirms.
   - `ExecutionMode.kt`: `AUTO` (autonomous), `PLAN` (read-only roadmap, file write blocked), `ACCEPT_EDITS` (interactive confirmation).
3. **Hybrid Model Context Protocol (`dev.borich.agydroid.mcp`)**:
   - `McpModels.kt`: JSON-RPC 2.0 protocol structures, tool schemas, and server configurations.
   - `NativeMobileMcpServer.kt`: Built-in Kotlin tools (filesystem operations, device shell, buffer manager, image generation).
   - `StdioRootMcpTransport.kt`: Process runner for Node.js / Python servers using libsu root shell.
   - `SseMcpTransport.kt`: Network MCP client over HTTP/SSE via `okhttp-sse`.
   - `McpClientManager.kt`: Registry translating MCP tool schemas into Cloud Code API parameters and dispatching `tools/call`.
4. **Context Window Compaction Engine (`dev.borich.agydroid.daemon`)**:
   - `CompactionEngine.kt`: Token threshold evaluator calibrated for 1,048,576 tokens (~750k-800k threshold). Fast-model summarizer compressing historical turns into structured `<summary>` block while keeping 4-6 recent turns intact.
   - `AgyCloudCodeClient.kt`: Continuous parsing and accumulation of `usageMetadata` (`promptTokenCount`, `candidatesTokenCount`, `totalTokenCount`).
   - `SessionRepository.kt`: Session persistence storing token metrics and compacted message histories.

---

## Feature Inventory
| # | Feature | Description | Milestone | Source |
|---|---------|-------------|-----------|--------|
| F1 | Floating Slash Commands Autocomplete | Floating popup above `PromptInputBar` triggered by `/` with Drift Shell RS styling | M1 | ORIGINAL_REQUEST §R1 |
| F2 | Slash Command Execution & Hints | Instant tap execution for `/usage`, `/compact`, `/clear`, `/plan`; syntax hint for `/goal <objective>` | M1 | ORIGINAL_REQUEST §R1 |
| F3 | `/usage` Telemetry Modal | Mini-window modal with account email, token metrics (`prompt`, `candidate`, `total`), 1M context meter, turns, and quotas | M1 | ORIGINAL_REQUEST §R1 |
| F4 | ExecutionMode Data Models | `ExecutionMode` (`AUTO`, `PLAN`, `ACCEPT_EDITS`) and `ToolStatus` (`AWAITING_APPROVAL`, `REJECTED`) in `Models.kt` | M2 | ORIGINAL_REQUEST §R2 |
| F5 | 3-Segment Mode Picker | Drift Shell RS sliding pill segmented selector in Model Selection bottom sheet | M2 | ORIGINAL_REQUEST §R2 |
| F6 | TopAppBar Active Mode Badge | Compact pill badge (`AUTO`, `PLAN`, `EDIT`) in TopAppBar next to title | M2 | ORIGINAL_REQUEST §R2 |
| F7 | Plan Mode Enforcement | System prompt directive and tool execution guard blocking file writes and destructive commands | M2 | ORIGINAL_REQUEST §R2 |
| F8 | Accept-Edits Approval UI & Gate | `ToolApprovalGate` coroutine suspension and `ToolCard` interactive Approve/Reject buttons | M2 | ORIGINAL_REQUEST §R2 |
| F9 | MCP Protocol & Config | JSON-RPC 2.0 models, `mcp_config.json` schema, and Cloud Code tool converter | M3 | ORIGINAL_REQUEST §R3 |
| F10 | Native Kotlin Mobile MCP Server | Built-in tools for files, shell, buffer, and media operations | M3 | ORIGINAL_REQUEST §R3 |
| F11 | Stdio Root MCP Process Runner | Spawning Node.js/Python servers via libsu root shell with stdin/stdout streaming | M3 | ORIGINAL_REQUEST §R3 |
| F12 | SSE MCP Transport | Network SSE MCP transport via `okhttp-sse` | M3 | ORIGINAL_REQUEST §R3 |
| F13 | Dynamic Tool Registration & Dispatch | Aggregating MCP tools into API `tools` array and routing JSON-RPC tool calls | M3 | ORIGINAL_REQUEST §R3 |
| F14 | Continuous Token Accounting | Accurate extraction of `totalTokenCount` and intermediate tool turn accumulation | M4 | ORIGINAL_REQUEST §R4 |
| F15 | 1M Context Compaction Engine | Automated background compaction at ~750k-800k tokens via fast model into `<summary>` | M4 | ORIGINAL_REQUEST §R4 |
| F16 | Manual /compact & /clear | Manual compaction trigger and session message clearing with metadata preservation | M4 | ORIGINAL_REQUEST §R4 |
| F17 | E2E & Unit Test Suites | Full test suite across Tiers 1-4 with `./gradlew assembleDebug` and `./gradlew testDebugUnitTest` | Final Milestone | ORIGINAL_REQUEST Acceptance Criteria |
| F18 | Pixel 9a Smoke Verification | Live APK installation and execution verification on Pixel 9a (192.168.0.136:5555) | Final Milestone | ORIGINAL_REQUEST Acceptance Criteria |

---

## Milestones
| # | Name | Scope | Dependencies | Status |
|---|------|-------|-------------|--------|
| E2E | E2E Testing Track | Requirement-driven test suite (Tiers 1-4), test runner, and `TEST_READY.md` | none | DONE |
| M1 | Slash Commands & /usage Modal | F1, F2, F3 | none | DONE |
| M2 | Execution Modes & Tool Approval | F4, F5, F6, F7, F8 | none | DONE |
| M3 | Hybrid MCP Client | F9, F10, F11, F12, F13 | none | DONE |
| M4 | Context Window Compaction Engine | F14, F15, F16 | M1 (slash command tie-in) | DONE |
| Final | E2E Pass & Device Verification | F17, F18 (Tiers 1-4 100% pass, Tier 5 adversarial, Pixel 9a deploy) | M1, M2, M3, M4, E2E | DONE |

---

## Interface Contracts

### 1. Slash Commands ↔ Prompt Input & ViewModel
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

### 2. Execution Modes ↔ Agent Engine & UI
```kotlin
enum class ExecutionMode(val id: String, val badgeText: String, val label: String) {
    AUTO("auto", "AUTO", "Авто"),
    PLAN("plan", "PLAN", "План"),
    ACCEPT_EDITS("accept-edits", "EDIT", "Подтверждение")
}

interface ToolApprovalGate {
    suspend fun awaitApproval(toolCallId: String, toolName: String, argsJson: String): Boolean
    fun approve(toolCallId: String)
    fun reject(toolCallId: String)
}
```

### 3. MCP Subsystem ↔ NativeAgentEngine
```kotlin
interface McpTransport {
    suspend fun start()
    suspend fun sendRequest(method: String, params: JsonElement?): JsonElement
    fun close()
}

interface McpServer {
    val serverId: String
    suspend fun listTools(): List<McpToolDefinition>
    suspend fun callTool(name: String, arguments: JsonObject): McpToolResult
}
```

### 4. Compaction Engine ↔ Agent Engine & SessionRepository
```kotlin
data class TokenAccounting(
    val promptTokens: Long,
    val candidateTokens: Long,
    val totalTokens: Long,
    val maxTokens: Long = 1_048_576L
)

interface CompactionEngine {
    val thresholdTokens: Long get() = 750_000L
    suspend fun maybeCompact(conversationId: String, currentTokens: Long, history: List<ChatMessage>): CompactionResult
    suspend fun forceCompact(conversationId: String, history: List<ChatMessage>): CompactionResult
}
```

---

## Code Layout
- `app/src/main/java/dev/borich/agydroid/model/`: Data models (`Models.kt`, `ExecutionMode.kt`, `SlashCommands.kt`).
- `app/src/main/java/dev/borich/agydroid/ui/components/`: UI components (`PromptInputBar.kt`, `ToolCard.kt`, `UsageModalDialog.kt`, `SlashCommandAutocomplete.kt`).
- `app/src/main/java/dev/borich/agydroid/ui/`: Activities and theme (`MainActivity.kt`, `theme/Theme.kt`).
- `app/src/main/java/dev/borich/agydroid/daemon/`: Agent engine & telemetry (`NativeAgentEngine.kt`, `AgyCloudCodeClient.kt`, `CompactionEngine.kt`, `ToolApprovalGate.kt`, `SessionRepository.kt`).
- `app/src/main/java/dev/borich/agydroid/mcp/`: MCP client (`McpModels.kt`, `McpTransport.kt`, `NativeMobileMcpServer.kt`, `StdioRootMcpTransport.kt`, `SseMcpTransport.kt`, `McpClientManager.kt`).
- `app/src/test/java/dev/borich/agydroid/`: Unit and integration test suites.
- `app/src/main/assets/gemini/`: Default configs (`mcp_config.json`).
