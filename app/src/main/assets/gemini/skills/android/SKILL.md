---
name: android
description: Android Clean Architecture, Jetpack Compose, libsu root integration, system services, Binder IPC, and Kotlin Multiplatform patterns.
---

# Android Engineering & Architecture

## Architecture Rules
1. **Separation of Concerns**: Clean Architecture with Domain (pure Kotlin), Data (Room/Retrofit/DataStore), and Presentation (Jetpack Compose, ViewModels).
2. **Root & System Integration**:
   - Use `libsu` (`Shell.cmd(...)`) for safe elevated commands with mount master flag.
   - Fallback gracefully when root is not granted or revoked.
   - Clean up temporary files in `/data/local/tmp` or app internal cache.
3. **Jetpack Compose**:
   - Single source of truth in ViewModel (`StateFlow`).
   - Unidirectional data flow (events up, state down).
   - Use Compose theme tokens (`MaterialTheme.colorScheme`, custom `LocalAppColors`).
