#!/usr/bin/env bash
# Proves that ci/motion-lane.sh fails when the evidence it exists to produce is not there, without an
# emulator.
#
# The motion lane needs KVM, an API 36 image and about forty-five minutes, so a check that cannot fire
# is invisible until the next real run. Two of them could not fire at all: a failed build was piped
# into `tail` and never checked, and a refused `adb install` printed an error and then succeeded, so
# the lane measured whatever was installed before it. This test drives the script against a fake adb
# and a fake Gradle and asserts what it does about each way the lane can come up empty.
#
# It runs in a temporary directory and never touches a real build output or a real device.
set -uo pipefail
cd "$(dirname "$0")/.."
ROOT=$PWD
SCRIPT=$ROOT/ci/motion-lane.sh

pass=0
fail=0
ok() { echo "PASS: $*"; pass=$((pass + 1)); }
bad() { echo "FAIL: $*"; fail=$((fail + 1)); }

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/bin" "$work/state"

cat > "$work/bin/adb" <<'FAKE'
#!/usr/bin/env bash
state=${FAKE_STATE:?}
# Every call is recorded, so a case can assert what the lane asked the device to do and in what
# order, not only what the lane exited with.
printf '%s\n' "$*" >> "$state/calls.log"
case "$*" in
  # Each refusal is its own switch, so a case can fail on one handler being removed while the
  # other still works. A single switch for both would let one handler cover for the other.
  "install -r -t app/build/outputs/apk/debug/app-debug.apk")
    case "${FAKE_INSTALL_FAIL:-0}" in app|both) exit 1 ;; esac
    exit 0 ;;
  "install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk")
    case "${FAKE_INSTALL_FAIL:-0}" in test|both) exit 1 ;; esac
    exit 0 ;;
  "shell screenrecord"*)
    sleep 300 &
    echo $! > "$state/rec.pid"
    wait ;;
  "shell pidof screenrecord")
    [ -f "$state/rec.pid" ] && cat "$state/rec.pid"
    exit 0 ;;
  "shell pkill -2 screenrecord")
    if [ -f "$state/rec.pid" ]; then kill "$(cat "$state/rec.pid")" 2>/dev/null; rm -f "$state/rec.pid"; fi
    exit 0 ;;
  "pull /sdcard/motion-"*)
    [ "${FAKE_NO_RECORDING:-0}" = 1 ] && exit 1
    printf 'fake mp4' > "${@: -1}"
    exit 0 ;;
  "shell ime list -s")
    printf 'com.android.inputmethod.latin/.LatinIME\n' ;;
  # Clearing the pass directory on the device is recorded, so a case can tell a note this pass wrote
  # from one an earlier run left behind.
  "shell run-as "*" rm -rf files/motion-lane/"*)
    tag=$(basename "${@: -1}")
    : > "$state/cleared-$tag"
    exit 0 ;;
  "exec-out run-as "*keyboard-retries.txt)
    # A stale note is what a reused emulator holds: the app's data survives, so a pass that wrote
    # nothing of its own would read the previous run's count unless the lane clears it first.
    if [ "${FAKE_STALE_RETRIES:-0}" = 1 ] && [ ! -f "$state/cleared-$(basename "$(dirname "${@: -1}")")" ]; then
      printf 'pass stale retries=7\n'
      exit 0
    fi
    [ "${FAKE_NO_RETRIES:-0}" = 1 ] && exit 0
    printf 'pass %s retries=0\n' "$(basename "$(dirname "${@: -1}")")"
    exit 0 ;;
  "exec-out run-as "*cadence.txt)
    # The stills' cadence, pulled beside them (issue 120, item 42). A pass that wrote none must not
    # be reported as having one.
    [ "${FAKE_NO_CADENCE:-0}" = 1 ] && exit 0
    printf 'cadence=1000ms slack=400ms\n'
    exit 0 ;;
  "exec-out run-as "*)
    # A refused pull that still wrote something: `adb` puts its errors on stdout, so the file is
    # non-empty and a size-only check would count an error message as a still.
    if [ "${FAKE_STILL_PULL_FAIL:-0}" = 1 ]; then
      printf 'error: device offline'
      exit 1
    fi
    [ "${FAKE_NO_STILL:-0}" = 1 ] && exit 0
    printf 'fake png' ;;
  "shell dumpsys input_method"*)
    echo "  mCurMethodId=com.android.inputmethod.latin" ;;
  "shell dumpsys window"*)
    echo "  mCurrentFocus=Window{fake}" ;;
  "shell wm size")
    echo "Physical size: 1080x2400" ;;
  "shell wm density")
    echo "Physical density: 420" ;;
  "shell settings get global animator_duration_scale"|"shell settings get global transition_animation_scale"|"shell settings get global window_animation_scale"|"shell settings get secure show_ime_with_hard_keyboard")
    echo "0" ;;
  "shell settings get"*)
    echo "1" ;;
  "shell cmd locale get-app-locales"*)
    echo "fake" ;;
  *)
    exit 0 ;;
esac
FAKE

cat > "$work/bin/gradle" <<'FAKE'
#!/usr/bin/env bash
state=${FAKE_STATE:?}
case "$*" in
  *assembleDebugAndroidTest*)
    [ "${FAKE_BUILD_FAIL:-0}" = 1 ] && { echo "FAILURE: Build failed"; exit 1; }
    exit 0 ;;
  *connectedDebugAndroidTest*)
    mkdir -p app/build/reports/androidTests/connected app/build/outputs/androidTest-results/connected
    printf 'test report' > app/build/reports/androidTests/connected/index.html
    [ "${FAKE_TEST_FAIL:-0}" = 1 ] && { echo "Tests on fake device failed"; exit 1; }
    exit 0 ;;
  *)
    exit 0 ;;
