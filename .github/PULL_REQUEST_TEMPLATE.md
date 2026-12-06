## What changed

<!-- Describe the change and why it's needed. -->

## Checklist

- [ ] Follows the conventions in [CLAUDE.md](../CLAUDE.md)
- [ ] App changes: `./gradlew testDebugUnitTest` passes in `android/`, and a
      real X video post still saves on a phone or emulator
- [ ] Website changes: no build step or new dependencies, ES5-flavoured JS
      in `web/index.html`, design tokens only; tested with
      `python3 -m http.server 8000` in `web/`
- [ ] Checked at least one failure path (protected post, bad link, etc.)
- [ ] Updated `README.md` / `CLAUDE.md` if this changes behavior they
      document
