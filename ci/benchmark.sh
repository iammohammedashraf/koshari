#!/usr/bin/env bash
# Step 4 of Entry 025: frame timing and baseline-profile generation for the motion work.
#
# Opt-in and non-blocking: this script sets no threshold and fails only when the run itself fails. A
# number here is evidence about a change, never a gate, and never a release smoothness claim: the
# device is an emulator, which is why the job says so in its own name and in its artifacts.
#
# The journey is the one the motion lane records - launch, the seeded account, the other destination
# and back - at the same 360dp reference width, with animations on and the app pinned to en-US so the
# selectors in the benchmark describe the screen the app actually shows.
#
# Measurement integrity (Director's follow-up findings, Entry 029 close-out). Each of these is a way
# the lane could have produced a number that does not mean what it says, and each is now a check
# rather than a comment:
#   - The app under test must not be debuggable. androidx.benchmark refuses to measure a debuggable
#     target (AssertionError: ERRORS (not suppressed): DEBUGGABLE), so the build type sets
#     isDebuggable = false and this script fails if the installed package is debuggable anyway.
#   - The requested display size, density and animation scales are read back and asserted. Recording
#     a setting is not evidence that it was applied.
#   - A failed assemble stops the run before anything is installed, so a reused workspace cannot be
#     measured against a stale APK.
#   - Every Gradle call runs under a timeout and its exit status is checked. A Gradle that prints
#     BUILD FAILED and then does not exit used to hang the job until the job ceiling.
#   - The artifact names the commit the event asked it to test, and says whether that commit resolves
#     in this checkout, instead of recording whatever GITHUB_SHA happened to be.
#   - Each rule's benchmark data is copied out before the next rule starts. Both rules write their
#     additional test output into the same directory, so the baseline-profile rule deletes the
#     frame-timing rule's benchmark JSON on its way in: the first run that actually measured lost its
#     percentiles that way, and the artifact arrived with a pass and no number in it.
#
# ci/benchmark-selftest.sh runs this script against a fake adb and a fake Gradle to prove each of
# those checks discriminates, without an emulator.
set -uo pipefail

PKG=com.instinctappsv8.koshari
ADB=${ADB:-adb}
GRADLE=${GRADLE:-gradle}
GIT=${GIT:-git}
OUT=${BENCHMARK_OUT:-$PWD/benchmark-artifacts}
# The artifact directory is cleared per run. A reused directory used to keep whatever an earlier run
# left in it, so a run that produced no metrics of its own could still be read as one that did, and
# two runs' numbers could sit side by side under one commit (issue 120, item 49).
if [ -z "$OUT" ] || [ "$OUT" = "/" ] || [ "$OUT" = "." ]; then
  echo "::error::the benchmark output directory is '$OUT', which is not a directory this script will clear"
  exit 1
