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
  "exec-out run-as "*keyboard-retries.txt)
    [ "${FAKE_NO_RETRIES:-0}" = 1 ] && exit 0
    printf 'pass %s retries=0\n' "$(basename "$(dirname "$*")")"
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
run_case "a passing pass with no retry count stops the lane" nonzero FAKE_NO_RETRIES=1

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

echo
echo "motion-lane selftest: $pass passed, $fail failed"
[ "$fail" -eq 0 ]
