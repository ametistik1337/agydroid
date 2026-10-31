---
name: rust
description: Idiomatic Rust patterns, ownership, borrow checker optimization, Result/? error handling with anyhow/thiserror, traits, safe concurrency (Arc/Mutex, channels), and zero-cost abstractions.
---

# Rust Development Patterns

## Core Principles
1. **Ownership & Borrowing**: Pass references `&[T]` / `&str` when ownership is unnecessary. Take ownership only to consume or store.
2. **Error Handling**: Use `Result<T, E>` and `?`. Use `thiserror` for domain libraries and `anyhow` for application binaries.
3. **Type States & Enums**: Make illegal states unrepresentable using Rust enums and exhaustive matching.
4. **Concurrency**: Use `Send`/`Sync`, `tokio` for async I/O, `crossbeam` or `std::sync::mpsc` channels for thread communication.
5. **Surgical Memory**: Avoid unnecessary `.clone()` calls to satisfy borrow checker without profiling.
