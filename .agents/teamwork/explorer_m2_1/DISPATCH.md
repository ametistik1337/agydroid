# Dispatch: Milestone 2 Explorer 1 (UI Mode Picker & TopAppBar Badge)

## Objective
Analyze and detail UI components for Milestone 2:
1. Drift Shell RS 3-Segment Spring Sliding Pill Mode Picker:
   - Add to Model Selection bottom sheet in `MainActivity.kt` (lines 920-1050).
   - Modes: `AUTO` (Авто), `PLAN` (План), `ACCEPT_EDITS` (Подтверждение).
   - Follow the existing reference implementation of Reasoning Effort in lines 956-1037: `animateFloatAsState` with `spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow)`, `BoxWithConstraints`, R=5dp container, R=4dp sliding pill.
2. TopAppBar Active Mode Pill Badge:
   - In `MainActivity.kt` TopAppBar (lines 694-730) next to `Text("agydroid")`.
   - Distinct badges: `AUTO` (accent outline), `PLAN` (purple outline), `EDIT` (amber outline).
   - Tapping the badge opens the Model/Mode selection sheet.

## Mandatory Reading
- ORIGINAL_REQUEST.md: /home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md
- PROJECT.md: /home/ametist1337/projects/agydroid/PROJECT.md
- Survey handoff: /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_survey_1/handoff.md

## Scope & Boundaries
- READ-ONLY. Do not modify implementation files.
- Provide exact line numbers, code snippets, and Drift Shell RS styling tokens.
- Write handoff report to `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m2_1/handoff.md`.
