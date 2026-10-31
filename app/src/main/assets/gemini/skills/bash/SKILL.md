---
name: bash
description: Linux and Android shell commands, scripting, root operations (libsu, toybox, toolbox), process management, and file system inspection.
---

# Bash & Android Shell Mastery

## When to Use
- Running shell commands on Android or Linux hosts.
- Automating scripts, file manipulation, and process inspection.
- Executing Android root commands (`pm`, `am`, `dumpsys`, `logcat`, `input`).

## Android Specifics
- Root shell commands run via `su` (KernelSU, Magisk, APatch) or `sh`.
- Use `toybox` / `toolbox` coreutils when standard GNU utilities are unavailable.
- For reading protected files or system properties, use `cat`, `getprop`, `dumpsys`.
- Exit codes and stderr must be checked on every non-trivial invocation.
