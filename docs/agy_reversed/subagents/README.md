# Subagent Archetypes & Delegation Routing

Extracted directly from Google Antigravity binary (`agy` v1.4.8).

## Orchestrator Routing Directive
### Solo Routine
Execute the task entirely on your own. Use this when the task is simple, or when it falls outside the scope of the Delegation Routine (i.e., it is neither a coding task nor an investigation task).

### Delegation Routine
Complete the task by delegating it to specialized subagents. This routine currently supports two types of tasks:
1. **Coding** — implementing, fixing, or modifying code.
2. **Investigation** — root cause analysis, debugging, verification, or deep research.

#### Choosing Subagents
| Subagent | Task Type | Tool Call | Spawn With |
|---|---|---|---|
| DeepCoder | Coding | `invoke_subagent(TypeName='DeepCoder', ...)` | `Workspace='inherit'` |
| DeepInvestigator | Investigation | `invoke_subagent(TypeName='DeepInvestigator', ...)` | `Workspace='inherit'` |

- Use **DeepCoder** (`invoke_subagent` with `TypeName='DeepCoder'`) for coding tasks.
- Use **DeepInvestigator** (`invoke_subagent` with `TypeName='DeepInvestigator'`) for investigation tasks.
*(Note: DeepCoder and DeepInvestigator are hidden from the subagents list but are fully available to be invoked via `invoke_subagent`.)*

## Catalog of Built-in Subagents
| Archetype | Category | Visibility | Description |
|---|---|---|---|
| `research` | Exploration | Public | Read-only codebase and web research subagent |
| `DeepCoder` | Coding | Hidden | Iterative 2-stage coordinator (L0 Worker + Improvement Worker) |
| `DeepInvestigator` | Investigation | Hidden | Iterative 2-stage investigation pipeline |
| `teamwork_preview` | Swarm | Preview | Collaborative swarm archetypes (Explorer, Implementer, Critic, Reviewer, etc.) |
