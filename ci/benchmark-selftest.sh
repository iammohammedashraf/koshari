#!/usr/bin/env bash
# Proves that ci/benchmark.sh's measurement-integrity checks discriminate, without an emulator.
#
# The benchmark lane itself needs KVM, an API 36 image and about fifteen minutes, so a broken check in
# it is invisible until the next real run - which is exactly how the first run of the lane reported a
# commit it never tested and then measured nothing. This test drives the script against a fake adb and
# a fake Gradle and asserts what it does: that a device which did not reach the requested state stops
# the run before anything is measured, that a failed assemble stops it before anything is installed,
# that a failed rule does not take the second rule with it, that a debuggable target is refused, and
# that the artifact names the commit it was asked to test.
#
# The fake adb reproduces the shape of real `wm` output: a physical line, and an override line once an
# override has been accepted. Reading the wrong line is a mistake this test exists to catch, so the
# fake device's physical geometry deliberately differs from the reference width.
#
# It runs in a temporary directory, so it never touches a real build output.
set -uo pipefail
cd "$(dirname "$0")/.."
ROOT=$PWD
SCRIPT=$ROOT/ci/benchmark.sh

pass=0
fail=0
ok() { echo "PASS: $*"; pass=$((pass + 1)); }
bad() { echo "FAIL: $*"; fail=$((fail + 1)); }

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

mkdir -p "$work/bin"

cat > "$work/bin/adb" <<'FAKE'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "${FAKE_ADB_LOG:-/dev/null}"
state=${FAKE_STATE:-/nonexistent}
case "$*" in
  "shell wm size")
    echo "Physical size: ${FAKE_PHYS_SIZE:-1080x2400}"
    [ -f "$state/size" ] && echo "Override size: $(cat "$state/size")"
    ;;
  "shell wm size "*)
    # A device that rejects the override simply keeps reporting the physical geometry.
    [ "${FAKE_REJECT_SETTING:-0}" = 1 ] || printf '%s' "${4}" > "$state/size"
    ;;
  "shell wm density")
    echo "Physical density: ${FAKE_PHYS_DENSITY:-420}"
    [ -f "$state/density" ] && echo "Override density: $(cat "$state/density")"
    ;;
  "shell wm density "*)
    [ "${FAKE_REJECT_SETTING:-0}" = 1 ] || printf '%s' "${4}" > "$state/density"
    ;;
  "shell settings get global"*) echo "${FAKE_ANIM:-1}" ;;
  "shell dumpsys package"*) echo "flags=[ ${FAKE_FLAGS:-HAS_CODE} ]" ;;
  "shell getprop"*) echo "fake" ;;
  "logcat"*) [ "${FAKE_ADB_HANG_LOGCAT:-0}" = 0 ] || sleep 60 ;;
  install*) : ;;
  *) : ;;
esac
exit 0
FAKE

cat > "$work/bin/gradle" <<'FAKE'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "${FAKE_GRADLE_LOG:-/dev/null}"
case "$*" in
  *:app:assembleBenchmark*)
    [ "${FAKE_GRADLE_ASSEMBLE:-0}" = 0 ] || { echo "BUILD FAILED"; exit "${FAKE_GRADLE_ASSEMBLE}"; }
    echo "BUILD SUCCESSFUL" ;;
  *connectedBenchmarkAndroidTest*MotionBenchmarkTest*)
    [ "${FAKE_GRADLE_HANG_RULE1:-0}" = 0 ] || sleep 60
    [ "${FAKE_GRADLE_RULE1:-0}" = 0 ] || { echo "BUILD FAILED"; exit "${FAKE_GRADLE_RULE1}"; }
    # Both rules write into this one directory, which is the whole problem: the second rule starts by
    # wiping it, exactly as the real Gradle does.
    rm -rf "$FAKE_DATA_ROOT"
    mkdir -p "$FAKE_DATA_ROOT/test(AVD) - 16"
    if [ "${FAKE_GRADLE_NO_METRICS:-0}" = 0 ]; then
      # Pretty-printed, the way androidx.benchmark writes it: one percentile per line, so a reader that
      # greps line by line finds nothing.
      {
        echo '{'
        echo '  "frameDurationCpuMs": {'
        echo '    "minimum": 3.1, "maximum": 44.2, "median": 6.4,'
        echo '    "P50": 6.4, "P90": 9.8, "P95": 11.2, "P99": 16.9'
        echo '  },'
        echo '  "frameOverrunMs": {'
        echo '    "minimum": -3.2, "maximum": 27.4, "median": 0.4,'
        echo '    "P50": 0.4, "P90": 3.6, "P95": 5.1, "P99": 9.8'
        echo '  }'
        echo '}'
      } > "$FAKE_DATA_ROOT/test(AVD) - 16/additionaltestoutput.benchmark.json"
    fi
    echo "BUILD SUCCESSFUL" ;;
  *connectedBenchmarkAndroidTest*BaselineProfileGenerator*)
    [ "${FAKE_GRADLE_RULE2:-0}" = 0 ] || { echo "BUILD FAILED"; exit "${FAKE_GRADLE_RULE2}"; }
    rm -rf "$FAKE_DATA_ROOT"
    mkdir -p "$FAKE_DATA_ROOT/test(AVD) - 16"
    printf '%s\n' 'HSPLfakeprofile' > "$FAKE_DATA_ROOT/test(AVD) - 16/additionaltestoutput.benchmark.message_...profile.txt"
    echo "BUILD SUCCESSFUL" ;;
  *) echo "BUILD SUCCESSFUL" ;;
