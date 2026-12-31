import subprocess, time, re, sys, json, os
P = 'com.yesvarun.dubhashiya'; bad = []
def adb(*a, t=60):
    try: return subprocess.run(['adb', *a], capture_output=True, timeout=t).stdout.decode('utf8', 'replace')
    except subprocess.TimeoutExpired: return ''
sh = lambda c, t=60: adb('shell', c, t=t)
def shot(n): open(n + '.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout); print('SHOT', n, flush=True)
def nodes():
    for _ in range(4):
        sh('uiautomator dump /sdcard/u.xml'); x = sh('cat /sdcard/u.xml')
        if '<node' in x: break
        time.sleep(1)
    r = []
    for m in re.finditer(r'<node [^>]*>', x):
        g = dict(re.findall(r'([\w-]+)="([^"]*)"', m[0])); b = list(map(int, re.findall(r'\d+', g.get('bounds', '0 0 0 0'))))
        r.append((g.get('text', ''), g.get('content-desc', ''), b))
    return r
def tap(w, tries=6):
    for _ in range(tries):
        for t, d, b in nodes():
            if w.lower() in (t.lower(), d.lower()) or (len(w) > 5 and w.lower() in t.lower()):
                sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); return True
        time.sleep(1.5)
    print('NOT FOUND', w, [n[0] or n[1] for n in nodes() if n[0] or n[1]][:40]); bad.append('no button ' + w); return False
def log(tag): return adb('logcat', '-d', '-v', 'raw', '-s', tag + ':I')
def check(ok, what): print('PASS' if ok else 'FAIL', what, flush=True); ok or bad.append(what)
deva = lambda s: len(re.findall('[\u0900-\u097f]', s))
def open_(u): sh(f"am start -W -n {P}/.MainActivity -a android.intent.action.VIEW -d '{u}'"); time.sleep(5)
def lines(n, secs, enough=2):
    for _ in range(secs // 3):
        time.sleep(3); l = [x for x in log('DubLine').splitlines() if deva(x) > 8]
        if len(l) >= enough: break
    return log('DubLine').splitlines()

adb('logcat', '-G', '16M'); adb('install', '-r', 'debug.apk', t=240)
for p in ('RECORD_AUDIO', 'POST_NOTIFICATIONS'): sh(f'pm grant {P} android.permission.{p}')
sh('settings put global window_animation_scale 0; settings put global transition_animation_scale 0'); sh('input keyevent 82')
# First start: the languages screen comes first
sh(f'am start -W -n {P}/.MainActivity'); time.sleep(5); shot('1-first'); check(any('My videos are in' in n[0] or 'Listening packs' in n[0] for n in nodes()), 'first start opens the languages screen')
sh(f'mkdir -p /sdcard/Android/data/{P}/files'); print(adb('push', 'clips', f'/sdcard/Android/data/{P}/files/', t=120)[-200:])
print(sh(f'ls /sdcard/Android/data/{P}/files/clips | wc -l'))
sh(f'am force-stop {P}')
langs = sorted({f.split('_')[0] for f in os.listdir('clips')} - {'en'})
sh(f"am start -n {P}/.LabActivity --es langs {','.join(langs)}")
for i in range(200):
    time.sleep(5); l = log('DubLab')
    if 'DONE' in l or 'trouble' in l: break
    if i % 12 == 0: print(l.strip().splitlines()[-1:] , flush=True)
print(l); refs = json.load(open('refs.json'))
c = [x for x in l.splitlines() if x.startswith('CLIP')]; same = {('ur', 'hi')}
right = [x for x in c if (m := re.match(r'CLIP (\w+) guess=(\w+)', x)) and (m[1] == m[2] or (m[1], m[2]) in same)]
print(f'LANGUAGE RIGHT {len(right)}/{len(c)}'); check(len(c) >= 40 and len(right) >= 0.85 * len(c), 'names the language'); check(sum(deva(x) > 10 for x in c) >= 0.9 * max(1, len(c)), 'gives Hindi')
sh(f'am force-stop {P}'); sh(f'appops set {P} PROJECT_MEDIA allow')
sh(f'am start -W -n {P}/.MainActivity'); time.sleep(4); shot('2-home'); tap('Manage'); time.sleep(2); shot('3-languages'); sh('input keyevent 4'); time.sleep(1)

def run(name, url, play=True, secs=45, enough=3, start='Start subtitles'):
    adb('logcat', '-c'); open_(url)
    if play: tap('PLAYIT')
    tap(start); time.sleep(2); l = lines(name, secs, enough); shot(name); print('\n'.join(l[-12:])); print('NOTES', log('DubNote').split('\n')[-12:])
    return l
l = run('4-captions', 'http://10.0.2.2:8000/caps.html', secs=30); check(any('CAPTIONS es' in x and deva(x) > 8 for x in l), 'translates captions'); tap('Stop subtitles')
l = run('5-frame', 'http://10.0.2.2:8000/frame.html', secs=30); check(any('CAPTIONS es' in x and deva(x) > 8 for x in l), 'translates captions inside a frame'); tap('Stop subtitles')
l = run('6-korean', 'http://10.0.2.2:8000/ko.html', secs=75, enough=6); check(any('LISTENING ko' in x and deva(x) > 8 for x in l), 'hears Korean and shows Hindi')
tap('BIGGER'); time.sleep(12); shot('7-full'); sh('input keyevent 4'); time.sleep(2); tap('Stop subtitles')
l = run('8-tamil', 'http://10.0.2.2:8000/ta.html', secs=75, enough=6, start='Detect language'); check(any('LISTENING ta' in x and deva(x) > 8 for x in l), 'Detect recognises Tamil and shows Hindi')
sh('input keyevent 4'); tap('Any language', 1) if False else None
tap('Aa') or tap('Subtitle look'); time.sleep(1.5); shot('9-look'); tap('All lines'); time.sleep(1.5); shot('10-lines'); sh('input keyevent 4'); sh('input keyevent 4')
try:  # YouTube may refuse a test machine: looked at, not required
    adb('logcat', '-c'); open_('https://m.youtube.com/watch?v=kJQP7kiw5Fk'); time.sleep(12); shot('11-youtube'); tap('Start subtitles', 2); time.sleep(12); shot('12-youtube'); print('YT', log('DubNote')[-600:], log('DubLine')[-900:])
except Exception as e: print('youtube', e)
crash = adb('logcat', '-d', '-b', 'crash'); print(crash[-3000:]); check(P not in crash, 'no crash')
print('BAD', bad); json.dump(bad, open('bad.json', 'w'))
