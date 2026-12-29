#!/bin/bash
# Drives the test build on an emulator against the stand-in for Gemini Live.
P=com.yesvarun.ishara
fail=0
touch results.txt audio.txt
ok() { if eval "$2"; then echo "PASS $1"; else echo "FAIL $1"; fail=1; fi; }
shot() { adb exec-out screencap -p > "$1.png"; }
log() { adb logcat -d -v raw -s Ishara:V IsharaTest:V AndroidRuntime:E 2>/dev/null; }
at() { adb logcat -d -v raw -s IsharaAt:I | grep "^$1 " | tail -1 | cut -d' ' -f2-; }
has() { for i in $(seq 1 ${3:-20}); do [ "$(grep -c "$1" results.txt)" -gt "$2" ] && return 0; sleep 0.5; done; return 1; }
saw() { for i in $(seq 1 ${3:-20}); do [ "$(log | grep -c "$1")" -gt "$2" ] && return 0; sleep 0.5; done; return 1; }
# type a task to Ishara and check what the script on the other side concluded
task() { local n=$(grep -c "^RESULT $1 " results.txt); adb shell am start -W -n $P/.MainActivity --es cmd "'$1${3:+ $3}'" $2 >/dev/null 2>&1; has "^RESULT $1 " $n 160; [ "$(grep "^RESULT $1 " results.txt | tail -1)" = "RESULT $1 True" ]; }

pip install -q websockets pillow gtts 2>&1 | tail -1
python3 test/mock.py > mock.txt 2>&1 &
adb reverse tcp:8080 tcp:8080; adb reverse tcp:8081 tcp:8081
adb shell settings put system screen_off_timeout 1800000
adb logcat -G 16M; adb logcat -c
adb install -g debug.apk
turn_on() { for k in 1 2 3 4 5 6; do       # a phone that is still starting up can ignore this
  adb shell settings delete secure enabled_accessibility_services >/dev/null; sleep 1
  adb shell settings put secure enabled_accessibility_services $P/$P.IsharaService; adb shell settings put secure accessibility_enabled 1
  saw "service on" 0 20 && return; done; }
turn_on
ok "service starts" 'saw "service on" 0 60'
adb shell am start -W -n $P/.MainActivity --es url http://127.0.0.1:8080 --es key test --ei wake 2 >/dev/null; sleep 3; shot 01-ready
adb shell input keyevent HOME; sleep 3; shot 02-resting

adb shell input tap $(at BUBBLE); sleep 1
ok "blue button starts it" 'saw "^ready ms=" 0'
ok "falls back when extras are refused" 'grep -q "SETUP 2 key=test search=False" results.txt'
ok "microphone is open" 'saw "listening silenced=false" 0'
has "^FRAME" 0; sleep 1; shot 03-live; a=$(cat audio.txt); sleep 3; b=$(cat audio.txt); echo "audio pieces in 3 s: $((b-a))"
ok "voice streams all the time" '[ $((b-a)) -gt 60 ]'
ok "screen video arrives" 'grep -q "^FRAME" results.txt'

ok "opens an app and taps by name" 'task next'
ok "part of a name is enough" 'task fuzzy'
ok "sends without asking" 'task send && log | grep -q "^SENT ਮੈਂ ਲੇਟ ਹਾਂ"'
ok "payment is held" 'task pay'; sleep 1.5; shot 04-pay
ok "nothing paid yet" '! log | grep -q "^PAID"'
adb shell input tap $(at NO); ok "No is reported" 'has "TEXT .Phone. The owner tapped No" 0'; sleep 1
ok "still not paid" '! log | grep -q "^PAID"'
task pay; sleep 1.5; adb shell input tap $(at YES); ok "paid after Yes" 'saw "^PAID" 0'; ok "Yes is reported" 'has "TEXT .Phone. The owner tapped Yes. Tapped" 0'
ok "PIN is never read or typed" 'task pin && ! grep -q 4821 screens.txt'; cp frame.jpg frame-pin.jpg
X=$(log | grep NEXTXY | tail -1 | cut -d' ' -f2-); ok "taps a place on the video" 'task xy "" "$X"'
ok "misspelt app and scrolling" 'task scroll'
ok "alarm" 'task alarm'
ok "choices" 'task options "--ez stay true"'; sleep 1.5; shot 05-options; adb shell input tap $(at OPTION2); ok "tapped choice is reported" 'has "TEXT .Phone. The owner tapped the choice: ਸਾਈਂ" 0'
ok "own settings are off limits" 'task own'

