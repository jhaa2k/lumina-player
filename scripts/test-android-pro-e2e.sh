#!/usr/bin/env bash
set -Eeuo pipefail
mkdir -p dist/screenshots
fixture=$(mktemp -d)
ffmpeg -nostdin -loglevel error -f lavfi -i testsrc2=size=480x270:rate=24 -f lavfi -i sine=frequency=440:sample_rate=44100 -t 120 -preset ultrafast -c:a aac -b:a 32k -c:v libx264 -pix_fmt yuv420p -movflags +faststart "$fixture/fixture.mp4"
python3 -m http.server 8765 --bind 127.0.0.1 --directory "$fixture" > "$fixture/http.log" 2>&1 &
server=$!
trap 'kill "$server" 2>/dev/null || true; rm -rf "$fixture"; adb reverse --remove tcp:8765 >/dev/null 2>&1 || true' EXIT
report_failure() {
  local exit_code=$1 line=$2
  set +e
  echo "QA failed at script line $line (exit $exit_code)"
  adb shell uiautomator dump /sdcard/lumina-window.xml >/dev/null 2>&1
  adb exec-out cat /sdcard/lumina-window.xml | sed 's/></>\n</g' | tail -45
  adb shell run-as com.lumina.player find files -name meta.json -print
  adb logcat -d -s LuminaPlayback:D WM-WorkerWrapper:D WM-SystemJobService:D '*:S' | tail -75
  cat "$fixture/http.log"
}
trap 'report_failure "$?" "$LINENO"' ERR
curl --fail --retry 5 --retry-connrefused --silent --output /dev/null http://127.0.0.1:8765/fixture.mp4
adb reverse tcp:8765 tcp:8765
adb install -r dist/lumina-player-debug.apk
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 0
adb shell am force-stop com.lumina.player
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

tap_download_checkbox() {
  find_label "$1" >/dev/null
  local coordinates x y density
  density=$(adb shell wm density | grep -oE '[0-9]+' | tail -1)
  coordinates=$(python3 - "$1" "$fixture/window.xml" "$density" <<'PY'
import re, sys, xml.etree.ElementTree as ET
label, xml, density = sys.argv[1:]
root = ET.parse(xml)
for node in root.iter('node'):
    if node.get('text') != label:
        continue
    x1, y1, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds', '')))
    cy = (y1+y2)//2
    for box in root.iter('node'):
        if box.get('checkable') != 'true':
            continue
        l,t,r,b = map(int, re.findall(r'\d+', box.get('bounds', '')))
        if t <= cy <= b and l <= x1 <= r+3:
            print((l+r)//2, (t+b)//2)
            break
    else:
        print(x1 - round(24*int(density)/160), cy)
    break
else:
    raise SystemExit(1)
PY
)
  read -r x y <<< "$coordinates"
  adb shell input tap "$x" "$y"
}
tap_label() {
  local x y coordinates
  coordinates=$(find_label "$1")
  read -r x y <<< "$coordinates"
  adb shell input tap "$x" "$y"
}

wait_log_after() {
  local marker="$1" expected="$2" 
  for _ in {1..30}; do
    adb logcat -d -s LuminaPlayback:D '*:S' > "$fixture/pro-e2e.log"
    if awk -v marker="$marker" -v expected="$expected" 'index($0,marker){active=1;next} active && index($0,expected){found=1} END{exit !found}' "$fixture/pro-e2e.log"; then
      printf '%s passed\n' "$expected"
      return 0
    fi
    sleep 1
  done
  cat "$fixture/pro-e2e.log" >&2
  return 1
}

scroll_menu() {
  # Restrict swipe to the visible trailing popup/sheet instead of the video.
  adb shell input swipe 900 1820 900 790 300
}

adb shell log -t LuminaPlayback QA_AUDIO_BEGIN
tap_label 'Open URL'
tap_label 'Video URL'
adb shell input text 'http://127.0.0.1:8765/fixture.mp4'
adb shell input keyevent 4
tap_label 'Play'
wait_log_after QA_AUDIO_BEGIN 'Playback ready'

# Keep the native toolbar visible long enough for scripted accessibility lookup.
for _ in {1..4}; do
  if adb shell uiautomator dump /sdcard/lumina-window.xml >/dev/null 2>&1 &&
     adb exec-out cat /sdcard/lumina-window.xml > "$fixture/window.xml" &&
     coords=$(node_center 'Playback options' 2>/dev/null); then
    read -r x y <<< "$coords"
    adb shell input tap "$x" "$y"
    break
  fi
  adb shell input tap 360 1170
  sleep .45
done
for _ in {1..3}; do
  if adb shell uiautomator dump /sdcard/lumina-window.xml >/dev/null 2>&1 &&
     adb exec-out cat /sdcard/lumina-window.xml > "$fixture/window.xml" &&
     coords=$(node_center 'Play audio in background' 2>/dev/null); then
    read -r x y <<< "$coords"
    adb shell input tap "$x" "$y"
    break
  fi
  scroll_menu
done
wait_log_after QA_AUDIO_BEGIN 'Pro background audio playing'
adb shell dumpsys activity services com.lumina.player > "$fixture/audio-services.txt"
grep -F 'ProMediaSessionService' "$fixture/audio-services.txt"
grep -F 'isForeground=true' "$fixture/audio-services.txt"
find_label 'Background audio'
adb shell input keyevent KEYCODE_SLEEP
sleep 4
adb shell dumpsys media_session > "$fixture/audio-session.txt"
grep -F 'com.lumina.player' "$fixture/audio-session.txt"
grep -E 'state=PlaybackState \{state=3([, ]|$)' "$fixture/audio-session.txt"
printf 'Screen-off media session reports PLAYING\n'
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
tap_label 'Stop'

tap_label 'Downloads'
tap_label 'Direct MP4 URL'
adb shell input text 'http://127.0.0.1:8765/fixture.mp4'
adb shell input keyevent 4
tap_download_checkbox 'Wi-Fi or unmetered network only'
tap_download_checkbox 'Allow this unencrypted HTTP link'
tap_label 'Queue download'
find_label 'Download queued.'
echo 'Download entry queued with cleartext permission'
# Scroll inside the dialog rather than using the popup's right-edge coordinates.
for _ in {1..10}; do
  adb shell input swipe 540 1480 540 1090 350
  if adb shell uiautomator dump /sdcard/lumina-window.xml >/dev/null 2>&1 &&
     adb exec-out cat /sdcard/lumina-window.xml > "$fixture/window.xml" &&
     node_center 'Play offline' > "$fixture/offline-coords.txt" 2>/dev/null; then break; fi
  sleep 2
done
if [[ ! -s "$fixture/offline-coords.txt" ]]; then
  echo "Download was queued but never exposed Play offline" >&2
  false
fi
read -r offline_x offline_y < "$fixture/offline-coords.txt"
adb reverse --remove tcp:8765
kill "$server" 2>/dev/null || true
adb shell log -t LuminaPlayback QA_OFFLINE_BEGIN
adb shell input tap "$offline_x" "$offline_y"
wait_log_after QA_OFFLINE_BEGIN 'Playback ready'
adb exec-out screencap -p > dist/screenshots/08-offline-playback.png
printf 'Downloaded MP4 played after fixture server shut down\n'
