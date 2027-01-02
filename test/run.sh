#!/bin/bash
# A pretend TV (Android's simulated second display), real Shizuku, and the APK that goes on the phone.
P=portrait.cast; S=moe.shizuku.privileged.api; fail=0
ok() { if eval "$2"; then echo "PASS $1"; else echo "FAIL $1"; fail=1; fi; }
shot() { adb exec-out screencap -p > "$1.png"; }
ui() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml; }
tap() { for i in 1 2 3 4 5 6; do b=$(ui | grep -oiE "text=\"$1\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]\"" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]'); [ -n "$b" ] && break; sleep 1; done
  [ -z "$b" ] && { echo "no button $1"; return 1; }; set -- $(echo "$b" | tr '][,' '   '); adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); sleep 2; }
displays() { adb shell dumpsys display | grep -c 'DisplayDeviceInfo{"PortraitCast"'; }
# The turned picture is wide, so the left part of the pretend TV is lit. The system's own small picture leaves it black.
turned() { shot "$1"; python3 - "$1.png" <<'PY'
import sys
from PIL import Image
i = Image.open(sys.argv[1]).convert('L'); w, h = i.size
c = i.crop((int(w*.12), int(h*.05), int(w*.26), int(h*.2))); v = sum(c.getdata()) / (c.width * c.height)
print('left of TV brightness', round(v)); sys.exit(v < 110)
PY
}
open() { adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 2; }

pip install -q pillow 2>&1 | tail -1
adb logcat -G 16M; adb logcat -c
adb shell settings put system screen_off_timeout 1800000
adb install -g PortraitCast.apk; adb shell appops set $P SYSTEM_ALERT_WINDOW allow
adb shell settings put global overlay_display_devices 1920x1080/240; sleep 4
open; shot 01-before
ok "TV is found" 'ui | grep -q "TV connected: Overlay"'
ok "says Shizuku is missing" 'ui | grep -q "Install Shizuku"'
tap Start; shot 02-asks
ok "does not start a capture on an unknown TV" 'ui | grep -q "Is the TV on Smart View" && ! adb shell dumpsys media_projection | grep -q "$P"'
adb shell input keyevent BACK

adb install -g shizuku.apk; adb shell am start -W -n $S/moe.shizuku.manager.MainActivity >/dev/null; sleep 3
open; ok "says Shizuku is not running" 'ui | grep -q "Open Shizuku"'
D=$(adb shell pm path $S | head -1 | sed 's/package://;s/base.apk//' | tr -d '\r'); adb shell ${D}lib/x86_64/libshizuku.so | tail -5; sleep 4
open; ok "asks for permission" 'ui | grep -q "Step 3 of 3"'
tap Allow; shot 03-permission; tap "Allow all the time" || tap "Allow.*"; sleep 1
ok "ready" 'ui | grep -q "Ready. Connect Smart View"'
tap Start; sleep 4; shot 04-casting
ok "casting" 'ui | grep -q "Casting is ON"'
ok "mirror display exists" '[ $(displays) -gt 0 ]'
ok "no screen capture is used, so Smart View has nothing to close for" '! adb shell dumpsys media_projection | grep -q "$P"'
ok "TV name is still the TV" 'ui | grep -q "TV connected: Overlay"'
adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 3
ok "TV stays turned in Settings" 'turned 05-settings'
adb shell am start -W -a android.intent.action.VIEW -d content://com.android.contacts/contacts >/dev/null; sleep 4; shot 05b-contacts
adb shell input keyevent HOME; sleep 2; shot 05c-home
adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 3
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 4; shot 06-landscape
adb shell settings put system user_rotation 0; sleep 3
adb shell settings put global overlay_display_devices null; sleep 3
ok "survives TV disconnect" 'adb shell dumpsys activity services $P | grep -q MirrorService'
adb shell settings put global overlay_display_devices 1920x1080/240; sleep 5
ok "TV is turned again after reconnecting" 'turned 07-reconnected'
open; tap Stop; sleep 1; shot 08-stopped
ok "stopped" 'ui | grep -q "Casting is OFF"'
ok "mirror display is gone" '[ $(displays) -eq 0 ]'
adb logcat -d > log.txt
ok "uses the window that is never hidden" '! grep -q "using the on-top window" log.txt'
ok "no crash" '! grep -A3 "FATAL EXCEPTION" log.txt | grep -q "$P"'
exit $fail
