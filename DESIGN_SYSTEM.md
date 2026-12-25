# ADM Glass · Liquid Glass Design System (`DESIGN_SYSTEM.md`)

- **Source Lineage:** Ported from read-only **MPV67 L8 v6.1 CX086** (`409d840d1a9514af093a0d3f49a7b2931d4559d5`, AGPL-3.0) + **Kyant Backdrop `2.0.1`** + **Kyant Shapes `1.2.1`** (Apache-2.0). See `DESIGN_SOURCE_MAP.md`.
- **Module:** `:core:designsystem`
- **Core Components:**
  - `Scene(lightweight, blur, amoled)` — real `rememberLayerBackdrop()` hardware-accelerated backdrop sampling (API 33+) with automatic thermal/low-RAM/battery economy fallback (`AdaptiveScene.kt`).
  - `GlassCard`, `GlassButton`, `GlassIconButton` — `drawBackdrop` with convex refraction, chromatic dispersion, and Fresnel highlights (`LiquidGlassUtils.kt`).
  - `LiquidBottomBar` — floating 4-tab Jelly spring navigation bar (`NavigationJellyMotion.kt`) with RTL-aware layout (`التنزيلات | المتصفح | الملفات | الإعدادات`).
  - `LiquidSlider`, `LiquidToggle` — genuine interactive glass controls.
  - `AppTheme` — Tidal default + full dark themes + Dynamic Material You (API 31+) + AMOLED pure-black mode.
  - `AdmIcons.kt` — lightweight custom stroke vector icons.
  - Adaptive App Icon (`mipmap-anydpi-v26/ic_launcher.xml`): Obsidian black background + 3D blue/silver Liquid Glass download arrow + Monochrome layer.