esac
FAKE

chmod +x "$work/bin/adb" "$work/bin/gradle"

# run_case <name> <expected: zero|nonzero> [env assignments...]
run_case() {
  local name=$1 want=$2; shift 2
  local out="$work/out-$RANDOM"
  mkdir -p "$out"
  local log="$out/../log-$RANDOM.txt"
  ( cd "$work" && env -i PATH="$work/bin:/usr/bin:/bin" HOME="$work" \
      FAKE_STATE="$work/state" MOTION_LANE_OUT="$out" "$@" bash "$SCRIPT" ) > "$log" 2>&1
  local status=$?
  local got=zero; [ "$status" -ne 0 ] && got=nonzero
  if [ "$got" = "$want" ]; then
    ok "$name (exit $status)"
  else
    bad "$name: expected $want, got $got (exit $status)"
    sed -n '1,12p' "$log" | sed 's/^/      | /'
  fi
}

run_case "a pass that produces its evidence exits 0" zero
run_case "a failed build stops the lane" nonzero FAKE_BUILD_FAIL=1
run_case "a refused app install stops the lane" nonzero FAKE_INSTALL_FAIL=app
run_case "a refused test apk install stops the lane" nonzero FAKE_INSTALL_FAIL=test
run_case "a failed test run stops the lane" nonzero FAKE_TEST_FAIL=1
run_case "a missing still stops the lane" nonzero FAKE_NO_STILL=1
run_case "a still whose pull failed stops the lane even though it is not empty" nonzero FAKE_STILL_PULL_FAIL=1
run_case "a missing recording stops the lane" nonzero FAKE_NO_RECORDING=1
# A recording left by an earlier attempt in the same output directory is not this pass's evidence.
stale="$work/out-stale"; mkdir -p "$stale"
printf 'recording from an earlier attempt' > "$stale/motion-en-US.mp4"
printf 'recording from an earlier attempt' > "$stale/motion-ar-EG.mp4"
( cd "$work" && env -i PATH="$work/bin:/usr/bin:/bin" HOME="$work" \
    FAKE_STATE="$work/state" MOTION_LANE_OUT="$stale" FAKE_NO_RECORDING=1 bash "$SCRIPT" ) > "$work/log-stale.txt" 2>&1
if [ $? -ne 0 ]; then
  ok "a stale recording is not read as this pass's recording"
else
  bad "a stale recording from an earlier attempt must not satisfy the recording check"
  sed -n '1,12p' "$work/log-stale.txt" | sed 's/^/      | /'
fi
run_case "a passing pass with no retry count stops the lane" nonzero FAKE_NO_RETRIES=1
# A pass that wrote no note of its own must not report one an earlier run left on the device.
run_case "a stale retry count is not this pass's" nonzero FAKE_NO_RETRIES=1 FAKE_STALE_RETRIES=1
# The stills' cadence is asserted by the test and reported by the lane, so a pass that reports none
# is not evidence of a cadence (issue 120, item 42).
run_case "a passing pass with no still cadence stops the lane" nonzero FAKE_NO_CADENCE=1

# The evidence file has to say which locale each pass ran under. Without it, two passes that swapped
# locales, or a set-app-locales that quietly did nothing, leave stills nobody can tell apart after the
# fact (issue 120, item 45).
envout="$work/out-env"
mkdir -p "$envout"
( cd "$work" && env -i PATH="$work/bin:/usr/bin:/bin" HOME="$work" \
    FAKE_STATE="$work/state" MOTION_LANE_OUT="$envout" bash "$SCRIPT" ) > "$work/log-env.txt" 2>&1
for tag in en-US ar-EG; do
  if grep -q "requested locale: $tag" "$envout/environment.txt" 2>/dev/null; then
    ok "the evidence file records the locale for the $tag pass"
  else
    bad "the evidence file should record the locale for the $tag pass"
  fi
done

# The device the lane borrowed is put back: the settings it changed are written back with the values
# it found, and an IME the device came up with disabled is disabled again.
: > "$work/state/calls.log"
restoreout="$work/out-restore"; mkdir -p "$restoreout"
( cd "$work" && env -i PATH="$work/bin:/usr/bin:/bin" HOME="$work" \
    FAKE_STATE="$work/state" MOTION_LANE_OUT="$restoreout" bash "$SCRIPT" ) > "$work/log-restore.txt" 2>&1
# The device came up with the three animation scales and the soft-keyboard switch at 0, so a put of
# 0 is the restore and a put of 1 is the lane's own setup: the two cannot be confused.
for expected in \
  "shell settings put global animator_duration_scale 0" \
  "shell settings put global transition_animation_scale 0" \
  "shell settings put global window_animation_scale 0" \
  "shell settings put secure show_ime_with_hard_keyboard 0" \
  "shell settings put secure lock_screen_lock_after_timeout 1" \
  "shell settings put secure default_input_method 1"; do
  if grep -qxF "$expected" "$work/state/calls.log"; then
    ok "the lane puts back: $expected"
  else
    bad "the lane should put back: $expected"
  fi
done
if grep -q "^shell ime disable " "$work/state/calls.log"; then
  ok "an IME the device had enabled is disabled again before the prior list is restored"
else
  bad "the lane should disable the IMEs it enabled before restoring the prior list"
fi

echo
echo "motion-lane selftest: $pass passed, $fail failed"
[ "$fail" -eq 0 ]
