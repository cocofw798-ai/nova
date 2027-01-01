#!/bin/bash
# Nova in front of a real lock with a PIN: is she there, does she keep quiet about what's in your messages, and does the lock stay a lock?
top() { adb shell dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity" | tr -d '\r'; }
locked() { adb shell dumpsys window | tr -d '\r' | grep -m1 -oE "(mDreamingLockscreen|isKeyguardShowing|mShowingLockscreen|keyguardShowing)=[a-z]*|KeyguardShowing=[a-z]*"; adb shell dumpsys trust | tr -d '\r' | grep -m1 -oE "deviceLocked=[01]"; }
is() { case "$2" in *"$3"*) echo "ok   $1" ;; *) echo "NOT  $1: $2" ;; esac; }
shot() { adb shell screencap -p /sdcard/s.png; adb pull /sdcard/s.png phone/$1.png >/dev/null 2>&1; }
dark() { adb shell input keyevent SLEEP; sleep 5; }
light() { adb shell input keyevent WAKEUP; sleep ${1:-3}; }
adb shell am force-stop com.avenor.nova.test; adb shell am instrument -w -e class com.avenor.nova.VoiceSetup#lockOn com.avenor.nova.test/androidx.test.runner.AndroidJUnitRunner | grep -E "OK|FAIL"
adb shell settings put secure enabled_accessibility_services none; sleep 2; adb shell settings put secure enabled_accessibility_services com.avenor.nova/com.avenor.nova.AgentService; adb shell settings put secure accessibility_enabled 1; sleep 6
adb shell locksettings set-pin 1234; adb shell settings put secure lock_screen_lock_after_timeout 0; adb shell settings put system screen_off_timeout 120000
adb shell cmd notification post -S messaging --conversation Mum --message 'Mum:Are you coming for dinner' tag1 hello >/dev/null 2>&1
adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 2
dark; light 1; shot lock_first; sleep 2
is "she stands in front of the lock" "$(top)" LockActivity; is "and it is locked" "$(locked | tr '\n' ' ')" "deviceLocked=1"; shot lock
for n in 1 2 3; do dark; light; is "every time ($n)" "$(top)" LockActivity; done
adb shell input swipe 540 1900 540 900 200; sleep 3; shot lock_pin; is "after the swipe it is still locked" "$(locked | tr '\n' ' ')" "deviceLocked=1"
adb shell input text 1234; adb shell input keyevent ENTER; sleep 4; shot lock_open
is "the PIN opens it" "$(locked | tr '\n' ' ')" "deviceLocked=0"; is "and you're back where you were" "$(top)" com.android.settings
dark; light; adb shell input keyevent HOME; sleep 3; is "Home doesn't get past the lock" "$(locked | tr '\n' ' ')" "deviceLocked=1"; shot lock_home
dark; light; sleep 17; is "she lets the screen go dark by herself" "$(adb shell dumpsys power | tr -d '\r' | grep -m1 mWakefulness=)" "mWakefulness=Asleep"; adb shell dumpsys power | tr -d '\r' | grep -m1 mWakefulness=
[ "${API:-34}" -gt 34 ] || { light; M="m$RANDOM"; adb shell log -t NovaEars $M; cp hey.wav say.tmp; mv say.tmp say.wav; sleep 7; L=$(adb logcat -d -v brief -s NovaEars:I | tr -d '\r' | sed "1,/$M/d" | tr '\n' '|'); is "she hears her name there" "$L" "lock true"; shot lock_listening; }
adb shell locksettings clear --old 1234; adb shell input keyevent HOME
