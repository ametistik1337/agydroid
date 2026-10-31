# Handoff Report: Challenger M4-2 (Summarization Integrity & /clear Metadata Adversarial Challenger)

**Role**: Challenger M4-2 (`teamwork_preview_challenger`)  
**Milestone**: Milestone 4 — Context Window Compaction Engine  
**Verdict**: **REQUEST_CHANGES**  

---

## 1. Observation

1. **Test Execution Command & Failure**:
   Executed command:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest"
   ```
   Result: `BUILD FAILED` with exit code 1.
   Test suite report at `app/build/test-results/testDebugUnitTest/TEST-dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest.xml`:
   `tests="14" skipped="0" failures="3" errors="0"`:
   - `testFiveConsecutiveCompactionCyclesNeverNestSummaryTags`:
     ```
     java.lang.AssertionError: Cycle 2 must have exactly 1 <summary> tag expected:<1> but was:<2>
         at org.junit.Assert.assertEquals(Assert.java:120)
         at dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest.testFiveConsecutiveCompactionCyclesNeverNestSummaryTags(CompactionIntegrityAdversarialTest.kt:140)
     ```
   - `testPreExistingNestedSummaryInHistoryIsSanitizedIntoSingleTag`:
     ```
     java.lang.AssertionError: Must produce clean outer <summary> tag expected:<1> but was:<3>
         at org.junit.Assert.assertEquals(Assert.java:120)
         at dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest.testPreExistingNestedSummaryInHistoryIsSanitizedIntoSingleTag(CompactionIntegrityAdversarialTest.kt:188)
     ```
   - `testFastModelReturningNestedTagsIsCleanedByExtractor`:
     ```
     java.lang.AssertionError: Must have exactly 1 <summary> tag expected:<1> but was:<2>
         at org.junit.Assert.assertEquals(Assert.java:120)
         at dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest.testFastModelReturningNestedTagsIsCleanedByExtractor(CompactionIntegrityAdversarialTest.kt:211)
     ```

2. **Passing Test Observations**:
   11 out of 14 adversarial tests passed cleanly:
   - `testFallbackPreservesPriorSummaryMarkerWhenExistingSummaryPresent` (PASSED)
   - `testFastModelEmptyOrBlankTextDeltaTriggersDeterministicFallback` (PASSED)
   - `testRepeatedClearCallsAcrossTurnsPreserveCumulativeTokensInHarness` (PASSED)
   - `testUsageMetadataWithMissingTotalTokenCountCalculatesSum` (PASSED)
   - `testFastModelReturningTextWithoutTagsIsAutomaticallyWrapped` (PASSED)
   - `testStandaloneUsageMetadataWithoutCandidatesEmitsUsageUpdateAndPreservesInFinished` (PASSED)
   - `testFastModelNetworkExceptionTriggersDeterministicFallbackWithoutFailure` (PASSED)
   - `testClearPreservesAllAgentSessionMetadataFields` (PASSED)
   - `testGeneratedSummaryStrictlyEnclosesTagsUnderVaryingHistorySizes` (PASSED)
   - `testIntermediateUsageUpdatesEmitMonotonicallyIncreasingTokens` (PASSED)
   - `testUserContentContainingXmlTagsDoesNotCorruptSummaryStructure` (PASSED)

3. **Code Inspection of Vulnerable Sites**:
   - In `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt:229`:
     ```kotlin
     // Check for existing summary block in older turns (recursive compaction)
     val existingSummary = if (turnsToCompact.isNotEmpty() &&
         turnsToCompact[0].role == MessageRole.SYSTEM &&
         turnsToCompact[0].content.contains("<summary>")
     ) {
         turnsToCompact[0].content
     } else null

     val rawTurns = if (existingSummary != null) turnsToCompact.drop(1) else turnsToCompact
     ...
     // Deterministic fallback summary
     return buildDeterministicSummary(turnsToCompact, existingSummary)
     ```
     Line 229 calls `buildDeterministicSummary(turnsToCompact, existingSummary)` passing `turnsToCompact` rather than `rawTurns`.
   - In `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt:325-328`:
     ```kotlin
     turnsToCompact.forEachIndexed { idx, msg ->
         val snippet = msg.content.take(80).replace("\n", " ")
         appendLine("- Turn ${idx + 1} [${msg.role}]: $snippet")
     ```
     Because `turnsToCompact[0]` is the older `SYSTEM` summary turn, its content starts with `<summary>`. The snippet `- Turn 1 [SYSTEM]: <summary> Compressed session history...` is printed verbatim inside the new `<summary>...</summary>` block.
   - In `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt:304`:
     ```kotlin
     if (text.contains("<summary>") && text.contains("</summary>")) {
         val body = text.substringAfter("<summary>").substringBefore("</summary>").trim()
         val headerLine = "Compressed session history ($totalHistoricalTurnsCount historical turns):"
         val content = if (body.startsWith("Compressed session history")) body else "$headerLine\n$body"
         "<summary>\n$content\nPreserved active state and decisions.\n</summary>"
     ```
     `substringAfter("<summary>")` only drops the first occurrence of `<summary>`. If the model emits nested tags, the interior `<summary>` tag remains in `body` and gets wrapped in outer tags, yielding duplicate/nested tags.

---

## 2. Logic Chain

1. **Failure Root Cause 1 (Deterministic Fallback Re-Embedding Prior Summary)**:
   - Based on Obs 1.3, `DefaultCompactionEngine` identifies `existingSummary = turnsToCompact[0].content` and creates `rawTurns = turnsToCompact.drop(1)`.
   - However, at line 229 it passes `turnsToCompact` instead of `rawTurns` into `buildDeterministicSummary`.
   - In `buildDeterministicSummary`, it iterates over `turnsToCompact`, extracting the first 80 characters of `msg.content`. For turn 1, `msg.content` is the prior `<summary>...` message.
   - This causes `- Turn 1 [SYSTEM]: <summary>...` to be written directly into the new summary body.
   - Therefore, after 1 compaction cycle, the output has 1 tag. After 2 cycles, the output has 2 `<summary>` tags. After N cycles, the tags multiply linearly/exponentially.
   - This directly breaks Requirement F15 and the dispatch mandate: *"Recursive prior summary merging: running multiple sequential compactions ensures older `<summary>` text is extracted and merged rather than nested exponentially (`<summary><summary>...`)"*.

2. **Failure Root Cause 2 (Model Tag Sanitizer Incompleteness)**:
   - Based on Obs 1.3 (lines 304–307), `requestModelSummary` extracts the string between the first `<summary>` and the last/first `</summary>`.
   - If the LLM generates nested tags (e.g. `<summary><summary>content</summary></summary>`), the extracted `body` still retains the second `<summary>`.
   - Wrapping it with `"<summary>\n$content\nPreserved active state and decisions.\n</summary>"` leaves 2 opening tags in the final summary.

3. **Required Fixes for Worker M4**:
   - Fix 1: In `CompactionEngine.kt:229`, pass `rawTurns` instead of `turnsToCompact`:
     ```kotlin
     return buildDeterministicSummary(rawTurns, existingSummary)
     ```
   - Fix 2: In `CompactionEngine.kt:320-335` (`buildDeterministicSummary`), sanitize message snippets so they cannot inject literal `<summary>` or `</summary>` tags into the output:
     ```kotlin
     val sanitizedContent = msg.content.replace("<summary>", "").replace("</summary>", "")
     val snippet = sanitizedContent.take(80).replace("\n", " ")
     ```
   - Fix 3: In `CompactionEngine.kt:304` (`requestModelSummary`), sanitize `body` to strip any interior `<summary>` or `</summary>` tags before wrapping:
     ```kotlin
     val cleanBody = body.replace("<summary>", "").replace("</summary>", "").trim()
     ```

---

## 3. Caveats

- **Scope Adherence**: In accordance with the Challenger role and Key Constraints, no implementation files (`CompactionEngine.kt`, etc.) were edited by Challenger M4-2.
- **Robustness in Other Areas**: Token preservation on `/clear` (both in `AgentSessionHarness` and `AgentSession` metadata), standalone `usageMetadata` SSE extraction in `AgyCloudCodeClient`, and deterministic fallback upon network error were verified and are fully functioning.

---

## 4. Conclusion

Milestone 4 (Context Window Compaction Engine) cannot be approved until the recursive summary nesting defects are resolved.
- **Verdict**: **REQUEST_CHANGES**
- **Action Required from Worker M4**:
  1. Update `DefaultCompactionEngine.generateSummaryWithFallback` to pass `rawTurns` instead of `turnsToCompact` to `buildDeterministicSummary`.
  2. Strip interior `<summary>` and `</summary>` tags in `requestModelSummary` and `buildDeterministicSummary`.
  3. Re-run `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest"` to achieve 14/14 passing tests.

---

## 5. Verification Method

To reproduce the failures and verify the subsequent fix:

1. **Run the Adversarial Test Suite**:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest"
   ```
   *Current state*: 14 tests completed, 3 failed.
   *Target state after fix*: 14 tests completed, 0 failed.

2. **Inspect Test Output**:
   Check `app/build/test-results/testDebugUnitTest/TEST-dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest.xml`.