# a tap by Ishara on its own blue button must not stop the conversation
set -- $(at BUBBLE); S=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); task blind "" "$(($1*1000/${S%x*})) $(($2*1000/${S#*x}))"; sleep 1
ok "cannot press its own button" '! log | grep -q "talk over"'

clock=$(adb shell pm list packages | grep -oE 'com\.(google\.)?android\.deskclock' | head -1)
adb shell am start -W -n $P/.MainActivity --es private $clock >/dev/null; sleep 1
ok "private app is not opened" 'task openprivate'
adb shell am start -W -a android.intent.action.SHOW_ALARMS >/dev/null; sleep 3; f=$(grep -c "^FRAME" results.txt)
ok "private app shows as black" 'grep "^FRAME" results.txt | tail -1 | grep -qE "light=[0-9]$"'; sleep 3
ok "and only once" '[ "$(grep -c "^FRAME" results.txt)" = "$f" ]'
n=$(grep -c "^RESULT private " results.txt); adb shell am start -W -n $P/.MainActivity --es cmd private >/dev/null; sleep 0.2; adb shell am start -W -a android.intent.action.SHOW_ALARMS >/dev/null; has "^RESULT private " $n 40
ok "private app cannot be read or touched" 'grep "^RESULT private" results.txt | tail -1 | grep -q True'
adb shell input keyevent HOME; sleep 1

ok "owner can cut in" 'task barge'
ok "controls a video: jump, seek, pause, play, full screen" 'task player'; shot 13-sideways
adb shell dumpsys audio | grep -A6 "Audio Focus stack" | grep -oE "pack: [a-z.]+.*gain: [A-Z_]+" | tail -1
ok "takes the low volume back from the video" 'log | grep -q "sound turned low again"'
ok "the video went on, only quieter" 'log | grep "^FOCUS" | tail -1 | grep -q "FOCUS -3"'
ok "leaves full screen" 'task exitfull'
adb shell am force-stop com.nothing 2>/dev/null; adb shell input keyevent HOME; sleep 2

n=$(log | grep -c "again=true"); task goaway; ok "moves to a new line in time" 'saw "again=true" $n 30 && grep "^SETUP" results.txt | tail -1 | grep -q "handle=h"'
n=$(log | grep -c "again=true"); task drop; ok "recovers from a lost line" 'saw "again=true" $n 30'
ok "works after that" 'task next'
adb shell am start -W -n $P/.MainActivity --ez ask_more true >/dev/null; ok "optional: ask before sending" 'task asksend'; adb shell am start -W -n $P/.MainActivity --ez ask_more false >/dev/null
adb shell input keyevent HOME; sleep 2

ok "voice comes out" 'saw "^voice on phone speaker" 0'
task longtalk; sleep 1; adb shell am start -W -n $P/.MainActivity --ez break_voice true >/dev/null; ok "voice comes back when the output disappears" 'saw "^voice restarted" 0'; sleep 1
ok "own voice is not taken for a video" '! log | grep -q "^voice over sound"'
ok "reads the newspaper" 'task news'
ok "remembers, forgets, keeps no secrets" 'task remember'
task newsagain; ok "new instruction holds back old steps" 'task steer && [ "$(log | grep -c "^held back")" -ge 2 ]'
adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 2; shot 09-running; adb shell input keyevent HOME; sleep 1
c=$(at CAPTION); echo "caption at $c of $(adb shell wm size | tail -1)"
ok "words are on the bottom edge" '[ "$(echo $c | cut -d" " -f2)" -gt 2310 ]'
log | grep "^picture sent" | sort -t= -k2 -n | head -3
ok "never above one frame a second" 'log | grep -q "^picture sent" && ! log | grep -qE "^picture sent after ms=[0-9]{1,3}$"'
adb shell input tap $(at BUBBLE); ok "blue button stops it" 'saw "talk over" 0'; sleep 1; a=$(cat audio.txt); f=$(grep -c "^FRAME" results.txt); sleep 3; shot 06-stopped
ok "nothing is sent after that" '[ "$a" = "$(cat audio.txt)" ] && [ "$f" = "$(grep -c "^FRAME" results.txt)" ]'
n=$(log | grep -c "^ready ms="); adb shell input tap $(at BUBBLE); ok "starts again" 'saw "^ready ms=" $n'; sleep 2; ok "knows the owner next time" 'grep -q "Favourite singer is Satinder Sartaaj" system.txt && grep -q "Often asks for news from The Tribune (punjab)" system.txt && ! grep -q 4821 system.txt'
ok "fetches the usual newspaper early" 'saw "^news ready tribune" 0'
adb shell am start -W -n $P/.MainActivity --ei lang 2 >/dev/null; sleep 1; shot 13-main; adb shell input swipe 540 1900 540 500 400; sleep 1; shot 14-main2; adb shell input swipe 540 1900 540 500 400; sleep 1; shot 15-main3; adb shell input keyevent HOME; sleep 1
adb shell input tap $(at BUBBLE); sleep 1; n=$(log | grep -c "^ready ms="); adb shell input tap $(at BUBBLE); saw "^ready ms=" $n; sleep 1; ok "answers in the chosen language" 'grep -q "ANSWER ONLY IN HINDI" system.txt'
ok "language can be changed by voice" 'task english'
ok "a free key is never asked for search" '! grep "^SETUP" results.txt | grep -q "search=True"'
adb shell input tap $(at BUBBLE); sleep 1

