# Real speech for the tests: public FLEURS clips (CC BY 4.0). Makes raw clips for the lab and three small web videos.
import urllib.request, tarfile, csv, io, os, subprocess, json
L = dict(ko='ko_kr', ja='ja_jp', zh='cmn_hans_cn', es='es_419', fr='fr_fr', de='de_de', ru='ru_ru', tr='tr_tr', ar='ar_eg', fa='fa_ir', ur='ur_pk', ta='ta_in', te='te_in', kn='kn_in', bn='bn_in', en='en_us')
B = 'https://huggingface.co/datasets/google/fleurs/resolve/main/data/'
os.makedirs('site/clips', exist_ok=True); os.makedirs('site', exist_ok=True); os.makedirs('wav', exist_ok=True); refs = {}
ff = lambda *a: subprocess.run(['ffmpeg', '-v', 'error', '-y', *a], check=True)
for k, v in L.items():
    t = urllib.request.urlopen(B + v + '/dev.tsv').read().decode()
    rows = [r for r in csv.reader(io.StringIO(t), delimiter='\t', quoting=csv.QUOTE_NONE) if len(r) > 3]; ref = {r[1]: (r[2], r[0]) for r in rows}; n = 0
    with tarfile.open(fileobj=urllib.request.urlopen(B + v + '/audio/dev.tar.gz'), mode='r|gz') as z:
        for m in z:
            b = os.path.basename(m.name)
            if m.isfile() and b in ref:
                open(f'wav/{k}_{n}.wav', 'wb').write(z.extractfile(m).read()); refs[f'{k}_{n}'] = ref[b]
                if n < 1: ff('-i', f'wav/{k}_{n}.wav', '-ar', '16000', '-ac', '1', '-f', 's16le', f'site/clips/{k}_{n}.pcm')
                n += 1
                if n == 5: break
open('site/clips/list.txt', 'w').write('\n'.join(sorted(os.listdir('site/clips'))))
hi = {r[0]: r[2] for s in ('train', 'dev', 'test') for r in csv.reader(io.StringIO(urllib.request.urlopen(B + f'hi_in/{s}.tsv').read().decode()), delimiter='\t', quoting=csv.QUOTE_NONE) if len(r) > 3}
json.dump({k: hi.get(v[1], '') for k, v in refs.items()}, open('refs.json', 'w'), ensure_ascii=False)
def video(k):
    open('l.txt', 'w').write(''.join(f"file 'wav/{k}_{i}.wav'\n" for i in range(5)))
    ff('-f', 'concat', '-i', 'l.txt', '-ar', '48000', 'a.wav')
    ff('-f', 'lavfi', '-i', 'gradients=s=640x360:r=15:c0=0x203040:c1=0x806040', '-i', 'a.wav', '-shortest', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', '-preset', 'veryfast', '-c:a', 'aac', '-movflags', '+faststart', f'site/{k}.mp4')
for k in ('ko', 'es', 'ta'): video(k)
S = '<style>body{margin:0;font:18px sans-serif;background:#fff}video,iframe{width:100%;aspect-ratio:16/9;border:0;display:block}button{font-size:22px;margin:16px;padding:14px 24px}</style><meta name=viewport content="width=device-width">'
J = "<p style='padding:16px'>Text of the page goes on here under the video.</p><script>onkeydown=function(e){var v=document.querySelector('video');if(e.key=='p')v.play();if(e.key=='b')v.requestFullscreen()}</script><div onclick=\"document.querySelector('video').play()\" style='height:60vh'></div>"
for k in ('ko', 'es', 'ta'): open(f'site/{k}.html', 'w').write(f'<title>Test {k}</title>{S}<video playsinline controls src={k}.mp4></video>{J}')
vtt = 'WEBVTT\n\n00:00.000 --> 00:05.000\nBuenos días, amigos. <i>Hoy</i> vamos a cocinar pescado.\n\n00:05.500 --> 00:11.000\nPrimero, cortamos las cebollas y los tomates.\n\n00:11.500 --> 00:40.000\nDespués ponemos todo en la olla durante veinte minutos.\n'
open('site/caps.vtt', 'w').write(vtt)
open('site/caps.html', 'w').write(f'<title>Captions</title>{S}<video playsinline controls src=es.mp4><track kind=subtitles srclang=es label="Español" src=caps.vtt></video>{J}')
open('site/frame.html', 'w').write(f'<title>Framed</title>{S}<iframe allow="autoplay;fullscreen" src="http://10.0.2.2:8001/caps.html" style="height:420px;aspect-ratio:auto"></iframe>')

# A page that behaves like YouTube: the player fetches a caption file and draws it word by word
ev = [dict(tStartMs=i * 1500, dDurationMs=3000, segs=[dict(utf8=w) for w in t.split(' ')]) for i, t in enumerate(['buenos', 'dias amigos', 'hoy vamos a', 'cocinar pescado', 'primero cortamos', 'las cebollas y', 'los tomates', 'despues ponemos todo', 'en la olla', 'durante veinte', 'minutos y', 'esperamos'])]
for e in ev: e['segs'] = [dict(utf8=' ' + g['utf8']) for g in e['segs']]
os.makedirs('site/api', exist_ok=True); json.dump(dict(events=ev), open('site/api/timedtext', 'w'))
open('site/tube.html', 'w').write(f"""<title>Receta de pescado</title>{S}<video playsinline controls src=es.mp4></video><div class="ytp-caption-segment"></div>{J}
<script>setTimeout(function(){{fetch('/api/timedtext?v=abc123&lang=es&kind=asr&fmt=json3')}},1500);var E={json.dumps(ev)};setInterval(function(){{var t=document.querySelector('video').currentTime*1000,a=E.filter(function(e){{return e.tStartMs<=t&&t<e.tStartMs+3000}});document.querySelector('.ytp-caption-segment').textContent=a.map(function(e){{return e.segs.map(function(g){{return g.utf8}}).join('')}}).join('')}},100)</script>""")
