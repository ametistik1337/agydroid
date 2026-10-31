# Handoff Report: Milestone 4 (Context Window Compaction Engine Implementation)

**Author**: Worker M4 (`teamwork_preview_worker`)  
**Milestone**: Milestone 4 — Context Window Compaction Engine (F14, F15, F16)  
**Target Files Owned Exclusively**:
1. `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt`
2. `app/src/main/java/dev/borich/agydroid/model/Models.kt`
3. `app/src/main/java/dev/borich/agydroid/daemon/AgyCloudCodeClient.kt`
4. `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt`
5. `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`
6. `app/src/test/java/dev/borich/agydroid/compaction/CompactionProductionUnitTest.kt`

---

## 1. Observation

1. **Missing Subsystem**:
   Prior to this milestone, `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt` did not exist. In `ChatViewModel.kt` (lines 816–837), `compactCurrentSession()` was a mock stub executing `delay(400)` and setting an informational banner without evaluating tokens, summarizing history, or reducing context.
2. **Token Accounting Incompleteness**:
   In `app/src/main/java/dev/borich/agydroid/model/Models.kt` (lines 154–167), `TokenAccounting` lacked `utilizationPercent` and `isThresholdReached`, which were required by interface contracts (`PROJECT.md` § Interface Contracts) and unit test assertions.
3. **SSE usageMetadata Coupling**:
   In `app/src/main/java/dev/borich/agydroid/daemon/AgyCloudCodeClient.kt` (lines 318–323), `usageMetadata` was only extracted when `!finishReason.isNullOrBlank()`, causing token metrics arriving in standalone chunks or intermediate chunks to be missed. Furthermore, no intermediate `SseEvent.UsageUpdate` event existed.
4. **History Sync Dropping SYSTEM Messages**:
   In `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt` (lines 380–425), `syncHistoryFromMessages` only processed `MessageRole.USER` and `MessageRole.ASSISTANT`. Compaction `<summary>` blocks inserted as `MessageRole.SYSTEM` were ignored during context synchronization.
5. **Session Token Accounting Wiped by /clear**:
   In `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt` (lines 791–812), `clearCurrentSession()` was zeroing out `totalTokens`, `promptTokens`, `candidateTokens`, `totalTokenCount`, and `promptTokenCount`. This violated Requirement F16 and `SlashCommandFeatureTest.testClearPreservesSessionMetadata`, which mandate preserving cumulative token accounting and session metadata.
6. **Verification Commands**:
   - Running `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.compaction.CompactionProductionUnitTest"` succeeded with exit code 0.
   - Running `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.CompactionFeatureTest"` succeeded with exit code 0.
   - Running `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.SlashCommandFeatureTest"` succeeded with exit code 0.
   - Running `./gradlew testDebugUnitTest` across all 37 test suites succeeded with exit code 0.
   - Running `./gradlew assembleDebug` succeeded with exit code 0, generating `app/build/outputs/apk/debug/app-debug.apk` (19,848,214 bytes).

---

## 2. Logic Chain

1. **Continuous Token Accounting (F14)**:
   - Observing (Obs 1.3) that `usageMetadata` can arrive in any SSE chunk, `AgyCloudCodeClient.streamGenerateContent` was updated to parse `usageMetadata` unconditionally on every incoming chunk.
   - `lastPromptTokens`, `lastCandidateTokens`, and `lastTotalTokens` are stored and emitted continuously via `SseEvent.UsageUpdate(pTok, cTok, tTok)`.
   - `SseEvent.Finished` was enhanced with `@JvmOverloads` accepting Long tokens and an overloaded Int constructor, ensuring full backwards compatibility with existing test callers.
