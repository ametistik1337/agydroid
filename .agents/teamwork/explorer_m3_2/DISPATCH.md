## 2026-10-31T10:09:27Z
You are Explorer M3-2 (MCP Transports Explorer: Stdio Root & SSE).
Your mission is to explore and produce a detailed implementation blueprint for Milestone 3 MCP Transports.

Working directory: /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m3_2
You MUST write all your findings to: /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m3_2/handoff.md
And maintain your progress in: /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m3_2/progress.md

Context & Reference Files:
- ORIGINAL_REQUEST.md: /home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md (MANDATORY READ FIRST)
- PROJECT.md: /home/ametist1337/projects/agydroid/PROJECT.md
- Dependencies in build.gradle.kts: app/build.gradle.kts
- libsu / root usage in codebase: grep for libsu or Shell in app/

Your investigation scope:
1. Check `app/build.gradle.kts` for existing network and root libraries (`okhttp`, `okhttp-sse`, `com.github.topjohnwu.libsu:core` or similar). Determine if any dependencies are present or needed.
2. Design `dev.borich.agydroid.mcp.McpTransport.kt`:
   - Asynchronous interface for bidirectional MCP communication: `start()`, `sendRequest(method: String, params: Any?): JsonRpcResponse`, `notifications: Flow<JsonRpcNotification>`, `close()`.
3. Design `dev.borich.agydroid.mcp.StdioRootMcpTransport.kt`:
   - Process runner for spawning Node.js or Python CLI MCP servers in Android environment.
   - Support both root execution (via `libsu` Shell / su) and fallback non-root (`ProcessBuilder` with environment variables e.g. PATH).
   - Stdin newline-delimited JSON-RPC writing, stdout coroutine line-reading flow, stderr logging.
   - Process lifecycle management (graceful termination on close, watchdog / timeout).
4. Design `dev.borich.agydroid.mcp.SseMcpTransport.kt`:
   - SSE client using OkHttp (`EventSource` / `okhttp-sse`) or standard coroutine HTTP SSE stream.
   - Endpoint discovery: connect to SSE stream (`/sse`), receive `endpoint` event containing message POST URI, send JSON-RPC requests via POST and receive responses.
   - Connection recovery, reconnection logic, error handling.
5. Produce a comprehensive, self-contained handoff.md with complete class designs, coroutine concurrency patterns, and exact file paths.
Do NOT modify production code yourself. Produce the exploration blueprint and handoff report.
