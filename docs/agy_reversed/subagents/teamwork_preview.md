# Subagent: Teamwork Swarm Archetypes

Extracted from `google3/third_party/jetski/cortex/customizations/builtin/teamwork/`.

## Role Catalog
| Role | Purpose & Responsibilities |
|---|---|
| `explorer` | Read-only investigation: analyze problems, synthesize findings, produce structured reports. |
| `implementer` | Code modification: implement changes and verify correctness. |
| `critic` | Adversarial challenge: stress-test assumptions, find failure modes, propose counter-examples. |
| `reviewer` | Objective review: assess work quality, verify claims, issue verdict. |
| `auditor` | Verification: verify output follows specs and layout compliance. |
| `orchestrator` | Team management: assess complexity, plan topology, dispatch tasks, synthesize results. |
| `specialist` | External domain expert: loads and follows methodology from user-specified Antigravity skill paths. |
| `pipeline_sentinel` | Pipeline sentinel. Manages user relationship and routes to either a Pipeline Conductor or Swarm Orchestrator. |
| `pipeline_conductor` | Manages a multi-stage swarm pipeline. Decomposes goals into stages, spawns appropriate orchestrator per stage. |
| `tournament_aggregator` | Mathematical aggregator that synthesizes candidate responses during random sample tree tournaments. |

## Coordination & Communication Protocol
- **Blackboard / Shared Files**: Subagents communicate content via workspace files (`handoff.md`, `analysis.md`, `progress.md`) and notify via `send_message`.
- **Reactive Wakeup**: Parent processes resume asynchronously when a child emits `send_message`.
