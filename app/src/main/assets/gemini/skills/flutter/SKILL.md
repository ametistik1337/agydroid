---
name: flutter
description: Production-ready Dart and Flutter patterns covering null safety, immutable state with Freezed, async composition, widget architecture, state management (BLoC, Riverpod), GoRouter navigation, Dio networking, and clean architecture.
---

# Dart & Flutter Patterns

## Core Principles
1. **Null Safety**: Avoid force unwrapping `!`, prefer `?.`, `??`, and pattern matching.
2. **Immutable State**: Use sealed classes, `freezed`, and `copyWith` methods.
3. **Widget Architecture**: Extract to private classes rather than builder methods for rebuild optimizations.
4. **State Management**: BLoC / Cubit or Riverpod with unidirectional data flow.
5. **Networking**: Dio with interceptors, token refresh with single-flight retry guards.
