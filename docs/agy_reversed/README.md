# Reversed Antigravity (agy) Subsystems & Architecture

Artifacts extracted automatically by `tools/re_agy.py` from Google Antigravity v1.4.8 binary (`/home/ametist1337/.local/bin/agy`).

## Directory Structure
- `descriptors/`: Extracted Protobuf schemas (reconstructed `.proto` IDL files and binary `.desc` `FileDescriptorSet` files)
  - `cortex.proto`, `cortex.desc`: Full Cortex definitions (`InvokeSubagentToolConfig`, `ScheduleToolConfig`, `SubagentSpec`)
  - `tools.proto`, `tools.desc`: 16 core tool definitions
  - `cloudcode.proto`, `cloudcode.desc`: CloudCode gRPC definitions (service `CloudCode`)
  - `jetski_service.proto`, `jetski_service.desc`: JetskiService definitions (service `JetskiService`)
  - Full Google depot trees under `third_party/`, `google/`, `learning/`, etc.
  - `../descriptors_manifest.json`: Full manifest of all extracted FileDescriptorProtos with metadata.
- `tools/`: Validated JSON Schemas (Draft-07) for agent tool calls
  - `invoke_subagent.json`
  - `manage_subagents.json`
  - `define_subagent.json`
  - `send_message.json`
  - `schedule.json`
- `subagents/`: Built-in agent archetypes and system prompts
  - `research.md`: Read-only exploration agent
  - `DeepCoder.md`: Iterative 2-stage coding pipeline
  - `DeepInvestigator.md`: Iterative 2-stage investigation pipeline
  - `teamwork_preview.md`: 10-role swarm archetypes
- `continuation/`: CloudCode CCPA continuation streaming protocol
  - `continuation_protocol.md`: SSE request/response wire format & 19 verified symbols
  - `state_machine.md`: Continuation orchestrator transition diagram
  - `recovery_matrix.md`: Mid-stream retry & backoff behavior
