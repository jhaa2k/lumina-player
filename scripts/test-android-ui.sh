#!/usr/bin/env bash
set -euo pipefail
mkdir -p dist/screenshots
fixture=$(mktemp -d)
ffmpeg -nostdin -loglevel error -f lavfi -i testsrc2=size=480x270:rate=24 -f lavfi -i sine=frequency=440:sample_rate=44100 -t 110 -preset ultrafast -c:a aac -b:a 32k -c:v libx264 -pix_fmt yuv420p -movflags +faststart "$fixture/fixture.mp4"
python3 -m http.server 8765 --bind 127.0.0.1 --directory "$fixture" > "$fixture/http.log" 2>&1 &
server=$!
trap 'kill "$server" 2>/dev/null || true; rm -rf "$fixture"; adb reverse --remove tcp:8765 >/dev/null 2>&1 || true' EXIT
curl --fail --retry 5 --retry-connrefused --silent --output /dev/null http://127.0.0.1:8765/fixture.mp4
adb reverse tcp:8765 tcp:8765
adb install -r dist/lumina-player-debug.apk
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell am start -W -n com.lumina.player/.MainActivity | tee "$fixture/launch.log"
grep -F 'Status: ok' "$fixture/launch.log"

node_center() {
  python3 - "$1" "$fixture/window.xml" <<'PY'
import re
import sys
import xml.etree.ElementTree as ET
label, filename = sys.argv[1:]
for n in ET.parse(filename).iter("node"):
    if label not in (n.get("text"), n.get("content-desc")):
        continue
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds", "")))
    if x2 > x1 and y2 > y1:
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
else:
    raise SystemExit(1)
PY
}

find_label() {
  for _ in {1..6}; do
    if adb shell uiautomator dump /sdcard/lumina-window.xml >/dev/null 2>&1 &&
       adb exec-out cat /sdcard/lumina-window.xml > "$fixture/window.xml" &&
       node_center "$1" 2>/dev/null; then
      return 0
    fi
    sleep 1
  done
  echo "UI did not show: $1" >&2
  sed 's/></>\n</g' "$fixture/window.xml" | tail -40 >&2
  return 1
}

tap_label() {
  local x y coordinates
  coordinates=$(find_label "$1")
  read -r x y <<< "$coordinates"
  adb shell input tap "$x" "$y"
}

find_label 'Open file'
find_label 'Open URL'
tap_label 'Connect to WebDAV'
find_label 'HTTPS folder URL'
tap_label 'Close'
tap_label 'Library settings'
find_label 'Make Lumina yours'
find_label 'Violet'
tap_label 'Violet'
sleep 1
adb shell run-as com.lumina.player cat shared_prefs/lumina.xml | grep -F 'name="appearance_accent" value="1"'
adb exec-out screencap -p > dist/screenshots/08-settings.png
read -r ui_w ui_h <<< "$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1 | tr x ' ')"
for _ in {1..5}; do
  adb shell input swipe "$((ui_w / 2))" "$((ui_h * 8 / 10))" "$((ui_w / 2))" "$((ui_h * 3 / 10))" 300
done
tap_label 'Set up app lock'
find_label 'Turn on app lock?'
tap_label 'Cancel'
tap_label 'Back from settings'
tap_label 'Browse folders'
find_label 'Add folder'
adb shell input keyevent 4
tap_label 'Downloads'
find_label 'Direct MP4 URL'
adb shell input keyevent 4
adb exec-out screencap -p > dist/screenshots/01-library.png
tap_label 'Open URL'
tap_label 'Video URL'
adb shell input text 'http://127.0.0.1:8765/fixture.mp4'
adb shell input keyevent 4
tap_label 'Play'

ready=false
for _ in {1..15}; do
  adb logcat -d -s LuminaPlayback:D '*:S' > "$fixture/playback.log"
  if grep -Fq 'Playback ready' "$fixture/playback.log"; then
    ready=true
    break
  fi
  sleep 1
done
cat "$fixture/playback.log"
if [[ "$ready" != true ]]; then
  cat "$fixture/http.log"
  adb logcat -d -t 150
  exit 1
fi
sleep 2
adb exec-out screencap -p > dist/screenshots/02-playback.png
assert_playback_event() {
  local expected="$1"
  for _ in {1..10}; do
    adb logcat -d -s LuminaPlayback:D '*:S' > "$fixture/playback.log"
    if grep -Fq "$expected" "$fixture/playback.log"; then
      printf '%s\n' "$expected"
      return 0
    fi
    sleep 1
  done
  cat "$fixture/playback.log" >&2
  echo "Missing playback event: $expected" >&2
  adb shell dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' >&2 || true
  adb logcat -d -b crash >&2 || true
  adb shell uiautomator dump /sdcard/lumina-window.xml >&2 || true
  adb exec-out cat /sdcard/lumina-window.xml | sed 's/></>\n</g' | tail -55 >&2 || true
  return 1
}

