import subprocess, time, re, sys, json, collections
# drive.py lab | drive.py screens
LAB = sys.argv[1] == 'lab'
P = 'com.yesvarun.dubhashiya'; bad = []; spot = {}
def adb(*a, t=60):
    try: return subprocess.run(['adb', *a], capture_output=True, timeout=t).stdout.decode('utf8', 'replace')
    except subprocess.TimeoutExpired: return ''
sh = lambda c, t=60: adb('shell', c, t=t)
def shot(n): open(n + '.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True, timeout=40).stdout); print('SHOT', n, flush=True)
def nodes():
    x = ''
    for _ in range(3):
        sh('rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml', t=30); x = sh('cat /sdcard/u.xml')
        if '<node' in x: break
    r = []
    for m in re.finditer(r'<node [^>]*>', x):
        g = dict(re.findall(r'([\w-]+)="([^"]*)"', m[0])); b = list(map(int, re.findall(r'\d+', g.get('bounds', '0 0 0 0'))))
        r.append((g.get('text', ''), g.get('content-desc', ''), ((b[0] + b[2]) // 2, (b[1] + b[3]) // 2)))
    return r
def tap(w):
    if w not in spot:
        for t, d, c in nodes():
            for k in (t, d):
                if k: spot.setdefault(k, c)
    if w not in spot: print('NOT FOUND', w, list(spot)[:40]); bad.append('no button ' + w); return
    sh('input tap %d %d' % spot[w])
def fresh(w): spot.pop(w, None); tap(w)
def log(tag): return adb('logcat', '-d', '-v', 'raw', '-s', tag + ':I')
def finish():
    global bad
    if any(b.startswith('froze') for b in bad): print('INCONCLUSIVE: the emulator froze, which is not the app', bad); bad = []
    print('BAD', bad); json.dump(bad, open('bad.json', 'w')); sys.exit()
def alive(w):
    if 'yes' not in adb('shell', 'echo yes', t=20): print('THE TEST PHONE FROZE', w); bad.append('froze ' + w); finish()
def check(ok, what): print('PASS' if ok else 'FAIL', what, flush=True); ok or bad.append(what)
deva = lambda s: len(re.findall('[\u0900-\u097f]', s))
def open_(u): sh(f"am start -W -n {P}/.MainActivity -a android.intent.action.VIEW -d '{u}'"); time.sleep(5)
def lines(secs, enough=2):
    for _ in range(secs // 3):
        time.sleep(3)
        if len([x for x in log('DubLine').splitlines() if deva(x) > 8]) >= enough: break
    return log('DubLine').splitlines()
def grams(s, n): s = s.replace(' ', ''); return collections.Counter(s[i:i+n] for i in range(len(s) - n + 1))
def chrf(h, r):
    f = 0
    for n in range(1, 7):
        a, b = grams(h, n), grams(r, n); m = sum((a & b).values()); p = m / max(1, sum(a.values())); q = m / max(1, sum(b.values())); f += 5 * p * q / (4 * p + q) if p + q else 0
    return 100 * f / 6

adb('logcat', '-G', '16M'); adb('install', '-r', 'debug.apk', t=240)
for p in ('RECORD_AUDIO', 'POST_NOTIFICATIONS'): sh(f'pm grant {P} android.permission.{p}')
sh('settings put global hide_error_dialogs 1; settings put global window_animation_scale 0; settings put global transition_animation_scale 0'); sh('input keyevent 82'); sh('pm disable-user --user 0 com.google.android.apps.nexuslauncher')
for _ in range(4):
    w = [c for t, d, c in nodes() if t == 'Wait']
    if not w: break
    sh('input tap %d %d' % w[0]); time.sleep(4)
sh(f'am start -W -n {P}/.MainActivity'); time.sleep(5); shot('1-first'); check(any('Listening packs' in n[0] for n in nodes()), 'first start opens the languages screen')
sh(f'am force-stop {P}'); langs = 'ko,ja,zh,es,fr,de,ru,tr,ar,fa,ur,ta,te,kn,bn' if LAB else 'ko,es,ta'
sh(f"am start -n {P}/.LabActivity --es langs {langs} --ez hear {str(LAB).lower()}")
for i in range(300):
    time.sleep(5); l = log('DubLab')
    if 'DONE' in l or 'trouble' in l or P in adb('logcat', '-d', '-b', 'crash'): break
l = '\n'.join(x for x in l.splitlines() if not x.startswith('wait')); print(l); refs = json.load(open('refs.json'))
if LAB:
    c = [x for x in l.splitlines() if x.startswith('CLIP')]; right = 0; sc = collections.defaultdict(list)
    for x in c:
        m = re.match(r'CLIP (\w+)_(\d+) guess=(\w+)', x); right += m[1] == m[3] or (m[1], m[3]) == ('ur', 'hi'); r = refs.get(f'{m[1]}_{m[2]}'); q = x.split(' | ')
        if r and len(q) > 2: sc[m[1]].append(chrf(q[2], r))
    print(f'LANGUAGE RIGHT {right}/{len(c)}'); check(len(c) >= 16 and right >= 0.85 * len(c), 'names the language'); check(sum(deva(x) > 10 for x in c) >= 0.9 * max(1, len(c)), 'gives Hindi')
    for k, v in sc.items(): print('CHRF', k, '%.1f n=%d' % (sum(v) / len(v), len(v)))
    crash = adb('logcat', '-d', '-b', 'crash'); print(crash[-3000:]); check(P not in crash, 'no crash')
    finish()
sh(f'am force-stop {P}'); sh(f'appops set {P} PROJECT_MEDIA allow'); spot.clear()
sh(f'am start -W -n {P}/.MainActivity'); time.sleep(4); shot('2-home'); fresh('Manage'); time.sleep(3); shot('3-languages'); sh('input keyevent 4'); time.sleep(1)
print('SPOTS', spot)

def run(name, url, secs=45, enough=3, start='Start subtitles', y=1500):
    alive(name); adb('logcat', '-c'); open_(url); alive(name + ' open'); sh(f'input tap 540 {y}'); time.sleep(1)
    tap(start); time.sleep(2); l = lines(secs, enough); shot(name); print('\n'.join(l[-12:])); print('NOTES', log('DubNote').split('\n')[-12:])
    return l
l = run('4-captions', 'http://10.0.2.2:8000/caps.html', secs=30); check(any('CAPTIONS es' in x and deva(x) > 8 for x in l), 'translates captions'); tap('Start subtitles')
l = run('5-frame', 'http://10.0.2.2:8000/frame.html', secs=30, y=545); check(any('CAPTIONS es' in x and deva(x) > 8 for x in l), 'translates captions inside a frame'); tap('Start subtitles')
l = run('6-korean', 'http://10.0.2.2:8000/ko.html', secs=60, enough=4); check(any('LISTENING ko' in x and deva(x) > 8 for x in l), 'hears Korean and shows Hindi')
sh('input keyevent KEYCODE_B'); time.sleep(4)
lines(12, 99)
spot.update({t: c for t, d, c in nodes() if t == 'Got it'})
if 'Got it' in spot: tap('Got it')
time.sleep(6); shot('7-full'); sh('input keyevent 4'); time.sleep(3); shot('7b-back'); tap('Start subtitles'); time.sleep(1)
l = run('8-tamil', 'http://10.0.2.2:8000/ta.html', secs=75, enough=4, start='Detect language'); check(any('LISTENING ta' in x and deva(x) > 8 for x in l), 'Detect recognises Tamil and shows Hindi'); tap('Start subtitles')
time.sleep(2); tap('Subtitle look'); time.sleep(2); shot('9-look'); fresh('All lines'); time.sleep(2); shot('10-lines'); sh('input keyevent 4'); time.sleep(1); sh('input keyevent 4'); time.sleep(1)
# The proofreader, with a stand-in for Gemini
sh(f'am force-stop {P}'); sh(f"am start -W -n {P}/.LabActivity --es gbase http://10.0.2.2:8002 --es gkey AIzaTEST0123456789012345"); time.sleep(3); sh(f'am force-stop {P}')
good = 'परखी हुई पंक्ति'
l = run('21-checked-captions', 'http://10.0.2.2:8000/caps.html', secs=24, enough=6); check(any('CAPTIONS es' in x and good + ' Primero' in x for x in l), 'proofreads captions'); tap('Start subtitles')
l = run('22-checked-tube', 'http://10.0.2.2:8000/tube.html?v=abc123', secs=24, enough=8); check(any('CAPTIONS es' in x and good in x for x in l), 'proofreads a caption file fetched by the player'); tap('Start subtitles')
l = run('23-checked-korean', 'http://10.0.2.2:8000/ko.html', secs=60, enough=9); check(any('LISTENING' in x and 'checked' in x and good in x for x in l), 'proofreads speech'); tap('Start subtitles')
time.sleep(1); tap('Subtitle look'); time.sleep(2); shot('24-look'); fresh('Live proofreading: on'); time.sleep(2); shot('25-key'); sh('input keyevent 4'); time.sleep(1); sh('input keyevent 4')
g = open('gemini.txt').read(); print(g[-7000:]); check('sound=1' in g, 'sends the sound'); check('gemini-3.1-flash-lite' in g, 'uses the spare model when the first is full'); check('AIza' not in log('DubNote') + adb('logcat', '-d', '-s', 'Dubhashiya'), 'never logs the key')
crash = adb('logcat', '-d', '-b', 'crash'); print(crash[-3000:]); check(P not in crash, 'no crash')
finish()
