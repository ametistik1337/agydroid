# Dispatch: Explorer M4-2 (Threshold & Compaction Orchestration)

**Role**: Explorer M4-2 (`teamwork_preview_explorer`)
**Milestone**: Milestone 4 — Context Window Compaction Engine
**Target**: Compaction triggering logic, 1M token ceiling (1,048,576), 750k-800k threshold evaluation, background non-blocking execution, state transitions, and UI indicators.
**Working Directory**: `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m4_2`
**Source of Truth**:
- `/home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md` (MUST READ FIRST)
- `/home/ametist1337/projects/agydroid/PROJECT.md` (§ Feature Inventory F14-F16, Architecture)
- `app/src/main/java/dev/borich/agydroid/engine/NativeAgentEngine.kt`
- `app/src/main/java/dev/borich/agydroid/ui/ChatViewModel.kt`

**Task**:
1. Investigate the compaction threshold formula: ceiling = 1,048,576 tokens; low-watermark trigger = 750,000 tokens; high-watermark = 800,000 tokens (75%-80% capacity).
2. Design `CompactionEngine` lifecycle and state machine (`IDLE`, `EVALUATING`, `COMPACTING`, `COMPACTED`, `FAILED`).
3. Ensure compaction runs asynchronously in background coroutines without blocking message input or UI rendering.
4. Define error handling, retry policy, and debounce mechanisms to prevent repeated/oscillating compaction calls.
5. Provide precise Kotlin contracts, class structures, and interaction patterns in `handoff.md`.


## 2026-10-31T10:58:48Z
You are Explorer M4-2 for Milestone 4 (Context Window Compaction Engine).
Read your working directory DISPATCH.md at `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m4_2/DISPATCH.md`.
Read `/home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md` (mandatory source of truth).
Read `/home/ametist1337/projects/agydroid/PROJECT.md` (§ Feature Inventory F14-F16).
Investigate compaction threshold logic (1,048,576 ceiling, 750k-800k threshold / 75-80%), background coroutine orchestration, CompactionEngine state machine, debounce, and non-blocking UI behavior.
Deliver your findings and concrete implementation blueprint in `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m4_2/handoff.md`.
Communicate your completion back to parent orchestrator via send_message.
