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
SHOTS=(01-accounts-start 02-form-ime 03-after-save 04-statements)

# The device directory this run's evidence goes into, named by the run and its attempt (issue 120,
# item 42). It used to be the locale alone, so a still left by an earlier run of the same locale sat
# exactly where this run's still would be written: a pass that never reached one could still have an
# older run's pulled and archived as its evidence. A local run has no run id, so the timestamp stands
# in for it and two local runs cannot share a directory either.
RUN_DIR="${GITHUB_RUN_ID:-local-$(date +%Y%m%dT%H%M%S)}-${GITHUB_RUN_ATTEMPT:-0}"
OUT=${MOTION_LANE_OUT:-$PWD/motion-lane-artifacts}
mkdir -p "$OUT"

# What the device looked like before this lane touched it. The lane changes the display size, the
# density, three animation scales, the soft-keyboard switch, the lock timeout and the selected IME,
# and a runner can be reused: without this, the next lane inherits a 360dp screen and animations
# turned on, and a device that came up with an IME disabled ends the run with it enabled. Every
# value here is put back at the end (issue 120, item 46).
prior_wm_size=$(adb shell wm size 2>/dev/null | tr -d '\r')
prior_wm_density=$(adb shell wm density 2>/dev/null | tr -d '\r')
prior_animator=$(adb shell settings get global animator_duration_scale 2>/dev/null | tr -d '\r')
prior_transition=$(adb shell settings get global transition_animation_scale 2>/dev/null | tr -d '\r')
prior_window=$(adb shell settings get global window_animation_scale 2>/dev/null | tr -d '\r')
prior_show_ime=$(adb shell settings get secure show_ime_with_hard_keyboard 2>/dev/null | tr -d '\r')
prior_lock_timeout=$(adb shell settings get secure lock_screen_lock_after_timeout 2>/dev/null | tr -d '\r')
prior_ime_list=$(adb shell ime list -s 2>/dev/null | tr -d '\r')
prior_ime_default=$(adb shell settings get secure default_input_method 2>/dev/null | tr -d '\r')

# The 360dp width, made rather than assumed: 1080px at density 480 is 360dp x 780dp, the reference
# width motion.md asks for. The test asserts the same number from inside the app.
adb shell wm size 1080x2340
adb shell wm density 480

# Animations on, all three scales, and a soft keyboard even though the AVD has a hardware one.
adb shell settings put global animator_duration_scale 1
adb shell settings put global transition_animation_scale 1
adb shell settings put global window_animation_scale 1
adb shell settings put secure show_ime_with_hard_keyboard 1

# A keyguard in front of the app is enough to keep the IME from ever showing: the activity's window is
# not the focused one, InputMethodManager has no served view, and the request fails at
# PHASE_SERVER_UPDATE_CLIENT_VISIBILITY. Wake the device, dismiss the keyguard, keep the screen on.
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell wm dismiss-keyguard || true
adb shell svc power stayon true || true
adb shell settings put secure lock_screen_lock_after_timeout 0 || true

# An enabled, selected IME. The lane's IME check is only meaningful if the device has one, and the
# AOSP image has been seen to come up with none selected.
echo "--- ime ---"
adb shell ime list -s || true
IME_ID=$(adb shell ime list -s 2>/dev/null | tr -d '\r' | head -1)
if [ -n "$IME_ID" ]; then
  adb shell ime enable "$IME_ID" > /dev/null || true
  adb shell ime set "$IME_ID" || true
else
  echo "::warning::no IME is installed on this image; the IME check cannot pass"
fi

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
  echo "--- app locale (empty until a pass sets it) ---"
  adb shell cmd locale get-app-locales "$PKG" || true
} 2>&1 | tee "$OUT/environment.txt"

fail=0

