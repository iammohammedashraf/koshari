#!/usr/bin/env bash
# The API 36 motion lane (Director Entry 025, step 3; docs/design/motion.md, section 8).
#
# Runs one instrumented journey twice on a 360dp-wide API 36 emulator with animations left ON:
# English LTR, then Arabic RTL. Each pass gets its own screen recording, its own stills, and its
# own test output, and the environment that produced them is written next to them, because a
# recording without the exact device state is not evidence of anything.
#
# Deliberately separate from the API 29 smoke lane: that one disables animations on purpose, and
# sharing its config would silently turn every motion check here into a check of snap behaviour.
set -uo pipefail

PKG=com.instinctappsv8.koshari
CLASS=com.instinctappsv8.koshari.motion.MotionLaneTest
OUT=${MOTION_LANE_OUT:-$PWD/motion-lane-artifacts}
mkdir -p "$OUT"

# The 360dp width, made rather than assumed: 1080px at density 480 is 360dp x 780dp, the reference
# width motion.md asks for. The test asserts the same number from inside the app.
adb shell wm size 1080x2340
adb shell wm density 480

# Animations on, all three scales, and a soft keyboard even though the AVD has a hardware one.
adb shell settings put global animator_duration_scale 1
adb shell settings put global transition_animation_scale 1
adb shell settings put global window_animation_scale 1
adb shell settings put secure show_ime_with_hard_keyboard 1

{
  echo "commit: ${GITHUB_SHA:-$(git rev-parse HEAD)}"
  echo "run: ${GITHUB_RUN_ID:-local} attempt ${GITHUB_RUN_ATTEMPT:-0}"
  echo "runner: ${ImageOS:-unknown} ${ImageVersion:-}"
  echo "--- device ---"
  adb shell getprop ro.build.version.sdk
  adb shell getprop ro.build.version.release
  adb shell getprop ro.build.fingerprint
  adb shell getprop ro.product.model
  adb shell wm size
  adb shell wm density
  adb shell settings get global animator_duration_scale
  adb shell settings get global transition_animation_scale
  adb shell settings get global window_animation_scale
  adb shell settings get secure show_ime_with_hard_keyboard
} 2>&1 | tee "$OUT/environment.txt"

fail=0

run_pass() {
  local tag=$1 dir=$2
  echo "::group::motion lane - $tag ($dir)"
  adb shell am force-stop "$PKG"
  # Set the app's own locale: this is what moves the resources and the layout direction, and the
  # test asserts the direction it was told to expect, so a no-op here fails rather than mislabels.
  adb shell cmd locale set-app-locales "$PKG" --locales "$tag"
  adb shell am force-stop "$PKG"

  adb shell rm -f "/sdcard/motion-$tag.mp4"
  adb shell screenrecord --bit-rate 6000000 --time-limit 300 "/sdcard/motion-$tag.mp4" &
  local rec=$!
  sleep 2

  gradle --no-daemon :app:connectedDebugAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class="$CLASS" \
    -Pandroid.testInstrumentationRunnerArguments.motionLane.locale="$tag" \
    -Pandroid.testInstrumentationRunnerArguments.motionLane.expectedDirection="$dir" \
    2>&1 | tee "$OUT/test-output-$tag.txt"
  local status=${PIPESTATUS[0]}
  if [ "$status" -ne 0 ]; then
    echo "::error::motion lane failed for $tag ($dir), exit $status"
    fail=1
  fi

  adb shell pkill -2 screenrecord || true
  wait "$rec" || true
  adb pull "/sdcard/motion-$tag.mp4" "$OUT/motion-$tag.mp4" || true
  adb pull "/sdcard/Android/data/$PKG/files/motion-lane/$tag" "$OUT/screenshots-$tag" || true

  rm -rf "$OUT/reports-$tag"
  mkdir -p "$OUT/reports-$tag"
  cp -r app/build/reports/androidTests/connected "$OUT/reports-$tag/" 2>/dev/null || true
  cp -r app/build/outputs/androidTest-results/connected "$OUT/reports-$tag/" 2>/dev/null || true
  # A pass that produced no recording or no stills is not evidence, whatever the test said.
  for f in "$OUT/motion-$tag.mp4" "$OUT/screenshots-$tag/01-accounts-start.png" \
           "$OUT/screenshots-$tag/02-form-ime.png"; do
    if [ ! -s "$f" ]; then
      echo "::error::missing motion-lane evidence: $f"
      fail=1
    fi
  done
  echo "::endgroup::"
}

run_pass en-US ltr
run_pass ar-EG rtl

# Leave the device as the other lanes expect it, in case this runs beside them.
adb shell cmd locale set-app-locales "$PKG" --reset || true
adb shell wm size reset || true
adb shell wm density reset || true

ls -R "$OUT" | head -60
exit "$fail"
