---
name: project-memory
description: Set up and maintain a structured project memory system across sessions (MEMORY.md). Tracks hardware, network credentials, decisions, bugs, and progress.
---

# Project Memory System

## Cross-Session Protocol
1. **Auto-Recall**: Before taking action, check for existing facts, endpoints, credentials, and paths in `MEMORY.md`.
2. **Memorize**: Update `MEMORY.md` immediately with:
   - Server IPs, ports, authentication keys, device serials.
   - Architectural decisions and technical stack choices.
   - User preferences and behavioral directives.
   - Completed milestones and current progress.
3. **In-place Updates**: Modify entries in-place, prune outdated data, keep compact lists.
