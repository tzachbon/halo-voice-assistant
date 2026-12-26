#!/bin/bash
# run.sh <name>: some device tests on the phone that runs, each round with its own log. Green only when it came out as expected.
C=inc.fun.joyride.ConversationTest; P=dev.tzach.joyride.debug; mkdir -p checks; exec > >(tee checks/out.txt) 2>&1
LONG="aFieldBelowMessagesGetsTheText withoutAListAFieldBelowMessagesGetsTheText aListScrollsTwiceByItsNumber"
NEW=liveASentenceAtTheEndOfTheWaitHoldsTheNextPlan; EDGE="$NEW liveASoundWithoutAnEndStopsOnlyOnePlan"
adb install -r -t app/build/outputs/apk/debug/app-debug.apk | tail -1
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk | tail -1
adb logcat -G 16M
round() { local n=$1 c; shift; c=$(printf "$C#%s," "$@"); c=${c%,}; echo "== $n: $c"; adb logcat -c; date -u +%H:%M:%S; adb shell cat /proc/loadavg
  adb shell "am instrument -w -r -e timeout_msec 300000 -e class '$c' $P.test/androidx.test.runner.AndroidJUnitRunner" < /dev/null > checks/$n.txt 2>&1
  adb logcat -d -s HaloTiming TestRunner AndroidRuntime:E > checks/$n.timing; date -u +%H:%M:%S; adb shell cat /proc/loadavg
  grep -a "TestRunner: failed" checks/$n.timing; grep -a "^OK (\|^Tests run:\|Process crashed" checks/$n.txt; }
case $1 in
  readings) for i in 1 2 3; do round m$i $LONG; done; [ "$(grep -l "^OK (3\|^Tests run: 3" checks/m?.txt | wc -l)" = 3 ];;
  without-the-fix) round old $EDGE; grep -q "^Tests run: 2,  Failures: 1" checks/old.txt && grep -q "TestRunner: failed: $NEW" checks/old.timing;;
  steps) round edge $EDGE; round plain $(cat ../.github/checks/steps.txt); grep -q "^OK (2" checks/edge.txt && grep -q "^OK (" checks/plain.txt;;
esac
r=$?; echo "as expected: $([ $r = 0 ] && echo yes || echo no)"; sleep 1; exit $r
