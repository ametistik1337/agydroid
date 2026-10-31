---
name: image-generator
description: AI image generation and rendering. Generates images from visual prompts using native tool generate_image, saves them to storage, and embeds markdown preview for full-screen inspection and export.
---

# Image Generator Skill

## Tool Usage
- Use tool `generate_image(prompt: "detailed description", output_path: "/sdcard/Pictures/...")`.
- Prompt guidelines:
  - Specify composition, lighting, style, color palette, and subject details.
  - Avoid vague words like "photorealistic", use photographic terms (e.g., "35mm lens, f/1.8, soft morning lighting, high detail").
- Result presentation:
  - The tool saves image locally and returns markdown link `![Title](path)`.
  - In AgyDroid, tapping the image opens FullScreenImageDialog with pinch-to-zoom, share, copy, and save options.
