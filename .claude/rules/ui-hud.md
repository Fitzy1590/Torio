---
paths:
  - "app/src/main/java/com/fitzy/torio/ui/**"
---
# Player HUD rules (adds to ui.md)
- Undo Jump pill shows for 8 s after a seek > 5 s; one tap returns to the previous position and does not itself record a jump.
- Scrubber has Chapter / Whole book modes; chapter mode uses embedded chapters when present, else the current file.
- Dark tactical palette via `MaterialTheme` tokens only (Deep Slate / Cyber Teal / Emerald / Amber belong in the theme, not in screens).
