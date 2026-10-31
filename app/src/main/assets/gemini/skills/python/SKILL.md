---
name: python
description: Pythonic idioms, PEP 8 standards, static type hints, async/await, dataclasses/Pydantic, robust CLI tools, and maintainable scripts.
---

# Python Development Patterns

## Core Principles
1. **Readability & PEP 8**: Clear, explicit variable names and typed signatures (`mypy`/`pyright` compatible).
2. **Explicit over Implicit**: Use `argparse`/`click` for CLIs, clear exceptions, and explicit context managers (`with`).
3. **Data Modeling**: Prefer `dataclass(slots=True)` or Pydantic `BaseModel` over untyped dicts.
4. **Virtual Environments**: Always use project venvs, avoid mutating system python packages.
