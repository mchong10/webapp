# Web Wrapper

A minimal Android app that shows one website full-screen as if it were a real app. It uses
[GeckoView](https://mozilla.github.io/geckoview/) (Firefox's engine) with
[uBlock Origin](https://github.com/gorhill/uBlock) built in. Written in plain Kotlin with
ordinary Views: one module, one main Activity.

## What it does

- Full-screen page, no toolbar. The start URL is set at build time (`defaultUrl`).
- Installs uBlock Origin on first launch (only if it isn't already installed) and accepts
  its permission prompt. Prompts from any other extension are refused.
- Back goes through page history and only exits the app when there is none.
- Links to the same site (including `www.` and subdomains) stay in the app. Other domains open
  in your default browser. `mailto:`, `tel:` and similar go to the app that handles them.
- Survives rotation and fold/unfold without reloading (see [How it works](#how-it-works)).
- Downloads save to the Downloads folder; `<input type="file">` uploads open the system picker.
- **Edge-to-edge:** the page fills the whole screen, behind the camera cutout, with the status and
  navigation bars hidden (swipe from an edge to peek at them). To keep the bars visible, set
  `HIDE_SYSTEM_BARS = false` in `MainActivity.kt`.
- **Cookies and site data are kept** between launches (logins, site options, local storage). Sites'
  "session" cookies, which have no expiry date, are dropped when the engine shuts down, as in any browser.
- **Desktop site, per site:** each site in the switcher has a "Desktop site" checkbox that asks that site for
  its desktop layout. The page reloads when you return to it.
- **Black while loading** (no white flash), and the engine starts as early as possible.
- **Fold-aware pages and tabletop video:** see [Fold support](#fold-support).
- The site field has an **X** to clear it.
- **Local HTML files:** see [Opening a local HTML file](#opening-a-local-html-file).
- **Site switcher (hidden until needed):** touch the screen with **three fingers at once**, or long-press
  the launcher icon and choose "Change site". Type an address and Save to add and switch to it, tap a
  saved site to switch, tap the X to remove one (including the built-in default, once another site is
  saved), or "Reset to default" for the build-time address and to bring the default back.
  The active site overrides `defaultUrl`.
- **Material 3 Expressive** styling on the switcher screen, with Android 12+ dynamic colour accents.
  In dark mode the surfaces are pure black (OLED); the black list is in `values-night/themes.xml`
  and `ThemeOverlay.WebWrapper.Oled`. Follows the system light/dark setting.

## Requirements

- JDK 17 or newer (21 works)
- Android SDK with **platform `android-37.2`** (GeckoView 162 requires it) and build-tools 37.0.0.
  Without Android Studio:

  ```bash
  # after installing the Android command-line tools:
  export ANDROID_HOME=$HOME/android-sdk
  yes | $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --licenses
  $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager "platforms;android-37.2" "build-tools;37.0.0" "platform-tools"
  ```

  Gradle finds the SDK through `ANDROID_HOME` (or a `local.properties` file with `sdk.dir=...`).

## Build and install

```bash
./gradlew assembleDebug                 # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk

./gradlew assembleRelease               # app/build/outputs/apk/release/
```

Release APKs are built by CI (see [GitHub Actions](#github-actions)); use the debug APK for local testing.

The APK is large (about 100 MB) because GeckoView is a whole browser engine.

### Build options

Set in `gradle.properties` or pass with `-P` on the command line:

| Property | Default | Meaning |
|---|---|---|
| `defaultUrl` | `https://example.com` | Site opened when no URL has been saved in the app |
| `appName` | `Web Wrapper` | Launcher label |
| `abis` | `arm64-v8a` | CPU architectures to bundle. Add `x86_64` for an emulator: `-Pabis=arm64-v8a,x86_64` |
| `versionName` / `versionCode` | `0.1.0` / `1` | Set by CI from the tag |

Example: `./gradlew assembleRelease -PdefaultUrl=https://news.ycombinator.com -PappName=HN`

The package name is `com.mchong.webwrapper`. If you change it, also change `targetPackage`
and `targetClass` in `app/src/main/res/xml/shortcuts.xml`.

## Opening a local HTML file

Two ways, both copy the file into the app's private storage and show it from there:

- In the site switcher, tap **Open local HTML file** and pick the `.html` file. If it uses other files (CSS, JavaScript,
  images next to it), pick those at the same time so its relative links keep working.
- In a file manager such as Files, tap the `.html` file and choose this app under "Open with".

Imported pages appear in the site list as "Local file: name.html" (with their own Desktop-site checkbox) and are
deleted from the app when you remove them from the list. Importing a file with the same name replaces the old copy.
Links between imported pages work; other `file://` addresses are never loaded.

## Fold support

Firefox's engine (Gecko) has no Device Posture API, no Viewport Segments API and no `device-posture`
media query, so on its own a page cannot tell that a folding phone is half-open. Chromium browsers
(Chrome, Vivaldi) can. To close that gap the app does three things:

1. **Reads the hinge.** `MainActivity` and `FoldBridge.kt` combine Jetpack WindowManager (where the hinge is)
   with the phone's hinge angle sensor (`HingeAngle.kt`). A hinge angle between 80 and 120 degrees counts as
   half-open ("folded"); phones without the sensor fall back to what Android reports.
2. **Tells web pages.** A small built-in extension (`app/src/main/assets/fold/`) passes the state to every page:
   - `background.js` is the go-between for the app and the pages.
   - `fold-bridge.js` receives the state in each page and hands it to `fold-page.js`.
   - `fold-page.js` runs inside the page (`world: "MAIN"`) and recreates the Chromium behaviour:

| What a page can use | Notes |
|---|---|
| `navigator.devicePosture.type` / `change` event / `onchange` | `"continuous"` or `"folded"` (half-open), like Chrome |
| `matchMedia("(device-posture: folded)")` | also `continuous`; `change` events work; can be combined with normal features |
| `matchMedia("(horizontal-viewport-segments: 2)")`, `(vertical-viewport-segments: 2)` | book posture = 2 horizontal, tabletop = 2 vertical |
| `@media (device-posture: ...)` and `@media (...-viewport-segments: ...)` in CSS | rewritten at load into equivalent rules; works for `<style>` and for stylesheets the page can fetch (same origin or CORS). Rules added later with `insertRule()` are not seen |
| `visualViewport.segments`, `window.getWindowSegments()` | the two screen halves as `DOMRect`s |
| extras | `navigator.devicePosture.posture` (`none`/`flat`/`tabletop`/`book`), `<html data-device-posture ...>`, `--fold-*` CSS variables |

   Not possible from a script: `env(viewport-segment-*)` / `env(fold-*)` in CSS.
3. **Tabletop video.** While a video is fullscreen and the phone is half-open with the hinge running
   left to right, the page moves into the top half of the screen and the lower half shows **-10 s**,
   **Play / Pause** and **+10 s** buttons (`video-control.js` carries the commands to the video). The buttons can be
   hidden with **Hide controls** and brought back with the small **Controls** button.

`docs/fold-test.html` is a self-contained test page that shows all of the above live. Import it with
**Open local HTML file** (see above), or serve it from your computer and enter the address in the site switcher:

```bash
cd docs && python3 -m http.server 8000      # then use http://<your-computer's-LAN-IP>:8000/fold-test.html
```

## GitHub Actions

`.github/workflows/build.yml`:

- **Every push / PR:** builds a debug APK and uploads it as a workflow artifact.
- **Tag `v*`** (for example `v1.0.0`): builds a release APK and attaches it to a GitHub
  Release. Version name comes from the tag (`v1.2.3` becomes `1.2.3`, version code `10203`).

To release a version, push a tag:

```bash
git tag v1.0.0 && git push origin v1.0.0
```

### Installing and updating with Obtainium

1. Install [Obtainium](https://github.com/ImranR98/Obtainium) and tap **Add App**.
2. Paste this repository's URL: `https://github.com/mchong10/webwrapper`.
3. Obtainium reads the GitHub Releases and finds the `.apk`. Install it; later releases show up as updates.

Updates install over the previous version as long as they come from the same release builds.

## Dependencies and supply-chain safety

- All versions are pinned exactly in `gradle/libs.versions.toml`.
- `settings.gradle.kts` limits each dependency group to its official repository (GeckoView only from
  `maven.mozilla.org`, AndroidX/AGP only from Google).
- `gradle/verification-metadata.xml` holds the SHA-256 of every dependency, so a tampered file fails the build.
  The Gradle distribution is checksum-pinned in `gradle-wrapper.properties`.
- **Dependabot** (`.github/dependabot.yml`) opens PRs for Gradle dependencies (including GeckoView from
  maven.mozilla.org) and for GitHub Actions. Nothing is merged automatically.

When you accept a dependency update, refresh the checksums and review the diff of that file:

```bash
./gradlew --write-verification-metadata sha256 assembleDebug assembleRelease
```

Dependabot can't do that step itself, so its PRs will fail CI until you run it on the PR branch.
That is deliberate: it makes you look at each update.

## How it works

```
app/src/main/java/com/mchong/webwrapper/
  WebWrapperApp.kt          holds the single GeckoRuntime (the engine); applies dynamic colour + OLED black
  MainActivity.kt           full-screen GeckoView, back button, 3-finger switcher gesture, file picker, video
  SiteNavigationDelegate.kt same-site vs external link routing, "can go back" state
  UBlock.kt                 first-launch uBlock Origin install + prompt handling
  Downloader.kt             saves downloads to the Downloads folder
  SiteSettings.kt           saved URL vs BuildConfig default, URL validation
  SettingsActivity.kt       the "Change site" screen (Material 3 Expressive widgets)
  FoldBridge.kt             sends hinge/posture to pages via a built-in extension (assets/fold/)
```

**Rotation and fold/unfold.** `MainActivity` lists `configChanges` in the manifest, which tells Android
"I handle screen changes myself". The Activity is therefore never destroyed when you rotate or fold, so the
`GeckoSession` (and the page you are on) just keeps running while GeckoView resizes. The alternative
(keeping the session in a `ViewModel` and recreating the Activity) works too but needs more code for no gain
here.

**Closing the app** (Back with no history) closes the session; the next launch loads the start page fresh.

## Known limits (v1)

- Web pages choose their own background; OLED black applies to the app's own screens and to pages that support dark mode.
- On the very first launch the first page may finish loading before uBlock Origin is installed; later loads are filtered.
- Camera, microphone and location requests from pages are not wired up and will be denied; JavaScript `alert()` / `confirm()` dialogs are not shown.
- Links that bounce through another domain (for example a "Sign in with ..." flow) open in your browser, as requested.
- Downloads of `blob:` URLs created by the page may not work.

## Planned later (nothing blocks them)

Media notification / lock-screen controls (MediaSession), picture-in-picture and background video playback.
The engine lives in the `Application` class, so a future foreground service can share it with the Activity.
