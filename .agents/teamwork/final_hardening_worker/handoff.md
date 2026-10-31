# Hard Handoff Report: Subsystem Hardening Worker

## 1. Observation

Direct white-box static analysis, implementation of hardening remedies, and empirical build and test execution across the target subsystems revealed the following observations:

### Observation 1: SseMcpTransport State Race and HTTP Response Body Leaks
- File: `app/src/main/java/dev/borich/agydroid/mcp/SseMcpTransport.kt`
- Lines 111-114 and 147-154:
  `_state.value = TransportState.CONNECTED` was called without verifying if the transport had already been closed or was currently closing, clobbering `TransportState.CLOSED` if `close()` was called immediately after `endpointDeferred?.complete(resolved)`.
  **Fix Applied**: Guarded assignment with `if (!isClosing.get() && _state.value != TransportState.CLOSED) { _state.value = TransportState.CONNECTED }` in both `start()` and `onEvent()`.
- Lines 267-274:
  In `sendRequest()`, when `!response.isSuccessful`, `response.close()` was omitted, leaking OkHttp connection pool resources on error responses.
  **Fix Applied**: Added `response.close()` immediately prior to removing pending request and throwing `McpRpcException`.

### Observation 2: StdioRootMcpTransport Coroutine Cleanup and Shell Metacharacter Escaping
- File: `app/src/main/java/dev/borich/agydroid/mcp/StdioRootMcpTransport.kt`
- Lines 308-331:
  `coroutineScope.launch(Dispatchers.IO)` was followed immediately by `coroutineScope.cancel()`, cancelling the process cleanup and root kill logic before completion.
  **Fix Applied**: Replaced with `CoroutineScope(Dispatchers.IO).launch { withContext(NonCancellable) { ... } }`, ensuring process termination, SIGTERM/SIGKILL sequence, and `kill -9 $pid` run to completion under `NonCancellable` context regardless of scope cancellation.
- Lines 353-359:
  `quoteShellArg(arg)` only quoted spaces and escaped `"`, allowing `$VAR`, `$(cmd)`, and `` `cmd` `` to undergo parameter and command expansion when evaluated by `/bin/sh -c`.
  **Fix Applied**: Escaped `\\`, `"`, `\$`, and `` ` ``:
  ```kotlin
  return if (arg.contains(" ") || arg.contains("\"") || arg.contains("'") || arg.contains("$") || arg.contains("`") || arg.contains("\\")) {
      "\"" + arg.replace("\\", "\\\\")
          .replace("\"", "\\\"")
          .replace("\$", "\\\$")
          .replace("`", "\\`") + "\""
  } else {
      arg
  }
  ```

### Observation 3: McpClientManager Uncaught Exceptions on Dead Servers
- File: `app/src/main/java/dev/borich/agydroid/mcp/McpClientManager.kt`
- Lines 178, 182, 189:
  `server.listTools()` was called directly inside `hasTool()` and `getPrefixedNameForTool()` without exception handling, unlike `executeTool()` which wrapped calls in try-catch. If any registered server disconnected or errored, lookups crashed with unhandled exceptions.
  **Fix Applied**: Wrapped `server.listTools()` in `try { server.listTools() } catch (_: Exception) { emptyList() }` across both methods.

### Observation 4: Pipe Buffer Deadlock and PLAN Mode Image Generation
- File: `app/src/main/java/dev/borich/agydroid/mcp/NativeMobileMcpServer.kt` (lines 497-503) & `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt` (lines 611-617):
  Synchronously reading `inputStream` before `errorStream` on non-root `ProcessBuilder` execution causes a circular wait deadlock when a child process produces >64KB to `stderr` (exceeding Linux `PIPE_BUF` capacity).
  **Fix Applied**: Added `.redirectErrorStream(true)` to `ProcessBuilder` in both files, merging `stderr` into `stdout` stream and eliminating pipe buffer blocking.
- File: `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt` (lines 62-70):
  `generate_image` was missing from `WRITE_TOOLS`, allowing image generation and disk writes in `/sdcard/Pictures` during PLAN mode.
  **Fix Applied**: Added `"generate_image"` to `WRITE_TOOLS`.

### Observation 5: Model Pill Badge Formatting and /goal Prefix Stripping
- File: `app/src/main/java/dev/borich/agydroid/ui/components/PromptInputBar.kt` (lines 75-80):
  `lower.startsWith("gemini-3.8")` preceded `lower.contains("3.8") && lower.contains("pro")`, shadowing pro variants and displaying `gemini-3.8` on the pill badge for `gemini-3.8-pro-high`.
  **Fix Applied**: Reordered so `lower.contains("3.8") && lower.contains("pro") -> "gemini-3.8-pro"` precedes `lower.startsWith("gemini-3.8")`.
- File: `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt` (line 1122):
  `prompt.removePrefix("/goal").removePrefix("/GOAL").trim()` failed on mixed-case variants like `/Goal`.
  **Fix Applied**: Replaced with `prompt.replaceFirst("(?i)^/goal\\s*".toRegex(), "")`.

### Observation 6: Full Verification Execution Results
- Command: `./gradlew testDebugUnitTest`
  Result: `BUILD SUCCESSFUL in 1m 7s`, 25 actionable tasks (6 executed, 19 up-to-date).
  Total tests executed: 261.
  Total suites: 20.
  Failures: 0, Errors: 0, Skipped: 0 (100% pass rate).
- Command: `./gradlew assembleDebug`
  Result: `BUILD SUCCESSFUL in 8s`, 38 actionable tasks (4 executed, 34 up-to-date).
  Output APK: `app/build/outputs/apk/debug/app-debug.apk` (20,150,001 bytes).

---

## 2. Logic Chain

1. **State Consistency in Coroutines**: Guarding state mutations with `!isClosing.get() && _state.value != TransportState.CLOSED` ensures that asynchronous incoming SSE events cannot re-transition a closed transport back to `CONNECTED`, preventing state clobbering.
2. **Resource Deallocation**: Explicitly calling `response.close()` on HTTP failure status codes frees OkHttp connection pool sockets and prevents file descriptor exhaustion under network error conditions.
3. **Structured Concurrency Lifecycle**: Decoupling cleanup from `coroutineScope` and executing under `NonCancellable` ensures that external cancellation of the transport's main scope cannot terminate process killing logic midway, guaranteeing that background processes are destroyed and root PIDs killed.
4. **Command Injection Mitigation**: Escaping `$`, `` ` ``, and `\\` ensures that user-supplied CLI arguments enclosed in double quotes cannot trigger shell parameter expansion (`$VAR`) or subshell command execution (``` `cmd` ```).
5. **Fault Isolation in MCP Registry**: Wrapping `server.listTools()` in `try / catch` isolates server failures so that an unresponsive or disconnected MCP server does not abort tool discovery or prefix resolution for other healthy servers.
6. **Deadlock Elimination**: By configuring `redirectErrorStream(true)`, the operating system kernel routes child process standard error into standard output, preventing the 64KB kernel pipe buffer from blocking the writer while the reader consumes output.
7. **Security Invariant Enforcement**: Registering `generate_image` in `WRITE_TOOLS` enforces the architectural guarantee that PLAN mode strictly prevents filesystem writes.
8. **UI Correctness**: Testing model names for `pro` before family prefixes ensures precise UI badge rendering, and regex-based case-insensitive prefix stripping cleanly extracts goal objectives across all input casings.

