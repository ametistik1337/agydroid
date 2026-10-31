# Dispatch Assignment: Final Milestone Phase 2 — Subsystem Hardening Worker

**Role**: Subsystem Hardening Worker (`teamwork_preview_worker`)
**Parent Orchestrator**: `orchestrator_1` (Conversation ID: `251672ba-1d6f-4660-91c1-cc74726c7240`)
**Working Directory**: `/home/ametist1337/projects/agydroid/.agents/teamwork/final_hardening_worker`
**Original Request**: `/home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md`
**Challenger 1 Report**: `/home/ametist1337/projects/agydroid/.agents/teamwork/final_phase2_challenger_1/handoff.md`
**Challenger 2 Report**: `/home/ametist1337/projects/agydroid/.agents/teamwork/final_phase2_challenger_2/handoff.md`

## Mandatory Integrity Warning
DO NOT CHEAT. All implementations must be genuine. DO NOT hardcode test results, create dummy/facade implementations, or circumvent the intended task. A forensic auditor will independently verify your work. Integrity violations WILL be detected and your work WILL be rejected.

## Objectives
Implement the hardening fixes identified by Challenger 1 and Challenger 2 across the following files:

1. **`app/src/main/java/dev/borich/agydroid/mcp/SseMcpTransport.kt`**:
   - In `onEvent`, guard `_state.value = TransportState.CONNECTED` with `if (!isClosing.get() && _state.value != TransportState.CLOSED)` so `CLOSED` is never clobbered.
   - In `sendRequest`, ensure `response.close()` is called if `!response.isSuccessful`.

2. **`app/src/main/java/dev/borich/agydroid/mcp/StdioRootMcpTransport.kt`**:
   - In `close()`, run the process destroy/kill logic inside `withContext(NonCancellable)` so cancelling `coroutineScope` does not kill the cleanup coroutine before killing child processes.
   - In `quoteShellArg()`, escape `$` and `` ` `` so parameter substitution and command expansion are disabled.

3. **`app/src/main/java/dev/borich/agydroid/mcp/McpClientManager.kt`**:
   - In `hasTool()` and `getPrefixedNameForTool()`, wrap `server.listTools()` in `try { ... } catch (_: Exception) { emptyList() }` so an unreachable server does not crash lookup.

4. **`app/src/main/java/dev/borich/agydroid/mcp/NativeMobileMcpServer.kt` & `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt`**:
   - In shell execution (`executeShell` / `executeTool`), use `redirectErrorStream(true)` or drain `inputStream` and `errorStream` concurrently using `async(Dispatchers.IO)` to prevent >64KB pipe buffer deadlocks.
   - In `NativeAgentEngine.kt`, add `"generate_image"` to `WRITE_TOOLS` so PLAN mode blocks image generation and disk writes.

5. **`app/src/main/java/dev/borich/agydroid/ui/components/PromptInputBar.kt` & `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`**:
   - In `PromptInputBar.kt`: check `lower.contains("3.8") && lower.contains("pro")` before `lower.startsWith("gemini-3.8")` so `gemini-3.8-pro` displays correctly on badge pill.
   - In `ChatViewModel.kt`: handle case-insensitive `/goal` prefix via `prompt.replaceFirst("(?i)^/goal\\s*".toRegex(), "")`.

6. **Verification**:
   - Run `./gradlew testDebugUnitTest` across the entire project. All test suites must pass 100%.
   - Run `./gradlew assembleDebug` to confirm clean compilation and APK packaging.
   - Write `handoff.md` and send_message to orchestrator.

## 2026-10-31T12:02:47Z
**Context**: Server restart recovery
**Content**: The server restarted. Please resume your tasks from `/home/ametist1337/projects/agydroid/.agents/teamwork/final_hardening_worker/progress.md`. Complete the hardening items in `SseMcpTransport.kt`, `StdioRootMcpTransport.kt`, `McpClientManager.kt`, `NativeMobileMcpServer.kt`, `NativeAgentEngine.kt`, `PromptInputBar.kt`, and `ChatViewModel.kt`, verify all tests via `./gradlew testDebugUnitTest`, verify `./gradlew assembleDebug`, and deliver your `handoff.md`.
**Action**: Resume execution immediately.
