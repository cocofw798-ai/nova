#!/bin/bash
# Somebody really says "Hey Nova" into the practice phone's microphone. Does she hear it, at home, and after everything that can make her deaf?
mkdir -p phone; R=phone/voice.txt; : > $R
out() { echo "$*" | tee -a $R; }
top() { adb shell dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity" | tr -d '\r'; }
mark() { M="mark$RANDOM$RANDOM"; adb shell log -t NovaEars "$M"; }
since() { adb logcat -d -v brief -s NovaEars:D | tr -d '\r' | sed "1,/$M/d" | sed 's/^[ID].NovaEars[^:]*: //'; }
mic() { adb shell dumpsys audio | tr -d '\r' | grep -iE "pack:com.avenor|silenced" | grep -i "avenor" | tail -2 | cut -c1-220; }
say() { cp "$1" say.tmp; mv say.tmp say.wav; }
# up to three tries, the way a person would
hey() { local n; for n in 1 2 3; do mark; say hey.wav; for i in 1 2 3 4 5 6 7 8; do if since | grep -q "heard her name"; then out "ok   $1 (try $n): $(since | grep -vE '^mark|^loud' | head -5 | tr '\n' '|')"; rest; return 0; fi; sleep 1; done; done; out "NOT  $1. front: $(top | grep -oE 'com[^ ]*/[^ ]*'). loudest: $(since | grep "^loud" | sort -k2 -n | tail -1). log: $(adb logcat -d -v brief -s NovaEars:I | tail -3 | tr -d '\r' | tr '\n' '|') mic: $(mic)"; rest; return 1; }
rest() { sleep 9; adb shell input keyevent BACK; sleep 1; adb shell input keyevent HOME; sleep 4; }
boot() { adb wait-for-device; for i in $(seq 90); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 2; done; }
ready() { for i in $(seq 30); do adb logcat -d -s NovaEars:I | tail -1 | grep -q listening && return; sleep 2; done; out "     (never said it was listening: $(adb logcat -d -v brief -s NovaEars:I | tail -2 | tr -d '\r' | tr '\n' '|'))"; }

quote() { espeak-ng -v en-us -s 150 -w h.wav "$1"; sox h.wav -r 16000 -c 1 -b 16 "$2" norm -3; }
deafness() { adb shell dumpsys audio | tr -d '\r' | grep "pack:com.avenor.nova" | grep -oE "rec (start|update)[^:]*|not silenced|silenced" | tail -1; }
shot() { adb shell screencap -p /sdcard/s.png; adb pull /sdcard/s.png phone/$1.png >/dev/null 2>&1; }
adb shell setprop log.tag.NovaEars DEBUG
quote "hey nova" hey.wav
pip install -q grpcio grpcio-tools; (python3 .github/scripts/mic.py > phone/mic.txt 2>&1 &)
adb shell cmd package set-home-activity com.avenor.nova/.HomeActivity; adb shell cmd role add-role-holder android.app.role.HOME com.avenor.nova; adb shell input keyevent HOME; sleep 6; ready; shot home
cat phone/mic.txt; is_home=$(top); case "$is_home" in *HomeActivity*) out "ok   her home is in front" ;; *) out "NOT  her home is in front: $is_home" ;; esac
# The practice phones with Android 15 and 16 get nothing but silence, whatever is said to them: there only the lock is tested.
if [ "${API:-34}" -gt 34 ]; then bash .github/scripts/lock.sh 2>&1 | tee -a $R; exit 0; fi
hey "on her home"
hey "again, right after"
adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 4; hey "over another app"
adb shell input keyevent SLEEP; sleep 6; adb shell input keyevent WAKEUP; sleep 2; adb shell input keyevent 82; sleep 4; hey "after the screen was off"
[ -z "$QUICK" ] || exit 0
# An update while you're somewhere else, then home: on Android 16 her microphone comes back muted.
adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 2; adb install -r -g app/build/outputs/apk/debug/app-debug.apk >/dev/null; sleep 12; out "     right after the update, before you look: $(deafness), $(adb logcat -d -v brief -s NovaEars:I | tail -1 | tr -d '\r')"
adb shell input keyevent HOME; sleep 7; hey "after an update"
adb root >/dev/null 2>&1; sleep 3; adb wait-for-device; adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 2; adb shell kill -9 $(adb shell pidof com.avenor.nova | tr -d '\r'); sleep 12; out "     started again by Android: $(deafness)"; adb shell input keyevent HOME; sleep 7; hey "after Android stopped her while you were in another app"
keep() { adb logcat -d -v time | grep -E "NovaEars|NovaLock|FATAL EXCEPTION" | cut -c1-260 >> phone/voice_log.txt; }; : > phone/voice_log.txt; keep; adb reboot; sleep 8; boot; sleep 15; adb shell input keyevent 82; sleep 14; ready; hey "after a restart"
# ---- in front of the lock
[ -z "$LOCK" ] || bash .github/scripts/lock.sh 2>&1 | tee -a $R
keep
true
