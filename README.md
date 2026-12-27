# Lumina Player

An offline video player for Android. Play videos from device storage, Android file providers, SD cards and USB folders. Lumina does not request Internet access, open stream URLs, or start new downloads. Previously saved videos appear under **Saved offline videos** when found.

## Download

[Download the signed Android APK](https://github.com/jhaa2k/lumina-player/releases/latest) for Android 8.0 and newer. Use the signed release, not the debug build, to update an existing signed installation.

## Screenshots

| Offline folder library | Playback options · Portrait | Settings |
| --- | --- | --- |
| ![Screenshot of the offline folder library in dark mode](docs/screenshots/library.jpg) | ![Screenshot of playback options docked at the bottom in portrait](docs/screenshots/playback-portrait.jpg) | ![Screenshot of the settings screen](docs/screenshots/settings.jpg) |

![Screenshot of playback options docked on the right in landscape](docs/screenshots/playback-landscape.jpg)

The player screenshots use a local test clip. Captured on the signed v0.6.2 build.

## Player

- Media3 ExoPlayer with Lumina's own thin-line controls, skip buttons and tick-marked scrubbing.
- **Auto (match video)** selects portrait or landscape from the rendered video shape. Square clips follow the device. Manual screen direction and separate video rotation stay available.
- Player **Playback options** opens a compact bottom grid in portrait and a right-side grid in landscape. It never resizes the video. The library and player both have a top-right Settings button. Customize appearance, overlay auto-hide, timeline, gestures, layout, caption styling and audio EQ.
- Swipe vertically on the left for brightness or right for volume. A mirrored edge dial shows the percentage against compass-style tick marks and hides when you stop adjusting.
- Tap the total time to switch to remaining time. Pinch up to 400%, choose a 21:9 framing area, toggle pitch correction, or turn off the audio track.
- Local and embedded subtitles, audio track selection, A–B repeat, playback speed, queue, sleep timer, and resume.
- PiP, background audio for local files, snapshot and eligible clip export.
- Android 8.0+. Codec, EQ and multitasking capabilities depend on the device.

[Local-player feature checklist and limits](docs/local-player-feature-checklist.md)

## Build an APK from GitHub Actions

Open **Actions → Android APK → Run workflow** and pick `main`. Pushes to `main` and pull requests also run the build. When it passes, open the run and download the **lumina-player-apk** artifact, then extract `lumina-player-debug.apk`. The APK is debug-signed for testing; it is not an update for a release-signed install.

## Version 0.7.x upgrades

- Aurora cyan/indigo and violet appearance, Poppins, responsive 2–4 column grid.
- Compact balanced playback/EQ grids, uniform icons and one-row equalizer band controls.
- Live MediaStore change detection, recent-file badges and watched progress.
- Multi-select, shuffle, share, rename and delete using Android confirmation (API 30+).
- Copy to a chosen local folder; move deletes originals only after digest-verified copies and a separate Android confirmation.
- Local seek thumbnails, panning zoomed video, body gestures with controls visible, and imported TTF/OTF subtitle fonts.

[Upgrade scope and test checklist](docs/0.7.0-upgrade.md).

## Offline library

Lumina opens on **Folders**. Switch to **Videos** for a flat list, or open a folder
to play its videos in order. Folder menus pin folders or hide them from Lumina
without deleting files. **Filters → Show hidden folders** lets you find and restore
them. Folder grouping uses the storage volume and path, not just the visible name.

Use **Sort** for folder or file ordering, **Filters** for duration, quality,
orientation, file size, format, changed date and search scope, and the grid icon
to change layout. **Library actions → Library display** controls density,
thumbnail badges, metadata and folder playback. A video's menu shows its details
and opens the Android share sheet. Playback stays offline.

## Build locally

With JDK 17, Gradle 8.7, and Android SDK 34 installed:

```bash
bash scripts/get-fonts.sh
gradle :app:testDebugUnitTest :app:assembleDebug
```

## Publish a signed release

Create a permanent keystore once, or reuse the key from your existing release:

```bash
keytool -genkeypair -v -keystore lumina.jks -alias lumina -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 lumina.jks  # GNU/Linux; on macOS, base64 < lumina.jks | tr -d '\n'
```

Keep the keystore and passwords private, backed up, and off Git. In **Settings → Secrets and variables → Actions**, add `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`.

After updating `versionName` and incrementing `versionCode` in `app/build.gradle.kts`, push the matching version tag (for example, `v0.1.0` for version `0.1.0`). The workflow checks the APK signature, package, minimum Android version and tag before adding `lumina-player.apk` and its SHA-256 checksum to **Releases**. Without the signing secrets, it stops without publishing.

## Installing

The app requires Android 8.0 or newer. Use a release APK signed with the same key as an existing installation for an in-place update.

### v0.7.2
Cleaner mirrored volume and brightness indicators: flat tick marks, solid labels and an accent marker without outlined arcs, black backing strokes or marker borders. Swipe behavior, volume cap and boost boundary are unchanged.

### v0.7.3
- Consistent eight video sort modes, direction, folder sort, grid columns and display controls in library/Settings. Settings JSON preserves these values; older omitted keys stay unchanged. Imported subtitle font files and private data are excluded.
- Wrapping controls for smaller screens, larger fonts and landscape; selected panels retain full readable labels and 48dp minimum targets.
- External subtitles: precise ±50/250ms, selectable ±2/10/60s range, exact millisecond input and reset. Audio/video resync reinitializes the decoders at the current position, preserves play/pause, and does not modify files. Manual signed audio offsets and embedded subtitle offsets remain unsupported.
- Flat edge dial styling and Aurora palette retained. Offline-only. CI exercises backup round trips on Android 11, playback and upgrade tests.

### v0.7.5
- Lock and unlock share the player's existing overlay tint, opacity and corner radius. All touch targets remain 48 dp.
- Drag either way on the timeline: a clamped, thumb-following card displays a locally decoded preview, timestamp and signed offset. The video seeks only when released; unsupported frame extraction still displays time.
- Filled, borderless settings/option controls, filled library tabs and search, and adaptive video/folder grid columns preserve the Aurora palette. Sort, all seven filter groups and library display options use spaced arrowless dropdowns with full labels and selected values.
- Existing arrowless property choices, offline operation and signing identity are preserved.

### v0.7.4
- Only previously horizontally scrolling property choice strips are now compact, arrowless, full-width dropdown selectors: Settings, gesture options, player controls and shortcuts, pop-up styles, speed and timer presets, video angle, captions and palette presets. Current value and selected check are visible, with disabled choices preserved.
- Color wheel/HEX, numeric sliders, switches, navigation tabs, playback action rows, equalizer grid, and library action/choice grids remain unchanged.

### v0.7.6
- New Home dashboard: adaptive folder shortcuts, recently added files, large Continue watching hero, search, filled four-destination navigation; existing Library folders/videos, sort/filter, selection and file tools retained. Grouped settings follow the provided reference and retain the chosen accent.
- Android Share and Open with accept local/granted videos, including multiple files as a queue, on cold/warm launches. Share to compatible Android apps/devices via system chooser (Quick Share/Bluetooth when available); no network or cast server. File paths without a shareable content URI are not exposed.
- Preferred subtitle language applies to embedded tracks; background audio and visible hidden folders can be controlled from Settings. No internet permission.
