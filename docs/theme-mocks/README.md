# Torio theme mocks (design only, no app code changed)

Six candidate themes, each rendered for Player, Search, Library and Settings at 412x892 dp (2x PNG).
Sample data: Robin Hobb, Assassin's Apprentice. Cover art is an original placeholder, not the real cover.

- `contact-sheet.png`: all themes x all screens
- `compare-players.png`: Player screen side by side
- `palette-typography.png`: tokens, type, radii, WCAG contrast
- `<theme>/<screen>.png`: individual mocks (`vinyl`, `amoled`, `material`, `glass`, `paper`, `slate`)
- `src/`: HTML source. Re-render with `cd src && node render.js && node render2.js` (needs Playwright). Fonts come from `app/src/main/res/font`.

Changes proposed for every theme (fixes from the current Vinyl screenshots): Pure Voice pill in body font, no raw file name as player subtitle (author and series, chapter x of y instead), no emoji in result cards, provider groups with a colour dot instead of `[bracket]` labels, speed chips and voice toggles on a 44 dp minimum, 8 dp grid.
