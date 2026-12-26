#!/bin/bash
# Runs inside the emulator job: installs Nova, gives her the keys from the repo's secrets, and lets her try the tasks.
set -u
# Her exam has small windows in it, like on a Samsung; that setting needs a restart.
if [ -n "${EXAM:-}" ]; then
  adb shell settings put global enable_freeform_support 1; adb shell settings put global force_resizable_activities 1; adb reboot; sleep 8; adb wait-for-device
  for i in $(seq 60); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 12; adb shell input keyevent 82
fi
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb shell settings put secure enabled_accessibility_services com.avenor.nova/com.avenor.nova.AgentService
adb shell settings put secure accessibility_enabled 1
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# A phone that just started is still busy with itself: that isn't her fault, so it warms up first.
adb shell settings put global hide_error_dialogs 1
adb shell am start -W -a android.settings.SETTINGS; sleep 6; adb shell am start -W -a android.settings.DISPLAY_SETTINGS; sleep 4; adb shell input keyevent HOME; sleep 3
# adb shell joins everything into one remote command line: quote each value for the phone's shell.
q() { local v=${1//\'/\'\\\'\'}; printf "'%s'" "$v"; }
if [ -n "${EXAM:-}" ]; then
  T=ExamTest; case "${ONLY:-}" in 98*) T=BigExamTest; for f in $(find practice/build/outputs/apk -name '*.apk'); do adb install -r "$f"; done;; esac
  CMD="am instrument -w -r -e class com.avenor.nova.$T -e day $(q "${EXAM_DAY:-$(date -u +%F)}")"
  [ -n "${ONLY:-}" ] && CMD+=" -e only $(q "$ONLY")"
  [ -n "${HOMEWORK:-}" ] && CMD+=" -e homework $(q "$HOMEWORK")"
else CMD="am instrument -w -r -e class com.avenor.nova.TrialTest -e tasks $(q "${TASKS:-}")"; fi
[ -n "${GROQ_KEY:-}" ] && CMD+=" -e groq $(q "$GROQ_KEY")"
[ -n "${GEMINI_KEY:-}" ] && CMD+=" -e gemini $(q "$GEMINI_KEY")"
[ -n "${NVIDIA_KEY:-}" ] && CMD+=" -e nvidia $(q "$NVIDIA_KEY")"
[ -n "${OPENROUTER_KEY:-}" ] && CMD+=" -e openrouter $(q "$OPENROUTER_KEY")"
adb shell "$CMD com.avenor.nova.test/androidx.test.runner.AndroidJUnitRunner" > instrument.txt 2>&1 || true
mkdir -p trial && adb pull /sdcard/Android/data/com.avenor.nova/files/trial trial/ || true
cp instrument.txt trial/
# Never publish a key: blank it out of every text file, and drop any screenshot of a screen that showed one.
python3 - <<'PY'
import os, pathlib
keys = [v for k in ("GROQ_KEY", "GEMINI_KEY", "NVIDIA_KEY", "OPENROUTER_KEY") if len(v := os.environ.get(k, "")) >= 8]
for f in pathlib.Path("trial").rglob("*"):
    if f.is_file() and f.suffix in (".txt", ".md", ".json"):
        t = f.read_text(errors="ignore")
        if any(k in t for k in keys):
            for k in keys: t = t.replace(k, "***")
            f.write_text(t)
            jpg = f.with_suffix(".jpg")
            if jpg.exists(): jpg.unlink()
PY
