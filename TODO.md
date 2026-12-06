# Platform support TODO

Status of each platform in the native Android app (v2.0). Rule from CLAUDE.md: measure a
real public post before adding or changing a platform, and record what was measured.

| Platform | Status | How |
|---|---|---|
| X / Twitter | Working, verified 2026-12-02 | Syndication JSON, several qualities, GIF re-encode |
| Snapchat Spotlight | Working, verified 2026-12-02 | og:video |
| Facebook | **Fixed**, verified 2026-12-02 | og:video is gone; `videoDeliveryLegacyFields` JSON matched by video id; needs `Accept: text/html` |
| TikTok | **New**, verified 2026-12-02 | Desktop-UA page JSON (`__UNIVERSAL_DATA_FOR_REHYDRATION__`); MP4 needs the page's cookies + Referer; short links resolved by redirect |
| YouTube | **Measured, waiting on a decision** | Only route found poses as YouTube's Android app against its internal API: against YouTube's terms and Google Play policy |
| Instagram posts/Reels | **Blocked** | Logged-out pages carry no video URL; the remaining routes are Instagram's internal API (needs its app ID/CSRF) or a login |

## Done
- [x] Facebook: measured, rewrote extraction, fixed `/page/videos/<slug>/<id>` links, HD + SD, emulator save (9.5 MB HD, byte-exact)
- [x] TikTok: measured, platform + IDs + short links + extraction, tests, emulator save (unwatermarked playAddr, 540x960 with audio)
- [x] Shared/pasted link Grab doesn't recognise now shows an error instead of a blank sheet

## Sign-in (2026-12-02)
- [x] Settings → Accounts: sign in on the platform's own page in a WebView (no JS bridge); session cookie kept in the app's WebView cookie store; Sign out expires it
- [x] Lookups: Instagram uses the session; Facebook/TikTok only when the signed-out lookup finds nothing; debug builds log counts-only page measurements to `adb logcat -s GrabProbe`
- [x] TikTok login page renders and works in the WebView
- [ ] Instagram + Facebook login pages load (form is in the DOM) but paint blank in the emulator's WebView. Meta blocking embedded-browser login, or emulator graphics? Test on a real phone. Not spoofing the UA to get past it.
- [ ] Measure signed-in pages (needs the owner to sign in), then confirm `parseInstagram` against the real structure (its test fixture is a guess)

## Open
- [ ] YouTube: owner decision (terms / Play Store). Measured Dec 2026: ANDROID innertube client gives unsigned URLs; itag 18 (360p muxed) downloads fully; 1080p video + AAC audio streams serve to the end and would be muxed with MediaMuxer
- [ ] Instagram: owner decision; no logged-out route left that isn't Instagram's private API
- [ ] Facebook share links (`facebook.com/share/v/…`, `/share/r/…`) — what the FB app's "Copy link" gives. Measure one, then resolve by redirect like TikTok short links
- [ ] Facebook lookups are slow (~10-15 s; the page is ~700 KB). Consider streaming the page and stopping once the matching object is found
- [ ] TikTok photo/slideshow posts: currently "no public video"; check the message reads right
- [ ] Android shows "Grab pasted from your clipboard" each time the clipboard suggestion reads it — consider only reading on explicit Paste, or only when the clip is new
- [ ] Website (index.html/worker.js): Facebook fix + TikTok. TikTok media needs the page cookies in the same request chain, so the worker would have to fetch page + media together
- [ ] Update README / CLAUDE.md with the measurements