# Whether the IME actually binds to the app is the difference between "the keyboard is slow" and "the
# keyboard cannot appear on this image", and only dumpsys tells them apart. Printed before each pass
# and again after the test, so a red lane carries its own diagnosis.
ime_state() {
  echo "--- input_method ($1) ---"
  adb shell dumpsys input_method 2>/dev/null | grep -E 'mCurMethodId|mBoundToMethod|mInputShown|mCurClient|mCurFocusedWindow' | head -8
  adb shell dumpsys window 2>/dev/null | grep -iE 'ime|InputMethod' | head -5
}

# The APKs are built and installed once, before any locale is set, because the app's own locale is
# keyed by package and cannot be set for a package that is not installed. connectedDebugAndroidTest
# is then told to leave them installed, so the stills can be pulled afterwards and the second pass
# inherits an installed app.
# A build that fails must stop the lane, not be piped into tail and forgotten: pipefail makes the
# pipeline's status Gradle's, but nothing checked it, so a failed assemble carried on to an install
# that could not succeed and a pass that measured an app that was never built.
if ! gradle --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest 2>&1 | tail -5; then
  echo "::error::the motion lane could not build the app or the test apk; nothing is measured"
  exit 1
fi

install_apps() {
  # `|| echo` reported the failure and then succeeded, so a device that refused both APKs still ran
  # the journey against whatever was installed before. Both are errors, and both are counted.
  if ! adb install -r -t app/build/outputs/apk/debug/app-debug.apk > /dev/null; then
    echo "::error::could not install the app"
    fail=1
  fi
  if ! adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk > /dev/null; then
    echo "::error::could not install the test apk"
    fail=1
  fi
}

# The app's own external files dir is not readable by the shell user on Android 11+, so the stills
# are pulled through run-as as the app itself. Named files, not a directory copy: a missing still
# has to fail loudly rather than quietly shrink the evidence.
pull_stills() {
  local tag=$1 dir="$OUT/screenshots-$1"
  mkdir -p "$dir"
  for name in "${SHOTS[@]}"; do
    # The pull's own status is checked, not only the size of what came back. `adb` writes its
    # errors to stdout as well as stderr, so a refused pull could leave a non-empty file that was
    # an error message, and the lane counted it as a still (issue 120, item 44). stderr is left
    # alone so a failure says why in the log.
    if ! adb exec-out run-as "$PKG" cat "files/motion-lane/$RUN_DIR/$tag/$name.png" > "$dir/$name.png"; then
      echo "::error::could not pull motion-lane still: $tag/$name.png"
      rm -f "$dir/$name.png"
      fail=1
      continue
    fi
    if [ ! -s "$dir/$name.png" ]; then
      echo "::error::missing motion-lane still: $tag/$name.png"
      rm -f "$dir/$name.png"
      fail=1
    fi
  done
}

# How many keyboard retries the pass needed, pulled as a note beside the stills and stated in the job
# log: a pass that needed none and a pass that needed four must not read alike. A pass that succeeded
# and reported no count is an error, because a number nobody can see is what this is here to prevent;
# a pass that already failed gets a warning instead of a second, less useful error.
report_retries() {
  local tag=$1 status=$2 file="$OUT/keyboard-retries-$tag.txt" line count
  adb exec-out run-as "$PKG" cat "files/motion-lane/$RUN_DIR/$tag/keyboard-retries.txt" > "$file" 2>/dev/null || true
  line=$(tr -d '\r' < "$file" 2>/dev/null | head -1 || true)
  if [ -z "$line" ]; then
    rm -f "$file"
    if [ "$status" -eq 0 ]; then
      echo "::error::the $tag pass reported no keyboard retry count"
      fail=1
    else
      echo "::warning::the $tag pass reported no keyboard retry count (it failed earlier)"
    fi
    return
  fi
  count=$(printf '%s\n' "$line" | sed -n 's/.*retries=\([0-9]*\).*/\1/p')
  echo "keyboard retries for $tag: ${count:-unknown} ($line)"
  echo "::notice::motion lane $tag: keyboard retries ${count:-unknown}"
}

