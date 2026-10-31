# Handoff Report: Reviewer M4-2 (Milestone 4 — Context Window Compaction Engine)

**Author**: Reviewer M4-2 (`teamwork_preview_reviewer`)  
**Milestone**: Milestone 4 — Context Window Compaction Engine (F14, F15, F16)  
**Roles**: Reviewer & Adversarial Critic  
**Working Directory**: `/home/ametist1337/projects/agydroid/.agents/teamwork/reviewer_m4_2`  
**Verdict**: **REQUEST_CHANGES**

---

## 1. Observation

1. **Test Verification Results**:
   - `CompactionFeatureTest` and `SlashCommandFeatureTest`:
     ```bash
     ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.CompactionFeatureTest" --tests "dev.borich.agydroid.tier1.SlashCommandFeatureTest"
     ```
     Result: `BUILD SUCCESSFUL in 3s` (all tests passed).
   - `CompactionThresholdAdversarialTest`:
     ```bash
     ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.challenger.CompactionThresholdAdversarialTest"
     ```
     Result: `BUILD SUCCESSFUL in 2m 9s` (all 18 stress tests passed).
   - `assembleDebug`:
     ```bash
     ./gradlew assembleDebug
     ```
     Result: `BUILD SUCCESSFUL in 1m 9s`, APK generated at `app/build/outputs/apk/debug/app-debug.apk` (19,848,214 bytes).
   - `CompactionIntegrityAdversarialTest`:
     ```bash
     ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest"
     ```
     Result: `BUILD FAILED` with 3 test failures:
     ```
     CompactionIntegrityAdversarialTest > testFastModelReturningNestedTagsIsCleanedByExtractor FAILED
         java.lang.AssertionError: Must have exactly 1 <summary> tag expected:<1> but was:<2>
             at org.junit.Assert.fail(Assert.java:89)
             at dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest$testFastModelReturningNestedTagsIsCleanedByExtractor$1.invokeSuspend(CompactionIntegrityAdversarialTest.kt:236)

     CompactionIntegrityAdversarialTest > testFiveConsecutiveCompactionCyclesNeverNestSummaryTags FAILED
         java.lang.AssertionError: Cycle 2 must have exactly 1 <summary> tag expected:<1> but was:<2>
             at org.junit.Assert.fail(Assert.java:89)
             at dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest$testFiveConsecutiveCompactionCyclesNeverNestSummaryTags$1.invokeSuspend(CompactionIntegrityAdversarialTest.kt:163)

     CompactionIntegrityAdversarialTest > testPreExistingNestedSummaryInHistoryIsSanitizedIntoSingleTag FAILED
         java.lang.AssertionError: Must produce clean outer <summary> tag expected:<1> but was:<2>
             at org.junit.Assert.fail(Assert.java:89)
             at dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest$testPreExistingNestedSummaryInHistoryIsSanitizedIntoSingleTag$1.invokeSuspend(CompactionIntegrityAdversarialTest.kt:204)
     ```

2. **Code Inspection — Compaction Tag Leakage in `CompactionEngine.kt`**:
   - In `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt`, lines 211–230:
     ```kotlin
     val rawTurns = if (existingSummary != null) turnsToCompact.drop(1) else turnsToCompact
     ...
     // Deterministic fallback summary
     return buildDeterministicSummary(turnsToCompact, existingSummary)
     ```
     `rawTurns` drops the prior `MessageRole.SYSTEM` summary turn, but line 230 mistakenly passes `turnsToCompact` to `buildDeterministicSummary`.
   - In `buildDeterministicSummary` (lines 325–331):
     ```kotlin
     turnsToCompact.forEachIndexed { idx, msg ->
         val snippet = msg.content.take(80).replace("\n", " ")
         appendLine("- Turn ${idx + 1} [${msg.role}]: $snippet")
     ```
     Because `turnsToCompact[0]` is the previous system `<summary>` turn, `msg.content.take(80)` contains the literal `<summary>` tag, rendering `- Turn 1 [SYSTEM]: <summary> ...` inside the bullets of the new summary.
   - Consequently, in multi-cycle compactions, the summary string ends up with multiple unclosed `<summary>` tags (`<summary> ... - Turn 1 [SYSTEM]: <summary> ... </summary>`), compounding with each compaction cycle.

3. **Code Inspection — Fast-Model Tag Sanitization in `CompactionEngine.kt`**:
   - In `CompactionEngine.kt`, lines 303–310:
     ```kotlin
     if (text.contains("<summary>") && text.contains("</summary>")) {
         val body = text.substringAfter("<summary>").substringBefore("</summary>").trim()
         val headerLine = "Compressed session history ($totalHistoricalTurnsCount historical turns):"
         val content = if (body.startsWith("Compressed session history")) body else "$headerLine\n$body"
         "<summary>\n$content\nPreserved active state and decisions.\n</summary>"
     }
     ```
     If the model outputs nested tags (e.g. `<summary><summary>...</summary></summary>`), `substringAfter("<summary>")` and `substringBefore("</summary>")` leaves inner `<summary>` tags inside `body`, resulting in duplicated `<summary>` tags when re-wrapped.

