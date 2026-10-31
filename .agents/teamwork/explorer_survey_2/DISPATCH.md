# Dispatch: Survey Explorer 2 (Agent Engine, Execution Modes & MCP Architecture)

## Objective
Survey agydroid's core agent engine and MCP architecture:
- Investigate NativeAgentEngine, agent execution loop, tool calling pipeline.
- Map how execution modes (auto, plan, accept-edits) should intercept tool execution:
  - plan mode: blocks write tools & file modifications, instructs model to produce roadmap only.
  - accept-edits mode: pauses execution, requests user confirmation in UI before executing tools.
  - auto mode: autonomous execution.
- Map MCP subsystem:
  - Dual-engine architecture: Native Kotlin built-in MCP server vs External stdio MCP process via libsu root shell for Node.js/Python servers defined in mcp_config.json.
  - SSE MCP transport support.
  - Dynamic tool schema registration and JSON-RPC dispatch.
- List existing files, packages, dependencies (libsu, coroutines, serialization), and integration points.

## Input Information
- ORIGINAL_REQUEST.md: /home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md
- Project Root: /home/ametist1337/projects/agydroid

## Output Requirements
Produce a comprehensive report at `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_survey_2/handoff.md`.
Include:
- Architecture map of NativeAgentEngine and tool execution.
- Proposed MCP client design (native vs stdio via libsu vs SSE).
- Interception points for execution modes (plan, auto, accept-edits).
- Feature inventory items for R2 and R3.