fi
# Clearing a directory is only safe when the directory is one this script owns, so the path has to
# be inside the working directory it was started in. A `BENCHMARK_OUT` pointing anywhere else is
# refused rather than deleted: `rm -rf` on a path a caller chose is data loss waiting for a typo.
OUT_REAL=$(realpath -m "$OUT" 2>/dev/null || printf '%s' "$OUT")
PWD_REAL=$(realpath -m "$PWD" 2>/dev/null || printf '%s' "$PWD")
case "$OUT_REAL" in
  "$PWD_REAL"/*) ;;
  *)
    echo "::error::the benchmark output directory '$OUT' resolves to $OUT_REAL, which is outside $PWD_REAL, so it is not cleared"
    exit 1 ;;
esac
OUT=$OUT_REAL
rm -rf "$OUT"
mkdir -p "$OUT"

# This script changes the device it runs on: display size, density, three animation scales, the
# keep-awake flag and the keyguard. Those are device-wide, and a phone that is somebody's own is not
# a device to reconfigure for a measurement. So the caller has to say the target is disposable
# before anything is touched, rather than the script assuming it (issue 120, item 49).
if [ "${BENCHMARK_DEVICE_DISPOSABLE:-0}" != "1" ]; then
  echo "::error::refusing to change a device that was not declared disposable: set BENCHMARK_DEVICE_DISPOSABLE=1 for a throwaway emulator or test device"
  exit 1
fi
# Two rules plus the assemble have to fit inside the job's 30-minute ceiling, so each Gradle call is
# capped well below it, and every adb call is capped too: a wedged adb server is the other way this
# script can hang without ever failing.
GRADLE_TIMEOUT=${GRADLE_TIMEOUT:-600}
ADB_TIMEOUT=${ADB_TIMEOUT:-60}
LOGCAT_TIMEOUT=${LOGCAT_TIMEOUT:-30}
WANT_SIZE=${WANT_SIZE:-1080x2340}
WANT_DENSITY=${WANT_DENSITY:-480}
# The commit the event asked for: the pull-request head, not the synthetic merge commit that
# GITHUB_SHA names on a pull_request event.
COMMIT=${BENCHMARK_COMMIT:-${GITHUB_SHA:-$($GIT rev-parse HEAD 2>/dev/null || echo unknown)}}

mkdir -p "$OUT"

fail=0
err() { echo "::error::$*"; fail=1; }

adb_run() { timeout -k 5 "$ADB_TIMEOUT" $ADB "$@"; }
step() { echo "== $*"; }

read_setting() { adb_run shell "$@" 2>/dev/null | tr -d '\r' | awk '{print $NF}' | head -1; }

# `wm` prints the hardware geometry on one line and, once an override is set, the override on the
# next. Reading the first line alone reads the device, not the state the app is measured in: a
# pixel_6 reports 1080x2400 and 420 until the override is applied. Prefer the override, fall back to
# the physical line only when no override exists.
wm_now() {
  local out override
  out=$(adb_run shell wm "$1" 2>/dev/null | tr -d '\r')
  override=$(printf '%s\n' "$out" | awk '/Override/{print $NF}' | head -1)
  if [ -n "$override" ]; then
    printf '%s' "$override"
  else
    printf '%s\n' "$out" | awk 'NF{print $NF; exit}'
  fi
}

# --- provenance ------------------------------------------------------------
{
  echo "tested commit: $COMMIT"
  echo "event: ${GITHUB_EVENT_NAME:-local}"
  echo "checkout HEAD: $($GIT rev-parse HEAD 2>/dev/null || echo unknown)"
  # A pull request checks out the merge commit at depth 1, so the head is not in the checkout until
  # it is asked for. Fetch it rather than reporting a commit the artifact cannot point at.
  if ! $GIT cat-file -e "${COMMIT}^{commit}" 2>/dev/null; then
    $GIT fetch --quiet --depth=1 origin "$COMMIT" > /dev/null 2>&1 || true
  fi
  if $GIT cat-file -e "${COMMIT}^{commit}" 2>/dev/null; then
    echo "tested commit resolves in this checkout: yes"
  else
    echo "tested commit resolves in this checkout: no (a shallow checkout of the merge commit, and the fetch did not bring it in)"
  fi
  echo "run: ${GITHUB_RUN_ID:-local} attempt ${GITHUB_RUN_ATTEMPT:-0}"
  echo "runner: ${ImageOS:-unknown} ${ImageVersion:-}"
  echo "note: emulator frame timing is diagnostic; no release smoothness claim is made from it"
  echo "--- requested device state ---"
  echo "size: $WANT_SIZE"
  echo "density: $WANT_DENSITY"
  echo "animation scales: 1 1 1"
} 2>&1 | tee "$OUT/environment.txt"

# --- device state, applied then asserted -----------------------------------
adb_run shell wm size "$WANT_SIZE" > /dev/null 2>&1
adb_run shell wm density "$WANT_DENSITY" > /dev/null 2>&1
adb_run shell settings put global animator_duration_scale 1 > /dev/null 2>&1
adb_run shell settings put global transition_animation_scale 1 > /dev/null 2>&1
adb_run shell settings put global window_animation_scale 1 > /dev/null 2>&1
adb_run shell input keyevent KEYCODE_WAKEUP || true
adb_run shell wm dismiss-keyguard || true
adb_run shell svc power stayon true || true

size_now=$(wm_now size)
[ "$size_now" = "$WANT_SIZE" ] || err "display size reads $size_now, expected $WANT_SIZE; the journey would not be measured at the reference width"
density_now=$(wm_now density)
[ "$density_now" = "$WANT_DENSITY" ] || err "display density reads $density_now, expected $WANT_DENSITY"
for scale in animator_duration_scale transition_animation_scale window_animation_scale; do
  case "$(read_setting settings get global "$scale")" in
    1|1.0) ;;
    *) err "$scale reads $(read_setting settings get global "$scale"), expected 1; the measured frames would not include the animations" ;;
  esac
done

{
  echo "--- device ---"
  adb_run shell getprop ro.build.version.sdk
  adb_run shell getprop ro.build.version.release
  adb_run shell getprop ro.build.fingerprint
  adb_run shell getprop ro.product.model
  echo "size now: $size_now"
  echo "density now: $density_now"
  for scale in animator_duration_scale transition_animation_scale window_animation_scale; do
    echo "$scale now: $(read_setting settings get global "$scale")"
  done
} 2>&1 | tee -a "$OUT/environment.txt"

[ "$fail" -eq 0 ] || { echo "::error::the device did not reach the requested state; not measuring"; exit 1; }

# --- build, and stop before installing anything stale ----------------------
# The benchmark build type is signed with the debug key so it installs on CI, and it is not
# debuggable so androidx.benchmark will measure it. Installing it before the locale is set is what
# makes the locale apply: an app locale needs an installed package.
rm -f app/build/outputs/apk/benchmark/app-benchmark.apk \
      macrobenchmark/build/outputs/apk/benchmark/macrobenchmark-benchmark.apk
timeout -k 10 "$GRADLE_TIMEOUT" $GRADLE --no-daemon :app:assembleBenchmark :macrobenchmark:assembleBenchmark \
  > "$OUT/assemble.txt" 2>&1
assemble_status=$?
tail -5 "$OUT/assemble.txt"
if [ "$assemble_status" -ne 0 ]; then
  if [ "$assemble_status" -eq 124 ]; then
    echo "::error::the benchmark assemble timed out after ${GRADLE_TIMEOUT}s"
  else
    echo "::error::the benchmark assemble failed, exit $assemble_status"
  fi
  echo "::error::nothing was installed, so no APK from an earlier run can be measured by mistake"
  exit 1
fi

step "install"
adb_run install -r -t app/build/outputs/apk/benchmark/app-benchmark.apk > /dev/null || { echo "::error::could not install the benchmark APK"; exit 1; }
adb_run install -r -t macrobenchmark/build/outputs/apk/benchmark/macrobenchmark-benchmark.apk > /dev/null || { echo "::error::could not install the benchmark test APK"; exit 1; }
adb_run shell cmd locale set-app-locales "$PKG" --locales en-US || echo "::warning::could not pin the app locale to en-US"
adb_run shell am force-stop "$PKG"
echo "app locales now: $(adb_run shell cmd locale get-app-locales "$PKG" 2>&1 | tr -d '\r')"

if adb_run shell dumpsys package "$PKG" 2>/dev/null | grep -q 'DEBUGGABLE'; then
  err "the installed app under test is debuggable; androidx.benchmark refuses to measure it, so a run here would report no frame timing at all"
  echo "::error::not measuring a debuggable target"
  exit 1
fi

# FrameTimingMetric writes frameDurationCpuMs and frameOverrunMs as percentile objects in the
# benchmark JSON. The percentiles are quoted in the run output as well as archived, so a reader of the
# job log sees the numbers without downloading the artifact, and a rule that produced none says so
# instead of passing silently.
print_frame_metrics() {
  local name=$1 dir=$2 found=0 f flat metric block
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    # The benchmark JSON is pretty-printed, so the percentiles of one metric span several lines: the
    # file is flattened before the object is cut out, or the numbers would be there and unread.
    flat=$(tr -d '\n' < "$f" 2>/dev/null)
    for metric in frameDurationCpuMs frameOverrunMs; do
      block=$(printf '%s' "$flat" | grep -oE "\"$metric\"[^}]*}" | head -1)
      [ -n "$block" ] || continue
      found=1
      echo "== $name: $metric $(printf '%s' "$block" | grep -oE '"(P50|P90|P95|P99)": *[0-9.]+' | tr -d '"' | tr '\n' ' ')"
    done
  done <<< "$(find "$dir" -name '*.json' 2>/dev/null)"
  [ "$found" -eq 1 ] || echo "::warning::$name produced no frame metrics in its benchmark data; whatever it did produce was kept"
}

run_rule() {
  local name=$1 class=$2
  shift 2
  echo "::group::benchmark - $name"
  timeout -k 10 "$GRADLE_TIMEOUT" $GRADLE --no-daemon :macrobenchmark:connectedBenchmarkAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class="$class" \
    -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR,LOW-BATTERY,UNLOCKED \
    -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
    "$@" > "$OUT/output-$name.txt" 2>&1
  local status=$?
  tail -20 "$OUT/output-$name.txt"
  if [ "$status" -ne 0 ]; then
    if [ "$status" -eq 124 ]; then
      echo "::error::benchmark run '$name' timed out after ${GRADLE_TIMEOUT}s"
    else
      echo "::error::benchmark run '$name' failed, exit $status"
    fi
    fail=1
  fi
  # The benchmark data goes first, before anything else reads the directory: the next rule wipes it.
  step "$name: keep the benchmark data"
  rm -rf "$OUT/benchmark-data-$name"
  mkdir -p "$OUT/benchmark-data-$name"
  cp -r macrobenchmark/build/outputs/connected_android_test_additional_output/. "$OUT/benchmark-data-$name/" 2>/dev/null || true
  print_frame_metrics "$name" "$OUT/benchmark-data-$name"
  # Each rule's reports are copied out immediately: both rules write to the same connected-test
  # output directory, so without this the second run silently overwrites the first one's failure.
  step "$name: keep the reports"
  rm -rf "$OUT/reports-$name"
  mkdir -p "$OUT/reports-$name"
  cp -r macrobenchmark/build/reports/androidTests/connected "$OUT/reports-$name/" 2>/dev/null || true
  cp -r macrobenchmark/build/outputs/androidTest-results/connected "$OUT/reports-$name/" 2>/dev/null || true
  # Report filenames carry spaces ("TEST-test(AVD) - 16.xml"), so they are read a line at a time
  # instead of through word splitting.
  find "$OUT/reports-$name" -name 'TEST-*.xml' 2>/dev/null | while IFS= read -r f; do
    echo "== $name report: $f"
    grep -oE '<failure[^>]*>[^<]{0,600}' "$f" | head -5 || true
  done
  # Into a file and then a tail, not through a pipe: a wedged adb must not be able to hold the shell.
  step "$name: device log"
  timeout -k 5 "$LOGCAT_TIMEOUT" $ADB logcat -d -s 'TestRunner:*' > "$OUT/logcat-$name.txt" 2>/dev/null || true
  tail -30 "$OUT/logcat-$name.txt" 2>/dev/null || true
  echo "::endgroup::"
}

# Frame timing: FrameTimingMetric reports frameDurationCpuMs and frameOverrunMs at P50/P90/P95/P99.
run_rule frame-timing com.instinctappsv8.koshari.macrobenchmark.MotionBenchmarkTest

# Baseline profile: same journey, profile rules only.
run_rule baseline-profile com.instinctappsv8.koshari.macrobenchmark.BaselineProfileGenerator \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=BaselineProfile

# Everything the run produced, found rather than guessed at: the benchmark JSON, the generated
# profile, the connected-test reports and the raw output all live under the modules' build dirs.
mkdir -p "$OUT/results"
for d in app/build/outputs macrobenchmark/build/outputs app/build/reports macrobenchmark/build/reports; do
  [ -d "$d" ] || continue
  ( cd "$d" && find . \( -name '*.json' -o -name '*.txt' -o -name '*.xml' -o -name '*.html' \) -size -2M ) \
    | while read -r f; do mkdir -p "$OUT/results/$(dirname "$d/$f")"; cp "$d/$f" "$OUT/results/$d/$f" 2>/dev/null || true; done
done
find "$OUT/results" -name 'baseline-prof*' -o -name '*benchmarkData*' | head -20
find "$OUT" -maxdepth 3 -path "*benchmark-data-*" -name '*.json' | head -20

# The profile has to be reviewable, so it is quoted in the run output as well as archived.
find "$OUT/results" -name '*.txt' -path '*additional_output*' -exec sh -c 'echo "== $1"; head -20 "$1"' _ {} \; || true

$ADB shell wm size reset || true
$ADB shell wm density reset || true

exit "$fail"
