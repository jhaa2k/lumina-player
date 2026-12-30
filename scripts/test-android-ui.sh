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
adb install -r "${DEBUG_TEST_APK:-dist/lumina-player-debug.apk}"
# Start UI assertions with the library permission granted on a clean Android 11 emulator.
adb shell pm grant com.lumina.player android.permission.READ_EXTERNAL_STORAGE
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 0
adb shell svc wifi disable
adb shell svc data disable
adb shell am instrument -w com.lumina.player/.SettingsBackupInstrumentation | tee "$fixture/backup.log"
grep -F 'Verified 8 sort backup round trips' "$fixture/backup.log"
adb shell am instrument -w com.lumina.player/.SharingInstrumentation | tee "$fixture/share.log"
grep -F 'Verified incoming single/multi share and outgoing read-only URI grants' "$fixture/share.log"
adb shell run-as com.lumina.player mkdir -p files
for shape in landscape portrait; do
  adb shell run-as com.lumina.player sh -c "'cat > files/$shape.mp4'" < "$fixture/$shape.mp4"
  adb shell run-as com.lumina.player ls -l "files/$shape.mp4"
done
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
# A clean install has no MediaStore entries yet; assert the intentional empty-library state.
find_label 'No device videos yet'
adb exec-out screencap -p > dist/screenshots/23-home-narrow.png
tap_label 'Settings tab'
find_label 'Settings'
adb exec-out screencap -p > dist/screenshots/24-settings-narrow.png
find_label 'Appearance'
find_label 'Dark'
find_label 'Light'
find_label 'System'
find_label 'Playback'
find_label 'Swipe gestures'
find_label 'Resume playback'
find_label 'Background play'
find_label 'Language and subtitles'
if node_center 'Resume' >/dev/null 2>&1; then exit 1; fi
adb exec-out screencap -p > dist/screenshots/00-narrow-settings.png
adb shell wm size reset
adb shell settings put system font_scale 1.0
start_intent -a android.intent.action.MAIN
tap_label 'Library tab'
tap_label 'Browse Videos'
find_label 'Open file'
tap_label 'Library actions'
find_label 'Browse storage folders'
tap_label 'Close Library actions'
if grep -Eq 'Open URL|Connect to WebDAV' "$fixture/window.xml"; then exit 1; fi
adb exec-out screencap -p > dist/screenshots/21-library-actions.png
tap_label 'Settings tab'
find_label 'Settings'
if node_center 'Share & receive videos' >/dev/null 2>&1; then echo 'Share is duplicated in Settings' >&2; exit 1; fi
adb exec-out screencap -p > dist/screenshots/01-settings-hub.png
find_label 'Appearance'
find_label 'Dark'
find_label 'Swipe gestures'
find_label 'Resume playback'
find_label 'Background play'
find_label 'Language and subtitles'
if node_center 'Share & receive videos' >/dev/null 2>&1; then
  echo 'Share & receive must not appear as an unrelated Settings control' >&2; exit 1
