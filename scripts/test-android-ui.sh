#!/usr/bin/env bash
set -euo pipefail
mkdir -p dist/screenshots
fixture=$(mktemp -d)
trap 'rm -rf "$fixture"' EXIT
for shape in landscape portrait; do
  size=480x270
  [[ "$shape" != portrait ]] || size=270x480
  ffmpeg -nostdin -loglevel error -f lavfi -i "testsrc2=size=$size:rate=24" \
    -f lavfi -i sine=frequency=440:sample_rate=44100 -t 65 -preset ultrafast -c:a aac -b:a 32k \
    -c:v libx264 -pix_fmt yuv420p -movflags +faststart "$fixture/$shape.mp4"
done
if [[ "${IS_RELEASE:-false}" == true ]]; then
  if [[ "${GITHUB_REF_TYPE:-}" == branch ]]; then
    previous="$fixture/lumina-previous.apk"
    curl --fail --silent --show-error --location --retry 3 \
      https://github.com/jhaa2k/lumina-player/releases/download/v0.6.0/lumina-player.apk \
      -o "$previous"
    adb install "$previous"
    adb shell dumpsys package com.lumina.player | grep -F 'versionName=0.6.0'
  fi
  adb install -r dist/lumina-player.apk
  if [[ "${GITHUB_REF_TYPE:-}" == branch ]]; then
    adb shell dumpsys package com.lumina.player | grep -F 'versionName=0.6.1'
  fi
else
  adb install -r dist/lumina-player-debug.apk
fi
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 0
adb shell svc wifi disable
adb shell svc data disable
landscape_uri=file:///data/user/0/com.lumina.player/files/landscape.mp4
portrait_uri=file:///data/user/0/com.lumina.player/files/portrait.mp4
if [[ "${IS_RELEASE:-false}" == true ]]; then
  # Exercise the actual non-debuggable APK through shared storage and MediaStore.
  folder=/sdcard/Movies/Lumina-QA
  adb shell mkdir -p "$folder"
  for shape in landscape portrait; do
    remote="$folder/library-$shape.mp4"
    adb push "$fixture/$shape.mp4" "$remote"
    adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$remote"
  done
  media_uri() {
    local shape="$1" id
    for _ in {1..20}; do
      id=$(adb shell content query --uri content://media/external/video/media --projection _id:_display_name |
        tr -d '\r' | sed -n "s/^Row: [0-9]* _id=\([0-9]*\), _display_name=library-$shape\.mp4$/\1/p")
      if [[ -n "$id" ]]; then
        printf 'content://media/external/video/media/%s\n' "$id"
        return
      fi
      sleep 1
    done
    echo "MediaStore did not index library-$shape.mp4" >&2
    adb shell content query --uri content://media/external/video/media --projection _id:_display_name >&2
    return 1
  }
  landscape_uri=$(media_uri landscape)
  portrait_uri=$(media_uri portrait)
else
  adb shell run-as com.lumina.player mkdir -p files
  for shape in landscape portrait; do
    adb shell run-as com.lumina.player sh -c "'cat > files/$shape.mp4'" < "$fixture/$shape.mp4"
    adb shell run-as com.lumina.player ls -l "files/$shape.mp4"
  done
