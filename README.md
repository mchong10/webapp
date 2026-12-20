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
- **Site switcher (hidden until needed):** touch the screen with **three fingers at once**, or long-press
  the launcher icon and choose "Change site". Type an address and Save to add and switch to it, tap a
  saved site to switch, tap the X to remove one, or "Reset to default" for the build-time address.
  The active site overrides `defaultUrl`.
- **Material 3 Expressive** styling on the switcher screen, with Android 12+ dynamic colour accents.
  In dark mode the surfaces are pure black (OLED); the black list is in `values-night/themes.xml`
  and `ThemeOverlay.WebWrapper.Oled`. Follows the system light/dark setting.
- **Launcher icon matches the site** (made at build time, see [Launcher icon](#launcher-icon)).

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

./gradlew assembleRelease               # see "Signing" below
adb install -r app/build/outputs/apk/release/app-release.apk
```

Debug builds need no secrets. Without signing secrets, `assembleRelease` produces
`app-release-unsigned.apk`, which Android refuses to install. Use the debug APK, or sign it.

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

## Launcher icon

Android can't change an installed app's icon while it runs, so the icon is generated when you build,
from `defaultUrl`. The build looks for, in order:

1. `app/site-icon.png` if you add one (a square PNG, ideally 512x512). Use this when the site's own icon is poor.
2. The icon the website advertises (`apple-touch-icon`, then `<link rel="icon">`; PNG/JPEG only, at least 48 px).
3. A plain globe, if neither is found or the site can't be reached.

The icon's background colour comes from the icon's corner, or the site's `theme-color`, or white.
Skip the download with `-PfetchIcon=false`. The icon does not change when you switch sites inside the app.
The build prints which icon it used (`Site icon: ...`).

## Signing

Release signing reads four values from **environment variables or gradle properties** and
never from the repository:

| Name | Meaning |
|---|---|
| `SIGNING_KEYSTORE_PATH` | Path to your `.jks` file |
| `SIGNING_KEYSTORE_PASSWORD` | Keystore password |
| `SIGNING_KEY_ALIAS` | Key alias |
| `SIGNING_KEY_PASSWORD` | Key password |

Create a keystore once (and **back it up**: if you lose it you can never ship an update that
installs over the old one):

```bash
keytool -genkeypair -v -keystore webwrapper-release.jks -alias webwrapper \
  -keyalg RSA -keysize 4096 -validity 10000
```

Build a signed release locally by putting the four values in `~/.gradle/gradle.properties`
(outside the repo), or:

```bash
SIGNING_KEYSTORE_PATH=$PWD/webwrapper-release.jks SIGNING_KEYSTORE_PASSWORD=... \
SIGNING_KEY_ALIAS=webwrapper SIGNING_KEY_PASSWORD=... ./gradlew assembleRelease
```

`*.jks` and `*.keystore` are in `.gitignore`.

## GitHub Actions

`.github/workflows/build.yml`:

- **Every push / PR:** builds a debug APK and uploads it as a workflow artifact.
- **Tag `v*`** (for example `v1.0.0`): builds a signed release APK and attaches it to a GitHub
  Release. Version name comes from the tag (`v1.2.3` becomes `1.2.3`, version code `10203`).

Add these four **repository secrets** (Settings, Secrets and variables, Actions):

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | `base64 -w0 webwrapper-release.jks` |
| `ANDROID_KEYSTORE_PASSWORD` | keystore password |
| `ANDROID_KEY_ALIAS` | `webwrapper` (or whatever alias you used) |
| `ANDROID_KEY_PASSWORD` | key password |

With the GitHub CLI: `base64 -w0 webwrapper-release.jks | gh secret set ANDROID_KEYSTORE_BASE64`

Release a version:

```bash
git tag v1.0.0 && git push origin v1.0.0
```

### Installing and updating with Obtainium

1. Install [Obtainium](https://github.com/ImranR98/Obtainium) and tap **Add App**.
2. Paste this repository's URL: `https://github.com/mchong10/webapp`.
3. Obtainium reads the GitHub Releases and finds the `.apk`. Install it; later releases show up as updates.

Updates only install over the old version if they're signed with the **same keystore**.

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
