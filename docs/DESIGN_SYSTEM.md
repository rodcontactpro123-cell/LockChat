# LockChat design system (Phase 2)

**Logo**: `tools/lockchat_logo_source.png` is the supplied official artwork. `tools/make_logo_assets.py` only removes the black background (flood fill + anti-aliased edge) and crops/pads it; nothing is redrawn. Outputs: `drawable-nodpi/lockchat_mark.png` (transparent, white bubble), adaptive icon foreground + monochrome (Android 13 themed icon), legacy mipmaps. The mark is white, so on light surfaces use `LogoTile` (black rounded tile, same as the app icon). A vector trace would be sharper at very large sizes; the PNG is 1024 px.

**Themes**: dark/light mode + dark background (Pure `#000000` / Soft `#050506`) = the three required looks. Surfaces are layered `bg < surface < surfaceRaised`. Values were sampled from your mockups (bubble `#0076F4`-ish, incoming `#18171B`-ish); they are starting points, tune in `ui/theme/Tokens.kt`.
**Borders**: solid hex on neutral surfaces (`LC.colors.border`); alpha-based on accent/colored surfaces (`accentBorder`, swatch borders).
**Motion** (`ui/theme/Motion.kt`): Standard `cubic-bezier(.32,.72,0,1)` 250 ms; multi-step `cubic-bezier(.77,0,.175,1)` 350 ms; toast 300 ms; entrances scale 0.97->1 + fade via `graphicsLayer` (no per-frame recomposition); outgoing content fades out in 120 ms so old and new are never both fully visible; all of it collapses to `snap()` when system animations are off.
**Layout**: edge-to-edge with `WindowInsets` (status bar on content, nav bar on the tab bar); no fixed-height assumptions. Text size scales through `Density.fontScale`.
**i18n**: EN/FR/AR string resources, `supportsRtl=true`, per-app locale list registered. Arabic/French copy is my translation: have a native speaker review. In-app language switching UI is not built yet.
**Fonts/icons**: system sans (Roboto) and Material icons (extended) for now. SF Pro/SF Symbols are Apple-licensed and not bundled; a consistent custom icon set + UI font is a later polish task.
