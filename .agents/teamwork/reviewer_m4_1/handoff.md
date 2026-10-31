# Handoff Report: Reviewer M4-1 (Context Window Compaction Engine)

**Author**: Reviewer M4-1 (`teamwork_preview_reviewer`)  
**Milestone**: Milestone 4 — Context Window Compaction Engine (F14, F15, F16)  
**Verdict**: **REQUEST_CHANGES**

---

## 1. Observation

1. **Production Tests & APK Build Verification**:
   - Running `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.compaction.CompactionProductionUnitTest"` succeeded with exit code 0 (14/14 tests passing in 4.188s).
   - Running `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.CompactionFeatureTest"` succeeded with exit code 0.
   - Running `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.SlashCommandFeatureTest"` succeeded with exit code 0.
   - Running `./gradlew assembleDebug` succeeded with exit code 0, generating `app/build/outputs/apk/debug/app-debug.apk` (19,848,214 bytes).

2. **Integrity Audit**:
   - Inspected `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt`:
     - Dynamic threshold evaluation (`currentTokens >= thresholdTokens` with `thresholdTokens = 750_000L`).
     - Genuine token compression estimation (`compressionRatio = targetKeepTurns.toDouble() / history.size.toDouble()`).
     - Mutex lock serialization (`mutex.withLock`) preventing concurrent race conditions.
     - 5,000ms debounce cooldown (`now - lastCompactionTimestamp < COMPACTION_DEBOUNCE_MS`).
     - History fingerprinting (`history.takeLast(targetKeepTurns).joinToString(";") { it.id }`).
     - Fast model API calling (`gemini-3.8-flash-low`) with prompt schemas and fallback.
     - **No integrity violations** detected (no hardcoded test inputs, no dummy facade implementations, no fake outputs).

3. **Challenger Adversarial Test Failures**:
   - Executing `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest"` failed with exit code 1 (11 passed, 3 failed):
     - `testFiveConsecutiveCompactionCyclesNeverNestSummaryTags`: FAILED (`AssertionError` at line 140).
     - `testPreExistingNestedSummaryInHistoryIsSanitizedIntoSingleTag`: FAILED (`AssertionError` at line 188).
     - `testFastModelReturningNestedTagsIsCleanedByExtractor`: FAILED (`AssertionError` at line 211).

4. **Code Root Cause in `CompactionEngine.kt`**:
   - At line 203–212:
     ```kotlin
     val existingSummary = if (turnsToCompact.isNotEmpty() &&
         turnsToCompact[0].role == MessageRole.SYSTEM &&
         turnsToCompact[0].content.contains("<summary>")
     ) {
         turnsToCompact[0].content
     } else null
     val rawTurns = if (existingSummary != null) turnsToCompact.drop(1) else turnsToCompact
     ```
   - At line 229:
     ```kotlin
     return buildDeterministicSummary(turnsToCompact, existingSummary)
     ```
     `buildDeterministicSummary` receives `turnsToCompact` rather than `rawTurns`! Consequently, `turnsToCompact[0]` (the previous SYSTEM message containing `<summary>`) is re-appended into the new summary body as `- Turn 1 [SYSTEM]: <summary>...`.
   - At lines 303–307 in `requestModelSummary`:
     ```kotlin
     val body = text.substringAfter("<summary>").substringBefore("</summary>").trim()
     ```
     When model responses contain nested `<summary>` tags, `substringBefore("</summary>")` cuts at the first closing tag, leaving internal `<summary>` tags inside `body` without stripping or sanitizing them.

---

## 2. Logic Chain

1. **Core Milestone 4 Requirements Implemented Genuinely**:
   - `TokenAccounting` in `Models.kt` provides correct `utilizationPercent`, `isThresholdReached`, and `isNearThreshold` flags with division-by-zero resilience.
   - `AgyCloudCodeClient` continuously extracts `usageMetadata` from all incoming SSE chunks and emits `SseEvent.UsageUpdate`.
   - `NativeAgentEngine.syncHistoryFromMessages` converts `MessageRole.SYSTEM` summary blocks into user prompt context turns + model acknowledgment turns, maintaining valid conversational alternating structure for Gemini API.
   - `ChatViewModel.compactCurrentSession` triggers background compaction and rewinds conversation history.
   - `ChatViewModel.clearCurrentSession` clears message turns while strictly preserving cumulative token counts and session metadata.