4. **Code Inspection — Verified Correct Implementations**:
   - `AgyCloudCodeClient.kt`: Continuous parsing and extraction of `usageMetadata` (`promptTokenCount`, `candidatesTokenCount`, `totalTokenCount`) executes unconditionally before checking `candidates`, and emits `SseEvent.UsageUpdate`. `SseEvent.Finished` accurately forwards accumulated token counts even if arrival is split across chunks.
   - `NativeAgentEngine.kt`: `syncHistoryFromMessages` converts `MessageRole.SYSTEM` compaction summaries into a valid Google Cloud Code `user` context turn and `model` acknowledgment turn, avoiding 400 Bad Request schema errors from Cloud Code API.
   - `ChatViewModel.kt`:
     - `/compact`: invokes `compactionEngine.forceCompact` on `Dispatchers.Default`, applies compaction, updates UI state, saves to `SessionRepository`, and rewinds agent engine history via `processManager.rewindConversation`.
     - `/clear`: clears visual messages while strictly preserving cumulative token counts (`totalTokenCount`, `promptTokenCount`, `candidateTokens`) and session metadata (`id`, `title`, `model`, `effort`, `workspacePath`, `executionMode`, `createdAt`).
     - Post-turn automated trigger: `evaluateAutomatedCompaction` fires on `envelope.result?.status == "SUCCESS"` when `currentTokens >= 750_000L` and `messages.size > 4`.

5. **Integrity Violation Assessment**:
   - No hardcoded test IDs or results found in production source files.
   - No dummy facades or task bypasses found.
   - Implementation is genuine, but contains an unintended tag leakage / sanitization defect in recursive and multi-cycle compaction.

---

## 2. Logic Chain

1. **From Observation 1.4 & 1.5 (Correct Subsystems)**:
   - Continuous SSE accounting (F14), agent engine history synchronization, manual `/compact` and `/clear` with metadata preservation (F16), and post-turn turn completion triggers are properly and cleanly architected.
2. **From Observation 1.1, 1.2, 1.3 (Adversarial Test Failures)**:
   - When running sequential compaction cycles (e.g., 5 consecutive cycles in long-running sessions), `DefaultCompactionEngine` extracts `existingSummary = turnsToCompact[0].content` and computes `rawTurns = turnsToCompact.drop(1)`.
   - However, at line 230, `DefaultCompactionEngine` invokes `buildDeterministicSummary(turnsToCompact, existingSummary)` instead of `buildDeterministicSummary(rawTurns, existingSummary)`.
   - Because `turnsToCompact` still contains `turnsToCompact[0]` (the existing summary), line 326 extracts `msg.content.take(80)` which starts with `<summary>`.
   - As a result, the generated summary contains two `<summary>` tags: the outer root wrapper and the inner leaked tag from Turn 1.
   - In cycle 3, it leaks again, leading to exponential `<summary>` tag clutter and corrupted markdown formatting injected into `NativeAgentEngine.syncHistoryFromMessages`.
   - Similarly, in `requestModelSummary`, nested `<summary>` tags produced by the model are not stripped before re-wrapping.
3. **Conclusion on Verdict**:
   - Because 3 unit tests in `dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest` are actively failing and long-running sessions will suffer from corrupted recursive summaries, the implementation cannot be approved in its current state.
   - Therefore, the verdict MUST be **REQUEST_CHANGES**.

---

## 3. Caveats

- Tier 1 feature tests (`CompactionFeatureTest` and `SlashCommandFeatureTest`) and `CompactionThresholdAdversarialTest` all pass, because they only test a single compaction cycle or don't assert the exact tag count in recursive summaries. The bug manifests specifically during multi-cycle recursive compaction and when dealing with nested model tag output.
- Per review constraints, the reviewer does not edit the production implementation. The fix is delegated back to the worker.

---

## 4. Conclusion

**Verdict**: **REQUEST_CHANGES**

### Findings to Address:

#### [Major] Finding 1: Recursive Compaction Tag Leakage in `DefaultCompactionEngine`
- **Location**: `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt:230`
- **Why**: In `generateSummaryWithFallback`, `buildDeterministicSummary(turnsToCompact, existingSummary)` passes `turnsToCompact` instead of `rawTurns`. This causes the prior system summary message to be treated as Turn 1, printing `<summary>` into the bullet points and duplicating tags in the generated summary.
- **Suggestion**:
  1. Change line 230 to:
     ```kotlin
     return buildDeterministicSummary(rawTurns, existingSummary)
     ```
  2. In `buildDeterministicSummary`, sanitize `msg.content` so that any accidental `<summary>` or `</summary>` strings within message content are stripped or escaped:
     ```kotlin
     val sanitizedContent = msg.content.replace("<summary>", "").replace("</summary>", "")
     val snippet = sanitizedContent.take(80).replace("\n", " ")
     ```
  3. In `requestModelSummary` (lines 303–310), sanitize `body` to remove any internal/nested `<summary>` and `</summary>` tags before wrapping into the root `<summary>...</summary>` block:
     ```kotlin
     val cleanedBody = body.replace("<summary>", "").replace("</summary>", "").trim()
     ```

---

## 5. Verification Method

To independently verify the fix:
1. Run the failing test suite:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest"
   ```
   *Expected result after fix*: BUILD SUCCESSFUL, all 14 tests passing.
2. Run Tier 1 feature tests:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.CompactionFeatureTest" --tests "dev.borich.agydroid.tier1.SlashCommandFeatureTest"
   ```
   *Expected result*: BUILD SUCCESSFUL.
3. Run full test suite and assembly:
   ```bash
   ./gradlew testDebugUnitTest
   ./gradlew assembleDebug
   ```
   *Expected result*: Exit code 0, all tests pass.
