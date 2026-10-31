# Dispatch: Worker M4 (Context Window Compaction Engine Implementation)

**Role**: Worker M4 (`teamwork_preview_worker`)
**Milestone**: Milestone 4 — Context Window Compaction Engine (F14, F15, F16)
**Working Directory**: `/home/ametist1337/projects/agydroid/.agents/teamwork/worker_m4`
**Sources of Truth**:
- `/home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md` (MUST READ FIRST)
- `/home/ametist1337/projects/agydroid/PROJECT.md` (§ Feature Inventory F14-F16, § Interface Contracts)
- `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m4_1/handoff.md` (Token accounting & usage tracking)
- `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m4_2/handoff.md` (Compaction threshold & orchestration blueprint)
- `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m4_3/handoff.md` (Summarization engine & /compact /clear wiring)

**Files Owned Exclusively**:
1. `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt` (CREATE)
2. `app/src/main/java/dev/borich/agydroid/model/Models.kt` (MODIFY: TokenAccounting fields `utilizationPercent`, `isThresholdReached`, CompactionState)
3. `app/src/main/java/dev/borich/agydroid/daemon/AgyCloudCodeClient.kt` (MODIFY: continuous usage extraction)
4. `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt` (MODIFY: syncHistoryFromMessages SYSTEM role handling)
5. `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt` (MODIFY: genuine compactCurrentSession, clearCurrentSession metadata preservation, automated turn compaction check)
6. `app/src/test/java/dev/borich/agydroid/compaction/CompactionProductionUnitTest.kt` (CREATE: production test suite)

**Mandatory Integrity Warning**:
DO NOT CHEAT. All implementations must be genuine. DO NOT hardcode test results, create dummy/facade implementations, or circumvent the intended task. A teamwork_preview_auditor will independently verify your work. Integrity violations WILL be detected and your work WILL be rejected.

**Verification Requirements**:
- Execute `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.compaction.CompactionProductionUnitTest"`
- Execute `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.CompactionFeatureTest"`
- Execute `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.SlashCommandFeatureTest"`
- Execute `./gradlew testDebugUnitTest` (all tests passing)
- Execute `./gradlew assembleDebug` (Exit code 0, APK generated)
- Produce detailed handoff report in `/home/ametist1337/projects/agydroid/.agents/teamwork/worker_m4/handoff.md`.


## 2026-10-31T11:07:02Z
You are Worker M4 for Milestone 4 (Context Window Compaction Engine).
Read your working directory DISPATCH.md at `/home/ametist1337/projects/agydroid/.agents/teamwork/worker_m4/DISPATCH.md`.
Read `/home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md` (mandatory source of truth).
Read `/home/ametist1337/projects/agydroid/PROJECT.md` (§ Feature Inventory F14-F16).
Read Explorer blueprints:
- `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m4_1/handoff.md`
- `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m4_2/handoff.md`
- `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m4_3/handoff.md`

MANDATORY INTEGRITY WARNING:
DO NOT CHEAT. All implementations must be genuine. DO NOT hardcode test results, create dummy/facade implementations, or circumvent the intended task. A teamwork_preview_auditor will independently verify your work. Integrity violations WILL be detected and your work WILL be rejected.

Files owned exclusively:
1. `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt` (Create full implementation with DefaultCompactionEngine, CompactionState, CompactionResult, CompactionEngine interface matching test contracts)
2. `app/src/main/java/dev/borich/agydroid/model/Models.kt` (Update TokenAccounting with utilizationPercent, isThresholdReached, and add CompactionState if needed)
3. `app/src/main/java/dev/borich/agydroid/daemon/AgyCloudCodeClient.kt` (Continuous usageMetadata extraction and SseEvent.UsageUpdate)
4. `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt` (Handle MessageRole.SYSTEM summary in syncHistoryFromMessages)
5. `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt` (Genuine compactCurrentSession, clearCurrentSession metadata preservation, automated turn compaction check)
6. `app/src/test/java/dev/borich/agydroid/compaction/CompactionProductionUnitTest.kt` (Create production unit tests)
