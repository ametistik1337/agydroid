# Dispatch: Milestone 1 Worker (Slash Commands & /usage Modal)

## Objective
Implement Milestone 1 (F1, F2, F3) for agydroid based on Explorer 1, Explorer 2, and Explorer 3 handoff reports:
1. Floating Slash Commands Autocomplete Popup (`/usage`, `/compact`, `/clear`, `/plan`, `/goal`) above `PromptInputBar` triggered on `/`.
2. Instant tap execution for `/usage`, `/compact`, `/clear`, `/plan`; parametric population with syntax hint for `/goal <objective>`.
3. `/usage` Drift Shell RS Telemetry Modal (`UsageModalDialog.kt`) showing active Google account, live token metrics (`promptTokenCount`, `candidatesTokenCount`, `totalTokenCount`), 1M context bar with ~750k threshold marker, turn counts, and quota percentages.
4. ViewModel command dispatching, state bindings in `ChatUiState`, and `/clear` conversation clearing with metadata preservation.

## Mandatory Reading & Input Information
- ORIGINAL_REQUEST.md: /home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md
- PROJECT.md: /home/ametist1337/projects/agydroid/PROJECT.md
- Explorer 1 Report: /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m1_1/handoff.md
- Explorer 2 Report: /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m1_2/handoff.md
- Explorer 3 Report: /home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m1_3/handoff.md

## Write Ownership (Exclusively Owned Files)
- `app/src/main/java/dev/borich/agydroid/model/SlashCommands.kt`
- `app/src/main/java/dev/borich/agydroid/model/ExecutionMode.kt`
- `app/src/main/java/dev/borich/agydroid/model/Models.kt`
- `app/src/main/java/dev/borich/agydroid/ui/components/SlashCommandAutocomplete.kt`
- `app/src/main/java/dev/borich/agydroid/ui/components/UsageModalDialog.kt`
- `app/src/main/java/dev/borich/agydroid/ui/components/PromptInputBar.kt`
- `app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt`
- `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`
- `app/src/main/res/values/strings.xml`

## Verification Requirements
- Worker MUST run `./gradlew assembleDebug` and verify exit code 0.
- Worker MUST document build commands and outputs in `handoff.md`.

## Mandatory Integrity Warning
DO NOT CHEAT. All implementations must be genuine. DO NOT hardcode test results, create dummy/facade implementations, or circumvent the intended task. A teamwork_preview_auditor will independently verify your work. Integrity violations WILL be detected and your work WILL be rejected.

## 2026-10-31T04:17:26Z
Task: Milestone 1 Worker (Slash Commands & /usage Modal)
Exclusive write ownership:
- app/src/main/java/dev/borich/agydroid/model/SlashCommands.kt
- app/src/main/java/dev/borich/agydroid/model/ExecutionMode.kt
- app/src/main/java/dev/borich/agydroid/model/Models.kt
- app/src/main/java/dev/borich/agydroid/ui/components/SlashCommandAutocomplete.kt
- app/src/main/java/dev/borich/agydroid/ui/components/UsageModalDialog.kt
- app/src/main/java/dev/borich/agydroid/ui/components/PromptInputBar.kt
- app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt
- app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt
- app/src/main/res/values/strings.xml
Verification: ./gradlew assembleDebug exit code 0