# Google's refusals
start() { n=$(log | grep -c "^ready ms="); adb shell input tap $(at BUBBLE); }
adb shell am start -W -n $P/.MainActivity --ez paid true >/dev/null; sleep 1; adb shell input keyevent HOME; sleep 1
start; ok "free key wrongly marked as paid still connects" 'saw "^ready ms=" $n && grep "^SETUP" results.txt | tail -2 | head -1 | grep -q "search=True" && grep "^SETUP" results.txt | tail -1 | grep -q "search=False"'
# Thinking: on a free key it makes Gemini apologise in circles instead of acting
last() { grep "^SETUP" results.txt | tail -1; }
adb shell input tap $(at BUBBLE); sleep 1; adb shell am start -W -n $P/.MainActivity --ez deep true >/dev/null; sleep 1; adb shell input keyevent HOME; start; saw "^ready ms=" $n; sleep 1
ok "a paid key may think" 'last | grep -q "thinking=True"'
n=$(log | grep -c "again=true"); task stuck; ok "going in circles: carries on without thinking" 'saw "again=true" $n 30 && last | grep -q "thinking=False"'
ok "and repeats the request" 'has "TEXT .Phone. The line was renewed.*ਬਲਿੰਕਿਟ ਤੇ ਆਟਾ ਲੱਭ" 0'
ok "then acts again" 'task alarm'
adb shell input keyevent HOME; adb shell input tap $(at BUBBLE); sleep 2; adb shell am start -W -n $P/.MainActivity --ez paid false >/dev/null; sleep 1; adb shell input keyevent HOME; start; saw "^ready ms=" $n; sleep 1
ok "a free key never thinks, even if it was switched on" 'last | grep -q "thinking=False" && task next'
adb shell "run-as $P cat shared_prefs/ishara_journal.xml" | tail -30; ok "last steps tell what happened" 'adb shell "run-as $P cat shared_prefs/ishara_journal.xml" | grep -q "गड़बड़"'
adb shell am start -W -n $P/.MainActivity --ez deep false >/dev/null; sleep 1
task alarm; adb shell input keyevent HOME; n=$(log | grep -c "again=true"); task quota; sleep 4; shot 10-wait; ok "full minute: waits, does not stop" '! saw "again=true" $n 20 && ! log | tail -3 | grep -q "talk over"'
ok "and carries on by itself" 'saw "again=true" $n 90 && grep "^SETUP" results.txt | tail -1 | grep -q "handle=h"'
ok "works after the wait" 'task next'
adb shell input keyevent HOME; sleep 1; adb shell input tap $(at BUBBLE); sleep 2
touch full4; start; ok "tries another live model" 'saw "^model=gemini-live-1" 0'; adb shell input tap $(at BUBBLE); sleep 2; rm full4
touch prepay; start; ok "says when a project has no credit" 'saw "talk over: This key" 0'; shot 11-problem
adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 2; shot 12-reason; rm prepay

