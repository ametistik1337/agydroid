---
name: reverse
description: Android and native reverse engineering, IL2CPP decompilation, APK/AAB disassembly (apktool, jadx, smali), native binary analysis (ELF, Ghidra, Rizin, IDA), Frida hooking, and live runtime memory inspection.
---

# Reverse Engineering & Binary Analysis

## Android APK & App Analysis
- Decompile APK: `apktool d app.apk` for resources and smali.
- Java/Kotlin decompilation: `jadx -d out app.apk`.
- Inspect Android manifest, exported activities, services, broadcast receivers, and intent filters.
- Runtime inspection via root: `dumpsys activity`, `dumpsys window`, `pm path <package>`.

## IL2CPP & Native Binaries
- IL2CPP games: locate `libil2cpp.so` (or `GameAssembly.dll`) and `global-metadata.dat`.
- Use Il2CppDumper or IL2CPP MCP to extract method signatures and field offsets before patching.
- Dynamic instrumentation via Frida: hook methods, trace arguments, and modify return values.
