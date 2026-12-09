# Lumina Pro upgrade implementation status

The existing Kotlin/Compose/Media3 app and its package ID are retained. The
full upgrade is tracked as separate, testable slices; source inclusion is not
a claim of codec parity, physical device testing, or a production release.

| Area | Initial implementation | Remaining from the upgrade spec |
| :-- | :-- | :-- |
| Rotation and framing | Independent screen orientation and 0°/90°/180°/270° video transforms; manual fullscreen; expanded fit choices | Physical sensor/OEM, large-screen and secure-surface matrix; fine framing/secure surface check on diverse devices |
| Library | Per-media SQLite resume, migration, history, favorites, playlists, queues and curated M3U import/export, scoped SAF folder browsing/index | Broad file operations, metadata filters/sort completeness, thumbnail cache controls |
| Playback | Speed, A–B looping, repeat-one, sleep/fade, sliders, custom individual gestures, pinch, manual PiP and explicit background audio media service | Decoder switching/metrics, frame-step, night filters, full gesture customization and shuffle/repeat playlist polish |
| Subtitles | Local SRT/WebVTT/ASS/SSA text cues, live offset, style, encoding, native embedded selection | Full authored ASS rendering, embedded offset, same-name and remote subtitle discovery, subtitle provider, dual subtitles and translation |
| Streaming | HTTP(S)/HLS/DASH Media3 playback, RTSP TCP, network buffer/retry controls, secure HTTPS link recents/favorites and track quality selection, direct MP4 offline downloads, HTTPS WebDAV without durable credentials | SMB/FTPS, credentialed shares/headers/proxy, adaptive offline downloads and comprehensive reconnect tests |
| Exports | PNG and eligible local H.264/AAC MP4 trim/remux | GIF, frame-accurate transcode and broad codec export; physical output checks |
| Settings and privacy | Resume defaults, session incognito, opt-in Android device-credential app lock, read-only settings preview and SAF settings JSON export/import/reset | Complete settings tree, secure vault device verification (ciphertext prototype compiled, entry not enabled), UI-level provenance/diagnostics and permission matrix |
| OS and releases | Android 11 emulator smoke workflow | Physical Android 8+/ARM64 validation, persistent release signer, Chromecast/DLNA, widget/tile and accessibility/thermal gates |

A feature with a missing engine capability must stay hidden or explain why it
is unavailable. Do not treat a debug APK as a stable long-lived distribution.