esac
exit 0
FAKE
chmod +x "$work/bin/adb" "$work/bin/gradle"

# run_case <name> <expected-exit: zero|nonzero> [env assignments...]
run_case() {
  local name=$1 want=$2
  shift 2
  CASE_DIR=$(mktemp -d "$work/case-XXXXXX")
  CASE_OUT=$CASE_DIR/out
  CASE_STATE=$CASE_DIR/state
  CASE_ADB_LOG=$CASE_DIR/adb.log
  CASE_GRADLE_LOG=$CASE_DIR/gradle.log
  mkdir -p "$CASE_STATE"
  : > "$CASE_ADB_LOG"
  : > "$CASE_GRADLE_LOG"
  ( cd "$CASE_DIR" \
    && env PATH="$work/bin:$PATH" ADB="$work/bin/adb" GRADLE="$work/bin/gradle" \
           BENCHMARK_OUT="$CASE_OUT" FAKE_STATE="$CASE_STATE" \
           FAKE_DATA_ROOT="$CASE_DIR/macrobenchmark/build/outputs/connected_android_test_additional_output/benchmark/connected" \
           FAKE_ADB_LOG="$CASE_ADB_LOG" FAKE_GRADLE_LOG="$CASE_GRADLE_LOG" \
           BENCHMARK_DEVICE_DISPOSABLE=1 \
           "$@" bash "$SCRIPT" > "$CASE_DIR/stdout.txt" 2>&1 )
  CASE_EXIT=$?
  if [ "$want" = zero ]; then
    [ "$CASE_EXIT" -eq 0 ] && ok "$name: exits 0" || bad "$name: expected exit 0, got $CASE_EXIT"
  else
    [ "$CASE_EXIT" -ne 0 ] && ok "$name: exits non-zero" || bad "$name: expected a non-zero exit, got 0"
  fi
}

expect_contains() {
  local name=$1 file=$2 needle=$3
  if grep -qF -- "$needle" "$file"; then ok "$name: says '$needle'"; else bad "$name: missing '$needle' in $(basename "$file")"; fi
}
expect_absent() {
  local name=$1 path=$2
  if [ -e "$path" ]; then bad "$name: $(basename "$path") should not exist"; else ok "$name: $(basename "$path") absent"; fi
}

# 1. The happy path: the device accepts the override, so the read-back sees the reference width even
#    though the hardware geometry is different, and both rules run.
run_case "happy path" zero BENCHMARK_COMMIT=0123456789abcdef0123456789abcdef01234567
expect_contains "happy path" "$CASE_OUT/environment.txt" "tested commit: 0123456789abcdef0123456789abcdef01234567"
expect_contains "happy path" "$CASE_OUT/environment.txt" "size now: 1080x2340"
expect_contains "happy path" "$CASE_OUT/environment.txt" "density now: 480"
[ -f "$CASE_OUT/output-frame-timing.txt" ] && ok "happy path: frame-timing output kept" || bad "happy path: no frame-timing output"
[ -f "$CASE_OUT/output-baseline-profile.txt" ] && ok "happy path: baseline-profile output kept" || bad "happy path: no baseline-profile output"