# The cadence the stills were actually taken on, pulled and printed beside them: the test asserts it,
# and a number nobody can see is what this line is here to prevent (issue 120, item 42).
report_cadence() {
  local tag=$1 status=$2 file="$OUT/cadence-$tag.txt" line
  adb exec-out run-as "$PKG" cat "files/motion-lane/$RUN_DIR/$tag/cadence.txt" > "$file" 2>/dev/null || true
  line=$(tr -d '\r' < "$file" 2>/dev/null | head -1 || true)
  if [ -z "$line" ]; then
    rm -f "$file"
    if [ "$status" -eq 0 ]; then
      echo "::error::the $tag pass reported no still cadence"
      fail=1
    else
      echo "::warning::the $tag pass reported no still cadence (it failed earlier)"
    fi
    return
  fi
  echo "still cadence for $tag: $line"
  echo "::notice::motion lane $tag: $line"
}

# screenrecord dies occasionally on the emulator's software GPU ("Failed to bind to texture"), and a
# dead recorder leaves no file at all, so the start is verified rather than assumed.
start_recording() {
  local tag=$1 file="/sdcard/motion-$tag.mp4"
  adb shell rm -f "$file"
  for attempt in 1 2; do
    adb shell screenrecord --bit-rate 4000000 --time-limit 300 "$file" > /dev/null 2>&1 &
    REC_PID=$!
    sleep 4
    if [ -n "$(adb shell pidof screenrecord || true)" ]; then
      echo "recording $tag (attempt $attempt)"
      return 0
    fi
    echo "screenrecord did not start for $tag (attempt $attempt); retrying"
    wait "$REC_PID" 2>/dev/null || true
  done
  echo "::error::screenrecord never started for $tag"
  fail=1
  return 1
}

run_pass() {
  local tag=$1 dir=$2
  echo "::group::motion lane - $tag ($dir)"
  adb shell am force-stop "$PKG"
  # No pm clear between passes: it stops the app and leaves the window unfocused, which costs the IME
  # entirely (both passes timed out waiting for window focus when it was there). The passes are told
  # apart by their account names instead, so neither depends on the database being empty.
  install_apps
  adb shell input keyevent KEYCODE_WAKEUP || true
  adb shell wm dismiss-keyguard || true
  adb shell svc power stayon true || true
  # The app's own locale: this is what moves the resources and the layout direction. It needs the
  # app's localeConfig (res/xml/locales_config.xml), which is also what makes Arabic selectable in
  # system settings. The test asserts the direction it was told to expect, so a no-op fails loudly.
  adb shell cmd locale set-app-locales "$PKG" --locales "$tag" || echo "::warning::set-app-locales failed for $tag"
  adb shell am force-stop "$PKG"
  # The locale each pass actually ran under goes into the evidence file, not only into the job log:
  # two passes that swapped locales, or a set that silently did nothing, produced stills nobody could
  # tell apart after the fact (issue 120, item 45). The reported value is what the device answers, so
  # it records the locale that was in force rather than the one that was asked for.
  local observed
  observed=$(adb shell cmd locale get-app-locales "$PKG" 2>&1 | tr -d '\r')
  echo "app locales now: $observed"
  # The pass directory on the device is cleared before the test runs, and it is this run's own
  # directory: the app's data survives between runs on a reused emulator, so a retry note or a still
  # left behind would be read as this pass's (issue 120, item 51). The run id in the path is the
  # second line behind that clear, for the case where the clear itself fails (issue 120, item 42).
  adb shell run-as "$PKG" rm -rf "files/motion-lane/$RUN_DIR/$tag" > /dev/null 2>&1 || true
  {
    echo "--- pass $tag ---"
    echo "requested locale: $tag"
    echo "expected direction: $dir"
    echo "reported app locale: ${observed:-<none>}"
    echo "device directory: files/motion-lane/$RUN_DIR/$tag"
    # What each capture actually is, so a reader does not have to assume: the stills are captured from
    # the app's own root and carry the app's surface and nothing else, while the recording is
    # `screenrecord`, which the platform offers for the display only (issue 120, item 42).
    echo "stills: the app's compose root, not the display"
    echo "recording: screenrecord, the display"
  } >> "$OUT/environment.txt"
  ime_state "before $tag"

  start_recording "$tag" || true

  gradle --no-daemon :app:connectedDebugAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class="$CLASS" \
    -Pandroid.testInstrumentationRunnerArguments.motionLane.locale="$tag" \
    -Pandroid.testInstrumentationRunnerArguments.motionLane.expectedDirection="$dir" \
    -Pandroid.testInstrumentationRunnerArguments.motionLane.runDir="$RUN_DIR" \
    -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
    2>&1 | tee "$OUT/test-output-$tag.txt"
  local status=${PIPESTATUS[0]}
  if [ "$status" -ne 0 ]; then
    echo "::error::motion lane failed for $tag ($dir), exit $status"
    fail=1
  fi

  ime_state "after $tag"
  report_retries "$tag" "$status"
  report_cadence "$tag" "$status"
  adb shell pkill -2 screenrecord || true
  wait "$REC_PID" 2>/dev/null || true
  # The destination is cleared first: a pull that fails used to leave whatever an earlier attempt in
  # the same output directory had written, and the size check below then read that file as this
  # pass's recording (issue 120, item 46).
  rm -f "$OUT/motion-$tag.mp4"
  adb pull "/sdcard/motion-$tag.mp4" "$OUT/motion-$tag.mp4" || true
  pull_stills "$tag"

  rm -rf "$OUT/reports-$tag"
  mkdir -p "$OUT/reports-$tag"
  cp -r app/build/reports/androidTests/connected "$OUT/reports-$tag/" 2>/dev/null || true
  cp -r app/build/outputs/androidTest-results/connected "$OUT/reports-$tag/" 2>/dev/null || true
  # A pass that produced no recording is not evidence, whatever the test said.
  if [ ! -s "$OUT/motion-$tag.mp4" ]; then
    echo "::error::missing motion-lane recording: $tag"
    fail=1
  fi
  echo "::endgroup::"
}

