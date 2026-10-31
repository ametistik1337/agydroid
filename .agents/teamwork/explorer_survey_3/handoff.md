# Handoff Report: Survey Explorer 3 (Context Compaction Engine, Telemetry & Build/Test Infra)

## 1. Observation

### 1.1. Cloud Code SSE Client & `usageMetadata` Handling
- **File**: `/home/ametist1337/projects/agydroid/app/src/main/java/dev/borich/agydroid/daemon/AgyCloudCodeClient.kt`
  - In `SseEvent` sealed interface (lines 185–196):
    ```kotlin
    data class Finished(val finishReason: String?, val promptTokens: Int, val candidateTokens: Int) : SseEvent
    ```
    `totalTokens` is completely omitted from `SseEvent.Finished`.
  - In `streamGenerateContent` SSE chunk parsing loop (lines 318–324):
    ```kotlin
    if (!finishReason.isNullOrBlank()) {
        val usage = respObj.getAsJsonObject("usageMetadata")
        val promptTok = usage?.get("promptTokenCount")?.asInt ?: 0
        val candTok = usage?.get("candidatesTokenCount")?.asInt ?: 0
        emit(SseEvent.Finished(finishReason, promptTok, candTok))
    }
    ```
    - Extraction is conditional on `!finishReason.isNullOrBlank()`.
    - `totalTokenCount` property in `usageMetadata` is never parsed or extracted.
    - `cachedContentTokenCount` / `promptTokensDetails` is not extracted.

### 1.2. Agent Engine Token Lifecycle & Intermediate Turns
- **File**: `/home/ametist1337/projects/agydroid/app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt`
  - Agent ReAct loop (lines 651–866):
    `turnCount` loop up to `MAX_TOOL_TURNS = 20`.
    - In lines 740–745:
      ```kotlin
      is AgyCloudCodeClient.SseEvent.Finished -> {
          isFinished = true
          finishReason = event.finishReason
          promptTokens = event.promptTokens
          candidateTokens = event.candidateTokens
      }
      ```
    - In intermediate tool execution turns (lines 793–845), the loop executes tools (`executeTool`) and issues another HTTP SSE request to Cloud Code API.
    - In line 856–861:
      ```kotlin
      usage = StreamUsage(
          inputTokens = promptTokens,
          outputTokens = candidateTokens,
          totalTokens = promptTokens + candidateTokens
      )
      ```
      `usage` is emitted ONLY in the terminal `else` block (when no further tools are called). All candidate tokens consumed during intermediate tool turns are lost, and running token accumulation does not occur.

### 1.3. UI & Session Storage Disconnect for Token Telemetry
- **File**: `/home/ametist1337/projects/agydroid/app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`
  - In `handleStreamEnvelope` (lines 875–886):
    ```kotlin
    "result" -> {
        val result = envelope.result
        if (result?.status == "ERROR" && !result.error.isNullOrEmpty()) {
            newContent += "\n\n[Error: ${result.error}]"
        }
        val detected = bufferManager.extractReferencedFiles(newContent, newTools)
        if (detected.isNotEmpty()) {
            newAttachments = (newAttachments + detected).distinctBy { it.path }
        }
    }
    ```
    `envelope.result?.usage` is completely ignored and dropped.
  - In `ChatUiState` (lines 42–67):
    Zero token tracking fields exist (`promptTokens`, `candidateTokens`, `totalTokens`, `sessionTurns` are all absent).
  - In `AgentSession` (`model/Models.kt`, lines 122–131):
    Contains only `id`, `title`, `model`, `effort`, `workspacePath`, `conversationId`, `createdAt`, `updatedAt`. No token metrics or turn counters are stored.
  - In `ChatMessage` (`model/Models.kt`, lines 65–80):
    No token usage metadata per message or turn.

### 1.4. Context History Architecture & Lack of Compaction
- **File**: `/home/ametist1337/projects/agydroid/app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt`
  - History stored in-memory:
    `conversationHistories = ConcurrentHashMap<String, MutableList<JsonObject>>()` (line 192).
    Synchronized from `ChatMessage` history via `syncHistoryFromMessages(conversationId, messages)`.
  - Hard window for Gemini 3.8 / 2.0 / 1.5 Pro & Flash: 1,048,576 tokens (~1M tokens).
  - There is currently ZERO compaction logic, ZERO token count threshold monitoring, and NO automated summary pass.
  - As conversation grows, token accumulation will exceed 1M tokens, triggering HTTP 400 `INVALID_ARGUMENT: request exceeds maximum token limit`.

### 1.5. Slash Commands & Input Bar Capabilities
- **File**: `/home/ametist1337/projects/agydroid/app/src/main/java/dev/borich/agydroid/ui/components/PromptInputBar.kt`
  - `BasicTextField` at lines 290–313 accepts raw text input into `textInput`.
  - There is NO autocomplete popup, NO slash `/` detection, and NO command suggestions UI.
  - In `ChatViewModel.sendMessage` (lines 637–686):
    There is NO command dispatcher. Prompts beginning with `/usage`, `/compact`, `/clear`, `/plan`, `/goal` are sent directly as user messages to the LLM.