ui_tap_pulse() {
  adb shell input tap "$((width / 2))" "$((height / 2))"
}

read -r width height <<< "$(python3 - <<'PY'
from struct import unpack
with open("dist/screenshots/02-playback.png", "rb") as image:
    print(*unpack(">II", image.read(24)[16:24]))
PY
)"
# Test gestures inside the video body, away from Android's landscape inset.
assert_playback_event 'Initial screen Auto'
# Capture that Android's user-selection rotates before any manual in-player choice.
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
sleep 2
adb exec-out screencap -p > dist/screenshots/09-auto-landscape.png
python3 - <<'ROT'
from struct import unpack
with open("dist/screenshots/09-auto-landscape.png", "rb") as image:
    w, h = unpack(">II", image.read(24)[16:24])
assert w > h, f"Auto rotation did not follow Android's orientation: {w}x{h}"
ROT
adb shell settings put system user_rotation 0
sleep 4
run_swipe() {
  printf 'Injecting swipe on %sx%s: %s\n' "$width" "$height" "$*"
  adb shell input touchscreen swipe "$@"
}
run_swipe "$((width * 2 / 3))" "$((height * 4 / 10))" "$((width * 2 / 3))" "$((height * 6 / 10))" 430
assert_playback_event 'Volume gesture'
run_swipe "$((width / 3))" "$((height * 6 / 10))" "$((width / 3))" "$((height * 4 / 10))" 430
assert_playback_event 'Brightness gesture'
run_swipe "$((width / 4))" "$((height / 2))" "$((width / 2))" "$((height / 2))" 500
assert_playback_event 'Gesture seek committed'

if ! adb shell uiautomator dump /sdcard/lumina-window.xml >/dev/null 2>&1 || ! adb exec-out cat /sdcard/lumina-window.xml | grep -Fq 'Lock controls'; then
  ui_tap_pulse
fi
lock_center=$(find_label 'Lock controls')
menu_center=$(node_center 'Playback options')
rotate_center=$(node_center 'Rotate video or screen')
read -r lock_x lock_y <<< "$lock_center"
read -r menu_x menu_y <<< "$menu_center"
adb shell input tap "$lock_x" "$lock_y"
assert_playback_event 'Controls locked'
find_label 'Unlock controls'
adb exec-out screencap -p > dist/screenshots/04-locked.png
tap_label 'Unlock controls'
# Use the position from the same, unchanged layout before the auto-hide timer expires.
adb shell input tap "$menu_x" "$menu_y"
assert_playback_event 'Controls unlocked'
tap_label 'Crop to fill'
assert_playback_event 'Video size Crop'
adb exec-out screencap -p > dist/screenshots/05-crop.png

# The toolbar positions were captured before locking, while it was visible.
# Open its rotation button promptly rather than waiting for a second UI dump.
read -r rotate_x rotate_y <<< "$rotate_center"
sleep 4
adb shell input tap "$((width / 3))" "$((height / 2))"
sleep 0.7
adb shell input tap "$rotate_x" "$rotate_y"
tap_label '90°'
assert_playback_event 'Manual angle 90'
assert_playback_event 'Applied video texture angle 90'
adb exec-out screencap -p > dist/screenshots/06-video-rotation.png
tap_label 'Landscape left'
assert_playback_event 'Manual screen LandscapeLeft'
sleep 2
adb shell pidof com.lumina.player
adb exec-out screencap -p > dist/screenshots/07-manual-landscape.png
python3 - <<'ROT'
from struct import unpack
with open("dist/screenshots/07-manual-landscape.png", "rb") as image:
    width, height = unpack(">II", image.read(24)[16:24])
assert width > height, f"Manual landscape did not turn the window: {width}x{height}"
print(f"Manual landscape checked at {width}x{height}")
ROT


adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
sleep 2
adb shell pidof com.lumina.player
adb exec-out screencap -p > dist/screenshots/03-landscape.png
python3 - <<'PY'
from pathlib import Path
from struct import unpack
path = Path("dist/screenshots/03-landscape.png")
header = path.read_bytes()[:24]
assert header.startswith(b"\x89PNG\r\n\x1a\n")
w, h = unpack(">II", header[16:24])
assert w > h, f"Expected landscape, got {w}x{h}"
print(f"Landscape screenshot verified at {w}x{h}")
PY
