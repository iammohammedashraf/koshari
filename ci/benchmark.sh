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
set -uo pipefail

PKG=com.instinctappsv8.koshari
OUT=${BENCHMARK_OUT:-$PWD/benchmark-artifacts}
mkdir -p "$OUT"

adb shell wm size 1080x2340
adb shell wm density 480
adb shell settings put global animator_duration_scale 1
adb shell settings put global transition_animation_scale 1
adb shell settings put global window_animation_scale 1
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell wm dismiss-keyguard || true
adb shell svc power stayon true || true

{
  echo "commit: ${GITHUB_SHA:-$(git rev-parse HEAD)}"
  echo "run: ${GITHUB_RUN_ID:-local} attempt ${GITHUB_RUN_ATTEMPT:-0}"
  echo "runner: ${ImageOS:-unknown} ${ImageVersion:-}"
  echo "note: emulator frame timing is diagnostic; no release smoothness claim is made from it"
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
} 2>&1 | tee "$OUT/environment.txt"

fail=0

# The benchmark build type is signed with the debug key and installs like any debug build. Installing
# it before the locale is set is what makes the locale apply: an app locale needs an installed package.
gradle --no-daemon :app:assembleBenchmark :macrobenchmark:assembleBenchmark 2>&1 | tail -5
adb install -r -t app/build/outputs/apk/benchmark/app-benchmark.apk > /dev/null || { echo "::error::could not install the benchmark APK"; fail=1; }
adb install -r -t macrobenchmark/build/outputs/apk/benchmark/macrobenchmark-benchmark.apk > /dev/null || { echo "::error::could not install the benchmark test APK"; fail=1; }
adb shell cmd locale set-app-locales "$PKG" --locales en-US || echo "::warning::could not pin the app locale to en-US"
adb shell am force-stop "$PKG"
echo "app locales now: $(adb shell cmd locale get-app-locales "$PKG" 2>&1 | tr -d '\r')"

run_rule() {
  local name=$1 class=$2
  shift 2
  echo "::group::benchmark - $name"
  gradle --no-daemon :macrobenchmark:connectedBenchmarkAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class="$class" \
    -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR,LOW-BATTERY,UNLOCKED \
    -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
    "$@" 2>&1 | tee "$OUT/output-$name.txt"
  local status=${PIPESTATUS[0]}
  if [ "$status" -ne 0 ]; then
    echo "::error::benchmark run '$name' failed, exit $status"
    fail=1
  fi
  # Each rule's reports are copied out immediately: both rules write to the same connected-test
  # output directory, so without this the second run silently overwrites the first one's failure.
  rm -rf "$OUT/reports-$name"
  mkdir -p "$OUT/reports-$name"
  cp -r macrobenchmark/build/reports/androidTests/connected "$OUT/reports-$name/" 2>/dev/null || true
  cp -r macrobenchmark/build/outputs/androidTest-results/connected "$OUT/reports-$name/" 2>/dev/null || true
  for f in $(find "$OUT/reports-$name" -name 'TEST-*.xml' 2>/dev/null); do
    echo "== $name report: $f"
    grep -oE '<failure[^>]*>[^<]{0,600}' "$f" | head -5 || true
  done
  adb logcat -d -s TestRunner:* 2>/dev/null | tail -30 || true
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

# The profile has to be reviewable, so it is quoted in the run output as well as archived.
find "$OUT/results" -name '*.txt' -path '*additional_output*' -exec sh -c 'echo "== $1"; head -20 "$1"' _ {} \; || true

adb shell wm size reset || true
adb shell wm density reset || true

exit "$fail"
