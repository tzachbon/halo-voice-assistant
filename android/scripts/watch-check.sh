#!/bin/bash
# Checks the watch app on a Wear OS emulator without a phone. Set ANDROID_SERIAL first, and never use a real watch: it changes the assistant.
# It can't show the talk itself, because that needs a paired phone.
set -u
cd "$(dirname "$0")/.."
p=dev.tzach.joyride.debug; bad=0
ok() { echo "ok   $1"; }; no() { echo "FAIL $1"; bad=1; }
# A text with quotation marks in it stands between single ones.
texts() { adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; adb shell cat /sdcard/ui.xml | grep -oE "text=(\"[^\"]*\"|'[^']*')"; }
sees() { for i in $(seq 1 25); do texts | grep -qF "$1" && return 0; sleep 2; done; echo "in front: $(front)"; texts; return 1; }
front() { adb shell dumpsys activity activities | grep -m1 topResumedActivity; }

# Both apps have the same app ID. The watch app must never take the place of Halo on a phone.
adb install -r app/build/outputs/apk/debug/app-debug.apk > /dev/null || no "the phone app could not be installed for the test"
if adb install -r wear/build/outputs/apk/debug/wear-debug.apk 2>&1 | grep -q VERSION_DOWNGRADE; then ok "Android refuses the watch app over Halo's phone app"; else no "the watch app replaced Halo's phone app"; fi
adb uninstall $p > /dev/null

adb install -r -g wear/build/outputs/apk/debug/wear-debug.apk > /dev/null || { no "the watch app could not be installed"; exit 1; }
adb shell cmd role add-role-holder android.app.role.ASSISTANT $p 0 > /dev/null 2>&1
[ "$(adb shell cmd role get-role-holders android.app.role.ASSISTANT | tr -d '\r')" = $p ] && ok "Android takes it as the assistant" || no "Android refuses it as the assistant"

# The emulator starts as if it were on its charger, and then a watch puts its charging screen over everything. "stayon" would need the charger.
adb shell dumpsys battery unplug; adb shell settings put system screen_off_timeout 600000
adb shell input keyevent HOME; sleep 3
adb shell input keyevent --longpress KEYCODE_STEM_PRIMARY; sleep 5
front | grep -q $p/ && ok "holding the button opens it" || no "holding the button opened $(front)"
adb exec-out screencap -p > watch-button.png
sees "reach your phone" && ok "without a phone it says so" || no "it never said that the phone is missing"
adb exec-out screencap -p > watch-no-phone.png
adb shell dumpsys activity services $p | grep -q 'isForeground=true' && no "the microphone service still runs" || ok "the microphone is off afterwards"

adb shell input keyevent HOME; adb shell input keyevent SLEEP; sleep 4
adb shell input keyevent --longpress KEYCODE_STEM_PRIMARY; sleep 5
front | grep -q $p/ && ok "the button works with the screen off" || no "with the screen off, the button opened $(front)"

# The largest text on the smallest round screen.
adb shell settings put system font_scale 1.24; adb shell am force-stop $p; adb shell am start -n $p/inc.fun.joyride.watch.WatchActivity > /dev/null
sees "reach your phone" > /dev/null || no "with large text it never said that the phone is missing"; adb exec-out screencap -p > watch-large.png; adb shell settings put system font_scale 1.0
adb shell dumpsys battery reset
adb logcat -d -b crash | grep -q "Process: $p" && { no "it crashed"; adb logcat -d -b crash | grep -A20 "Process: $p" | head -40; }
exit $bad
