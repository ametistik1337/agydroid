---
name: ui
description: Material 3 Expressive, Jetpack Compose UI architecture, fluid spring animations, tactile feedback, tight gaming/industrial UI, and zero-AI-slop design.
---

# UI & Design System Patterns

## Core Principles
1. **Zero AI Slop**: Avoid generic purple gradient blobs, unreadable low-contrast text, oversized border radii on utility controls, and decorative emoji.
2. **Material Design 3 Expressive**:
   - Corner smoothing hierarchy (tight 8-12dp for items, 24-28dp for dialogs/sheets).
   - Fluid springs (`spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow)`).
   - Haptic feedback on tap / swipe / commit.
3. **Jetpack Compose Performance**:
   - Use stable parameters (`@Immutable`, `@Stable`).
   - Avoid creating new lambdas/objects in recomposition loops.
   - Use derived state (`derivedStateOf`) for scroll/position calculations.
