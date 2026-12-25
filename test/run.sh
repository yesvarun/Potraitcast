#!/bin/bash
# Drives the installed app with a virtual USB mouse (uinput) and prints what the page did.
P=com.yesvarun.smoothwheel
adb root >/dev/null; sleep 3; adb wait-for-device
adb install -r app.apk
adb shell setprop log.tag.SmoothWheel DEBUG
adb shell settings put system accelerometer_rotation 0
# keep a mouse connected: commands are appended to a fifo-like file read by uinput
cat > dev.json <<'J'
{"id":1,"command":"register","name":"Test Mouse","vid":1133,"pid":49271,"bus":"usb","configuration":[{"type":100,"data":[1,2]},{"type":101,"data":[272,273,274]},{"type":102,"data":[0,1,6,8]}]}
J
rm -f pipe; mkfifo pipe; (adb shell "uinput -" < pipe > uinput.log 2>&1 &) ; exec 9> pipe
cat dev.json >&9; sleep 3
ev(){ echo "{\"id\":1,\"command\":\"inject\",\"events\":[$1]}" >&9; }
S=',0,0,0'
wheel(){ for i in $(seq $2); do ev "2,8,$1$S"; sleep $3; done; }
move(){ ev "2,0,$1,2,1,$2$S"; }
btn(){ ev "1,$1,1$S"; sleep $2; ev "1,$1,0$S"; }
mark(){ sleep 1.6; adb shell log -t SmoothWheel -p d "== $1"; sleep .2; }
shot(){ adb exec-out screencap -p > "$1.png"; }
# never force-stop once the service is on: Android switches the service off with it
start(){ adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 2; }
en(){ adb shell settings put secure enabled_accessibility_services $P/$P.WheelService; adb shell settings put secure accessibility_enabled 1; sleep 3; }

start; shot 1-off
adb logcat -c
move 3 3; sleep 2; mark native; wheel -1 3 .3; mark native; wheel -1 3 .3
en; start; shot 2-on; adb shell dumpsys accessibility | grep -iE 'smoothwheel|enabled services|bound services' | cut -c1-300 | head -5
move 3 3; sleep .5
mark one-click; wheel -1 1 .1
mark one-click; wheel -1 1 .1
mark slow-5; wheel -1 5 .35
mark medium-10; wheel -1 10 .08
mark fast-20; wheel -1 20 .025
mark up-5; wheel 1 5 .1
mark up-1-down-1; wheel 1 1 .15; wheel -1 1 .1
mark click; btn 272 .08
mark click-after-move; move 4 4; btn 272 .06
mark longpress; btn 272 .9; sleep .6
mark drag; ev "1,272,1$S"; for i in $(seq 12); do move 0 -14; sleep .012; done; ev "1,272,0$S"
mark wheel-with-jitter; for i in $(seq 8); do move 1 0; ev "2,8,-1$S"; move -1 1; sleep .09; done
mark auto-up-first; wheel 1 3 .3
mark auto; btn 274 .06; sleep 3; shot 3-auto; mark auto-faster; wheel -1 3 .3; sleep 3; mark auto-stop; btn 272 .05; sleep 1; mark after-stop; sleep 1
adb shell wm user-rotation lock 1; sleep 4; adb shell dumpsys window displays | grep -m1 -o 'cur=[0-9x]*'
mark landscape-6; wheel 1 6 .1; sleep 1; shot 4-land
mark landscape-click; btn 272 .06
mark landscape-auto; btn 274 .06; sleep 1; shot 7-land-auto; sleep 9; btn 272 .05; sleep 1
adb shell wm user-rotation lock 0; sleep 3
mark flick-mode-setup
adb shell 'f=/data/data/com.yesvarun.smoothwheel/shared_prefs/wheel.xml; mkdir -p $(dirname $f); echo "<map><int name=\"lines\" value=\"6\" /><int name=\"speed\" value=\"8\" /></map>" > $f; chmod 666 $f; chown -R $(stat -c %u:%g /data/data/com.yesvarun.smoothwheel) $(dirname $f); restorecon -R $(dirname $f)'
adb shell settings delete secure enabled_accessibility_services; sleep 1; adb shell am force-stop $P; sleep 1; en; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 3; shot 8-controls; move 1 1; sleep 1
mark lines6-speed8; wheel -1 1 .1
mark rightclick; btn 273 .06; sleep 1.5; adb shell dumpsys activity activities | grep -m1 ResumedActivity
adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 2; shot 5-settings; wheel -1 4 .15; sleep 1.5; shot 6-settings-scrolled
adb logcat -d -v epoch -s SmoothWheel:D AndroidRuntime:E MotionEventInjector:W > log.txt
exec 9>&-
cat uinput.log

# Pass / fail
fail=0; python3 test/report.py log.txt --check || fail=1; need(){ python3 test/report.py log.txt | grep -A16 "^$1 " | grep -qE "$2" || { echo "FAILED: $1"; fail=1; }; }
need one-click "frames= *([89]|[1-9][0-9])"; need slow-5 "frames= *[1-9][0-9]"; need click "click "; need longpress "long "
need drag "moved"; need auto "frames= *[1-9][0-9]"; need landscape-6 "frames= *[1-9][0-9]"; need landscape-click "click "; need landscape-auto "frames= *[1-9][0-9]"; need lines6-speed8 "frames= *([89]|[1-9][0-9])"
grep -q "FATAL" log.txt && { echo "FAILED: crash"; fail=1; }
exit $fail
