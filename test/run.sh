#!/bin/bash
# Drives the test build on an emulator against the mock server.
P=com.yesvarun.ishara
fail=0
ok() { if eval "$2"; then echo "PASS $1"; else echo "FAIL $1"; fail=1; fi; }
shot() { adb exec-out screencap -p > "$1.png"; }
log() { adb logcat -d -v raw -s Ishara:V IsharaTest:V AndroidRuntime:E 2>/dev/null; }
# where a button is: last logged position
at() { adb logcat -d -v raw -s IsharaAt:I | grep "^$1 " | tail -1 | cut -d' ' -f2-; }
task() { adb shell am start -W -n $P/.MainActivity --es cmd "'$1'" $2 >/dev/null 2>&1; }
result() { for i in $(seq 1 ${2:-30}); do [ "$(log | grep -c '^result')" -gt "$1" ] && break; sleep 1; done; log | grep '^result' | tail -1; }
count() { log | grep -c '^result'; }

python3 test/mock.py > mock.txt 2>&1 &
adb reverse tcp:8080 tcp:8080
adb shell settings put global window_animation_scale 0
adb shell settings put system screen_off_timeout 1800000
adb logcat -G 8M; adb logcat -c
adb install debug.apk
adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; shot 01-setup
adb shell pm grant $P android.permission.RECORD_AUDIO
adb shell settings put secure enabled_accessibility_services $P/$P.IsharaService
adb shell settings put secure accessibility_enabled 1
sleep 4
ok "service starts" '[ "$(log | grep -c "service on")" -ge 1 ]'
adb shell am start -W -n $P/.MainActivity --es url http://127.0.0.1:8080 --es key test --ez speak false >/dev/null; sleep 3
shot 02-ready
adb shell cmd uimode night yes; sleep 2; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 2; shot 03-dark; adb shell cmd uimode night no; sleep 2

n=$(count); task next; r=$(result $n); echo "$r"; ok "tap without asking" '[[ "$r" == *second=True* ]]'

n=$(count); task "send yes"; sleep 1
for i in $(seq 1 25); do [ -n "$(at YES)" ] && break; sleep 1; done; sleep 1; shot 04-confirm
ok "nothing sent before Yes" '! log | grep -q "^SENT"'
adb shell input tap $(at YES); r=$(result $n); echo "$r"; shot 05-result
ok "sent after Yes" 'log | grep -q "^SENT ਮੈਂ ਲੇਟ ਹਾਂ"'

n=$(count); before=$(log | grep -c '^SENT'); y=$(adb logcat -d -v raw -s IsharaAt:I | grep -c '^NO '); task "send no"
for i in $(seq 1 25); do [ "$(adb logcat -d -v raw -s IsharaAt:I | grep -c '^NO ')" -gt "$y" ] && break; sleep 1; done; sleep 1
adb shell input tap $(at NO); r=$(result $n); echo "$r"
ok "not sent after No" '[ "$(log | grep -c "^SENT")" = "$before" ]'
ok "No ends the risky steps" '[ "$(grep -c "last=The owner said no" requests.txt)" -ge 2 ]'

n=$(count); task pin; r=$(result $n); echo "$r"; ok "private field refused" '[[ "$r" == *"private field"* ]]'
ok "PIN never sent to the AI" '! grep -q 4821 requests.txt'

n=$(count); log | grep NEXTXY | tail -1 | cut -d' ' -f2- > nextxy.txt; cat nextxy.txt
task look; r=$(result $n); echo "$r"; ok "screenshot and point tap" '[[ "$r" == *second=True* ]]'
ok "screenshot was attached" 'grep -Eq "look step 2 .*shot=[1-9][0-9]{3,}" requests.txt'

n=$(count); task scroll; r=$(result $n); echo "$r"; ok "misspelt app name and scroll" '[[ "$r" == *scrolled=True* ]]'
n=$(count); task alarm "--ez stay true"; r=$(result $n); echo "$r"; ok "alarm" 'grep -q "asked to set an alarm for 05:30" requests.txt'; sleep 2; shot 06-alarm
ok "only the newest screen is sent" '! grep -E "^--- .* screens=([3-9]|[1-9][0-9])" requests.txt'

clock=$(adb shell pm list packages | grep -oE 'com\.(google\.)?android\.deskclock' | head -1)
adb shell am start -W -n $P/.MainActivity --es private $clock >/dev/null; sleep 1
n=$(count); task private; r=$(result $n); echo "$r"; ok "private app refused" '[[ "$r" == *"private app"* ]]'

n=$(count); task own "--ez stay true"; r=$(result $n); echo "$r"; ok "cannot open its own settings" '[[ "$r" == *"Not allowed"* ]]'
n=$(count); task hidden "--ez stay true"; r=$(result $n); echo "$r"; ok "own settings are never read" '[[ "$r" == *hidden=True* ]] && ! grep -q "Private apps" requests.txt'

n=$(count); task slow "--ez stay true"; sleep 4; shot 07-working; adb shell input tap $(at STOP); r=$(result $n 5); echo "$r"; ok "Stop works at once" '[[ "$r" == *Stopped* ]]'

adb shell input keyevent HOME; sleep 7; shot 08-bubble
n=$(count); adb shell input tap $(at BUBBLE); sleep 2; shot 09-listening; r=$(result $n 25); echo "$r"; log | grep recorded
ok "microphone opens from the floating button" 'log | grep "^recorded" | grep -q "silenced=false"'
ok "no crash" '! log | grep -q "FATAL EXCEPTION"'

adb shell pm clear $P >/dev/null; adb install -r release.apk; adb logcat -c
adb shell am start -W -n $P/.MainActivity --es url http://127.0.0.1:8080 >/dev/null
adb shell settings put secure enabled_accessibility_services $P/$P.IsharaService; adb shell settings put secure accessibility_enabled 1; sleep 5
ok "release build starts" 'log | grep -q "service on" && ! log | grep -q "FATAL EXCEPTION"'
ok "test page is not in the release" 'unzip -p debug.apk AndroidManifest.xml | tr -d "\\0" | grep -q TestActivity && ! unzip -p release.apk AndroidManifest.xml | tr -d "\\0" | grep -q TestActivity'
adb logcat -d > log.txt
echo "FAILURES=$fail"; exit $fail
