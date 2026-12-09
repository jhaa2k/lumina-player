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

## Enable the APK workflow (one step)
Move `ci/build.yml` to `.github/workflows/build.yml` (GitHub web: open the file, rename it to that path, commit).

## Build locally
```bash
bash scripts/get-fonts.sh   # downloads Poppins
gradle assembleRelease
```
Needs JDK 17 and the Android SDK.

## Signed APK from GitHub Actions
Every push to `main` builds `lumina-player.apk` (Actions > run > Artifacts). Pushing a tag like `v0.1.0` also publishes it as a GitHub Release.

Use your own permanent key so updates install over older versions. Create it once:
```bash
keytool -genkeypair -v -keystore lumina.jks -alias lumina -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 lumina.jks   # copy the output
```
Then add these repository secrets (Settings > Secrets and variables > Actions):
`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

Keep `lumina.jks` private and backed up. Never commit it.

## Installing
Download the APK, open it, and allow "Install unknown apps" for your browser or file manager. Play Protect may show an unknown-developer prompt for apps outside the Play Store; choose Install anyway.
