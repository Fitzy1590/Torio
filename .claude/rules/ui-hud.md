---
paths:
  - "app/src/main/java/com/fitzy/torio/ui/**"
---
# Player HUD rules (adds to ui.md)
- Undo Jump pill shows for 8 s after a seek > 5 s; one tap returns to the previous position and does not itself record a jump.
- Scrubber has Chapter / Whole book modes; chapter mode uses embedded chapters when present, else the current file.
- Dark tactical palette via `MaterialTheme` tokens only (Deep Slate / Cyber Teal / Emerald / Amber belong in the theme, not in screens).

## Phase 7 (Black & Gold; applies once Option A is voted)
- Palette supersedes the line above: Jet `#05070A`, Obsidian `#0B0E14`, glass `#0E121A` @ 75%, Gold `#D4AF37`, Gold-hi `#FFD700`, edge gold @ 20%; signals Cyan sync / Emerald offline / Amber DSP (text only). Define once in `ui/theme/`; screens read `MaterialTheme` / `Hud` tokens only.
- 8 dp grid (4/8/16/24/32), touch targets >= 44 dp, screen and tab switches use `EnterTransition.None` / `ExitTransition.None`.
- Fonts: Outfit (titles), JetBrains Mono (time, bitrate, counters), Inter (body); bundled in `res/font`.
- Layout adapts via `WindowSizeClass`: compact = single column, medium/expanded (Fold, tablet) = two panes.
