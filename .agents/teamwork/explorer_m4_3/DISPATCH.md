# Dispatch: Explorer M4-3 (Summarization Engine & /compact /clear Wiring)

**Role**: Explorer M4-3 (`teamwork_preview_explorer`)
**Milestone**: Milestone 4 — Context Window Compaction Engine
**Target**: Fast model summarization prompt, structured `<summary>` block schema, recent turns preservation (last 4-6 turns), manual `/compact` and `/clear` metadata preservation.
**Working Directory**: `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m4_3`
**Source of Truth**:
- `/home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md` (MUST READ FIRST)
- `/home/ametist1337/projects/agydroid/PROJECT.md` (§ Feature Inventory F14-F16, Architecture)
- `app/src/main/java/dev/borich/agydroid/data/AgyCloudCodeClient.kt`
- `app/src/main/java/dev/borich/agydroid/ui/ChatViewModel.kt`
- `app/src/main/java/dev/borich/agydroid/ui/components/SlashCommandPalette.kt`

**Task**:
1. Design the fast-model summarization prompt and strategy (summarize turns older than the last 4-6 messages into a compact `<summary>` markdown block containing Goals, Decisions, File State, and Key Facts).
2. Design the history slicing algorithm: preserve system prompt, prepend existing `<summary>` context if previously compacted, compress intermediate turns, and keep recent turns intact.
3. Wire manual `/compact` slash command to immediately invoke compaction on demand.
4. Wire `/clear` slash command to wipe visual message history while retaining token accounting and session metadata.
5. Provide precise Kotlin implementation specifications, prompt templates, and unit test strategies in `handoff.md`.

## 2026-10-31T10:58:48Z
You are Explorer M4-3 for Milestone 4 (Context Window Compaction Engine).
Read your working directory DISPATCH.md at `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m4_3/DISPATCH.md`.
Read `/home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md` (mandatory source of truth).
Read `/home/ametist1337/projects/agydroid/PROJECT.md` (§ Feature Inventory F14-F16).
Investigate fast-model summarization prompt, structured <summary> block generation, history slicing (preserving last 4-6 turns and system prompt), manual /compact execution, and /clear metadata retention.
Deliver your findings and concrete implementation blueprint in `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m4_3/handoff.md`.
Communicate your completion back to parent orchestrator via send_message.
