# Test Infrastructure — agydroid

## Overview
This document specifies the testing architecture, runner configuration, contract specifications, and test suite hierarchy for Google Antigravity subsystems in `agydroid`.

---

## 1. Test Architecture & Frameworks
- **Runner**: JUnit 4 (`junit:junit:4.13.2`)
- **Coroutines & Asynchronous Testing**: `kotlinx-coroutines-test:1.8.0` via `runTest`, `async`, `CompletableDeferred`
- **Mocking & Isolation**: `io.mockk:mockk:1.13.10` and pure Kotlin in-memory contract doubles
- **Serialization & JSON-RPC**: `com.google.code.gson:gson:2.10.1`

---

## 2. Directory Layout
```
app/src/test/java/dev/borich/agydroid/
├── contract/                       # Interface contracts & protocol models
│   ├── SlashCommandContracts.kt    # SlashCommand, SlashCommandHandler, SlashCommandRegistry, UsageTelemetry
│   ├── ExecutionModeContracts.kt   # ExecutionMode (AUTO, PLAN, ACCEPT_EDITS), ModeEnforcer, ToolApprovalGate
│   ├── McpContracts.kt             # JSON-RPC 2.0 (Request, Response, Error), McpTransport, McpServer, McpToolConverter
│   └── CompactionContracts.kt      # TokenAccounting (1M window), CompactionResult, CompactionEngine
├── harness/                        # In-memory test doubles & simulation engines
│   ├── InMemoryToolApprovalGate.kt # Coroutine CompletableDeferred suspension & approval gate
│   ├── StandardCompactionEngine.kt # 1M context evaluation, 750k-800k threshold, <summary> generation, 4-turn retention
│   ├── McpServersAndTransport.kt   # MockMcpTransport & NativeMobileMcpServer (read_file, write_file, list_dir, run_command)
│   ├── McpClientManager.kt         # Dynamic tool aggregator and Cloud Code tools schema converter
│   └── AgentSessionHarness.kt      # Integrated simulation harness binding slash, modes, approvals, MCP, and compaction
├── tier1/                          # Tier 1: Feature Coverage (Happy Path F1–F16)
│   ├── SlashCommandFeatureTest.kt  # Tests F1, F2, F3: autocomplete on '/', instant vs parametric, /usage telemetry, /clear
│   ├── ExecutionModeFeatureTest.kt # Tests F4–F8: AUTO, PLAN, ACCEPT_EDITS, gate suspension, approve/reject, write blocking
│   ├── McpClientFeatureTest.kt     # Tests F9–F13: JSON-RPC models, Native mobile tools, schema conversion, multi-server dispatch
│   └── CompactionFeatureTest.kt    # Tests F14–F16: continuous token accounting, 750k threshold trigger, 4-turn retention, /compact
├── tier2/                          # Tier 2: Boundary & Corner Cases
│   └── BoundaryAndCornerCasesTest.kt # Edge cases: 749,999 vs 750,000 tokens, 1M ceiling, empty '/', malformed RPC, gate concurrency
├── tier3/                          # Tier 3: Cross-Feature Combinations
│   └── CrossFeatureCombinationTest.kt# Combinations: /plan mode switch with read-only guard, /usage during streaming, /compact mid-tool
├── tier4/                          # Tier 4: Real-World Scenarios
│   └── AutonomousCodingSessionE2ETest.kt # Multi-turn autonomous coding session with tool approvals, slash monitoring, and compaction
└── existing/                       # Existing Code Unit Tests
    └── AgyModelsAndCloudCodeUnitTest.kt  # Unit tests for Models.kt and AgyCloudCodeClient utility functions
```

---

## 3. Test Suites Inventory

| Suite | File | Tests | Focus Areas |
|---|---|---|---|
| **Tier 1** | `SlashCommandFeatureTest.kt` | 6 | Autocomplete popup trigger on `/`, all 5 standard commands, instant vs parametric, `/usage` telemetry extraction, `/clear` metadata preservation |
| **Tier 1** | `ExecutionModeFeatureTest.kt` | 7 | Mode models (`AUTO`, `PLAN`, `ACCEPT_EDITS`), TopAppBar badge text, read-only guard in `PLAN`, coroutine suspension in `ACCEPT_EDITS`, approve/reject cycles |
| **Tier 1** | `McpClientFeatureTest.kt` | 6 | JSON-RPC 2.0 serialization, native mobile tools (`read_file`, `write_file`, `list_dir`, `run_command`), Cloud Code schema conversion, dynamic multi-server dispatch |
| **Tier 1** | `CompactionFeatureTest.kt` | 5 | TokenAccounting against 1,048,576 ceiling, automated background compaction threshold at 750,000 tokens, retention of recent 4 turns, `<summary>` generation, manual `/compact` |
| **Tier 2** | `BoundaryAndCornerCasesTest.kt` | 17 | Boundary tokens (749,999 vs 750,000), 1M ceiling, empty `/`, whitespace handling, unknown commands, malformed JSON-RPC, approval gate idempotency, concurrent approvals |
| **Tier 3** | `CrossFeatureCombinationTest.kt` | 5 | `/plan` command switching mode dynamically, `/usage` modal during streaming, `/compact` during tool execution, `ACCEPT_EDITS` gating MCP tools |
| **Tier 4** | `AutonomousCodingSessionE2ETest.kt` | 1 | Full multi-turn autonomous coding session: `/goal` setup, architecture planning, `ACCEPT_EDITS` tool approval, continuous token accumulation past 750k, automated background compaction |
| **Unit** | `AgyModelsAndCloudCodeUnitTest.kt` | 8 | Existing production methods: `isModelSelected`, `modelSupportsEffort`, `effectiveToolSummary`, `isInternalOrService`, `filterAndSortModels` |
| **Total** | **8 Test Suites** | **55 Tests** | **100% Pass Rate** |

---

## 4. Execution Commands

### Run All Unit and E2E Tests
```bash
./gradlew testDebugUnitTest
```

### Run Specific Test Suite
```bash
./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.*"
./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier4.AutonomousCodingSessionE2ETest"
```

### View Test Reports
- HTML Report: `app/build/reports/tests/testDebugUnitTest/index.html`
- XML Results: `app/build/test-results/testDebugUnitTest/`

---

## 5. Implementation Bug Escalation Guidelines
When tests discover defects in implementation files:
1. Do not modify production application code (`app/src/main/`).
2. Log the exact file, line number, compiler error / stack trace, and reproduction step in `handoff.md`.
3. Notify the implementing worker or orchestrator via `send_message`.
