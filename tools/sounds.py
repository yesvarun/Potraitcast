"""Makes the notification sounds from plain mathematics. Run: python3 tools/sounds.py"""
import numpy as np, subprocess, wave, os
R = 32000
def tone(f, sec, parts, decay, at=0.0, total=1.6):
    n = int(total * R); o = np.zeros(n); s = int(at * R); m = min(n - s, int(sec * R)); t = np.arange(m) / R
    x = sum(a * np.sin(2 * np.pi * f * k * t) * np.exp(-decay * (1 + 0.6 * i) * t) for i, (k, a) in enumerate(parts))
    x[:80] *= np.linspace(0, 1, 80); o[s:s + m] += x; return o
def save(name, x, vol=0.7):
    x = np.concatenate([x, np.zeros(1600)]); x[-3200:] *= np.linspace(1, 0, 3200); x = x / np.abs(x).max() * vol
    with wave.open('/tmp/s.wav', 'wb') as w: w.setnchannels(1); w.setsampwidth(2); w.setframerate(R); w.writeframes((x * 32767).astype('<i2').tobytes())
    subprocess.run(['ffmpeg', '-v', 'error', '-y', '-i', '/tmp/s.wav', '-c:a', 'libvorbis', '-q:a', '4', f'res/raw/{name}.ogg'], check=True); print(name, os.path.getsize(f'res/raw/{name}.ogg'))
P = [(1, 1), (2.01, .55), (3.02, .35), (4.05, .2), (5.1, .1)]
save('santoor', sum(tone(f, 1.2, P, 4.5, a) for f, a in ((587.3, 0), (740, .11), (880, .22), (1174.7, .36), (880, .52), (1174.7, .66))))
save('bell', sum(tone(f, 1.5, [(1, 1), (2.76, .5), (5.4, .22)], 3.2, a) for f, a in ((988, 0), (1318.5, .18))))
def drum(at, f, d, v):
    n = int(1.6 * R); o = np.zeros(n); s = int(at * R); m = min(n - s, int(.45 * R)); t = np.arange(m) / R
    ph = 2 * np.pi * np.cumsum(f * (1 + .9 * np.exp(-38 * t))) / R; o[s:s + m] = v * (np.sin(ph) * np.exp(-d * t) + .12 * np.random.default_rng(3).normal(size=m) * np.exp(-90 * t)); return o
save('dhol', sum(drum(*x) for x in ((0, 92, 11, 1), (.2, 290, 22, .6), (.3, 290, 22, .6), (.42, 92, 11, 1), (.62, 290, 22, .7), (.76, 92, 9, 1))), .85)
save('soft', sum(tone(f, 1.6, [(1, 1), (2, .12)], 3, a) for f, a in ((440, 0), (554.4, .22))), .5)
save('ask', sum(tone(f, .8, [(1, 1), (2, .3), (3, .12)], 6, a) for f, a in ((659.3, 0), (880, .16), (659.3, .5), (880, .66))))