fi
adb exec-out screencap -p > dist/screenshots/01-settings.png
tap_label 'Library tab'
echo 'Verified: reference Settings sections and compact theme controls'
# Exercise the folder-first UI from MediaStore with the same offline fixtures.
adb shell pm grant com.lumina.player android.permission.READ_EXTERNAL_STORAGE
adb shell am instrument -w com.lumina.player/.LibraryFixtureInstrumentation | tee "$fixture/seed.log"
grep -F 'Published 2 fixture videos' "$fixture/seed.log"
start_intent -a android.intent.action.MAIN
# The earlier library checks intentionally leave the app on the Videos page.
# Navigate explicitly to Home before asserting its Continue watching section.
tap_label 'Home tab'
find_label 'Continue watching'
adb exec-out screencap -p > dist/screenshots/00-reference-home.png
tap_label 'Library tab'
find_label 'Browse Folders'
tap_label 'Browse Videos'
find_label 'library-portrait.mp4'
find_label 'Sort'
find_label 'Filters'
adb exec-out screencap -p > dist/screenshots/00-reference-library.png
tap_label 'Sort'
find_label 'Select Sort videos by'
find_label 'Direction'
tap_label 'Close Sort library'
tap_label 'Home tab'
find_label 'Continue watching'
echo 'Verified: reference Home, Library navigation, sort and filter routes available'
tap_label 'Library tab'
tap_label 'Browse Folders'
find_label 'Switch to grid'
find_label 'Lumina-QA'
check_library_theme() {
  local theme="$1" expected="$2"
  tap_label 'Settings tab'
  find_label 'Settings'
  tap_label "$theme"
  tap_label 'Library tab'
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
check_library_theme Dark 09090d
check_library_theme Light f7f8f4
tap_label 'Lumina-QA'
find_label 'library-portrait.mp4'
tap_label 'Select videos'
find_label '0 selected'
tap_label 'Select all'
find_label '2 selected'
find_label 'Share videos'
tap_label 'Exit selection'
tap_label 'Details for library-portrait.mp4'
find_label 'Rename video'
tap_label 'Rename video'
find_label 'Rename video'
tap_label 'Cancel'
echo 'Verified: multi-selection and rename dialog available for local videos'
adb exec-out screencap -p > dist/screenshots/06-folder-library.png
tap_label 'Back to folders'
tap_label 'Browse Videos'
tap_label 'Sort'
tap_label 'Select Sort videos by'
tap_label 'Name'
tap_label 'Select Direction'
tap_label 'Descending'
adb exec-out screencap -p > dist/screenshots/14-sort-dropdowns.png
tap_label 'Close Sort library'
adb shell run-as com.lumina.player cat shared_prefs/lumina.xml | grep -F '<string name="library_sort">Name</string>'
tap_label 'Filters'
tap_label 'Select Orientation'
tap_label 'Portrait'
adb exec-out screencap -p > dist/screenshots/15-filter-dropdowns.png
tap_label 'Close Library filters'
find_label 'library-portrait.mp4'
if node_center 'library-landscape.mp4' >/dev/null 2>&1; then
  echo 'Portrait filter did not remove the landscape video' >&2
  exit 1
fi
tap_label 'Details for library-portrait.mp4'
find_label 'File details'
find_label 'Share video'
tap_label 'Close File details'
tap_label 'Filters · 1'
tap_label 'Reset filters'
tap_label 'Close Library filters'
find_label 'library-landscape.mp4'
echo 'Verified: MediaStore folders, file details and orientation filtering work offline'

# Play a shared local file on a cold launch and a second one while the player is already open.
adb logcat -c
start_intent -a android.intent.action.SEND -t video/mp4 --eu android.intent.extra.STREAM 'file:///data/user/0/com.lumina.player/files/landscape.mp4'
wait_log 'Playback ready'
wait_log 'Screen mode Auto → LandscapeLeft'
adb logcat -c
adb shell am start -W -a android.intent.action.SEND -t video/mp4 --eu android.intent.extra.STREAM 'file:///data/user/0/com.lumina.player/files/portrait.mp4' -n com.lumina.player/.MainActivity | grep -F 'Status: ok'
wait_log 'Playback ready'
wait_log 'Screen mode Auto → Portrait'
echo 'Verified: cold and warm direct Share to Lumina playback'
# Stop the previous player before clearing logcat; old playback callbacks can otherwise
# arrive after the clear and falsely trip this negative network playback test.
adb shell am force-stop com.lumina.player
adb logcat -c
start_intent -a android.intent.action.VIEW -t video/mp4 -d 'https://example.invalid/no.mp4'
find_label 'Open a local video'
invalid_pid=$(adb shell pidof com.lumina.player | tr -d '\r')
test -n "$invalid_pid"
adb logcat --pid="$invalid_pid" -d -s LuminaPlayback:D '*:S' > "$fixture/invalid-playback.log"
if grep -Fq 'Playback ready' "$fixture/invalid-playback.log"; then
  echo 'Unexpected playback of rejected remote URL' >&2
  cat "$fixture/invalid-playback.log" >&2
  exit 1
fi
echo 'Verified: rejected remote URL cannot start playback in a fresh process'

adb logcat -c
start_intent -a android.intent.action.VIEW -t video/mp4 -d 'file:///data/user/0/com.lumina.player/files/landscape.mp4'
wait_log 'Playback ready'
wait_log 'Screen mode Auto → LandscapeLeft'
sleep 1
check_orientation 02-video-automatic-landscape landscape
wait_log 'Overlay auto-hidden'
sleep .5
adb logcat -c
start_intent -a android.intent.action.VIEW -t video/mp4 -d 'file:///data/user/0/com.lumina.player/files/portrait.mp4'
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
read -r seek_x seek_y <<< "$(node_center 'Seek timeline')"
# Drag forward then back on the actual timeline; preview decoding must not seek playback until release.
adb shell input swipe "$((w / 5))" "$seek_y" "$((w * 3 / 4))" "$seek_y" 2400 &
drag_pid=$!
sleep 1.4
adb exec-out screencap -p > dist/screenshots/13-seek-preview.png
wait "$drag_pid"
wait_log 'Timeline seek committed:'
first_seek=$(grep -F 'Timeline seek committed:' "$fixture/playback.log" | tail -1 | sed 's/.*committed: //')
adb shell input swipe "$((w * 3 / 4))" "$seek_y" "$((w / 4))" "$seek_y" 2200
wait_log 'Timeline seek committed:'
second_seek=$(grep -F 'Timeline seek committed:' "$fixture/playback.log" | tail -1 | sed 's/.*committed: //')
[[ "$first_seek" -gt "$second_seek" && "$second_seek" -gt 0 ]]
wait_log 'Timeline preview decoded'
wait_log 'Timeline thumbnail displayed'
find_label 'Play'
# Compare the exact paused video with and without controls. Large changed regions
# would mean a transport/toolbar plate is covering the frame again.
adb exec-out screencap -p > dist/screenshots/19-floating-controls.png
adb shell input tap "$((w / 4))" "$((h / 2))"
sleep .55
capture_ui
if node_center 'Play' >/dev/null 2>&1; then
  echo 'Tap did not hide floating controls' >&2; exit 1
fi
adb exec-out screencap -p > dist/screenshots/20-unobscured-video.png
python3 - dist/screenshots/19-floating-controls.png dist/screenshots/20-unobscured-video.png <<'PYPLATES'
import subprocess,sys
def rgb(shot):
    return subprocess.check_output(["ffmpeg","-v","error","-i",shot,"-vf","format=rgb24","-frames:v","1","-f","rawvideo","-"])
a,b=map(rgb,sys.argv[1:])
assert len(a)==len(b) and len(a)>0
changed=sum(max(abs(a[i+j]-b[i+j]) for j in range(3))>20 for i in range(0,len(a),3))/(len(a)//3)
assert 0.0001 < changed < .12, f"Unexpected plate or absent controls: {changed:.2%} changed pixels"
print(f"Verified: floating controls leave {1-changed:.2%} of video pixels unobscured")
PYPLATES
adb shell input tap "$((w / 4))" "$((h / 2))"
find_label 'Play'
# Wait for each accessibility action instead of reading a stale UI dump.
# On the Android 11 emulator, the transport can appear one frame before
# the remaining player actions are published to the accessibility tree.
find_label 'Lock controls'
lock=$(node_center 'Lock controls')
find_label 'Playback options'
gear=$(node_center 'Playback options')
find_label 'Rotate video or screen'
rotate=$(node_center 'Rotate video or screen')
adb shell input tap $gear
read -r grid_x grid_y <<< "$(find_label 'Playback options panel')"
echo "Portrait options header: ($grid_x, $grid_y) of $w x $h"
[[ "$grid_y" -gt "$(( h / 4 ))" ]]
find_label 'Audio tracks'
if node_center 'Lock controls' >/dev/null 2>&1; then echo 'Duplicate lock action in playback options' >&2; exit 1; fi
adb exec-out screencap -p > dist/screenshots/08-playback-grid-portrait.png
tap_label 'Audio tracks'
read -r audio_x audio_y <<< "$(find_label 'Audio tracks')"
[[ "$audio_y" -gt "$(( h / 2 ))" ]]
adb exec-out screencap -p > dist/screenshots/12-audio-panel-portrait.png
tap_label 'Resync at current position'
wait_log 'Audio/video resync requested'
find_label 'Play'
tap_label 'Playback options'
tap_label 'Customize controls'
find_label 'Tick marks on sliders'
if node_center 'Seek timeline' >/dev/null 2>&1; then echo 'Transport was exposed behind the modal' >&2; exit 1; fi
echo 'Verified: Player transport is not exposed behind Customize player'
tap_label 'Pop-ups'
find_label 'Panel opacity (%)'
find_label 'Video backdrop blur (dp)'
adb exec-out screencap -p > dist/screenshots/05-popup-controls.png
# Drag the real popup opacity slider to the middle, then check the rendered rail
# and thumb share a centerline. This catches min-height/TopStart slot regressions.
read -r slider_left slider_top slider_right slider_bottom <<< "$(python3 - "$fixture/window.xml" <<'PYSLIDER'
import re, sys, xml.etree.ElementTree as ET
nodes = list(ET.parse(sys.argv[1]).iter("node"))
def bounds(node):
    return list(map(int, re.findall(r"\d+", node.get("bounds", ""))))
label = next(n for n in nodes if n.get("text") == "Panel opacity (%)")
next_label = next(n for n in nodes if n.get("text") == "Video backdrop blur (dp)")
lo, hi = bounds(label)[3], bounds(next_label)[1]
sliders = [bounds(n) for n in nodes if n.get("class") == "android.widget.SeekBar" and len(bounds(n)) == 4]
match = next(b for b in sliders if lo <= (b[1]+b[3])/2 <= hi and b[2] > b[0])
print(*match)
PYSLIDER
)"
slider_y=$(( (slider_top + slider_bottom) / 2 ))
adb shell input swipe "$((slider_left + (slider_right-slider_left)*9/10))" "$slider_y" "$((slider_left + (slider_right-slider_left)*3/5))" "$slider_y" 500
sleep .6
adb exec-out screencap -p > dist/screenshots/18-slider-centered.png
wait_log 'Theme popup mode=1 follow=true'
python3 - dist/screenshots/18-slider-centered.png "$fixture/playback.log" "$slider_left" "$slider_top" "$slider_right" "$slider_bottom" <<'PYALIGN'
import re, struct, subprocess, sys
shot, log, *b = sys.argv[1:]
x0,y0,x1,y1 = map(int,b)
with open(shot,'rb') as image:
    w,h = struct.unpack(">II",image.read(24)[16:24])
accent = int(re.findall(r"Theme popup mode=1 follow=true app=-?\d+ popup=(-?\d+)",open(log).read())[-1]) & 0xffffff
target = accent.to_bytes(3,"big")
pixels = subprocess.check_output(["ffmpeg","-v","error","-i",shot,"-vf","format=rgb24","-frames:v","1","-f","rawvideo","-"])
xs = {y: [x for x in range(x0,x1) if pixels[(y*w+x)*3:(y*w+x)*3+3]==target] for y in range(y0,y1)}
long_rows = [y for y,row in xs.items() if len(row) > (x1-x0)*.24]
assert long_rows, "Slider active rail not visible"
rail_y=(min(long_rows)+max(long_rows))/2
end = max(max(xs[y]) for y in long_rows)
# The knob extends beyond the last active line pixel; sample its entire lobe.
thumb_rows = [y for y,row in xs.items() if any(x >= end-(y1-y0)*.32 for x in row)]
assert thumb_rows and max(thumb_rows)-min(thumb_rows) >= 5, "Slider thumb not visible"
thumb_y=(min(thumb_rows)+max(thumb_rows))/2
assert abs(rail_y-thumb_y)<=1.5,(rail_y,thumb_y,accent,b)
print(f"Verified: rendered slider rail and thumb centerlines align ({rail_y}, {thumb_y})")
PYALIGN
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
tap_label 'Audio tracks'
read -r audio_x audio_y <<< "$(find_label 'Audio tracks')"
[[ "$audio_x" -gt "$(( lw / 2 ))" ]]
adb exec-out screencap -p > dist/screenshots/13-audio-panel-landscape.png
adb shell input keyevent 4
find_label 'Seek timeline'


# Real Player and dialog must consume the identical resolved app accent for all four modes,
# even with incompatible legacy custom colors still stored. No user files are modified.
for spec in '0 0 System' '1 2 Light' '2 1 Dark' '3 -49023 AMOLED'; do
  read -r mode accent label <<< "$spec"
  adb shell am force-stop com.lumina.player
  adb shell am instrument -w -e themeFixture "$mode" -e themeAccent "$accent" com.lumina.player/.SettingsBackupInstrumentation | grep -F "Theme fixture ready: $mode"
  adb logcat -c
  start_intent -a android.intent.action.VIEW -t video/mp4 -d 'file:///data/user/0/com.lumina.player/files/portrait.mp4'
  wait_log 'Playback ready'
  wait_log "Theme player mode=$mode follow=true"
  # Controls remain visible; open the actual menu without a timing race.
  find_label 'Playback options'
  adb exec-out screencap -p > "dist/screenshots/16-player-theme-$label.png"
  tap_label 'Playback options'
  find_label 'Playback options panel'
  wait_log "Theme popup mode=$mode follow=true"
  adb exec-out screencap -p > "dist/screenshots/17-popup-theme-$label.png"
  python3 - "$mode" "$fixture/playback.log" <<'PYTHEME'
import re,sys
mode,filename=sys.argv[1:]
log=open(filename).read()
p=re.findall(r"Theme player mode="+mode+r" follow=true app=(-?\d+) chrome=(-?\d+)",log)
q=re.findall(r"Theme popup mode="+mode+r" follow=true app=(-?\d+) popup=(-?\d+)",log)
assert p and q and p[-1][0]==p[-1][1]==q[-1][0]==q[-1][1], (p,q)
print("Verified: identical app, player and popup accent for mode",mode)
PYTHEME
done

# Real populated Soft Home, including a remembered position and four folders.
adb shell am force-stop com.lumina.player
adb shell settings put system user_rotation 0
adb shell am instrument -w -e themeFixture 2 -e themeAccent 0 com.lumina.player/.SettingsBackupInstrumentation | grep -F 'Theme fixture ready: 2'
adb shell am instrument -w -e homePreview true com.lumina.player/.LibraryFixtureInstrumentation | grep -F 'Published 3 preview folders'
start_intent -a android.intent.action.MAIN
tap_label 'Home tab'
find_label 'Continue watching'
adb exec-out screencap -p > dist/screenshots/25-soft-home-populated.png
tap_label 'Library tab'
find_label 'Browse Folders'
find_label 'Travel'
tap_label 'Settings tab'
find_label 'Settings'
find_label 'Appearance'
find_label 'Playback'
find_label 'Language and subtitles'
adb exec-out screencap -p > dist/screenshots/26-cinema-settings.png
tap_label 'Library tab'
echo 'Verified: populated Soft Home and Cinema Settings open on Android 11'
