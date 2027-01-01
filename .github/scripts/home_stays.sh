#!/bin/bash
# Nova is the home screen (the tests left her there). Is she still, after an update and after the phone restarted?
top() { adb shell dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity" | tr -d '\r'; }
home() { adb shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN | tail -1 | tr -d '\r'; }
ears() { adb shell dumpsys accessibility | grep -m1 "Bound services" | tr -d '\r'; }
is() { case "$2" in *"$3"*) echo "ok   $1" ;; *) echo "NOT  $1: $2" ;; esac; }
see() { for i in $(seq 30); do case "$(top)" in *HomeActivity*) return ;; esac; sleep 2; done; }
echo "before: $(home) | $(top)"
adb shell input keyevent HOME; see; is "she's the home screen" "$(top)" HomeActivity
adb install -r -g app/build/outputs/apk/debug/app-debug.apk; sleep 6
is "still the home after an update" "$(home)" com.avenor.nova
adb shell input keyevent HOME; see; is "and she comes up" "$(top)" HomeActivity
adb shell screencap -p /sdcard/u.png; adb pull /sdcard/u.png phone/home_after_update.png
is "her access to the phone is still on after an update" "$(ears)" Nova
adb reboot; sleep 8; adb wait-for-device; for i in $(seq 90); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 2; done
sleep 15; adb shell input keyevent 82; t=$(date +%s); see; echo "up $(( $(date +%s) - t )) s after unlocking"
is "still the home after a restart" "$(home)" com.avenor.nova
is "and she's there by herself" "$(top)" HomeActivity
for i in $(seq 20); do case "$(ears)" in *Nova*) break ;; esac; sleep 2; done
is "her access to the phone is on after a restart" "$(ears)" Nova
adb shell screencap -p /sdcard/r.png; adb pull /sdcard/r.png phone/home_after_restart.png
adb logcat -d | grep -E "FATAL EXCEPTION" -A6 | grep -A6 -i nova | head -20
