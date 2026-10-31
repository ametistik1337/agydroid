# BRIEFING — 2026-10-31T10:15:00Z

## Mission
Explore and design MCP Transports architecture (McpTransport interface, StdioRootMcpTransport, SseMcpTransport) for Milestone 3.

## 🔒 My Identity
- Archetype: explorer
- Roles: mcp-transport-architect, investigator
- Working directory: /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m3_2
- Original parent: 251672ba-1d6f-4660-91c1-cc74726c7240
- Milestone: Milestone 3 (MCP Transports)

## 🔒 Key Constraints
- Read-only investigation — do NOT implement code in app/ directly
- Produce detailed implementation blueprint in handoff.md
- Adhere to ADHD output rules (concise, no emoji, first line action, Russian)
- Maintain progress.md heartbeat

## Current Parent
- Conversation ID: 251672ba-1d6f-4660-91c1-cc74726c7240
- Updated: 2026-10-31T10:15:00Z

## Investigation State
- **Explored paths**:
  - `app/build.gradle.kts`: verified dependencies (`okhttp:4.12.0`, `okhttp-sse:4.12.0`, `libsu:core:5.2.2`, `libsu:io:5.2.2`, `gson:2.10.1`).
  - `AgyApplication.kt`: confirmed `Shell.setDefaultBuilder` with `FLAG_MOUNT_MASTER`.
  - `AgyProcessManager.kt` & `NativeAgentEngine.kt`: confirmed root checking pattern `Shell.isAppGrantedRoot() == true || Shell.getShell().isRoot`.
  - `okhttp-sse` jar bytecode: decompiled and verified `EventSourceListener` callbacks (`onOpen`, `onEvent`, `onClosed`, `onFailure`) and `EventSources.createFactory`.
  - Peer explorer scopes: Explorer M3-1 (`McpModels`, config schema, native server), Explorer M3-3 (`McpClientManager`, engine integration).
- **Key findings**:
  - All networking, SSE, root, and JSON libraries are already in `build.gradle.kts` - 0 new dependencies needed.
  - Stdio process requires bidirectional streaming: mutex-guarded stdin writer, line-by-line stdout reader coroutine, background stderr logger, watchdog with timeout, and process PID reflection for root signal killing.
  - Python stdout buffering pitfall solved by injecting `PYTHONUNBUFFERED=1` and `-u`.
  - SSE transport endpoint discovery requires two-step handshake: connect to `/sse`, await `endpoint` event via `CompletableDeferred<String>`, then route JSON-RPC requests via HTTP POST to the resolved URL while multiplexing responses via SSE stream.
- **Unexplored areas**: None, all scope items investigated.

## Key Decisions Made
- `McpTransport` interface supports both `sendRequest(method, params): JsonRpcResponse` and convenience extension `call(method, params): JsonElement`.
- `StdioRootMcpTransport` uses `ProcessBuilder("su", "--mount-master", "-c", cmd)` when root is granted, falling back to enhanced non-root `ProcessBuilder` with Termux/bin PATH when root is not available.
- `SseMcpTransport` uses OkHttp `EventSource` with `EventSources.createFactory(okHttpClient)`, handles both 200 direct JSON responses and 202 async SSE message events, and features exponential backoff reconnection.

## Artifact Index
- /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m3_2/DISPATCH.md — dispatch log
- /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m3_2/BRIEFING.md — persistent state
- /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m3_2/progress.md — progress heartbeat
- /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m3_2/handoff.md — final handoff report