### 1.6. Build System & Verification Infrastructure
- **File**: `/home/ametist1337/projects/agydroid/app/build.gradle.kts`
  - Android Gradle Plugin: `8.3.2`, Kotlin: `1.9.23`, Gradle Wrapper: `9.6.1`.
  - Target: `compileSdk = 34`, `minSdk = 26`, `targetSdk = 34`, `jvmTarget = 17`.
  - Unit test dependencies: None present. Only `androidx.compose.ui:ui-tooling` and `ui-test-manifest` under `debugImplementation`.
- **Command Runs & Results**:
  - `./gradlew assembleDebug`:
    - Command output: `BUILD SUCCESSFUL in 12s` (38 actionable tasks, 1 executed, 37 up-to-date).
    - APK generated: `app/build/outputs/apk/debug/app-debug.apk` (19 MB).
  - `./gradlew testDebugUnitTest`:
    - Command output: `compileDebugUnitTestKotlin NO-SOURCE`, `testDebugUnitTest NO-SOURCE`, `BUILD SUCCESSFUL in 1s`.
    - Verifiable: No unit test directory exists in `app/src/test`.
  - `adb devices`:
    - Attached target: `192.168.0.136:5555 device`.
  - `adb -s 192.168.0.136:5555 shell "getprop ro.product.model; getprop ro.build.version.release; getprop ro.product.device"`:
    - Output: `Pixel 9a`, `17` (Android 17 Baklava preview), `tegu`.
  - `adb -s 192.168.0.136:5555 shell "pm list packages | grep agydroid"`:
    - Output: `package:dev.borich.agydroid`.
  - `tools/deploy_to_phone.sh`:
    - Line 10: `BIN_SRC="${PROJECT_ROOT}/bin/antigravity-arm64"`.
    - Line 19: `adb push "${BIN_SRC}" "${PHONE_TARGET}"`.
    - Observation: `bin/antigravity-arm64` does not exist (`ls: cannot access 'bin/antigravity-arm64': No such file or directory`) because `agydroid` has transitioned to native Kotlin Google Cloud Code API without glibc binaries. Running `deploy_to_phone.sh` fails on pushing nonexistent binary.

---

## 2. Logic Chain

1. **Token Accounting Gap (Observation 1.1, 1.2, 1.3)**:
   - `AgyCloudCodeClient` only parses `promptTokenCount` and `candidatesTokenCount` when `finishReason` is non-blank, ignoring `totalTokenCount`.
   - `NativeAgentEngine` drops candidate tokens from intermediate tool execution turns in its ReAct loop.
   - `ChatViewModel` receives `StreamResult` with `StreamUsage` but discards `result.usage` in `handleStreamEnvelope`.
   - *Inference*: To support R1 (`/usage`) and R4 (compaction thresholding), token tracking must be made continuous and cumulative across all turns, stored in `AgentSession`, and exposed via `ChatUiState`.

2. **Compaction Engine Necessity & Threshold Calibration (Observation 1.4)**:
   - Gemini models have a 1,048,576 token hard context limit.
   - Without compaction, long-running agentic conversations with large tool outputs (files, shell output, logcat) will hit the 1M token ceiling and crash with `INVALID_ARGUMENT`.
   - The threshold of ~750,000–800,000 tokens (75–80% of 1M) is optimal: it leaves 250,000–300,000 tokens of headroom for tool output spikes, system instructions, domain skills, and extended reasoning (`thought` traces).
   - *Inference*: Compaction requires:
     a) Automated trigger when `lastTotalTokens >= 750_000`.
     b) Manual trigger on `/compact`.
     c) Partitioning conversation turns into historical turns to summarize (`0 .. N-K-1`) and recent active turns to preserve uncompacted (`N-K .. N`, where `K = 4..6`).
     d) Invoking a fast model (`gemini-3.8-flash-low` or `activeTitleModel`) with a structured summary prompt.
     e) Atomically replacing the historical turns with a `<summary>` envelope in `conversationHistories` and `SessionRepository`.

3. **Slash Commands Engine Architecture (Observation 1.5)**:
   - When user enters `/` in `PromptInputBar`, an autocomplete overlay is required directly above the input bar.
   - Commands fall into two distinct execution semantics:
     - **Instant commands** (`/usage`, `/compact`, `/clear`, `/plan`): Execute immediately upon click/tap.
       - `/usage`: Displays a Drift Shell RS modal with account email, live token counts (`prompt`, `candidate`, `total`), turn count, and quota percentages.
       - `/compact`: Executes compaction immediately on demand.
       - `/clear`: Calls `clearConversation`, clears `messages`, updates `SessionRepository`, while keeping session metadata intact.
       - `/plan`: Switches active execution mode to `plan`.
     - **Parametric commands** (`/goal`): Populate the input bar with the command prefix (`/goal `) and a syntax hint, keeping the cursor active for prompt entry.
   - *Inference*: A dedicated `SlashCommand` model and `SlashCommandAutocomplete` composable in `PromptInputBar.kt` backed by dispatch logic in `ChatViewModel.kt` cleanly solves R1 without breaking standard text input.

