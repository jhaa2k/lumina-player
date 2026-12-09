# Lumina Player

Offline video player for Android with a glass-blur UI, light and dark themes, subtitles, audio tracks, equalizer and network stream support.

## Included now
- Video library from device storage (MediaStore) with thumbnails
- Glass cards, depth shadows and blurred colour blobs (real blur on Android 12+)
- System, light and dark theme switch, Poppins font
- Media3 ExoPlayer: local files, HTTP(S), HLS and DASH streams
- Built-in controller: speed, audio track and subtitle selection, embedded and sidecar tracks
- System equalizer (per-band sliders)
- Opens videos from other apps (VIEW intent)

## Roadmap
Gestures (brightness, volume, seek), PiP, A-B repeat, sleep timer, subtitle styling and delay, folders view, resume position, AMOLED theme, settings screen.

## Build an APK from GitHub Actions

Open **Actions → Android APK → Run workflow** and pick `main`. Pushes to `main` and pull requests also run the build. When it passes, open the run and download the **lumina-player-apk** artifact, then extract `lumina-player-debug.apk`. The APK is debug-signed for testing; it is not an update for a release-signed install.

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