2. **Context Window Compaction Engine Architecture (F15)**:
   - Based on (Obs 1.1, Obs 1.2), `DefaultCompactionEngine` was implemented in `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt`.
   - Threshold evaluation: calibrated for the 1,048,576 ceiling ($2^{20}$). Compaction triggers strictly when `currentTokens >= 750_000L` ($\approx 71.53\%$ capacity, with $298,576$ token headroom).
   - History retention invariant: exactly 4 recent turns (`targetKeepTurns = 4`) are preserved verbatim. If `history.size <= 4`, compaction is rejected (`compacted = false`). If `history.size > 4`, older turns are compressed.
   - Summarization strategy: uses fast model `gemini-3.8-flash-low` with strict schema prompt (`Goals`, `Decisions`, `File State`, `Key Facts`) enclosed in `<summary>...</summary>` tags. When offline or on API failure, it automatically falls back to deterministic structural summarization.
   - Recursive summary merging: if older turns already contain a `<summary>` from a prior cycle, the engine extracts and merges it, guaranteeing no loss of context across multiple compactions.
   - Concurrency control: protected with Kotlin coroutines `Mutex` to serialize concurrent compaction calls, plus a 5,000ms debounce window and history fingerprinting to prevent oscillation.
3. **Agent Engine System History Sync**:
   - Addressing (Obs 1.4), `NativeAgentEngine.syncHistoryFromMessages` was updated to handle `MessageRole.SYSTEM`. It injects the summary into the API conversation history as a user context turn (`[System Context / Compaction Summary]:\n<summary>...`) followed by a model acknowledgment turn (`Understood. I have absorbed the context summary...`), ensuring the AI agent retains full awareness of past state.
4. **Manual /compact and /clear Wiring (F16)**:
   - In `ChatViewModel.kt`, `compactCurrentSession()` now triggers `compactionEngine.forceCompact`, updates `_uiState`, saves the compacted history to `SessionRepository`, and rewinds agent engine history via `processManager.rewindConversation`.
   - In `ChatViewModel.kt`, `clearCurrentSession()` was corrected (Obs 1.5) to reset visual messages while strictly preserving cumulative token counts (`totalTokenCount`, `promptTokenCount`, `candidateTokens`) and session metadata (`id`, `title`, `model`, `effort`, `workspacePath`, `executionMode`, `createdAt`).
   - Automated turn compaction check was wired into `ChatViewModel.onAgentEnvelope` on `envelope.event == "result"` with status `"SUCCESS"`.

---

## 3. Caveats

- **Network-dependent Fast Model Summarization**: In production environments without internet connectivity or Google OAuth tokens, `DefaultCompactionEngine` seamlessly switches to its deterministic local summarizer. Both paths generate the strict `<summary>...</summary>` format required by downstream subsystems.
- **Turn Granularity**: Consistent with test harness conventions, each individual `ChatMessage` entry constitutes one turn. Retention of 4 turns preserves the 4 most recent messages.

---

## 4. Conclusion

Milestone 4 (Context Window Compaction Engine) is completely and genuinely implemented across all specified components:
- `DefaultCompactionEngine` evaluates 1M ceiling and triggers at 750,000 tokens, summarizing older turns while keeping 4 recent turns intact.
- Continuous `usageMetadata` extraction operates on all SSE chunks.
- System summary turns synchronize cleanly into `NativeAgentEngine`.
- Manual `/compact` compresses session history in the background; `/clear` wipes turns while preserving token metrics and session metadata.
- All unit test suites pass (100%), and `./gradlew assembleDebug` compiles with 0 errors.

---

## 5. Verification Method

To independently verify the implementation:

1. **Execute Milestone 4 Production Unit Tests**:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.compaction.CompactionProductionUnitTest"
   ```
   *Expected result*: BUILD SUCCESSFUL, all 12 tests passing.

2. **Execute Tier 1 Feature Tests**:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.CompactionFeatureTest"
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.SlashCommandFeatureTest"
   ```
   *Expected result*: BUILD SUCCESSFUL.

3. **Execute Full Project Unit Test Suite**:
   ```bash
   ./gradlew testDebugUnitTest
   ```
   *Expected result*: BUILD SUCCESSFUL (all 37 test suites passing).

4. **Execute Full Debug APK Assembly**:
   ```bash
   ./gradlew assembleDebug
   ```
   *Expected result*: Exit code 0, generates `app/build/outputs/apk/debug/app-debug.apk`.

5. **Invalidation Conditions**:
   - `maybeCompact` triggering when tokens are below 750,000L.
   - History with 4 or fewer turns being pruned.
   - `/clear` resetting `totalTokens` or `totalTokenCount` to 0.
   - SseEvent omitting token counts when `finishReason` is in a separate chunk from `usageMetadata`.
