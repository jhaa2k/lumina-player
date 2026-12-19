# Offline player coverage

Lumina keeps Media3 ExoPlayer and uses the codecs available on each Android
device. The offline APK has no INTERNET permission. Android 8 (API 26) remains
the minimum; Android 5–7 have not been validated. File extensions do not
guarantee decoding. No FFmpeg, libmpv or LibVLC decoder is bundled.

- **In this update:** Android 14+ selected-video access and reselection, AMOLED
  appearance without changing the default palette, global search with recent
  queries, and Media3 fallback to
  another available decoder when initialization fails.
- **Available already:** folder-first library, grid/list, sorting and filters,
  local file/folder picker, history/resume, playlists, favorites, app lock and
  private library, rotation, seek and volume gestures, A–B loop, speed, sleep
  timer, PiP, background audio, audio tracks, caption controls, snapshots and
  eligible clip exports. Capabilities and device-specific limits still apply.
- **Not included in this update:** guaranteed codec/container coverage,
  a separate FFmpeg software mode, Android 5 support, a frame-accurate editor,
  casting, cloud subtitle sync, and Trakt. Network integrations would need a
  separate opt-in design rather than silently changing this offline build.

## Before publishing

- Verify API 30 library/SAF, airplane mode playback, compact and landscape layouts.
- On API 34+, choose selected videos, change selection, then deny access;
  the library should update and Open file should still work.
- Switch appearance to AMOLED, restart and confirm the setting persists. Check
  contrast in Light/Dark/AMOLED and large system text.
- Test local H.264/AAC MP4, multiple audio tracks and SRT/VTT; try a file
  without a supported decoder and confirm the error is readable.
- Verify the release APK package and permanent signer, install over the
  previous release with test history, and publish that exact verified file.
