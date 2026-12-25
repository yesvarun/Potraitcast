#!/bin/bash
# Installs Smooth Wheel over Wi-Fi. Finds the phone by itself; asks only for what it cannot find.
cd "$(dirname "$0")" || exit 1
mkdir -p SmoothWheel && cd SmoothWheel || exit 1
LOG="$PWD/wifi-log.txt"; : > "$LOG"
say(){ echo "$1" | tee -a "$LOG"; }
stop(){ say "STOPPED: $1"; echo; read -r -p "Press Enter to close."; exit 1; }
SUM=c6910c4d9579d67a032ed009e4ceb99b1514fe8b9f08b296d19006152ce2d867
ADB=./platform-tools/adb
say "Smooth Wheel Wi-Fi installer - $(date)"
if [ ! -x $ADB ]; then
  say "Downloading Google's install tool..."
  curl -fL --progress-bar -o tools.zip https://dl.google.com/android/repository/platform-tools-latest-darwin.zip && unzip -qo tools.zip || stop "could not get the install tool."
fi
if [ "$(shasum -a 256 SmoothWheel.apk 2>/dev/null | cut -d' ' -f1)" != "$SUM" ]; then
  say "Downloading Smooth Wheel..."
  curl -fL --progress-bar -o SmoothWheel.apk https://github.com/yesvarun/Potraitcast/releases/download/smooth-wheel-5/SmoothWheel.apk || stop "could not download the app."
  [ "$(shasum -a 256 SmoothWheel.apk | cut -d' ' -f1)" = "$SUM" ] || stop "the app file is damaged. Run this again."
fi
$ADB start-server >> "$LOG" 2>&1
ready(){ $ADB devices | awk 'NR>1 && $2=="device" {print $1; exit}'; }
find_addr(){ $ADB mdns services 2>/dev/null | grep "$1" | grep -oE '[0-9]+(\.[0-9]+){3}:[0-9]+' | head -1; }
D=$(ready)
if [ -z "$D" ]; then
  echo; echo "On the phone: Developer options > Wireless debugging > Pair device with pairing code. Leave that box open."; echo
  read -r -p "6-digit code shown on the phone: " CODE
  P=$(find_addr _adb-tls-pairing)
  [ -n "$P" ] || read -r -p "IP address and port shown in that same box: " P
  OUT=$($ADB pair "$P" "$CODE" 2>&1); say "$OUT"
  echo "$OUT" | grep -qi "success" || stop "pairing failed. Close the box on the phone, open it again for a new code, and run this again."
  for i in 1 2 3 4 5; do sleep 2; D=$(ready); [ -n "$D" ] && break
    M=$(find_addr _adb-tls-connect); [ -n "$M" ] && $ADB connect "$M" >> "$LOG" 2>&1; done
  if [ -z "$D" ]; then
    read -r -p "Close the box. IP address and port on the Wireless debugging page: " M
    say "$($ADB connect "$M" 2>&1)"; sleep 2; D=$(ready)
  fi
fi
[ -n "$D" ] || stop "paired, but could not connect. Check that phone and Mac are on the same Wi-Fi."
say "Phone found. Installing..."
OUT=$($ADB -s "$D" install -r SmoothWheel.apk 2>&1); say "$OUT"
echo "$OUT" | grep -q Success || stop "the phone refused the install. The reason is in the lines above."
$ADB -s "$D" shell am start -n com.yesvarun.smoothwheel/.MainActivity >> "$LOG" 2>&1
say "DONE. Smooth Wheel is installed and open on the phone."
echo; read -r -p "Press Enter to close."