# The percentiles have to survive the second rule. The fake Gradle wipes the shared directory when
# the baseline-profile rule starts, so a copy taken at the end of the run finds nothing; the copy has
# to happen per rule. This is the assertion that would have caught the run whose artifact arrived with
# a pass and no number in it.
FT_DATA="$CASE_OUT/benchmark-data-frame-timing/benchmark/connected/test(AVD) - 16/additionaltestoutput.benchmark.json"
[ -f "$FT_DATA" ] && ok "kept metrics: frame-timing benchmark data survived the second rule" || bad "kept metrics: no frame-timing benchmark data in $FT_DATA"
expect_contains "kept metrics" "$FT_DATA" '"P90": 9.8'
expect_contains "kept metrics" "$CASE_DIR/stdout.txt" "frame-timing: frameDurationCpuMs P50: 6.4"
expect_contains "kept metrics" "$CASE_DIR/stdout.txt" "frame-timing: frameOverrunMs P50: 0.4"
if [ -f "$CASE_DIR/macrobenchmark/build/outputs/connected_android_test_additional_output/benchmark/connected/test(AVD) - 16/additionaltestoutput.benchmark.json" ]; then
  bad "kept metrics: the second rule did not overwrite the shared directory, so this case proves nothing"
else
  ok "kept metrics: the shared directory really was overwritten by the second rule"
fi
BP_DATA="$CASE_OUT/benchmark-data-baseline-profile/benchmark/connected/test(AVD) - 16/additionaltestoutput.benchmark.message_...profile.txt"
[ -f "$BP_DATA" ] && ok "kept metrics: baseline-profile output kept per rule" || bad "kept metrics: no baseline-profile data in $BP_DATA"

# A rule that produced no metrics says so rather than passing silently.
run_case "no metrics" zero FAKE_GRADLE_NO_METRICS=1
expect_contains "no metrics" "$CASE_DIR/stdout.txt" "frame-timing produced no frame metrics"

# 2. A device whose physical geometry already matches, with no override at all, is also accepted: the
#    fallback line has to work too.
run_case "physical matches" zero FAKE_REJECT_SETTING=1 FAKE_PHYS_SIZE=1080x2340 FAKE_PHYS_DENSITY=480
expect_contains "physical matches" "$CASE_OUT/environment.txt" "density now: 480"

# 3. A commit that is not in this checkout is recorded as such rather than presented as the tested one.
run_case "unresolvable commit" zero BENCHMARK_COMMIT=deadbeefdeadbeefdeadbeefdeadbeefdeadbeef
expect_contains "unresolvable commit" "$CASE_OUT/environment.txt" "tested commit resolves in this checkout: no"

# 4. A device that never applied the density stops the run before the build, so no number is produced
#    off the reference width. The physical line still reads 420, which is the mistake this catches.
run_case "density not applied" nonzero FAKE_REJECT_SETTING=1
expect_contains "density not applied" "$CASE_DIR/stdout.txt" "display density reads 420"
expect_absent "density not applied" "$CASE_OUT/assemble.txt"

# 5. A failed assemble stops the run before anything is installed.
run_case "assemble failure" nonzero FAKE_GRADLE_ASSEMBLE=1
expect_contains "assemble failure" "$CASE_DIR/stdout.txt" "the benchmark assemble failed"
expect_contains "assemble failure" "$CASE_DIR/stdout.txt" "nothing was installed"
if grep -q '^install' "$CASE_ADB_LOG"; then bad "assemble failure: an install was attempted"; else ok "assemble failure: no install attempted"; fi

# 6. A failed first rule is reported, and the second rule still runs.
run_case "rule failure" nonzero FAKE_GRADLE_RULE1=1
expect_contains "rule failure" "$CASE_DIR/stdout.txt" "benchmark run 'frame-timing' failed"
[ -f "$CASE_OUT/output-baseline-profile.txt" ] && ok "rule failure: the second rule still ran" || bad "rule failure: the second rule never ran"