fi
start_intent() {
  adb shell am force-stop com.lumina.player
  adb shell am start -W "$@" -n com.lumina.player/.MainActivity | grep -F 'Status: ok'
}
capture_ui() {
  adb shell uiautomator dump /sdcard/lumina-window.xml >/dev/null
  adb exec-out cat /sdcard/lumina-window.xml > "$fixture/window.xml"
}
node_center() {
  python3 - "$1" "$fixture/window.xml" <<'PY'
import re
import sys
import xml.etree.ElementTree as ET
label, filename = sys.argv[1:]
for node in ET.parse(filename).iter("node"):
    if label in (node.get("text"), node.get("content-desc")):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
        if x2 > x1 and y2 > y1:
            print((x1 + x2) // 2, (y1 + y2) // 2)
            break
else:
    raise SystemExit(1)
PY
}
find_label() {
  for _ in {1..5}; do
    if capture_ui && node_center "$1"; then return; fi
    sleep 1
  done
  echo "UI did not show: $1" >&2
  sed 's/></>\n</g' "$fixture/window.xml" | tail -40 >&2 || true
  return 1
}
tap_label() {
  local coords
  coords=$(find_label "$1")
  adb shell input tap $coords
}
wait_log() {
  local pid
  pid=$(adb shell pidof com.lumina.player | tr -d '\r')
  for _ in {1..15}; do
    adb logcat --pid="$pid" -d -s LuminaPlayback:D '*:S' > "$fixture/playback.log"
    if grep -Fq "$1" "$fixture/playback.log"; then echo "Verified: $1"; return; fi
    sleep 1
  done
  cat "$fixture/playback.log"
  adb logcat -d -b crash
  return 1
}
check_orientation() {
  adb exec-out screencap -p > "dist/screenshots/$1.png"
  python3 - "$1" "$2" <<'PY'
from struct import unpack
import sys
name, shape = sys.argv[1:]
with open(f"dist/screenshots/{name}.png","rb") as image:
    w, h = unpack(">II", image.read(24)[16:24])
assert (w > h) == (shape == "landscape"), (shape,w,h)
print(f"{name}: {w}x{h}")
PY
}

# Narrow phone plus larger text: Settings is readable, and unrelated controls stay off its home page.
adb shell wm size 880x1956
adb shell settings put system font_scale 1.3
start_intent -a android.intent.action.MAIN
tap_label 'Library settings'
find_label 'Personalize Lumina'
tap_label 'Appearance'
find_label 'Theme'
if node_center 'Resume' >/dev/null 2>&1; then exit 1; fi
adb exec-out screencap -p > dist/screenshots/00-narrow-appearance.png
tap_label 'Back to settings'
tap_label 'Playback'
find_label 'Screen rotation default'
if node_center 'Accent' >/dev/null 2>&1; then exit 1; fi
adb exec-out screencap -p > dist/screenshots/00-narrow-playback.png
adb shell wm size reset
adb shell settings put system font_scale 1.0
start_intent -a android.intent.action.MAIN
find_label 'Open file'
tap_label 'Library actions'
find_label 'Browse storage folders'
tap_label 'Close Library actions'
if grep -Eq 'Open URL|Connect to WebDAV' "$fixture/window.xml"; then exit 1; fi
tap_label 'Library settings'
find_label 'Personalize Lumina'
adb exec-out screencap -p > dist/screenshots/01-settings-hub.png
tap_label 'Appearance'
tap_label 'Violet'
sleep 1
if [[ "${IS_RELEASE:-false}" != true ]]; then
  adb shell run-as com.lumina.player cat shared_prefs/lumina.xml | grep -F 'name="appearance_accent" value="1"'
fi
adb exec-out screencap -p > dist/screenshots/01-settings.png
# Exercise the folder-first UI from MediaStore with the same offline fixtures.
adb shell pm grant com.lumina.player android.permission.READ_EXTERNAL_STORAGE
if [[ "${IS_RELEASE:-false}" != true ]]; then
  adb shell am instrument -w com.lumina.player/.LibraryFixtureInstrumentation | tee "$fixture/seed.log"
  grep -F 'Published 2 fixture videos' "$fixture/seed.log"
fi
start_intent -a android.intent.action.MAIN
find_label 'Folders'
find_label 'Switch to grid'
find_label 'Lumina-QA'
check_library_theme() {
  local theme="$1" expected="$2"
  tap_label 'Library settings'
  tap_label 'Appearance'
  tap_label "$theme"
  tap_label 'Back to settings'
  tap_label 'Back from settings'
  find_label 'Lumina-QA'
  local shot="dist/screenshots/07-library-$theme.png"
  adb exec-out screencap -p > "$shot"
  python3 - "$shot" "$expected" <<'PY'
import subprocess
import sys
shot, expected = sys.argv[1:]
pixels = subprocess.check_output([
    "ffmpeg", "-v", "error", "-i", shot, "-vf", "crop=2:2:2:220,format=rgb24",
    "-frames:v", "1", "-f", "rawvideo", "-"
])
rgb = pixels[:3].hex()
assert rgb == expected, f"{shot}: expected {expected}, got {rgb}"
print(f"{shot} uses #{rgb}")
PY
}
check_library_theme Dark 121212
check_library_theme Light f5f6f2
tap_label 'Lumina-QA'
find_label 'library-portrait.mp4'
adb exec-out screencap -p > dist/screenshots/06-folder-library.png
tap_label 'Filters'
tap_label 'Portrait'
tap_label 'Close Library filters'
find_label 'library-portrait.mp4'
if node_center 'library-landscape.mp4' >/dev/null 2>&1; then
  echo 'Portrait filter did not remove the landscape video' >&2
  exit 1
fi
tap_label 'Details for library-portrait.mp4'
find_label 'File details'
tap_label 'Close File details'
tap_label 'Filters · 1'
tap_label 'Reset filters'
tap_label 'Close Library filters'
find_label 'library-landscape.mp4'
echo 'Verified: MediaStore folders, file details and orientation filtering work offline'

adb logcat -c
start_intent -a android.intent.action.VIEW -t video/mp4 -d 'https://example.invalid/no.mp4'
find_label 'Open a local video'
if adb logcat -d -s LuminaPlayback:D '*:S' | grep -Fq 'Playback ready'; then exit 1; fi

adb logcat -c
start_intent -a android.intent.action.VIEW -t video/mp4 -d "$landscape_uri"
wait_log 'Playback ready'
wait_log 'Screen mode Auto → LandscapeLeft'
sleep 1
check_orientation 02-video-automatic-landscape landscape
wait_log 'Overlay auto-hidden'
sleep .5
adb logcat -c
start_intent -a android.intent.action.VIEW -t video/mp4 -d "$portrait_uri"
wait_log 'Playback ready'
wait_log 'Screen mode Auto → Portrait'
sleep 1
check_orientation 03-video-automatic-portrait portrait
read -r w h <<< "$(python3 - <<'PY'
from struct import unpack
with open("dist/screenshots/03-video-automatic-portrait.png","rb") as img:
    print(*unpack(">II", img.read(24)[16:24]))
PY
)"
wait_log 'Overlay auto-hidden'
sleep .5
adb shell input swipe "$((w * 2 / 3))" "$((h * 4 / 10))" "$((w * 2 / 3))" "$((h * 6 / 10))" 430
adb exec-out screencap -p > dist/screenshots/10-volume-dial-right.png
wait_log 'Volume gesture'
adb shell input swipe "$((w / 3))" "$((h * 5 / 10))" "$((w / 3))" "$((h * 4 / 10))" 420
adb exec-out screencap -p > dist/screenshots/11-brightness-dial-left.png
wait_log 'Brightness gesture'
adb shell input swipe "$((w / 4))" "$((h / 2))" "$((w / 2))" "$((h / 2))" 400
wait_log 'Gesture seek committed'
# Reveal at a gap in the transport, then press its central Play/Pause before auto-hide.
# uiautomator waits for accessibility idle, which can exceed three seconds on CI.
adb shell "input tap $((w / 4)) $((h / 2)); sleep 0.65; input tap $((w / 2)) $((h * 48 / 100))"
find_label 'Play'
node_center 'Seek timeline'
lock=$(node_center 'Lock controls')
gear=$(node_center 'Playback options')
rotate=$(node_center 'Rotate video or screen')
adb shell input tap $gear
read -r grid_x grid_y <<< "$(find_label 'Playback options panel')"
echo "Portrait options header: ($grid_x, $grid_y) of $w x $h"
[[ "$grid_y" -gt "$(( h / 4 ))" ]]
find_label 'Audio tracks'
adb exec-out screencap -p > dist/screenshots/08-playback-grid-portrait.png
tap_label 'Customize controls'
find_label 'Tick marks on sliders'
if node_center 'Seek timeline' >/dev/null 2>&1; then echo 'Transport was exposed behind the modal' >&2; exit 1; fi
echo 'Verified: Player transport is not exposed behind Customize player'
tap_label 'Pop-ups'
find_label 'Panel opacity · 92%'
find_label 'Video backdrop blur · 0 dp'
adb exec-out screencap -p > dist/screenshots/05-popup-controls.png
tap_label 'Done'
find_label 'Seek timeline'
echo 'Verified: Player transport returns after closing Customize player'
adb shell input tap $lock
wait_log 'Controls locked'
tap_label 'Unlock controls'
wait_log 'Controls unlocked'
adb shell input tap $rotate
tap_label 'Landscape left'
wait_log 'Manual screen LandscapeLeft'
sleep 1
check_orientation 04-manual-landscape landscape

# The earlier portrait test paused playback. Manual rotation must not resume it.
find_label 'Play'
tap_label 'Playback options'
read -r grid_x grid_y <<< "$(find_label 'Playback options panel')"
read -r lw lh <<< "$(python3 - <<'PY2'
from struct import unpack
with open("dist/screenshots/04-manual-landscape.png","rb") as img:
    print(*unpack(">II", img.read(24)[16:24]))
PY2
)"
echo "Landscape options header: ($grid_x, $grid_y) of $lw x $lh"
[[ "$grid_x" -gt "$(( lw / 2 ))" ]]
find_label 'Audio tracks'
adb exec-out screencap -p > dist/screenshots/09-playback-grid-landscape.png
adb shell input keyevent 4
find_label 'Seek timeline'
