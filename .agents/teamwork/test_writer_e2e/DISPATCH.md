# Dispatch: E2E Test Suite Creation (Tiers 1-4)

## Objective
Design and implement the E2E test suite for agydroid covering all features in `PROJECT.md § Feature Inventory` (F1–F16).
Follow the 4-tier methodology:
- Tier 1: Feature Coverage (happy-path tests for each feature: slash commands, execution modes, MCP client, compaction threshold).
- Tier 2: Boundary & Corner Cases (empty commands, unknown commands, token threshold edge cases e.g. 749,999 vs 750,000, 1M token ceiling, invalid MCP JSON-RPC messages, root process failures).
- Tier 3: Cross-Feature Combinations (slash command /plan with execution mode switch, /usage during streaming, /compact during tool execution, accept-edits with MCP tool calls).
- Tier 4: Real-World Scenarios (full multi-turn autonomous coding session with tool approvals, slash command monitoring, and background compaction).

Produce `TEST_INFRA.md` at `/home/ametist1337/projects/agydroid/TEST_INFRA.md`.
Write unit/integration test files under `app/src/test/java/dev/borich/agydroid/`.
Ensure `./gradlew testDebugUnitTest` compiles and executes the test cases.
When complete, write `TEST_READY.md` at `/home/ametist1337/projects/agydroid/TEST_READY.md`.

## Mandatory Reading
- ORIGINAL_REQUEST.md: /home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md
- PROJECT.md: /home/ametist1337/projects/agydroid/PROJECT.md

## Scope & Boundaries
- Only create test files and `TEST_INFRA.md` / `TEST_READY.md`. Do not implement production app features.


## 2026-10-31T04:11:01Z
[Message] sender=251672ba-1d6f-4660-91c1-cc74726c7240 priority=MESSAGE_PRIORITY_HIGH
You are the E2E Test Suite Writer.
Read your dispatch file at: /home/ametist1337/projects/agydroid/.agents/teamwork/test_writer_e2e/DISPATCH.md
Read ORIGINAL_REQUEST.md at: /home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md
Read PROJECT.md at: /home/ametist1337/projects/agydroid/PROJECT.md
Working directory: /home/ametist1337/projects/agydroid/.agents/teamwork/test_writer_e2e
Project root: /home/ametist1337/projects/agydroid

Scope & Boundaries:
- Create TEST_INFRA.md at /home/ametist1337/projects/agydroid/TEST_INFRA.md following the Project Pattern template.
- Implement comprehensive unit and E2E test suites in app/src/test/java/dev/borich/agydroid/ covering Tiers 1-4 for all features in PROJECT.md (Slash commands, Execution modes, MCP client, Compaction engine).
- If needed, configure test dependencies in app/build.gradle.kts (e.g. junit:junit:4.13.2, org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.0, io.mockk:mockk:1.13.10).
- Run and verify `./gradlew testDebugUnitTest` passes.
- When done, write TEST_READY.md at /home/ametist1337/projects/agydroid/TEST_READY.md.
Write handoff report to /home/ametist1337/projects/agydroid/.agents/teamwork/test_writer_e2e/handoff.md and notify parent with send_message.