---

## 3. Caveats

No caveats. All 5 hardening items have been implemented surgically, verified across 261 unit tests, and packaged into a clean debug APK without build warnings or regressions.

---

## 4. Conclusion

All 5 hardening objectives assigned to the Subsystem Hardening Worker have been completely resolved and verified:
1. `SseMcpTransport.kt`: State race condition resolved; HTTP error response connection leak closed.
2. `StdioRootMcpTransport.kt`: Process termination executes reliably under `NonCancellable`; shell metacharacters `\$` and `` \` `` are properly escaped.
3. `McpClientManager.kt`: Tool lookup and prefix resolution resilient against dead or throwing MCP servers.
4. `NativeMobileMcpServer.kt` & `NativeAgentEngine.kt`: Pipe buffer deadlock eliminated via `redirectErrorStream(true)`; `generate_image` blocked in PLAN mode via `WRITE_TOOLS`.
5. `PromptInputBar.kt` & `ChatViewModel.kt`: Model badge pill correctly shows `gemini-3.8-pro`; `/goal` prefix stripped case-insensitively with regex.
6. 261/261 unit tests passing (0 failures).
7. Clean APK generated at `app/build/outputs/apk/debug/app-debug.apk`.

---

## 5. Verification Method

1. Run the entire unit test suite:
   ```bash
   cd /home/ametist1337/projects/agydroid
   ./gradlew testDebugUnitTest
   ```
   Expected: `BUILD SUCCESSFUL`, 261 tests completed across 20 suites with 0 failures.

2. Run the targeted adversarial suites:
   ```bash
   ./gradlew testDebugUnitTest \
     --tests "dev.borich.agydroid.challenger.FinalMcpAndModesEmpiricalChallengeTest" \
     --tests "dev.borich.agydroid.challenger.FinalChallenger2AdversarialTest" \
     --tests "dev.borich.agydroid.challenger.McpTransportAdversarialTest"
   ```
   Expected: All tests pass with 0 failures.

3. Verify clean APK assembly:
   ```bash
   ./gradlew assembleDebug
   ls -la app/build/outputs/apk/debug/app-debug.apk
   ```
   Expected: `BUILD SUCCESSFUL`, valid APK file present (~20MB).

4. Inspection files:
   - `app/src/main/java/dev/borich/agydroid/mcp/SseMcpTransport.kt`
   - `app/src/main/java/dev/borich/agydroid/mcp/StdioRootMcpTransport.kt`
   - `app/src/main/java/dev/borich/agydroid/mcp/McpClientManager.kt`
   - `app/src/main/java/dev/borich/agydroid/mcp/NativeMobileMcpServer.kt`
   - `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt`
   - `app/src/main/java/dev/borich/agydroid/ui/components/PromptInputBar.kt`
   - `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`