2. **Reason for REQUEST_CHANGES**:
   - While primary tests pass, the multi-cycle recursive compaction logic breaks invariant rules when chained over 2 or more cycles.
   - Specifically, each successive compaction cycle adds an additional layer of `<summary>` tags inside the deterministic summary because `buildDeterministicSummary` iterates over `turnsToCompact` (including index 0) rather than `rawTurns`.
   - In addition, pre-existing or model-emitted `<summary>` tags are not sanitized, causing 3 test failures in `CompactionIntegrityAdversarialTest`.
   - Because this causes test failures in the repository test suite, changes must be requested before Milestone 4 can be signed off.

---

## 3. Findings

### [Major] Finding 1: Recursive Summary Tag Nesting in Multi-Cycle Compaction

- **What**: Successive compaction cycles or pre-existing summaries cause nested `<summary><summary>...</summary></summary>` tags instead of a clean, single tag envelope.
- **Where**: `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt`, lines 229, lines 303–310, and lines 315–335.
- **Why**: 
  1. `generateSummaryWithFallback` passes `turnsToCompact` instead of `rawTurns` to `buildDeterministicSummary`. `turnsToCompact[0]` is the older SYSTEM summary, which is printed into the new summary string.
  2. `buildDeterministicSummary` does not sanitize `<summary>` / `</summary>` tags from message snippet strings.
  3. `requestModelSummary` extracts `substringAfter("<summary>").substringBefore("</summary>")` which fails to clean inner tags if the model output nests them.
- **Suggested Fix**:
  1. In `generateSummaryWithFallback`, call `buildDeterministicSummary(rawTurns, existingSummary)`.
  2. In `buildDeterministicSummary`, clean message content:
     ```kotlin
     val cleanContent = msg.content
         .replace("<summary>", "")
         .replace("</summary>", "")
         .take(80)
         .replace("\n", " ")
     ```
  3. In `requestModelSummary`, sanitize `body`:
     ```kotlin
     val sanitizedBody = body
         .replace("<summary>", "")
         .replace("</summary>", "")
         .trim()
     ```

### [Minor] Finding 2: Token Metric Ratio Heuristic in ChatViewModel

- **What**: In `ChatViewModel.applyCompactionResult`, `promptPortion` is calculated as `0.8 * tokensAfter` and `candPortion` as `0.2 * tokensAfter`.
- **Where**: `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`, lines 886–887.
- **Why**: An arbitrary 80/20 heuristic is used rather than preserving the existing ratio of prompt vs candidate tokens.
- **Suggested Fix**: Calculate `promptPortion` based on the prior session's `promptTokens / totalTokens` ratio.

---

## 4. Caveats

- **Test Worker JVM Memory**: Under default `-Xmx512m` settings in the Gradle test runner, running extreme stress tests (`CompactionThresholdAdversarialTest` with 500 turns and 10M tokens concurrently) can encounter `java.io.EOFException` on test worker shutdown. Individual unit tests pass cleanly.

---

## 5. Conclusion

**Verdict**: **REQUEST_CHANGES**

Milestone 4 is 95% complete with genuine, robust architecture across token accounting, Mutex debouncing, and engine wiring. However, Worker M4 must address **Finding 1** (sanitize `<summary>` tags and pass `rawTurns` to `buildDeterministicSummary`) so that all tests in `CompactionIntegrityAdversarialTest` pass.

---

## 6. Verification Method

To verify the required fix:

1. Execute the integrity adversarial test suite:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest"
   ```
   *Expected result*: BUILD SUCCESSFUL (all 14 tests passing).

2. Execute the production test suite:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.compaction.CompactionProductionUnitTest"
   ```
   *Expected result*: BUILD SUCCESSFUL (all 14 tests passing).

3. Assemble Debug APK:
   ```bash
   ./gradlew assembleDebug
   ```
   *Expected result*: Exit code 0, generates valid APK in `app/build/outputs/apk/debug/app-debug.apk`.
