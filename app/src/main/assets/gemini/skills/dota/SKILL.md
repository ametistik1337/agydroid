---
name: dota
description: Professional gaming UI and HUD design system for Dota 2 overlays, Panorama UI, and ImGui tools. Zero AI slop, pixel-perfect layout, authentic game telemetry, and responsive typography.
---

# Dota 2 UI & Overlay Design System

Guidelines for high-performance esports overlays, gaming HUDs, and ImGui control panels:

1. **Zero AI Slop**:
   - Never use emoji in game UI, telemetry, or control panels. Use crisp inline SVGs or game glyphs.
   - Avoid decorative ambient gradient blobs that distract from in-game visibility.
   - Avoid generic indigo-violet palettes. Use authentic gaming palettes (Esports Graphite, Phosphor Green, Cyber Cyan, Nordic Slate, Tactical Orange, Industrial Hazard).
   - Never use oversized fluffy border-radii on utility controls. Keep corners tight (0px to 4px for tactical, max 12px for glass).

2. **Dota 2 Overlay Architecture**:
   - **In-game HUD**:
     * Floating Illusion Controller with camp sliders, faction toggle (Radiant/Dire), strategic minimap.
     * Telemetry plates: Armlet status/HP, Creep Block toggle, keybind badges.
     * Stats Panel: Hero networth / lasthits bar, team totals, dynamic timer.
     * Lasthitter Healthbars: In-world projected creep HP bars with discrete damage tick marks calculated from hero attack power and armor.
   - **ImGui Control Window**:
     * Sidebar navigation with 8 distinct sections: Armlet Abuser, Ability Dodger, Creep Blocker, Lasthitter, ESP & Visuals, Illusions, Combos, Configuration.
     * Subtabs bar with smooth underline transition.
     * Tight controls: checkboxes with distinct checkmarks, discrete numeric sliders, compact dropdowns, action buttons.
