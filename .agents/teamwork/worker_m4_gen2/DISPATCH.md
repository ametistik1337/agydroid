# Dispatch: Worker M4 Gen 2 (Fix Summary Tag Nesting & Sanitization)

**Role**: Worker M4 Gen 2 (`teamwork_preview_worker`)
**Milestone**: Milestone 4 — Context Window Compaction Engine
**Target File Owned Exclusively**:
- `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt`

**Sources of Truth**:
- `/home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md` (MUST READ FIRST)
- `/home/ametist1337/projects/agydroid/.agents/teamwork/challenger_m4_2/handoff.md` (MUST READ: contains exact defect analysis and failed test assertions)

**Task**:
1. Fix `buildDeterministicSummary` call at line 229:
   Change `return buildDeterministicSummary(turnsToCompact, existingSummary)` to:
   `return buildDeterministicSummary(rawTurns, existingSummary)`
   so that older `<summary>` system turns are not re-embedded as historical messages in subsequent cycles.
2. In `buildDeterministicSummary`, sanitize `msg.content` before taking snippet:
   Strip any `<summary>` or `</summary>` tags from individual turn snippets.
3. In `requestModelSummary`, sanitize the extracted `body` by removing any interior `<summary>` or `</summary>` tags before wrapping with outer tags.
4. Run:
   `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest"`
   Verify that all 14 tests pass (0 failures).
5. Run:
   `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.compaction.CompactionProductionUnitTest"`
   `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.CompactionFeatureTest"`
   `./gradlew assembleDebug`
6. Write completion report to `/home/ametist1337/projects/agydroid/.agents/teamwork/worker_m4_gen2/handoff.md`.

**Mandatory Integrity Warning**:
DO NOT CHEAT. All implementations must be genuine. DO NOT hardcode test results, create dummy/facade implementations, or circumvent the intended task. A teamwork_preview_auditor will independently verify your work. Integrity violations WILL be detected and your work WILL be rejected.


## 2026-10-31T11:32:58Z
You are Worker M4 Gen 2 for Milestone 4 (Context Window Compaction Engine).
Read your working directory DISPATCH.md at `/home/ametist1337/projects/agydroid/.agents/teamwork/worker_m4_gen2/DISPATCH.md`.
Read `/home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md`.
Read `/home/ametist1337/projects/agydroid/.agents/teamwork/challenger_m4_2/handoff.md` (contains the exact bug and failed assertions in CompactionIntegrityAdversarialTest).

MANDATORY INTEGRITY WARNING:
DO NOT CHEAT. All implementations must be genuine. DO NOT hardcode test results, create dummy/facade implementations, or circumvent the intended task. A teamwork_preview_auditor will independently verify your work. Integrity violations WILL be detected and your work WILL be rejected.

File owned exclusively:
- `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt`

Fix the tag duplication bug in `CompactionEngine.kt`:
1. Line 229: Pass `rawTurns` instead of `turnsToCompact` to `buildDeterministicSummary`.
2. Sanitize `msg.content` in `buildDeterministicSummary` by stripping `<summary>` and `</summary>`.
3. In `requestModelSummary`, strip any interior `<summary>` and `</summary>` tags from `body` before wrapping.
4. Verify by running `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.challenger.CompactionIntegrityAdversarialTest"` (all 14 tests must pass).
5. Run `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.compaction.CompactionProductionUnitTest"` and `./gradlew assembleDebug`.
6. Deliver your handoff report to `/home/ametist1337/projects/agydroid/.agents/teamwork/worker_m4_gen2/handoff.md` and message the parent orchestrator.
