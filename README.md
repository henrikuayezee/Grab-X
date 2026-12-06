# Grab X

Save videos from X (Twitter) to your phone. Share a post to Grab X, or paste its link, and the video lands in your gallery in the best quality X has.

Grab X is an Android app, with a lighter website version that runs in any browser: **https://henrikuayezee.github.io/Grab-X/**

## Get the app

**[Download the latest release](https://github.com/henrikuayezee/Grab-X/releases/latest)**: under the release's Assets, download `Grab-X-<version>.apk`, open it on your phone and allow installs from that source when Android asks. It needs Android 10 or newer.

Installing over Grab 1.x keeps the X entries in your history. A debug build and a release build can't be installed over each other (they're signed differently), so uninstall one before installing the other; that clears its history.

## What it does

- **Share → Grab X.** In the X app, tap Share on a post, then pick *Save with Grab X*. A small sheet opens over X, finds the video and saves it without you leaving X.
- **Or paste a link.** Grab X also offers a post link it finds on your clipboard.
- **Best quality in one tap**, with the other renditions X encoded (lower resolutions and bitrates) one tap away.
- **GIFs become real videos.** X turns posted GIFs into silent looping MP4s that some gallery apps and players refuse to open. Grab X re-encodes those into a standard H.264 video on the phone.
- **Dated when you saved it.** X writes the post's time into the MP4. Grab X rewrites it with the save time, so your gallery files the video under today.
- **Library.** Everything you've saved, with thumbnails, a built-in player, share and delete. The videos are in `Movies/Grab` in your gallery too.
- **Saves carry on in the background**, with progress in a notification.
- Light and dark themes, and Material You colours from your wallpaper on Android 12+.

## Limits

- Only public posts. Grab X sees what a logged-out visitor sees, so protected, deleted and age-restricted posts can't be saved.
- Image-only posts say there's no video. A few very old posts only have HLS streams, which Grab X skips.
- X's syndication endpoint (the one its embed widget uses) is undocumented. If X changes it, lookups break until Grab X is updated.

Save what you have the right to save: your own posts, licensed material, or anything else you're allowed to keep a copy of.

## Repository layout

| Path | What it is |
|---|---|
| `android/` | The Android app: Kotlin, Jetpack Compose, Material 3. Open this folder (not the repo root) in Android Studio. |
| `web/` | The website version: one static `index.html` plus PWA manifest, service worker, icons and the vendored ffmpeg.wasm loader. Published to GitHub Pages. |
| `worker/worker.js` | Cloudflare Worker CORS proxy the website needs (and the app falls back to when X refuses a direct request). |
| `wrangler.toml` | Tells Cloudflare's Git integration to deploy `worker/worker.js`. |
| `.github/workflows/pages.yml` | Deploys `web/` to GitHub Pages on every push to `main` that changes it. |
| `CLAUDE.md` | How everything works and why: the source of truth for conventions. |

Inside `android/app/src/main/java/io/github/henrikuayezee/grab/`:

| Package | What it holds |
|---|---|
| `core/` | Link parsing and X's token (`Platform.kt`), the lookup (`Extract.kt`), HTTP with the worker fallback (`Net.kt`), the MP4 date stamp (`Mp4Stamp.kt`) |
| `save/` | The background save (`SaveWorker.kt`), GIF re-encoding with Media3 (`GifReencoder.kt`), MediaStore writes (`Gallery.kt`) |
| `data/` | Library database (Room), settings (DataStore), and the one-time import of 1.x history |
| `ui/` | Compose screens: Grab tab, Library, player, theme |
| `MainActivity.kt`, `ShareActivity.kt` | The app, and the share sheet that opens over X |

## Build the app

You need Android Studio (it brings the JDK and SDK).

```bash
cd android
./gradlew testDebugUnitTest   # unit tests: link parsing, X's token, extraction, MP4 stamping
./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
```

Or open `android/` in Android Studio and press **Run** with a phone plugged in (USB debugging on) or an emulator.

### Release builds

```bash
./gradlew assembleRelease bundleRelease
```

This gives `app/build/outputs/apk/release/app-release.apk` (to install directly) and `app/build/outputs/bundle/release/app-release.aab` (for the Play Store). Signing needs a keystore: set `grab.signing` in your `~/.gradle/gradle.properties` to the path of a `keystore.properties` file containing `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Keep the keystore out of this repo and backed up: without it you can't ship an update to anyone who already has the app. Without `grab.signing` the release build still runs, unsigned.

To cut a release: bump `versionCode` and `versionName` in `android/app/build.gradle.kts`, build as above, then attach the APK to a GitHub release tagged `v<versionName>`.

## The website

`web/` is the browser version: paste a link, pick a quality, download. It installs to the home screen as a PWA and, on Android, registers as a share target. It still carries older code for Instagram, Facebook and Snapchat, which isn't maintained; only X is supported.

### Run it locally

```bash
cd web
python3 -m http.server 8000
```

Open `http://localhost:8000`. localhost counts as a secure context, so the service worker and installing both work.

### Put it online

`.github/workflows/pages.yml` publishes `web/` to GitHub Pages on every push to `main`. In a fork, set **Settings → Pages → Source** to **GitHub Actions** once. Any other static host works too: upload the contents of `web/`.

### Deploy the proxy

Browsers won't let a page read X's responses unless X opts in, and it mostly doesn't, so the website goes through a small Cloudflare Worker. Without it, lookups may fail and saves fall back to opening the video in a new tab.

**Connect the repo (redeploys on every push):**

1. At dash.cloudflare.com → Workers & Pages → Create → **Connect to Git**, pick this repo.
2. Cloudflare reads `wrangler.toml` and deploys `worker/worker.js`. No build command needed.
3. Copy the address it gives you (`https://something.workers.dev`) and set `DEFAULT_PROXY` near the top of `web/index.html`'s script to it, so every browser uses it without setup. Or paste it into the site's **Connection** box on one browser.

**Or paste it by hand:** Create → **Worker**, replace the default code with `worker/worker.js`, deploy. Later changes have to be pasted in again.

The worker only forwards requests to an allowlist of hosts (`isAllowed()` in `worker/worker.js`), so nobody who finds its address can use it as a general-purpose proxy. Cloudflare's free plan covers 100,000 requests a day.

The Android app doesn't need the proxy: an app isn't bound by CORS, so it asks X directly and only retries through the worker when X refuses (403, 429 or 5xx) or the connection fails.

## How a lookup works

Grab X pulls the post ID out of the link and asks `cdn.syndication.twimg.com/tweet-result`, the public endpoint behind X's embedded posts. That endpoint wants a token X's embed widget derives from the ID (`(id / 1e15) * π` written in base 36, zeros and dots removed), and Grab X computes the same one. The response lists every MP4 rendition X encoded, which Grab X sorts by bitrate. Saving downloads the chosen one, re-encodes it if it's a GIF loop, rewrites the MP4's creation dates, and writes it to `Movies/Grab`.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Security issues: [SECURITY.md](SECURITY.md). Licence: [LICENSE](LICENSE).
