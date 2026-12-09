#!/usr/bin/env bash
# Build the signed release APK, install it on the emulator, and prove the save
# path by driving the real UI: launch the app, find the page's Build button
# (by its exact CSS color; above the fold on a 320dp phone since the action row
# moved above the recipe textarea on 2026-12-09), tap it, screenshot, and
# require the saved .mid in Music/nada. The production app carries no test hooks
# or automation extras.
# Invoked as one line from the emulator CI step:
# android-emulator-runner runs each script line in its own shell, so all state
# must live inside this file.
set -euo pipefail
cd "$GITHUB_WORKSPACE"
echo "$SIGNING_KEYSTORE_B64" | base64 -d > "$RUNNER_TEMP/keystore.jks"
export SIGNING_KEYSTORE_PATH="$RUNNER_TEMP/keystore.jks"
gradle -p android :app:assembleRelease
unset SIGNING_KEYSTORE_PATH
APK=$(ls android/app/build/outputs/apk/release/*.apk | head -1)
echo "release APK: $APK"
adb install -r "$APK"
adb shell am start -n com.vanipy.nada/.MainActivity
sleep 6  # let the bundled page finish loading
# WebView DOM is not exposed to uiautomator's accessibility dump on the CI
# emulator (proven: run 44675362098 dump contains the WebView node only), so
# find the page's Build button by its exact CSS color instead: #0b7285 teal,
# the only solid-teal element on the page (button.primary in web/index.html).
pip install pillow==12.3.0 --quiet

# Diagnostics for a failure: the screen the emulator reports, the focused
# window, and a logcat that covers this script (ci-emulator-tests.sh kills its
# own logcat before the release app is even installed).
adb shell wm size || true
adb shell wm density || true
adb shell dumpsys window 2>/dev/null | grep -m1 mCurrentFocus || true
adb logcat -c
adb logcat -v threadtime > "$RUNNER_TEMP/nada-runtime-logcat.txt" 2>&1 &
RUNTIME_LOGCAT_PID=$!
trap 'kill "$RUNTIME_LOGCAT_PID" 2>/dev/null || true' EXIT

SIZE=$(adb shell wm size | tr -d '\r' | sed -n 's/^Physical size: //p' | head -1)
SW=${SIZE%x*}
SH=${SIZE#*x}
if [ -z "$SW" ] || [ -z "$SH" ]; then
  echo "ERROR: could not read the screen size from 'adb shell wm size'; cannot scroll to the Build button"
  exit 1
fi
echo "screen: ${SW}x${SH}"

# Center of the teal Build button in the given screenshot, or nothing.
scan_teal() {
  python3 - "$1" <<'PY'
import sys
from PIL import Image
im = Image.open(sys.argv[1]).convert('RGB')
w, h = im.size
px = im.load()
xs, ys = [], []
for y in range(h):
    for x in range(w):
        r, g, b = px[x, y]
        if abs(r - 11) <= 2 and abs(g - 114) <= 2 and abs(b - 133) <= 2:
            xs.append(x)
            ys.append(y)
if xs:
    print((min(xs) + max(xs)) // 2, (min(ys) + max(ys)) // 2)
PY
}

# The action row (Validate, Build .mid, Play preview, Stop) sits above the
# recipe textarea, so the Build button is on the first screen even at 320dp.
# Keep scrolling as a fallback rather than assuming it: content above the row
# has pushed it off-screen before (the Android banner added 2026-11-20), and a
# warning in the log is cheaper than a red run. A swipe that starts inside the
# textarea scrolls the textarea first and chains to the page once it is at its
# end.
TAP=""
for attempt in 1 2 3 4 5 6 7 8; do
  adb exec-out screencap -p > "$RUNNER_TEMP/nada-pre-tap.png"
  TAP=$(scan_teal "$RUNNER_TEMP/nada-pre-tap.png")
  if [ -n "$TAP" ]; then
    echo "Build button on screen after $((attempt - 1)) scroll(s): tapping at $TAP"
    if [ "$attempt" -gt 1 ]; then
      echo "WARN: the Build button was not on the first frame; the action row should stay above the recipe textarea on a 320dp phone"
    fi
    break
  fi
  echo "attempt $attempt: teal Build button not on screen yet; scrolling down"
  adb shell input swipe $((SW / 2)) $((SH * 80 / 100)) $((SW / 2)) $((SH * 25 / 100)) 300
  sleep 1
done
if [ -z "$TAP" ]; then
  echo "ERROR: teal Build button (#0b7285) not found after scrolling to the bottom of the page; see nada-pre-tap.png and nada-runtime-logcat.txt in diagnostics"
  exit 1
fi
adb shell input tap $TAP
sleep 3
adb exec-out screencap -p > "$RUNNER_TEMP/nada-runtime-1.png"
sleep 2
adb exec-out screencap -p > "$RUNNER_TEMP/nada-runtime-2.png"
adb shell ls -l /storage/emulated/0/Music/nada/ || true
if ! adb shell ls /storage/emulated/0/Music/nada/ | tr -d '\r' | grep -qx 'twinkle_twinkle.mid'; then
  echo "ERROR: twinkle_twinkle.mid missing from Music/nada after UI-driven save"
  exit 1
fi
adb uninstall com.vanipy.nada