# Typing where apps make it hard, learning, and Ishara's own switches
adb shell input keyevent HOME; sleep 1; n=$(log | grep -c "^ready ms="); adb shell input tap $(at BUBBLE); saw "^ready ms=" $n 40; sleep 1
task pausevideo; adb shell am start -W -n $P/.MainActivity --ez fakeecho true >/dev/null; adb shell input keyevent HOME; sleep 1
ok "on a speaker none of its own voice goes out, then it listens again" 'task selfecho'; grep "^ECHO" results.txt | tail -1; log | grep "^microphone" | tail -4
adb shell am start -W -n $P/.MainActivity --ez fakeecho false >/dev/null; adb shell input keyevent HOME; sleep 1
task longtalk; sleep 1; p=$(at BUBBLE); m=$(log | grep -c "^microphone open again"); adb shell input swipe $p $p 900; ok "holding the button hushes it, and it keeps listening" 'saw "^hushed by the owner" 0 5 && saw "^microphone open again" $m 10 && ! log | tail -4 | grep -q "talk over"'; sleep 1
ok "does not answer its own echo, but does answer the owner" 'task echo'; adb shell input keyevent HOME; sleep 1
ok "types in a search box that is only a picture" 'task shop'; shot 20-shop
ok "types in a box that does not say it is one" 'task shopblind'
ok "never types in a secret box" 'task shopsecret'
ok "learns about an app, but no secrets" 'task learn'
task quiet; ok "stops listening when told" 'saw "talk over" 1 30'; sleep 3
adb shell input keyevent HOME; n=$(log | grep -c "^ready ms="); adb shell input tap $(at BUBBLE); saw "^ready ms=" $n 40; sleep 1
ok "uses it the next time, once" 'task learned'
adb shell input keyevent HOME; sleep 1
ok "does a whole job: opens the shop, searches, reports" 'task job'; shot 25-job
ok "with a sharp picture, a plan first, and what it was taught" 'grep "^PLAN" results.txt | grep -q "gemini-3.8-flash plan" && grep "^PLAN" results.txt | grep -q "taught=True"'; grep "^PLAN" results.txt | head -8
ok "every step had its picture" '! grep "^PLAN" results.txt | grep -q "picture=None"'
ok "a job never pays by itself" 'task jobpay'; sleep 1; adb shell input tap $(at NO); sleep 1
ok "a job stops when the owner speaks" 'task jobstop'
ok "without room for planning it goes on by itself" 'task jobfull'
adb shell cmd notification allow_listener $P/$P.MediaAccess; sleep 2
ok "controls the player directly and knows the title" 'task direct'; log | grep "^SEEKTO" | tail -2
ok "Osho Radio opens and plays, in any script, also when asked as music" 'task osho'; grep '^OSHO' results.txt; grep -A9 '^--- open_app' screens.txt | tail -20 | cut -c1-160; adb shell dumpsys package com.android.chrome >/dev/null; ok "Osho Music opens on the web when it is not installed" 'task oshoweb'; sleep 2; adb shell dumpsys activity activities | grep -m1 -i 'resumedactivity'; adb shell input keyevent HOME; sleep 1
ok "never takes another player for the song" 'task music'; log | grep "did play_music" | tail -1; adb shell input keyevent HOME; sleep 1
adb shell cmd notification disallow_listener $P/$P.MediaAccess; sleep 1
ok "watches instead of acting" 'task watch'; shot 21-watching
adb shell am start -W -n $P/.TestActivity >/dev/null; sleep 2
spot() { log | grep "^$1 " | tail -1 | cut -d" " -f2-; }
adb shell input tap $(spot NEXTAT); sleep 1; adb shell input tap $(spot MSGAT); sleep 1; adb shell input text secretword; sleep 1; adb shell input keyevent BACK; sleep 1
ok "saves what it was shown, without the typed words" 'task watched'
ok "offers another way after two failures" 'task fails'
ok "all of Ishara can be set by voice" 'task controls'; sleep 1.5; shot 22-allow; adb shell input tap $(at YES); sleep 1
ok "being less careful needs a tap" 'task askless'; sleep 1.5; adb shell input tap $(at YES); sleep 1
n=$(log | grep -c "talk over"); task off; ok "switches fully off when told" 'saw "talk over" $n 24'; adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 2; shot 23-off

# "Hello Ishara", recognised on the phone
python3 - <<'PY'
from gtts import gTTS
import subprocess
S = {'yes1': ('hi', 'हेलो इशारा'), 'yes2': ('pa', 'ਸੁਣ ਇਸ਼ਾਰਾ'), 'yes3': ('en', 'Hey Ishara'), 'yes4': ('hi', 'सुनो इशारा'), 'no1': ('hi', 'उसने आँखों से इशारा किया और चला गया'), 'no2': ('hi', 'हेलो सारा कहाँ हो'),
     'no3': ('hi', 'तुम्हारा इशारा समझ गया मैं सुनो अब घर चलो'), 'no4': ('pa', 'ਅੱਜ ਪੰਜਾਬ ਦੇ ਕਿਸਾਨਾਂ ਨੇ ਧਰਨਾ ਦਿੱਤਾ ਅਤੇ ਸਰਕਾਰ ਨਾਲ ਗੱਲ ਕੀਤੀ'), 'no5': ('en', 'Hello everyone, welcome back to the channel')}
