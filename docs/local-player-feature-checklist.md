# Local-player feature checklist

This is a source-level inventory, not a device-compatibility guarantee. “Pending”
means the option is not advertised as working. Release builds remain offline.

| Requested area | Available in the app | Partial or pending |
|---|---|---|
| Transport | Play/pause, folder/playlist queue with previous/next, 5/10/15/30 s skips, ticked seekbar with time preview, tap total/remaining | Seek thumbnails not shipped |
| Gestures | Left brightness (0–100%, System from its panel), right Android media volume with app-only boost above 100% where supported, horizontal seek with signed delta in HUD, left/right and center double taps, configurable temporary 2× hold, 400% pinch | Independent drag to pan after pinch pending |
| Display | Fit, Fill/crop, Stretch, Original, 16:9, 4:3, 21:9 framing; Auto/device/manual including reverse; separate video rotation, touch lock, PiP, background audio | Original never upscales but fits larger clips to the viewport. Unlock is a visible button, not a hold or multi-tap. PNG export captures the rendered texture, not guaranteed native resolution |
| Audio | Embedded audio selection and Off, native media volume plus optional session boost up to 200%, device-dependent five-band EQ with presets/custom bands and Night preset | ±5000 ms delay, true night DRC, mono, HDMI/ARC passthrough pending |
| Subtitle sources | Embedded tracks and external document picker, local SRT/VTT and ASS/SSA text extraction | No same-folder auto-discovery, SUB/SMI, dual languages or online provider. ASS/SSA visual styling isn’t reproduced |
| Subtitle timing & style | External caption offset, selectable encodings, font presets, size, text/background color, bold/italic, edge styles, position; external file and offsets remembered where allowed | Subtitle speed, embedded offset, imported TTF/OTF, independent stroke width / shadow blur, full ASS styling and override pending |
| Decoding | Media3 and available platform codecs with decoder initialization fallback | No claimed HW+/FFmpeg SW, AVI/WMV/VOB/ISO, Xvid/DivX/DTS/DTS-HD guarantee. MP4/MKV/MOV/FLV/WebM/TS/M2TS/3GP and H.264/HEVC/AV1/VP8/VP9/MPEG-4/AAC/MP3/AC3/EAC3/FLAC/Opus/Vorbis/PCM vary by extractor, tracks, device and Android version |
| Playback tuning | 0.25–4× in .05× steps, preserve pitch toggle, repeat current or queue, A–B, sleep with custom minutes/end/fade, autoplay next | Deinterlace modes, software brightness/contrast/saturation/hue/gamma, HDR-to-SDR and display frame matching pending |
| Library | Folder-first plus all-video view, grid/list, ordering by name/modified/size/duration/resolution + direction, instant search, folder picker, app-only hide, share | No full hierarchical index, fixed 2/3/4 column setting, rename/delete/move/copy tool, general .nomedia editing, “New” badge or per-thumbnail resume bar across the full grid |
| Details & collections | Video info (available track details, resolution/FPS), library size/path, continue watching, playlist create/rename/reorder/delete, favorites and clearable watch history | Codec/container/bitrate fields depend on metadata; no complete native MediaInfo inspector |
| Privacy | App lock uses Android device authentication; vault stores encrypted copies outside gallery; Incognito avoids saving playback history/resume and restricts exports | No app-specific PIN/pattern/decoy; a copied vault file does not remove the original |
| Preferences | Light/Dark/System/AMOLED and accent, thumbnails toggle, resume mode (last/ask/start), autoplay, pause on noisy audio route, optional keep-awake when paused, panel-only blur, and overlay appearance and timing | Configurable cache budget, reconnect auto-resume and hardware key remapping pending |
| Connectivity | No internet permission; local documents, SD/USB where providers allow | Optional Chromecast/AirPlay/DLNA, URLs/HLS/DASH/RTSP, SMB/FTP/SFTP/WebDAV are excluded from the offline app |
| Backup & diagnostics | Settings JSON export/import/reset, playlist M3U interoperability; cache tools and video info | No bundled settings + playlists JSON/XML; no live FPS/dropped-frame/decoder/buffer overlay |