run_pass en-US ltr
run_pass ar-EG rtl

# Put the device back the way it was found, in case the runner is reused or another lane runs beside
# this one. A value the device did not answer is left alone rather than written: restoring a guessed
# default would be a change of its own.
restore_setting() { # restore_setting <namespace> <key> <prior>
  local ns=$1 key=$2 prior=$3
  case "$prior" in
    ""|null|*"Exception"*|*"Error"*) echo "not restoring $key: the device did not report a prior value" ;;
    *) adb shell settings put "$ns" "$key" "$prior" > /dev/null || true ;;
  esac
}
case "$prior_wm_size" in
  *"Physical size:"*) adb shell wm size "${prior_wm_size##*Physical size: }" || true ;;
  *) adb shell wm size reset || true ;;
esac
case "$prior_wm_density" in
  *"Physical density:"*) adb shell wm density "${prior_wm_density##*Physical density: }" || true ;;
  *) adb shell wm density reset || true ;;
esac
restore_setting global animator_duration_scale "$prior_animator"
restore_setting global transition_animation_scale "$prior_transition"
restore_setting global window_animation_scale "$prior_window"
restore_setting secure show_ime_with_hard_keyboard "$prior_show_ime"
restore_setting secure lock_screen_lock_after_timeout "$prior_lock_timeout"
# The IME list is put back exactly: one the device had disabled is disabled again, and the selected
# one is whatever was selected before. Enabling an IME the device came up with disabled is a change
# to a reused device that nothing else in the run records (issue 120, item 46).
if [ -n "${prior_ime_list:-}" ]; then
  while IFS= read -r ime; do
    [ -n "$ime" ] || continue
    adb shell ime disable "$ime" > /dev/null || true
  done < <(adb shell ime list -s 2>/dev/null | tr -d '\r')
  while IFS= read -r ime; do
    [ -n "$ime" ] || continue
    adb shell ime enable "$ime" > /dev/null || true
  done <<< "$prior_ime_list"
fi
restore_setting secure default_input_method "$prior_ime_default"

ls -R "$OUT" | head -60
exit "$fail"