for k, (l, t) in S.items():
    gTTS(t, lang=l, tld='co.in').save(k + '.mp3')
    subprocess.run(['ffmpeg', '-v', 'error', '-y', '-i', k + '.mp3', '-af', 'adelay=900,apad=pad_dur=2', '-ar', '16000', '-ac', '1', '-f', 's16le', k + '.raw'], check=True)
PY
L=; for f in yes1 yes2 yes3 yes4 no1 no2 no3 no4 no5; do adb push $f.raw /data/local/tmp/ >/dev/null; adb shell "chmod 644 /data/local/tmp/$f.raw; run-as $P mkdir -p files; cat /data/local/tmp/$f.raw | run-as $P sh -c 'cat > files/$f.raw'"; L=$L,$f.raw; done
adb shell am start -W -n $P/.MainActivity --es hear ${L#,} >/dev/null; saw "^HEARD no5" 0 240; log | grep -A3 "^HEARD"
ok "hears its name in Hindi, Punjabi and English" '[ "$(log | grep -c "^HEARD yes.*true")" = 4 ]'
ok "and nothing else" '[ "$(log | grep -c "^HEARD no.*false")" = 5 ]'
adb shell am start -W -n $P/.MainActivity --ei wake 0 >/dev/null; adb shell input keyevent HOME; sleep 1; n=$(log | grep -c "^ready ms="); adb shell input tap $(at BUBBLE); saw "^ready ms=" $n 40; adb shell input tap $(at BUBBLE); sleep 4; shot 24-askwake
ok "asks before it keeps the microphone open" '! log | grep -q "wake listening"'; adb shell input tap $(at YES)
ok "then waits for its name" 'saw "^wake listening" 0 60'; adb shell am start -W -n $P/.MainActivity --ei wake 2 >/dev/null; adb shell input keyevent HOME; sleep 2

# A TV is connected: the real Smooth Wheel and Portrait Cast, and a second screen
W=com.yesvarun.smoothwheel
adb install -g smooth-wheel-7.apk; adb install -g v3.apk; adb shell appops set portrait.cast SYSTEM_ALERT_WINDOW allow
# right after an install Android may ignore the switch, so wait until Smooth Wheel really runs
for i in 1 2 3 4 5 6; do adb shell settings put secure enabled_accessibility_services $P/$P.IsharaService:$W/$W.WheelService; sleep 5
  adb shell dumpsys accessibility | tr -d '\n' | grep -oE "Bound services:.{0,1500}" | grep -qi "smooth" && break
  echo "Smooth Wheel is not running yet, try $i"; adb shell settings put secure enabled_accessibility_services $P/$P.IsharaService; sleep 3; done
adb shell input keyevent HOME; sleep 2
tv() { adb shell settings put global overlay_display_devices "$1"; }
asked() { saw "^tv offer: $1" 0 40; }
tv 320x200/120
ok "TV: asks about Smooth Wheel first" 'asked "Smooth Wheel is already on" && ! log | grep -q "tv offer: Start Portrait"'; sleep 1; shot 16-tv1; adb shell input tap $(at NO)
ok "TV: turns Smooth Wheel off" 'saw "^tv did: Smooth Wheel is off" 0 30'
ok "TV: then asks about Portrait Cast" 'asked "Start Portrait Cast"'; sleep 1; shot 17-tv2; adb shell input tap $(at YES)
ok "TV: presses Start in Portrait Cast" 'saw "^tv did: Choose" 0 30'; sleep 3; shot 18-tv3
ok "TV: Android asks about sharing the screen" 'adb shell dumpsys activity activities | grep -q MediaProjectionPermission'
adb shell input keyevent BACK; sleep 1; adb shell input keyevent HOME
tv none; sleep 3; tv 320x200/120; sleep 6
ok "TV: a short drop does not ask again" '[ "$(log | grep -c "^tv offer")" = 2 ]'
tv none; sleep 18; tv 320x200/120
ok "TV: asks to start it next time" 'asked "Start Smooth Wheel"'; sleep 1; adb shell input tap $(at YES)
ok "TV: turns Smooth Wheel on" 'saw "^tv did: Smooth Wheel is on" 0 30'
saw "^tv offer: Start Portrait Cast" 1 40; sleep 1; adb shell input tap $(at NO); sleep 2
ok "TV: Not now is respected" '[ "$(log | grep -c "^tv did: Choose")" = 1 ]'
adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 1; adb shell input swipe 540 1900 540 300 400; sleep 1; shot 19-tvcard; tv none; adb shell input keyevent HOME

# Aladin and his team
adb shell input keyevent HOME; sleep 1; n=$(log | grep -c "^ready ms="); adb shell input tap $(at BUBBLE); saw "^ready ms=" $n 40; sleep 1
ok "Aladin takes an order by voice and names his helpers" 'task team'
adb shell am start -W -n $P/.TeamActivity --ez list true >/dev/null; sleep 2; shot 30-team
ok "the order is finished and reported" 'saw "^team Aladin to You: ਦੁਕਾਨ A ਤੋਂ ਲਓ" 0 260'; log | grep "^team " | tail -16
ok "one helper used the phone's screen" 'log | grep "^team .* to Aladin" | grep -q "results for atta 5 kg"'
ok "a page was found by search and read as text" 'grep -q "^SEARCH gemini-2.5-flash-lite" results.txt && log | grep "^team .* to Aladin" | grep -q "Shop A: ₹210 for 5 kg"'
ok "helpers tell each other things and wait for each other" 'log | grep "^team .* to Aladin" | grep -q "Note seen: True. Result seen: True"'
ok "a later piece gets the earlier results" 'log | grep "^team .* to Aladin" | grep -q "Known: True"'
ok "Aladin sends weak work back once" 'log | grep "^team .* to Aladin" | grep -q "exact ₹225" && [ "$(grep -c "^TEAM check" results.txt)" = 2 ]'
ok "the phone shows a message with a picture" 'adb shell dumpsys notification --noredact > note.txt; grep -q "ਦੁਕਾਨ A ਤੋਂ ਲਓ" note.txt && grep -q "BigPictureStyle" note.txt'
ok "with the sound for shopping" 'grep -A60 "ਦੁਕਾਨ A ਤੋਂ ਲਓ" note.txt | grep -q "done_2" || grep -B60 "ਦੁਕਾਨ A ਤੋਂ ਲਓ" note.txt | grep -q "done_2"'
ok "Aladin studied the apps and plans with that" 'grep -q "^STUDY" results.txt && grep -q "^TEAM plan apps=True deep=True" results.txt'; grep "^STUDY\|^TEAM plan\|^TEAM check" results.txt | cut -c1-300
ok "only a search address that really opens the app is kept" 'adb shell "run-as $P cat files/apps.json" > apps.json; ! grep -q "wrong.example" apps.json'
ok "a second wave goes deeper" 'grep -q "Price per kilo" results.txt'
ok "a hidden browser runs a lively shop: types, presses, keeps a picture" 'log | grep "^team .* to Aladin" | grep -q "per kilo ₹45. Searched: True"'
ok "it never presses Pay and never fills in a password" 'log | grep "^team .* to Aladin" | grep -q "Pay refused: True. Password refused: True"'
ok "the app that worked is remembered" 'adb shell "run-as $P cat files/apps.json" | tr "{" "\n" | grep "Ishara Test Shop" | grep -q "worked.:1"'
ok "the live talk hears it too" 'has "TEXT .Phone. Aladin.s team has finished" 0'
ok "they really worked at the same time" 'task teamstatus'; grep "^MOST" results.txt | tail -1
sleep 1; adb shell am start -W -n $P/.TeamActivity --ez list true >/dev/null; sleep 2; shot 31-done; adb shell input tap 400 900; sleep 3; shot 32-report; for k in 1 2 3; do adb shell input swipe 540 1900 540 500 700; sleep 1.5; shot 33-report$k; done; ok "the report opens" 'adb shell dumpsys activity activities | grep -q "ResumedActivity.*ReportActivity"'; adb shell input keyevent BACK; sleep 1
adb shell cmd statusbar expand-notifications; sleep 2; shot 34-note; adb shell cmd statusbar collapse; sleep 1
adb shell am start -W -n $P/.TeamActivity --es order "SLOWTEAM_one" >/dev/null; sleep 1; adb shell am start -W -n $P/.TeamActivity --es order "SLOWTEAM_two" >/dev/null; sleep 5; shot 35-slow
adb shell am start -W -n $P/.TeamActivity --es order "MANYTEAM" >/dev/null; saw "MANY prices=" 0 200; log | grep -E "MANY prices|read many|browser engine" | cut -c1-200
ok "thirty pages opened at the same time, all prices found" 'log | grep -q "MANY prices=30 at_once=[23][0-9]"'
ok "only the useful passages are kept" 'log | grep -q "MANY .*junk=False both_searches=True"'
ok "a page that brings the browser down does not bring Ishara down" 'log | grep -q "MANY .*survived=True" && log | grep -q "browser engine stopped"'
# the owner signs in once with what his phone has saved, and the helpers may only look
adb shell settings put secure autofill_service $P/$P.FillService; sleep 1; D=$(adb shell wm density | grep -oE '[0-9]+' | tail -1)
adb shell am start -W -n $P/.TeamActivity --ez sites true >/dev/null; sleep 2; shot 40-sites
adb shell am start -W -n $P/.TeamActivity --es signin http://127.0.0.1:8081/member --ez look true >/dev/null; sleep 5; set -- $(at WEB); y() { echo $(($2 + $1 * D / 160)); }
adb shell input tap 400 $(y 55 $2); sleep 4; shot 41-autofill; adb shell input tap 150 $(y 135 $2); sleep 2; shot 42-filled; adb shell input tap 400 $(y 275 $2); sleep 4; shot 43-signedin
log | grep "FILL asked" | tail -2; grep "^LOGIN\|^MEMBER" results.txt | tail -4
ok "the phone's autofill is offered on the sign-in page" 'log | grep -q "FILL asked domain=127.0.0.1 user=True pass=True\|FILL asked domain=127.0.0.1 user=true pass=true"'
ok "saved details fill in and sign in" 'grep -q "^LOGIN ok=True" results.txt'
set -- $(at SIGNED); adb shell input tap $1 $2; ok "the site is remembered as signed in" 'saw "^signed in at 127.0.0.1" 0'
ok "Ishara keeps no password" '! adb shell "run-as $P grep -rl saved-77 shared_prefs files 2>/dev/null" | grep -q . && ! log | grep -q saved-77'
adb shell am start -W -n $P/.TeamActivity --es signin http://127.0.0.1:8081/member >/dev/null; sleep 3; adb shell dumpsys window windows | grep -A25 "SignInActivity" > win.txt
ok "the sign-in page is hidden from pictures and video" 'grep -q "SECURE" win.txt'; adb shell input keyevent BACK; sleep 1
adb shell am start -W -n $P/.TeamActivity --es order "SIGNTEAM" >/dev/null; saw "SIGNED price=" 0 200; log | grep "SIGNED price" | cut -c1-260
ok "helpers see the member price, and only look" 'log | grep -q "SIGNED price=True cart_refused=True comment_refused=True details=True orders_refused=True secret=False told=True" && ! grep -q "^ADDED" results.txt'
adb shell am start -W -n $P/.TeamActivity --ez sites true --ez signout true >/dev/null; ok "signing out clears everything" 'saw "signed out, cookies left=false" 0'; sleep 1; shot 44-out
# questions first, a real wait for the seats, the app and websites together, and questions again at the end
adb shell am start -W -n $P/.TeamActivity --es order "FORMTEAM_trip" >/dev/null; saw "team Aladin to You: ਪਹਿਲਾਂ" 0 80; adb shell dumpsys notification --noredact > note2.txt
ok "Aladin asks before a big order" 'saw "team Aladin to You: ਪਹਿਲਾਂ" 0 2 && grep -q "Aladin has 4 questions" note2.txt'
adb shell am start -W -n $P/.TeamActivity --ez form true >/dev/null; sleep 4; shot 45-form; set -- $(at PICK); adb shell input tap $1 $2; sleep 1; adb shell input swipe 540 1800 540 700 500; sleep 1; shot 46-form2; set -- $(at GO); adb shell input tap $1 $2; sleep 3; shot 47-working
saw "team Aladin to You: ਰੇਲ ਵਿੱਚ" 0 700; log | grep "FORMDONE" | cut -c1-200 | tail -2; grep "^TEAM must" results.txt
ok "the answers reach the team, and slow pages are waited for" 'log | grep -q "FORMDONE.*SEATS=True answered=True"'
ok "when the app cannot do it, the helper goes on with websites" 'log | grep -q "FORMDONE.*WEBINSTEAD=True"'
ok "Aladin checks the list of facts" 'grep -q "^TEAM must True" results.txt'
adb shell am start -W -n $P/.TeamActivity --ez form true --ez next true >/dev/null; sleep 4; shot 48-next; set -- $(at PICK); adb shell input tap $1 $2; sleep 1; shot 49-next2; set -- $(at GO); adb shell input tap $1 $2
saw "LASTSTEP known" 0 200; log | grep "LASTSTEP" | tail -1 | cut -c1-200; sleep 1; adb shell am start -W -n $P/.TeamActivity --ez list true >/dev/null; sleep 2; shot 50-list; adb shell input tap 400 900; sleep 3; shot 51-last
ok "the chosen things are brought to the last step, with all that is known" 'log | grep -q "LASTSTEP known=True picked=True source=True"'
# a whole book: planned, researched, written by Gemini and Qwen, checked by somebody else, and finished later when a chapter failed
adb shell am start -W -n $P/.TeamActivity --es qwen gsk_test --es glm or_test --ez fresh true --es order "BOOKTEAM_200-page_guide" >/dev/null; saw "^book 3 chapters" 0 400; log | grep "^book \|is ready:" | cut -c1-200; grep "^BOOK\|^QWEN\|^GLM\|^MODEL" results.txt | sort | uniq -c
ok "a book is planned, researched and written, chapter by chapter" 'log | grep -q "^book 3 chapters.* of 4" && grep -q "^BOOK writes notes=True many=True" results.txt'
ok "GLM 5.3 is asked with its own key, and others go on when its limit is full" 'grep -q "^GLM z-ai/glm-5.3:free key=True reasoning={.effort.: .low.}" results.txt && [ "$(grep -c "^GLM" results.txt)" -le 3 ]'
ok "Hydrogen asks and plans with real thinking, light models write" 'grep -q "^MODEL asks gemini-4-hydrogen medium" results.txt && grep -qE "^MODEL plan gemini-4-hydrogen high" results.txt && grep -q "^MODEL writes gemini-3.*lite low" results.txt'
ok "when Hydrogen is busy, the next model takes over" 'grep -q "^MODEL closes gemini-3.8-flash high" results.txt'
ok "Qwen writes a part with its own key" 'grep -q "^QWEN qwen/qwen3.8-27b key=True effort=none" results.txt'
saw "team Aladin to You: ਤਿੰਨ ਦਿਨ" 0 240; sleep 2; adb shell am start -W -n $P/.TeamActivity --ez list true >/dev/null; sleep 2; shot 60-booklist; curl -s http://127.0.0.1:8081/unfail; adb shell am start -W -n $P/.TeamActivity --ez goon true >/dev/null
ok "missing chapters are written later, the others stay" 'saw "^book 4 chapters.* of 4" 0 400 && [ "$(log | grep -c "is ready:")" = 4 ]'
adb shell "run-as $P sh -c 'cat files/team/*/chapter*.md'" > book.txt; ok "another helper corrected the facts" '! grep -q "₹999" book.txt && grep -q "₹210 ਹੈ" book.txt && ! grep -q "hidden" book.txt'
sleep 1; adb shell am start -W -n $P/.TeamActivity --ez list true >/dev/null; sleep 2; shot 61-bookdone; adb shell input tap 400 1000; sleep 4; shot 62-book1; for k in 2 3 4 5; do adb shell input swipe 540 1900 540 500 500; sleep 1.5; shot 62-book$k; done
for i in $(seq 1 45); do [ "$(grep "Slow job round" results.txt | awk "{print \$2}" | sort -u | wc -l)" -ge 2 ] && break; sleep 2; done      # the free limit a minute may be used up by now
ok "two orders at once" '[ "$(grep "Slow job round" results.txt | awk "{print \$2}" | sort -u | wc -l)" = 2 ]'
adb shell "run-as $P kill -9 $(adb shell pidof $P | tr -d '\r')"; sleep 8; adb shell am start -W -n $P/.TeamActivity --ez list true >/dev/null; sleep 3; shot 36-after
ok "orders survive a restart, and nothing goes on by itself" 'adb shell "run-as $P cat files/team.json" | grep -q "Atta 5 kg prices" && log | grep -q "service on"'
adb shell am start -W -n $P/.TeamActivity --es order "SLOWTEAM_three" >/dev/null; sleep 4; adb shell input keyevent HOME; sleep 2

adb logcat -d | grep -A30 "FATAL EXCEPTION" | cut -c1-220 | head -70
ok "no crash" '! log | grep -q "FATAL EXCEPTION"'
log | grep -E "^(ready|did|result)" | cut -c1-150

adb shell pm clear $P >/dev/null; adb install -r -g release.apk; adb logcat -c
turn_on
adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 5; shot 07-release
ok "release build starts" 'log | grep -q "service on" && ! log | grep -q "FATAL EXCEPTION"'
ok "test page is not in the release" 'unzip -p debug.apk AndroidManifest.xml | tr -d "\0" | grep -q TestActivity && ! unzip -p release.apk AndroidManifest.xml | tr -d "\0" | grep -q "TestActivity\|FillService"'
adb logcat -d > log.txt
echo "FAILURES=$fail"; exit $fail
