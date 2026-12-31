(cd site && exec python3 -m http.server 8000 >/dev/null 2>&1) & A=$!
(cd site && exec python3 -m http.server 8001 >/dev/null 2>&1) & B=$!
python3 test/gemini.py >/dev/null 2>&1 & G=$!
timeout 2100 python3 test/drive.py $1 > results.txt 2>&1
timeout 60 adb logcat -d -v time > log.txt
kill $A $B $G
exit 0