4. **Build & Test Infrastructure Status (Observation 1.6)**:
   - `./gradlew assembleDebug` is verified working (12s, 0 errors, debug APK ready).
   - Unit tests currently have `NO-SOURCE` due to missing test directories and test dependencies in `app/build.gradle.kts`.
   - Device Pixel 9a (`tegu`, Android 17) is online and reachable via wireless ADB at `192.168.0.136:5555`.
   - Direct deployment command `adb -s 192.168.0.136:5555 install -r -d app/build/outputs/apk/debug/app-debug.apk` is the correct path for verification, bypassing the outdated `tools/deploy_to_phone.sh` binary push.

---

## 3. Caveats

1. **Cloud Code Streaming Event Sequencing**:
   In rare edge cases, Cloud Code API SSE may emit `usageMetadata` in a dedicated trailing chunk after `finishReason: "STOP"` has already been emitted. The parser must retain the last seen `usageMetadata` object across the entire SSE stream rather than assuming it coincides with `finishReason`.
2. **Context Window Token Counting vs Approximate Length**:
   Local heuristic token estimation (e.g. `chars / 4`) is only an approximation. Upstream Google Cloud Code `usageMetadata.promptTokenCount` and `totalTokenCount` are the authoritative source of truth and must always be used for compaction threshold calculations.
3. **No Caveats on Device Connectivity**:
   Pixel 9a at `192.168.0.136:5555` is confirmed online and connected via ADB.

---

## 4. Conclusion

The agydroid codebase possesses a clean, direct Kotlin-based Cloud Code API implementation (`AgyCloudCodeClient` + `NativeAgentEngine`), but currently lacks continuous token accounting, context compaction, and slash command handling:

1. **Token Tracking**: Must be extended in `AgyCloudCodeClient` to parse `totalTokenCount`, accumulated across intermediate tool loops in `NativeAgentEngine`, stored in `AgentSession`, and exposed via `ChatUiState`.
2. **Context Compaction Engine (R4)**:
   - Configured with a 1,048,576 token ceiling.
   - Triggers automatically at ~750,000–800,000 tokens (or manually via `/compact`).
   - Compresses older turns via `gemini-3.8-flash-low` into a structured `<summary>` block while keeping the most recent 4–6 turns intact.
   - `/clear` wipes message history while preserving session title, model, and metadata.
3. **Slash Commands Engine (R1)**:
   - Floating Drift Shell RS autocomplete popup above `PromptInputBar` triggered on `/`.
   - Instant tap execution for `/usage`, `/compact`, `/clear`, `/plan`.
   - `/usage` renders a sleek monospace telemetry mini-window.
4. **Build & Test Infrastructure**:
   - Assemble command: `./gradlew assembleDebug` (verified 100% green).
   - Test command: `./gradlew testDebugUnitTest` (compiles successfully, ready for unit tests).
   - Deployment command: `adb -s 192.168.0.136:5555 install -r -d app/build/outputs/apk/debug/app-debug.apk`.

---

## 5. Verification Method

### 5.1. Build Verification
Execute from project root (`/home/ametist1337/projects/agydroid`):
```bash
./gradlew assembleDebug
```
- **Success Criteria**: Returns exit code 0; `app/build/outputs/apk/debug/app-debug.apk` generated.

### 5.2. Unit Test Verification
Execute from project root:
```bash
./gradlew testDebugUnitTest
```
- **Success Criteria**: Returns exit code 0. When unit tests are added for `CompactionEngine` and `SlashCommands`, tasks will execute and report test counts.

### 5.3. Device Connectivity & Deployment Verification
Execute against Pixel 9a:
```bash
# Verify device state
adb -s 192.168.0.136:5555 get-state

# Install debug APK
adb -s 192.168.0.136:5555 install -r -d app/build/outputs/apk/debug/app-debug.apk

# Launch MainActivity
adb -s 192.168.0.136:5555 shell am start -n dev.borich.agydroid/.ui.MainActivity
```
- **Success Criteria**: App launches cleanly on Pixel 9a without crashing.

### 5.4. Files to Inspect
- `app/src/main/java/dev/borich/agydroid/daemon/AgyCloudCodeClient.kt` (lines 185–196, 318–324)
- `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt` (lines 651–866)
- `app/src/main/java/dev/borich/agydroid/daemon/SessionRepository.kt` (lines 45–97)
- `app/src/main/java/dev/borich/agydroid/model/Models.kt` (lines 122–131, 195–210)
- `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt` (lines 42–67, 875–886)
- `app/src/main/java/dev/borich/agydroid/ui/components/PromptInputBar.kt` (lines 290–313)

### 5.5. Invalidation Conditions
- If Google Cloud Code API changes `usageMetadata` JSON structure or field names.
- If the Pixel 9a IP address changes from `192.168.0.136:5555` on DHCP reassignment.
