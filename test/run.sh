set -x
(cd site && python3 -m http.server 8000 >/dev/null 2>&1 &) ; (cd site && python3 -m http.server 8001 >/dev/null 2>&1 &)
python3 test/drive.py > results.txt 2>&1
adb logcat -d -v time > log.txt
exit 0