# 7. A debuggable app under test is refused, because androidx.benchmark would report no frame timing.
run_case "debuggable target" nonzero FAKE_FLAGS=DEBUGGABLE
expect_contains "debuggable target" "$CASE_DIR/stdout.txt" "is debuggable"

# 8. A Gradle that never returns is killed by the per-call timeout, and the second rule still runs.
run_case "rule hang" nonzero GRADLE_TIMEOUT=2 FAKE_GRADLE_HANG_RULE1=1
expect_contains "rule hang" "$CASE_DIR/stdout.txt" "timed out after 2s"
[ -f "$CASE_OUT/output-baseline-profile.txt" ] && ok "rule hang: the second rule still ran" || bad "rule hang: the second rule never ran"

# 9. A wedged adb must not be able to hold the shell: the device-log step is bounded, so a hung
#    logcat leaves the run to finish and report what it found.
run_case "adb hang" zero ADB_TIMEOUT=2 LOGCAT_TIMEOUT=2 FAKE_ADB_HANG_LOGCAT=1
[ -f "$CASE_OUT/output-baseline-profile.txt" ] && ok "adb hang: both rules still completed" || bad "adb hang: the run did not reach the second rule"

# 10. The device has to be declared disposable before the script changes it. Without the flag the run
#     stops before anything is written to the device.
run_case "device not declared disposable" nonzero BENCHMARK_DEVICE_DISPOSABLE=0
expect_contains "device not declared disposable" "$CASE_DIR/stdout.txt" "not declared disposable"
# A read is not a change: only the writes that would reconfigure the device count here.
if grep -qE '^shell (wm size [0-9]|wm density [0-9]|settings put|svc power|input keyevent)' "$CASE_ADB_LOG"; then
  bad "device not declared disposable: the device was changed anyway"
else
  ok "device not declared disposable: nothing was written to the device"
fi

# 11. A reused output directory is cleared, so an earlier run's artifact cannot be read as this run's.
stale="$work/out-stale"
mkdir -p "$stale"
printf 'an earlier run' > "$stale/output-frame-timing.txt"
( cd "$work" \
  && env PATH="$work/bin:$PATH" ADB="$work/bin/adb" GRADLE="$work/bin/gradle" \
         BENCHMARK_OUT="$stale" FAKE_STATE="$work/state-stale" \
         BENCHMARK_DEVICE_DISPOSABLE=1 \
         FAKE_DATA_ROOT="$work/macrobenchmark/build/outputs/connected_android_test_additional_output/benchmark/connected" \
         bash "$SCRIPT" > "$work/stdout-stale.txt" 2>&1 )
if grep -q "an earlier run" "$stale/output-frame-timing.txt" 2>/dev/null; then
  bad "stale output: an earlier run's artifact survived into this run"
else
  ok "stale output: the directory was cleared before the run"
fi

# 12. An output directory outside the working directory is refused, not cleared: `rm -rf` on a path a
#     caller chose is a way to lose something that has nothing to do with the benchmark.
outside="$work/outside-artifacts"
mkdir -p "$outside"
printf 'not the benchmark output' > "$outside/keep.txt"
( cd "$work" \
  && env PATH="$work/bin:$PATH" ADB="$work/bin/adb" GRADLE="$work/bin/gradle" \
         BENCHMARK_OUT="../outside-artifacts" BENCHMARK_DEVICE_DISPOSABLE=1 \
         FAKE_STATE="$work/state-outside" \
         FAKE_DATA_ROOT="$work/macrobenchmark/build/outputs/connected_android_test_additional_output/benchmark/connected" \
         bash "$SCRIPT" > "$work/stdout-outside.txt" 2>&1 )
outside_exit=$?
if [ "$outside_exit" -ne 0 ] && grep -qF "which is outside" "$work/stdout-outside.txt"; then
  ok "output outside the workspace: refused"
else
  bad "output outside the workspace: expected a refusal naming the path"
fi
if [ -f "$outside/keep.txt" ]; then
  ok "output outside the workspace: the file was not deleted"
else
  bad "output outside the workspace: the directory was cleared anyway"
fi

echo
echo "benchmark selftest: $pass passed, $fail failed"
[ "$fail" -eq 0 ]
