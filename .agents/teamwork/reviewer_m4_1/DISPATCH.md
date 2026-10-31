# Dispatch: Reviewer M4-1 (Compaction Architecture & Threshold Logic Reviewer)

**Role**: Reviewer M4-1 (`teamwork_preview_reviewer`)
**Milestone**: Milestone 4 — Context Window Compaction Engine
**Target**: Review `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt` and `app/src/main/java/dev/borich/agydroid/model/Models.kt`.
**Working Directory**: `/home/ametist1337/projects/agydroid/.agents/teamwork/reviewer_m4_1`
**Sources of Truth**:
- `/home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md` (MUST READ FIRST)
- `/home/ametist1337/projects/agydroid/PROJECT.md` (§ Feature Inventory F14-F16, § Interface Contracts)
- `/home/ametist1337/projects/agydroid/.agents/teamwork/worker_m4/handoff.md`

**Review Scope**:
1. Verify `DefaultCompactionEngine` threshold logic: 1M token ceiling (1,048,576), low-watermark trigger (750,000 tokens), 85% danger zone calculation.
2. Verify history slicing: exactly 4 recent turns (`targetKeepTurns`) preserved verbatim; older turns compressed into structured `<summary>`.
3. Verify concurrency & debounce: `Mutex` protection against concurrent compactions, 5,000ms debounce cooldown, history fingerprinting.
4. Verify fallback behavior: automatic switch to deterministic structural summarizer when offline or API call fails.
5. Execute independent test runs (`./gradlew testDebugUnitTest --tests "dev.borich.agydroid.compaction.CompactionProductionUnitTest"` and `./gradlew assembleDebug`).
6. Deliver handoff report with explicit verdict (**APPROVE** or **REQUEST_CHANGES**) in `/home/ametist1337/projects/agydroid/.agents/teamwork/reviewer_m4_1/handoff.md`.
