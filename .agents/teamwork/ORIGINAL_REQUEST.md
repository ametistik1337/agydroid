# Original User Request

## Initial Request — 2026-10-31T04:01:02Z

Comprehensive port of core Google Antigravity (agy) subsystems to agydroid: interactive slash commands engine (/usage, /plan, /compact, /goal, /clear), execution modes (auto, plan, accept-edits) in the model selector sheet with tool approval modals, hybrid Model Context Protocol (MCP) client (native Kotlin + root stdio/SSE runner), and 1M-token background context compaction (calibrated to ~750k-800k tokens).

Working directory: /home/ametist1337/projects/agydroid
Integrity mode: development

Requested team: Full multi-agent team (Engineering + Reverse Architecture)

## Requirements

### R1. Slash Commands Engine & Floating Autocomplete with /usage Modal
- Floating Drift Shell RS command suggestions popup above PromptInputBar when / is typed:
  - /usage: Displays sleek Drift Shell RS mini-window/modal showing active account, live token metrics (promptTokenCount, candidatesTokenCount, totalTokenCount), session turn counts, and quota percentages extracted from API usageMetadata.
  - /compact: Manually triggers structured context compaction at any time.
  - /clear: Clears conversation message turns while preserving session metadata.
  - /plan: Sets execution mode to plan.
  - /goal: Inserts prompt prefix for thorough autonomous execution.
- Instant commands (/usage, /clear, /compact) execute directly on tap; parametric commands populate into input bar with syntax hint.

### R2. Agent Execution Modes (auto, plan, accept-edits)
- Segmented mode picker styled in Drift Shell RS added to the Model Selection bottom sheet:
  - auto: Fully autonomous execution of tools and commands.
  - plan: Read-only analysis and architecture roadmap; blocks write tools and file modifications.
  - accept-edits: Interactive confirmation modal in UI before running any tool or destructive action.
- TopAppBar displays a compact active mode pill badge (e.g. PLAN, AUTO, EDIT).

### R3. Hybrid Model Context Protocol (MCP) Client
- Dual-engine MCP client in NativeAgentEngine:
  - Native Kotlin built-in MCP server support for common mobile tasks (file explorer, buffer operations, device shell).
  - External stdio MCP process spawning through libsu root shell for Node.js / Python servers defined in mcp_config.json.
  - SSE MCP transport support.
  - Dynamic registration of schemas into tools array and JSON-RPC dispatch for tool execution.

### R4. Context Window Compaction Engine (1M Tokens Window)
- Real-time token tracking via Cloud Code usageMetadata.
- Automated background compaction calibrated for the 1M context window: triggers only when conversation reaches ~750k-800k tokens (75-80% capacity), summarizing older history into a structured <summary> block via fast model without losing project state.
- Manual invocation via /compact available at any moment.

## Acceptance Criteria

### Verification & Stability
- [ ] ./gradlew assembleDebug compiles with 0 errors.
- [ ] Typing / in input bar displays floating monospace popup with all commands; clicking /usage opens telemetry mini-window.
- [ ] Model bottom sheet allows toggling auto, plan, accept-edits.
- [ ] In plan mode, file modifications are rejected and model is instructed to output plan only.
- [ ] In accept-edits mode, tool calls pause and show approve/reject buttons in the message list.
- [ ] Automated compaction only triggers at ~750k-800k tokens; /compact manually compresses conversation history.
- [ ] Deployed and verified on Pixel 9a (192.168.0.136:5555).
