#!/usr/bin/env bash
set -euo pipefail

if [[ "${IS_RELEASE:-false}" == true ]]; then
  tmp=$(mktemp -d)
  trap 'rm -rf "$tmp"' EXIT
  if [[ "${GITHUB_REF_TYPE:-}" == branch || "${GITHUB_REF_NAME:-}" == v0.7.12 ]]; then
    curl --fail --silent --show-error --location --retry 3 \
      https://github.com/jhaa2k/lumina-player/releases/download/v0.7.11/lumina-player.apk \
      -o "$tmp/previous.apk"
    adb install "$tmp/previous.apk"
    adb shell dumpsys package com.lumina.player | grep -F 'versionName=0.7.11'
    old_uid=$(adb shell dumpsys package com.lumina.player | grep -m1 'userId=' | tr -d '\r' || true)
    old_install=$(adb shell dumpsys package com.lumina.player | grep -m1 'firstInstallTime=' | tr -d '\r' || true)
    test -n "$old_uid" && test -n "$old_install"
  fi
  adb install -r dist/lumina-player.apk
  if [[ -n "${old_uid:-}" ]]; then
    new_uid=$(adb shell dumpsys package com.lumina.player | grep -m1 'userId=' | tr -d '\r' || true)
    new_install=$(adb shell dumpsys package com.lumina.player | grep -m1 'firstInstallTime=' | tr -d '\r' || true)
    [[ "$old_uid" == "$new_uid" && "$old_install" == "$new_install" ]]
    echo "Verified: previous signed install retained UID and install time"
  fi
  expected_version="$(sed -n "s/^package:.* versionName='\([^']*\)'.*/\1/p" "$RUNNER_TEMP/lumina-badging.txt")"
  test -n "$expected_version"
  adb shell dumpsys package com.lumina.player | grep -F "versionName=$expected_version"
  adb shell input keyevent KEYCODE_WAKEUP
  adb shell wm dismiss-keyguard
  adb shell svc wifi disable
  adb shell svc data disable
  adb shell am start -W -a android.intent.action.MAIN -n com.lumina.player/.MainActivity | grep -F 'Status: ok'
  for attempt in {1..6}; do
    adb shell uiautomator dump /sdcard/lumina-signed.xml >/dev/null || true
    if adb exec-out cat /sdcard/lumina-signed.xml > "$tmp/ui.xml" && grep -Eq '(text|content-desc)="Open file"' "$tmp/ui.xml"; then
      mkdir -p dist/screenshots
      adb exec-out screencap -p > dist/screenshots/00-signed-offline-launch.png
      echo "Verified: signed $expected_version opened the offline library"
      break
    fi
    if [[ "$attempt" == 6 ]]; then
      echo 'Signed APK did not show Open file after launch' >&2
      cat "$tmp/ui.xml" >&2
      exit 1
    fi
    sleep 1
  done
  # Only the disposable CI emulator is reset; installed production builds are not.
  adb uninstall com.lumina.player
  export DEBUG_TEST_APK=app/build/outputs/apk/debug/app-debug.apk
fi
bash scripts/test-android-ui.sh
