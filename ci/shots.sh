#!/usr/bin/env bash
# Runs inside the emulator. Geometry set to match a Galaxy A55 class phone (1080x2340, 420 dpi = 411 dp wide).
mkdir -p out
adb shell wm size 1080x2340
adb shell wm density 420
adb install -r app/build/outputs/apk/debug/app-debug.apk || { echo "install failed" > out/FAIL.txt; exit 1; }
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
sleep 40
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null
adb logcat -c
adb shell am start -n com.instinctappsv8.koshari.fontlab/.MainActivity >/dev/null; sleep 15
for p in A B C D E F; do
  for g in 0 1 2; do
    adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null
    adb shell input keyevent KEYCODE_BACK
    adb shell am force-stop com.instinctappsv8.koshari.fontlab
    adb shell am start -n com.instinctappsv8.koshari.fontlab/.MainActivity --es pair $p --ei page $g >/dev/null
    sleep 9
    adb exec-out screencap -p > out/${p}_$g.png
  done
done
adb logcat -d -s AndroidRuntime:E ActivityManager:W > out/logcat.txt
adb shell getprop ro.build.version.release > out/android_version.txt
ls -la out
