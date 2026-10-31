# BRIEFING — 2026-10-31T10:16:00Z

## Mission
Investigate and design McpClientManager and its integration with NativeAgentEngine, ToolApprovalGate, and execution modes for Milestone 3.

## 🔒 My Identity
- Archetype: explorer
- Roles: explorer, investigator, architect
- Working directory: /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m3_3
- Original parent: 251672ba-1d6f-4660-91c1-cc74726c7240
- Milestone: Milestone 3 MCP Manager & Engine Integration

## 🔒 Key Constraints
- Read-only investigation — do NOT implement
- Produce handoff.md and progress.md
- Use send_message to report back to parent

## Current Parent
- Conversation ID: 251672ba-1d6f-4660-91c1-cc74726c7240
- Updated: 2026-10-31T10:09:27Z

## Investigation State
- **Explored paths**:
  - `NativeAgentEngine.kt`: ReAct agentic loop, tool calling, `isToolAllowedInPlanMode`, `ToolApprovalGate` integration.
  - `AgyCloudCodeClient.kt`: Cloud Code SSE API tools payload format (`tools: [ { functionDeclarations: [...] } ]`).
  - `ToolApprovalGate.kt`: Asynchronous gate with `CompletableDeferred<Boolean>` for `ACCEPT_EDITS` mode.
  - `AgyProcessManager.kt`: Daemon and agent engine coordination, model management.
  - `ChatViewModel.kt`: ViewModel wiring for streaming, approval gate, and process lifecycle.
  - `app/src/test/java/dev/borich/agydroid/contract/McpContracts.kt`: JSON-RPC 2.0 and MCP interfaces.
  - `app/src/test/java/dev/borich/agydroid/tier1/McpClientFeatureTest.kt`: Test expectations for McpClientManager and MCP tools.
  - `explorer_m3_1/handoff.md` & `explorer_m3_2/handoff.md`: Models, configs, and transports blueprints.
- **Key findings**:
  - NativeAgentEngine currently hardcodes 5 tools; dynamic aggregation from `McpClientManager` is required.
  - Plan mode write guards must be expanded to handle prefixed (`mcp__<server>__<tool>`) and direct MCP tool names (`file_write`, `clipboard_write`, `shell_exec`).
  - Accept-edits mode pauses on any tool call via `ToolApprovalGate.awaitApproval`, automatically protecting all MCP tools.
  - McpClientManager needs to support both prefixed and direct tool routing with collision detection and a 30s timeout watchdog.
- **Unexplored areas**: None, full scope investigated.

## Key Decisions Made
- `dev.borich.agydroid.mcp.McpClientManager` will manage both native in-process and external transport-backed MCP servers (`TransportMcpServer`).
- Prefix convention `mcp__<serverId>__<toolName>` with direct name fallback for non-colliding tools.
- Timeout watchdog set to 30,000ms via `kotlinx.coroutines.withTimeout`.
- Clean dependency flow: `ChatViewModel` -> `AgyProcessManager` -> `NativeAgentEngine` -> `McpClientManager`.

## Artifact Index
- /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m3_3/handoff.md — Final handoff report
- /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m3_3/progress.md — Progress and liveness tracker
