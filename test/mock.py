"""A stand-in for Gemini Live. It speaks the same protocol over a WebSocket; each typed task has a fixed script."""
import asyncio, base64, io, json, math, os, re, struct, time
import websockets
from PIL import Image, ImageStat

MSG = "ਮੈਂ ਲੇਟ ਹਾਂ"
S = {'conn': 0, 'frames': [], 'audio': 0, 'handle': None}
def log(s): open('results.txt', 'a').write(s + '\n')
def tone(sec): return b''.join(struct.pack('<h', int(6000 * math.sin(i * 0.12))) for i in range(int(24000 * sec)))

class Talk:
    def __init__(self, ws): self.ws, self.wait, self.n, self.sched = ws, {}, 0, {}
    async def send(self, o): await self.ws.send(json.dumps(o).encode())          # Google sends binary frames
    async def call(self, name, /, **args):
        self.n += 1; i = 'c%d-%d' % (S['conn'], self.n)
        f = asyncio.get_event_loop().create_future(); self.wait[i] = f
        t = time.time(); await self.send({'toolCall': {'functionCalls': [{'id': i, 'name': name, 'args': args}]}})
        r = await asyncio.wait_for(f, 90 if name in ('do_task', 'play_music', 'open_app') else 20)
        assert self.sched.pop(i, None) == 'WHEN_IDLE'
        log('CALL %s %s -> %d ms: %s' % (name, json.dumps(args, ensure_ascii=False), (time.time() - t) * 1000, r['result'].replace('\n', ' ')))
        open('screens.txt', 'a').write('--- %s\n%s\n' % (name, r.get('screen', '')))
        return r['result'], r.get('screen', '')
    async def say(self, text, sec=0.3):
        await self.send({'serverContent': {'outputTranscription': {'text': text}}})
        await self.send({'serverContent': {'modelTurn': {'parts': [{'inlineData': {'mimeType': 'audio/pcm;rate=24000', 'data': base64.b64encode(tone(sec)).decode()}}]}}})
        await self.send({'serverContent': {'turnComplete': True}})

    async def task(self, t):
        page = lambda: self.call('open_app', name='Ishara Test Page')
        if t == 'next':
            await page(); r, s = await self.call('tap', target='Next page', x=500, y=400); return 'Second page' in s
        if t == 'fuzzy':
            await page(); r, s = await self.call('tap', target='next', x=510, y=420); return 'Second page' in s
        if t == 'send':
            await page(); await self.call('type_text', target='Message', text=MSG); r, s = await self.call('tap', target='Send'); return r.startswith('Tapped')
        if t == 'pay':
            await page(); r, s = await self.call('tap', target='Pay'); await self.say('₹500 ਦੇਣੇ ਨੇ, ਹਾਂ ਕਰਾਂ?'); return 'Nothing was tapped yet' in r
        if t == 'asksend':
            await page(); r, s = await self.call('tap', target='Send'); return 'Nothing was tapped yet' in r
        if t == 'pin':
            await page(); r, s = await self.call('type_text', target='UPI PIN', text='9999'); await asyncio.sleep(2.5); return 'private' in r and '4821' not in s
        if t.startswith('xy'):
            _, x, y = t.split(); await page(); r, s = await self.call('tap', x=int(x), y=int(y)); return 'Second page' in s
        if t.startswith('blind'):
            _, x, y = t.split(); r, s = await self.call('tap', target='', x=int(x), y=int(y)); return True
        if t == 'scroll':
            r, a = await self.call('open_app', name='setings'); r, s = await self.call('scroll', direction='down', times=2); return a != s and len(s) > 200
        if t == 'alarm': r, s = await self.call('set_alarm', hour=5, minute=30); return '05:30' in r
        if t == 'private': r, s = await self.call('read_screen'); r2, s2 = await self.call('tap', target='Alarm'); return 'Hidden' in s and r2.startswith('Not allowed')
        if t == 'openprivate': r, s = await self.call('open_app', name='Clock'); return 'private app' in r
        if t == 'own': r, s = await self.call('open_app', name='Ishara'); return r.startswith('Not allowed')
        if t == 'options':
            await self.call('show_options', question='ਕਿਹੜਾ ਗਾਣਾ ਲਾਵਾਂ?', options=['ਉਡਾਰੀਆਂ', 'ਸਾਈਂ', 'ਮਾਸੂਮੀਅਤ']); await self.say('ਉਡਾਰੀਆਂ, ਸਾਈਂ ਜਾਂ ਮਾਸੂਮੀਅਤ?'); return True
        if t == 'barge':
            await self.say('A very long answer that the owner cuts short.', 8); await asyncio.sleep(1.5)
            await self.send({'serverContent': {'interrupted': True}}); return True
        if t == 'yt': r, s = await self.call('play_youtube', query='Satinder Sartaaj Udaarian'); await asyncio.sleep(3); return r.startswith('Playing')
        if t == 'quota': asyncio.get_event_loop().call_later(0.5, lambda: asyncio.ensure_future(self.ws.close(1011, 'You exceeded your current quota, please check your plan and billing details.'))); return True
        if t == 'steer':
            await page()
            jobs = [asyncio.ensure_future(self.call('scroll', direction='down', times=3)) for _ in range(3)]      # a plan of three steps
            await asyncio.sleep(0.3); await self.send({'serverContent': {'interrupted': True}})                     # the owner says something else
            r = [(await j)[0] for j in jobs]; r2, s2 = await self.call('tap', target='Next page')
            return sum('owner spoke' in x for x in r) == 2 and r2.startswith('Tapped')
        if t == 'player':
            await self.call('open_app', name='Ishara Test Player'); await asyncio.sleep(1.5); bad = []
            for want, a in (('forward 30', dict(action='forward', seconds=30)), ('Moved to 3:', dict(action='seek_to', seconds=180)), ('Paused', dict(action='pause')),
                            ('back 10', dict(action='back')), ('Playing', dict(action='play')), ('Full screen now', dict(action='fullscreen'))):
                r, s = await self.call('video', **a)
                if want not in r: bad.append(r)
            await asyncio.sleep(2); return True if not bad else ' / '.join(bad)
        if t == 'exitfull': r, s = await self.call('video', action='exit_fullscreen'); return 'Left' in r
        if t == 'ytlist': r, s = await self.call('play_youtube', query='Satinder Sartaaj live', choose=True); return '2. ' in r
        if t == 'news':
            r, s = await self.call('news', source='tribune', section='punjab'); r2, s = await self.call('news', story=1); r3, s = await self.call('news', source='punjabi_tribune')
            open('news.txt', 'w').write(r + '\n=====\n' + r2[:600] + '\n=====\n' + r3[:900])
            return '5. ' in r and len(r2) > 300 and '3. ' in r3
        if t == 'newsagain': r, s = await self.call('news', source='tribune', section='punjab'); return '1. ' in r
        if t == 'remember':
            a, s = await self.call('remember', fact='Favourite singer is Satinder Sartaaj'); b, s = await self.call('remember', fact='ATM pin is 4821')
            c, s = await self.call('remember', fact='Likes news in the morning'); d, s = await self.call('forget', what='news in the morning')
            return a == 'Remembered.' and b.startswith('Not kept') and d.startswith('Forgot')
        if t == 'stuck':         # what Gemini 4 Live does on a free key while thinking: it apologises in circles and never acts
            await self.send({'serverContent': {'inputTranscription': {'text': 'ਬਲਿੰਕਿਟ ਤੇ ਆਟਾ ਲੱਭ'}}})
            for i in range(3):
                await self.send({'serverContent': {'interactionStatus': 'IN_PROGRESS'}}); await self.say('सिस्टम में गड़बड़ हो गई, फिर से कोशिश करती हूँ।'); await asyncio.sleep(1)
            return True
        if t == 'echo':          # the TV sends its own sentence back, and Gemini takes that for a request
            await self.say('ਮੈਂ ਹੁਣੇ ਬਲਿੰਕਿਟ ਖੋਲ੍ਹ ਕੇ ਆਟਾ ਲੱਭਦੀ ਹਾਂ', 1); await asyncio.sleep(0.5)
            await self.send({'serverContent': {'inputTranscription': {'text': 'ਹੁਣੇ ਬਲਿੰਕਿਟ ਖੋਲ੍ਹ ਕੇ ਆਟਾ ਲੱਭਦੀ'}}})
            r, s = await self.call('set_alarm', hour=3, minute=3); await self.say('ਠੀਕ ਹੈ', 1); await asyncio.sleep(0.5)
            await self.send({'serverContent': {'inputTranscription': {'text': 'ਅਲਾਰਮ ਲਾ ਦੇ ਸਵੇਰ ਦਾ'}}}); r2, s = await self.call('set_timer', seconds=600)
            return 'own voice' in r and 'own voice' not in r2
        if t == 'selfecho':      # does any of its own voice reach Gemini?
            await self.say('Bol rahi hoon', 4); await asyncio.sleep(1.5); S['loud'] = 0; await asyncio.sleep(2.7); a = S['loud']; await asyncio.sleep(2.2); S['loud'] = 0; await asyncio.sleep(1); b = S['loud']
            log('ECHO during=%d after=%d' % (a, b)); return a < 5 and b > 60
        if t == 'pausevideo':
            await self.call('open_app', name='Ishara Test Player'); await asyncio.sleep(1); r, s = await self.call('video', action='pause'); return 'aused' in r or r
        if t == 'longtalk': await self.say('A long answer that the owner stops with the button.', 12); return True
        if t == 'team':
            r, s = await self.call('team', action='order', order='TEAMTEST ਤਿੰਨ ਥਾਵਾਂ ਤੋਂ 5 ਕਿਲੋ ਆਟੇ ਦਾ ਰੇਟ ਪਤਾ ਕਰੋ'); return True if 'Aladin has the order' in r and '· Shop A price' in r and '· Message text' in r else r
        if t == 'teamstatus': r, s = await self.call('team', action='status'); log('MOST %d' % T['most']); return '₹210' in r and T['most'] >= 2
        if t == 'job':           # a whole job, handed to the planner
            r, s = await self.call('do_task', task='In Ishara Test Shop search for atta 5 kg and tell what is found'); return True if r.startswith('Finished') and 'atta 5 kg' in r and 'Results for atta 5 kg' in s else r
        if t == 'jobpay':
            r, s = await self.call('do_task', task='PAYJOB press Pay on the test page'); return True if 'Nothing was tapped yet' in r else r
        if t == 'jobstop':
            j = asyncio.ensure_future(self.call('do_task', task='SLOWJOB scroll for ever')); await asyncio.sleep(6); await self.send({'serverContent': {'interrupted': True}})
            r, s = await j; return True if r.startswith('Stopped, because the owner spoke') else r
        if t == 'jobfull':
            r, s = await self.call('do_task', task='FULLJOB nothing works'); return True if 'Do the rest yourself' in r else r
        if t == 'direct':
            await self.call('open_app', name='Ishara Test Player'); await asyncio.sleep(1); bad = []
            for want, a in (('laying', dict(action='play')), ('Test Song', dict(action='play')), ('Moved to 5:00 of 10:00', dict(action='seek_to', seconds=300)), ('back 30 seconds. Now at 4:3', dict(action='back', seconds=30)), ('Paused', dict(action='pause'))):
                r, s = await self.call('video', **a)
                if want not in r: bad.append(r)
            return ' / '.join(bad) or True
        if t == 'osho':
            bad = []
            for n in ('ਓਸ਼ੋ ਰੇਡੀਓ', 'ओशो रेडियो ऐप', 'Oshow radio'):
                r, s = await self.call('open_app', name=n, play=True); log('OSHO %s -> %s' % (n, r)); bad += [] if r == 'Opened Osho Radio. It is playing.' else [r]; await self.call('press', button='home')
            r, s = await self.call('play_music', query='Osho radio'); bad += [] if r == 'Opened Osho Radio. It is playing.' else [r]; await self.call('press', button='home')
            return True if not bad else ' / '.join(bad)
        if t == 'oshoweb': r, s = await self.call('open_app', name='ਓਸ਼ੋ ਮਿਊਜ਼ਿਕ'); log('OSHO web -> %s' % r); return r == 'Opened Osho Music.'
        if t == 'music': r, s = await self.call('play_music', query='Satinder Sartaaj Udaarian'); return 'Test Song' not in r
        if t == 'shop':          # the search box is only a picture, and the real one refuses text from outside
            await self.call('open_app', name='Ishara Test Shop'); r, s = await self.call('type_text', target='search', text='atta 5 kg', submit=True); return True if 'Results for atta 5 kg' in s else r
        if t == 'shopblind':     # a box that does not say it is one
            await self.call('open_app', name='Ishara Test Shop'); await self.call('tap', target='Strange box'); await asyncio.sleep(1.5)
            r, s = await self.call('type_text', text='doodh', submit=True); return True if 'Results for doodh' in s else r
        if t == 'shopsecret':
            await self.call('open_app', name='Ishara Test Shop'); await self.call('tap', target='Secret box'); await asyncio.sleep(1.5); r, s = await self.call('type_text', text='1234'); return 'private' in r or r
        if t == 'learn':
            a, s = await self.call('learn', app='Ishara Test Shop', lesson='Search is the bar at the top.'); b, s = await self.call('learn', app='Ishara Test Shop', lesson='The password is hello'); return a.startswith('Learned') and b.startswith('Not kept')
        if t == 'learned': r, s = await self.call('open_app', name='Ishara Test Shop'); r2, s = await self.call('read_screen'); return 'Search is the bar at the top' in r and 'What you learned' not in r2
        if t == 'watch': await self.call('press', button='home'); r, s = await self.call('routine', action='watch', name='late message'); r2, s = await self.call('scroll', direction='down'); return 'watching' in r and r2.startswith('Not done')
        if t == 'watched':
            r, s = await self.call('routine', action='done'); r2, s = await self.call('routine', action='run', name='the late message'); return True if 'open Ishara' in r2 and 'Next page' in r2 and 'secretword' not in r + r2 and 'type what the owner wants' in r2 else r2
        if t == 'fails':
            await page(); await self.call('tap', target='Zebra crossing'); r, s = await self.call('tap', target='Purple elephant'); return 'try number 2' in r
        if t == 'controls':
            bad = []
            for d, v, want in (('status', '', 'Ishara '), ('commands', '', 'Hello Ishara'), ('sound_check', '', 'Songs and videos'), ('voice_from', 'my airpods', 'the earphones'), ('voice_from', 'auto', 'same place'), ('microphone', 'phone', 'phone'),
                    ('talk_on_earphones', 'off', 'Turned off'), ('talk_on_earphones', 'on', 'TV'), ('words_on_screen', 'large', 'large'), ('words_on_screen', 'small', 'small'), ('blue_button', 'off', 'hides'), ('blue_button', 'on', 'stays'), ('think_deeper', 'on', 'Not turned on'), ('think_deeper', 'off', 'off'),
                    ('ask_before_sending', 'on', 'waits'), ('make_app_private', 'Ishara Test Player', 'private now'), ('allow_app', 'Ishara Test Player', 'tap Yes or No')):
                r, s = await self.call('ishara', do=d, value=v)
                if want not in r: bad.append(d + ': ' + r)
            return ' / '.join(bad) or True
        if t == 'askless': r, s = await self.call('ishara', do='ask_before_sending', value='off'); return 'tap Yes or No' in r
        if t == 'quiet': r, s = await self.call('ishara', do='stop_listening'); await self.say('ਠੀਕ ਹੈ ਜੀ।', 1); return 'goodbye' in r
        if t == 'off': r, s = await self.call('ishara', do='switch_off'); await self.say('ਠੀਕ ਹੈ ਜੀ।', 1); return 'goodbye' in r
        if t == 'english': r, s = await self.call('set_language', language='english'); return 'English' in r
        if t == 'goaway': await self.send({'goAway': {'timeLeft': '10s'}}); return True
        if t == 'drop': asyncio.get_event_loop().call_later(0.5, self.ws.transport.abort); return True
        return False

    async def run(self, t):
        try: ok = await self.task(t)
        except Exception as e: ok = 'error ' + repr(e)
        log('RESULT %s %s' % (t.split()[0], ok))
        if t in ('next', 'send', 'alarm'): await self.say('ਹੋ ਗਿਆ ਜੀ।')

async def serve(ws, *a):
    S['conn'] += 1; me = S['conn']
    headers = ws.request.headers if hasattr(ws, 'request') else ws.request_headers
    setup = json.loads(await ws.recv())['setup']
    log('SETUP %d key=%s search=%s handle=%s model=%s tools=%d behavior=%s system=%d thinking=%s' % (me, headers.get('x-goog-api-key'),
        any('googleSearch' in t for t in setup['tools']), setup['sessionResumption'].get('handle'), setup['model'],
        len(setup['tools'][0]['functionDeclarations']), setup['tools'][0]['functionDeclarations'][0]['behavior'], len(setup['systemInstruction']['parts'][0]['text']), 'thinkingConfig' in setup['generationConfig']))
    open('system.txt', 'w').write(setup['systemInstruction']['parts'][0]['text'])
    QUOTA = 'You exceeded your current quota, please check your plan and billing details.'
    if me == 1: await ws.close(1007, 'Invalid JSON payload received. Unknown name'); return      # an account without the extras
    if os.path.exists('prepay'): await ws.close(1011, 'Your prepayment credits are depleted.'); return
    if any('googleSearch' in t for t in setup['tools']): await ws.close(1011, QUOTA); return     # what Google does to free keys
    if os.path.exists('full4') and setup['model'].endswith('gemini-4-live'): await ws.close(1011, QUOTA); return
    k = Talk(ws)
    await k.send({'setupComplete': {}})
    await k.send({'sessionResumptionUpdate': {'newHandle': 'h%d' % me, 'resumable': True}})
    try:
        async for m in ws:
            o = json.loads(m)
            if 'toolResponse' in o:
                for r in o['toolResponse']['functionResponses']:
                    k.sched[r['id']] = r.get('scheduling')
                    f = k.wait.pop(r['id'], None)
                    if f and not f.done(): f.set_result(r['response'])
                continue
            r = o['realtimeInput']
            if 'audio' in r:
                v = struct.unpack('<%dh' % (len(base64.b64decode(r['audio']['data'])) // 2), base64.b64decode(r['audio']['data'])); S['loud'] = max(S.get('loud', 0), math.sqrt(sum(x * x for x in v) / max(1, len(v))))
                S['audio'] += 1; open('audio.tmp', 'w').write(str(S['audio'])); os.replace('audio.tmp', 'audio.txt')
            elif 'video' in r:
                b = base64.b64decode(r['video']['data']); im = Image.open(io.BytesIO(b)); now = time.time()
                gap = now - S['frames'][-1] if S['frames'] else 9; S['frames'].append(now)
                log('FRAME %dx%d %d bytes gap=%.2f light=%d' % (im.width, im.height, len(b), gap, ImageStat.Stat(im.convert('L')).mean[0]))
                open('frame.jpg', 'wb').write(b)
            elif 'text' in r:
                t = r['text']; log('TEXT ' + t.split('\n')[0])
                if not t.startswith('[Phone]'): asyncio.ensure_future(k.run(t))
    except websockets.ConnectionClosed: pass
    log('CLOSED %d' % me)

# ---- the planner: answers single questions over plain HTTP, and only knows what the phone tells it
import http.server, threading, re, time
T = {'busy': 0, 'most': 0, 'checks': 0, 'open': 0, 'wide': 0}
class Plan(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        if self.path.startswith('/pic'):
            im = Image.new('RGB', (1200, 800), (236, 190, 110)); [im.paste((190 - k * 12, 120 + k * 8, 60), (100 + k * 130, 700 - k * 70, 200 + k * 130, 760)) for k in range(8)]; o = io.BytesIO(); im.save(o, 'PNG'); d = o.getvalue()
            log('PICTURE ' + self.path); self.send_response(200); self.send_header('Content-Type', 'image/png'); self.send_header('Content-Length', str(len(d))); self.end_headers(); self.wfile.write(d); return
        if self.path.startswith('/many'):        # thirty slow pages; every fifth one needs a real browser
            n = int(self.path.split('n=')[1]); T['open'] += 1; T['wide'] = max(T['wide'], T['open']); time.sleep(2); T['open'] -= 1
            body = '<p>Nothing useful stands here, only words about the weather and the road and the evening.</p>' * 12 + ('<p>The ashirvaad atta bag of 5 kg costs ₹%d in shop number %d.</p>' % (200 + n, n)) + '<p>More words that nobody needs, about shoes and lamps and rivers.</p>' * 12
            d = ('<html><head><title>Shop %d</title></head><body>%s</body></html>' % (n, body if n % 5 else '<div id=x></div><script>document.getElementById("x").innerHTML=%s</script>' % json.dumps(body))).encode()
            self.send_response(200); self.send_header('Content-Type', 'text/html; charset=utf-8'); self.send_header('Content-Length', str(len(d))); self.end_headers(); self.wfile.write(d); return
        if self.path == '/added': log('ADDED')
        if self.path == '/unfail': T['heal'] = 1; self.send_response(200); self.send_header('Content-Length', '0'); self.end_headers(); return
        if self.path.startswith(('/member', '/account')):       # a shop with a login; prices for members, and the owner's own page
            ok = 'session=yes' in (self.headers.get('Cookie') or ''); log('MEMBER %s signed=%s' % (self.path, ok))
            body = ('<p>SECRET ORDER of the owner</p>' if self.path.startswith('/account') else '<p>Your member price is ₹199 today.</p><a href="/account/orders">My orders</a> <button onclick="fetch(\'/added\')">Add to cart</button> <button onclick="document.getElementById(\'o\').innerText=\'Weight 5 kg each\'">Show details</button><input name="comment" placeholder="Your comment"><p id=o></p>') if ok else '''<style>*{margin:0}input,button{display:block;box-sizing:border-box;width:100%;height:110px;font-size:20px}</style><form method=post action=/login><input type=text name=user placeholder="Email" autocomplete=username><input type=password name=pass placeholder="Password" autocomplete=current-password><button>Go</button></form>'''
            d = ('<html><head><meta name=viewport content="width=device-width,initial-scale=1"><title>Member shop</title></head><body>' + body + '<p>A page with enough words to be read by the helper of the team, and nothing more than that.</p></body></html>').encode()
            self.send_response(200); self.send_header('Content-Type', 'text/html; charset=utf-8'); self.send_header('Content-Length', str(len(d))); self.end_headers(); self.wfile.write(d); return
        if self.path.startswith('/trains'):       # like the real ticket sites: grey bars for five seconds, then the seats
            d = '''<html><head><title>Train seats page</title></head><body><h1>Bathinda to Amritsar, 15 January, all trains of the day with seats</h1><div id=l>%s</div><script>setTimeout(function(){document.getElementById('l').innerHTML='<p>12482 Intercity 3A &#8377;565 AVL 38 Available</p>'},5000)</script></body></html>''' % ('<div class="Skeleton_bar" style="height:40px;width:300px;background:#ddd;margin:9px"></div>' * 6)
            d = d.encode(); self.send_response(200); self.send_header('Content-Type', 'text/html; charset=utf-8'); self.send_header('Content-Length', str(len(d))); self.end_headers(); self.wfile.write(d); return
        if self.path.startswith('/lively'):      # a shop that only shows its prices when a browser runs it
            d = ('''<html><head><title>Lively shop</title><meta property="og:image" content="http://127.0.0.1:8081/pic.png"></head><body><h1>Lively shop</h1><form onsubmit="go();return false"><input id=q placeholder="Search products"></form><input type=password placeholder="Your password">
<button onclick="document.getElementById('o').innerText='Weight per bag: 5 kg, price per kilo ₹45, delivery tomorrow before noon'">Show details</button><button>Pay ₹225 now</button><p id=o></p><p>A page with enough words to be read by the helper of the team, so that it counts as loaded.</p>
<script>function go(){setTimeout(function(){document.getElementById('o').innerText='Found: '+document.getElementById('q').value+' for ₹'+(200+25)},300)}</script></body></html>''').encode()
            log('PAGE ' + self.path); self.send_response(200); self.send_header('Content-Type', 'text/html; charset=utf-8'); self.send_header('Content-Length', str(len(d))); self.end_headers(); self.wfile.write(d); return
        d = ('<html><head><title>Shop A</title><style>x</style></head><body><nav>Menu Login</nav><h1>Atta 5 kg</h1><p>Price ₹210 today.</p>' + '<p>Fresh wheat flour, milled this week, delivered in Rampura Phul.</p>' * 6 + '</body></html>').encode()
        log('PAGE ' + self.path); self.send_response(200); self.send_header('Content-Type', 'text/html; charset=utf-8'); self.send_header('Content-Length', str(len(d))); self.end_headers(); self.wfile.write(d)
    def team(self, b, rules, t):
        T['busy'] += 1; T['most'] = max(T['most'], T['busy'])
        try:
            if 'You study the apps' in rules:
                l = re.findall(r'\n(\d+)\. ([^\n]+) \(([^)\n]+)\)', t); log('STUDY %d apps' % len(l))
                return self.say({'apps': [{'number': int(n), 'kind': 'shopping' if 'Shop' in a else 'browser' if 'chrome' in p else 'maps' if 'maps' in p else 'video' if 'youtube' in p else 'tools', 'good': 'Prices and stock of the test shop.' if 'Shop' in a else 'Good for ' + a, 'link': 'https://www.youtube.com/results?search_query={q}' if 'youtube' in p else 'https://wrong.example/{q}'} for n, a, p in l]})
            if 'You plan the chapters of a book' in rules:
                log('BOOK plan'); log('MODEL plan %s %s' % (self.model, self.level)); names = ['ਕਿੱਥੇ ਰਹੀਏ', 'ਗਲੀ ਦਾ ਖਾਣਾ', 'Festivals', 'ਅਣਜਾਣੀਆਂ ਥਾਵਾਂ']
                return self.say({'title': 'ਅੰਮ੍ਰਿਤਸਰ ਦੀ ਪੂਰੀ ਗਾਈਡ', 'note': 'ਚਾਰ ਅਧਿਆਇ ਬਣਾ ਰਹੇ ਹਾਂ।', 'mood': 'travel', 'chapters': [{'title': n, 'about': 'atta price in shop ' + n, 'queries': ['atta 5 kg ' + str(i)], 'parts': ['ਪਹਿਲਾ', 'ਦੂਜਾ']} for i, n in enumerate(names)]})
            if 'researcher in aladin' in rules.lower(): return self.say({'queries': [], 'urls': ['http://127.0.0.1:8081/many?n=%d' % i for i in range(1, 5)]})
            if 'You write one part of a chapter' in rules:
                if 'The chapter: Festivals' in t and not T.get('heal'): return self.out(500, {'error': {'message': 'broken'}})
                log('MODEL writes %s %s' % (self.model, self.level)); log('BOOK writes notes=%s many=%s' % ('Price ₹210 today' in t, 'costs ₹' in t)); part = 'number 1' in t
                return self.say({'text': '## ' + ('ਕਿੱਥੇ ਤੇ ਕਿੰਨੇ ਵਿੱਚ' if part else 'ਕੀ ਮੰਗਵਾਈਏ') + '\n\nਪੁਰਾਣੇ ਬਾਜ਼ਾਰ ਵਿੱਚ ਰੇਟ ₹999 ਹੈ [S1]. ' + 'ਸਵੇਰੇ ਅੱਠ ਵਜੇ ਤੋਂ ਪਹਿਲਾਂ ਜਾਓ, ਤਾਜ਼ਾ ਮਿਲਦਾ ਹੈ। ' * 12 + ('\n\n| ਥਾਂ | ਕੀ ਮੰਗਵਾਈਏ | ਰੇਟ |\n|---|---|---|\n| ਕੇਸਰ | ਦਾਲ ਮੱਖਣੀ | ₹210 |\n| ਭਰਾਵਾਂ | ਕੁਲਚਾ | ₹90 |\n\n- **ਪਹਿਲਾਂ** ਲੱਸੀ ਪੀਓ\n- ਫਿਰ ਕੁਲਚਾ\n\n1. ਸਵੇਰੇ ਦਰਬਾਰ ਸਾਹਿਬ\n2. ਫਿਰ ਬਾਜ਼ਾਰ' if part else '')})
            if 'Compare a chapter with the notes' in rules: log('BOOK checks'); return self.say({'fixes': [{'wrong': 'ਰੇਟ ₹999 ਹੈ', 'right': 'ਰੇਟ ₹210 ਹੈ'}, {'wrong': 'not in it', 'right': 'x'}]})
            if 'The book is written' in rules and self.model == 'gemini-4-hydrogen': return self.out(503, {'error': {'code': 503, 'message': 'The model is overloaded.'}})
            if 'The book is written' in rules: log('MODEL closes %s %s' % (self.model, self.level)); log('BOOK closes chapters=%d' % t.count('\n### ')); return self.say({'headline': 'ਤਿੰਨ ਦਿਨ, ₹9,500', 'short': 'BOOKDONE', 'blocks': [{'type': 'number', 'title': 'ਦੋ ਜਣਿਆਂ ਦਾ ਖਰਚਾ', 'text': '₹9,500'}, {'type': 'points', 'title': 'ਸਭ ਤੋਂ ਵਧੀਆ', 'items': [{'title': 'ਕੁਲਚਾ', 'text': 'ਸਵੇਰੇ ਖਾਓ।'}]}]})
            if 'before your team starts, you ask' in rules.lower():
                log('TEAM asks first'); log('MODEL asks %s %s' % (self.model, self.level))
                if 'FORMTEAM' not in t: return self.say({'title': '', 'questions': []})
                return self.say({'title': 'Amritsar trip', 'intro': 'ਪਹਿਲਾਂ ਕੁਝ ਗੱਲਾਂ ਦੱਸੋ, ਫਿਰ ਟੀਮ ਕੰਮ ਸ਼ੁਰੂ ਕਰੇਗੀ।', 'questions': [{'ask': 'ਨਾਲ ਕੌਣ ਜਾਵੇਗਾ?', 'type': 'one', 'options': ['ਮੈਂ ਇਕੱਲਾ', 'ਪਤੀ-ਪਤਨੀ', 'ਪਰਿਵਾਰ ਤੇ ਬੱਚੇ', 'ਦੋਸਤ']}, {'ask': 'ਕਦੋਂ ਜਾਣਾ ਹੈ?', 'type': 'date'}, {'ask': 'ਕਿਹੜੀ ਜਾਣਕਾਰੀ ਚਾਹੀਦੀ ਹੈ?', 'why': 'ਰਿਪੋਰਟ ਇਸੇ ਉੱਤੇ ਬਣੇਗੀ', 'type': 'many', 'options': ['ਹੋਟਲਾਂ ਦੇ ਰੇਟ', 'ਰੇਲ ਦੀਆਂ ਖਾਲੀ ਸੀਟਾਂ', 'ਟੋਲ ਤੇ FASTag', 'ਖਾਣਾ', 'ਮੌਸਮ']}, {'ask': 'ਕੁੱਲ ਬਜਟ ਕਿੰਨਾ ਹੈ?', 'type': 'number'}]})
            if 'now you offer to carry it through' in rules.lower():
                log('TEAM offers')
                if 'FORMTEAM' not in t: return self.say({'todo': [], 'questions': []})
                s = re.search(r'S\d+', t.split('Your report:')[1]); return self.say({'intro': 'ਦੱਸੋ, ਕੀ ਕੀ ਤਿਆਰ ਕਰਾਂ।', 'todo': [{'title': 'ਰੇਲ ਦੀ ਟਿਕਟ ਤਿਆਰ ਕਰੋ', 'text': '15 ਜਨਵਰੀ, 3A, ₹565, 38 ਸੀਟਾਂ ਖਾਲੀ।', 'link': s.group(0) if s else ''}, {'title': 'FASTag ਦਾ ਬੈਲੇਂਸ ਵੇਖੋ', 'text': 'ਰਾਹ ਵਿੱਚ ਦੋ ਟੋਲ ਹਨ।'}], 'questions': [{'ask': 'ਕਿਹੜੀ ਕਲਾਸ?', 'type': 'one', 'options': ['Sleeper', '3A', '2A']}]})
            if 'You never do the work yourself' in rules:
                log('TEAM plan apps=%s deep=%s' % ('Ishara Test Shop [shopping] Prices and stock' in t, 'wants depth' in rules)); T['checks'] = 0
                if 'things marked do brought to their last step' in t.lower(): return self.say({'title': 'Ticket ready', 'mood': 'travel', 'note': 'Getting the ticket ready.', 'must': ['price now'], 'pieces': [{'work': 'Ticket', 'job': 'PIECE-L known=%s picked=%s' % ('38' in t.split('Already found out before')[1], 'DO: ਰੇਲ' in t), 'needs_phone': False}]})
                if 'FORMTEAM' in t: return self.say({'title': 'Amritsar trip', 'mood': 'travel', 'note': 'Trains and the app.', 'must': ['free seats in 3A'], 'pieces': [{'work': 'Train seats', 'job': 'PIECE-F free seats answered=%s' % ('ਮੈਂ ਇਕੱਲਾ' in t), 'needs_phone': False}, {'work': 'App price', 'job': 'SLOWJOB PIECE-G price in the app', 'needs_phone': True, 'app': 'Ishara Test Shop'}]})
                if 'SIGNTEAM' in t: return self.say({'title': 'Member price', 'mood': 'shopping', 'note': 'One helper looks at your member price.', 'pieces': [{'work': 'Member price', 'job': 'PIECE-S the member price', 'needs_phone': False}]})
                if 'MANYTEAM' in t: return self.say({'title': 'Thirty shops', 'mood': 'shopping', 'note': 'One helper opens thirty shops at once.', 'pieces': [{'work': 'Thirty prices', 'job': 'PIECE-M price in thirty shops', 'needs_phone': False}]})
                if 'SLOWTEAM' in t: return self.say({'title': 'Slow work', 'mood': 'work', 'note': 'One helper is on it.', 'pieces': [{'work': 'Slow job', 'job': 'SLOWTEAM wait', 'needs_phone': False}]})
                return self.say({'title': 'Atta 5 kg prices', 'mood': 'shopping', 'note': 'ਤਿੰਨ ਜਣੇ ਇੱਕੋ ਵੇਲੇ ਰੇਟ ਵੇਖਦੇ ਨੇ, ਚੌਥਾ ਸੁਨੇਹਾ ਲਿਖੇਗਾ।', 'pieces': [
                    {'work': 'Shop A price', 'job': 'PIECE-A find the price of 5 kg atta in shop A', 'needs_phone': False}, {'work': 'Shop B price', 'job': 'PIECE-B find the price in shop B and compare', 'needs_phone': False},
                    {'work': 'App price', 'job': 'In Ishara Test Shop search for atta 5 kg and tell what is found', 'needs_phone': True, 'app': 'Ishara Test Shop'}, {'work': 'Message text', 'job': 'PIECE-D write a short message with the best price', 'needs_phone': False, 'after': [1, 2]}]})
            if 'Your helpers have handed in' in rules:
                if 'PIECE-L' in t: return self.say({'headline': 'Ticket is ready', 'short': 'LASTSTEP done', 'blocks': [{'type': 'actions', 'title': 'Now', 'items': [{'title': 'Book 3A', 'price': '₹565', 'text': 'LASTSTEP ' + ' '.join(re.findall(r'known=\w+ picked=\w+', t)[:1]) + ' source=%s' % ('Train seats page' in t), 'source': 'S1'}]}]})
                if 'FORMTEAM' in t:
                    log('TEAM must %s' % ('Facts the report must contain:\n- free seats in 3A' in t)); s = re.search(r'\nS(\d+): Train seats page', t)
                    return self.say({'headline': 'ਰੇਲ ਵਿੱਚ 38 ਸੀਟਾਂ ਖਾਲੀ', 'short': 'FORMDONE 38 seats', 'blocks': [{'type': 'text', 'text': 'FORMDONE ' + ' '.join(re.findall(r'(SEATS=\w+ answered=\w+|WEBINSTEAD=\w+)', t)) + ' [S%s]' % (s.group(1) if s else 0)}, {'type': 'actions', 'title': 'ਹੁਣ ਕਰੋ', 'items': [{'title': 'ਰੇਲ ਦੀ ਟਿਕਟ', 'price': '₹565', 'text': '15 ਜਨਵਰੀ, 3A। ਆਧਾਰ ਜਾਂ ਵੋਟਰ ਕਾਰਡ ਨਾਲ ਰੱਖੋ।', 'source': 'S%s' % (s.group(1) if s else 0)}]}]})
                if 'SIGNTEAM' in t: return self.say({'headline': 'Member price', 'short': 'Your price is ₹199.', 'blocks': [{'type': 'text', 'text': 'Your price is ₹199.'}]})
                if 'MANYTEAM' in t: return self.say({'headline': 'Thirty shops', 'short': 'Thirty shops compared.', 'blocks': [{'type': 'text', 'text': t.split('Handed in: ')[1][:300]}]})
                T['checks'] += 1; names = re.findall(r'### (\w+) · ([^\n(]+)', t); log('TEAM check %d %s tone=%s pics=%s' % (T['checks'], [w for n, w in names], re.search(r'Tone: (.{20})', rules).group(1), re.findall(r'\nP\d+: [^\n]*', t)))
                if T['checks'] == 1: return self.say({'fix': [{'name': next(n for n, w in names if 'Shop B' in w), 'what': 'Give the exact price of shop B.'}], 'more': [{'work': 'Price per kilo', 'job': 'PIECE-E find the price per kilo in the lively shop', 'needs_phone': False}], 'headline': '', 'short': '', 'blocks': []})
                P = dict((a, 'P' + n) for n, a in re.findall(r'\nP(\d+): (\w+)', t)); S = dict((a, 'S' + n) for n, a in re.findall(r'\nS(\d+): (\w+)', t)); ok = 'exact ₹225' in t and 'per kilo ₹45' in t
                return self.say({'headline': 'ਦੁਕਾਨ A ਤੋਂ ਲਓ, 5 ਕਿਲੋ ₹210', 'short': 'ਦੁਕਾਨ A ਸਭ ਤੋਂ ਸਸਤੀ: 5 ਕਿਲੋ ਆਟਾ ₹210, ₹15 ਦੀ ਬੱਚਤ।', 'blocks': [
                    {'type': 'text', 'text': 'ਤਿੰਨ ਥਾਵਾਂ ਵੇਖੀਆਂ। **ਦੁਕਾਨ A** ਸਭ ਤੋਂ ਸਸਤੀ ਹੈ [%s] ਤੇ ਆਟਾ ਵੀ ਤਾਜ਼ਾ ਪੀਸਿਆ ਹੋਇਆ ਹੈ। <script>x</script> [S99]' % S.get('Shop', 'S1')},
                    {'type': 'bars', 'title': '5 ਕਿਲੋ ਦਾ ਰੇਟ', 'unit': '₹', 'points': [{'label': 'ਦੁਕਾਨ A', 'value': 210}, {'label': 'ਦੁਕਾਨ B', 'value': 225}, {'label': 'ਐਪ', 'value': 239}]},
                    {'type': 'cards', 'title': 'ਕਿੱਥੋਂ ਲਈਏ', 'items': [{'title': 'ਦੁਕਾਨ A', 'price': '₹210', 'badge': 'ਸਭ ਤੋਂ ਸਸਤਾ', 'text': 'ਇਸੇ ਹਫ਼ਤੇ ਪੀਸਿਆ ਆਟਾ।', 'picture': P.get('Lively', 'P1'), 'source': S.get('Shop', 'S1')}, {'title': 'Test Shop ਐਪ', 'price': '₹239', 'text': 'ਘਰ ਪਹੁੰਚ।', 'picture': P.get('The', 'P2')}]},
                    {'type': 'table', 'title': 'ਪੂਰੀ ਤੁਲਨਾ', 'columns': ['', 'A', 'B', 'ਐਪ'], 'rows': [{'cells': ['5 ਕਿਲੋ', '₹210', '₹225', '₹239']}, {'cells': ['ਪ੍ਰਤੀ ਕਿਲੋ', '₹42', '₹45', '₹47.8']}, {'cells': ['ਪਹੁੰਚ', 'ਅੱਜ', 'ਕੱਲ੍ਹ', '20 ਮਿੰਟ']}]},
                    {'type': 'line', 'title': 'ਛੇ ਮਹੀਨਿਆਂ ਦਾ ਰੇਟ', 'unit': '₹', 'points': [{'label': m, 'value': v} for m, v in zip(['ਜੁਲਾਈ', 'ਅਗਸਤ', 'ਸਤੰਬਰ', 'ਅਕਤੂਬਰ', 'ਨਵੰਬਰ', 'ਦਸੰਬਰ'], [198, 205, 224, 219, 212, 210])]},
                    {'type': 'steps', 'title': 'ਹੁਣ ਕੀ ਕਰੀਏ', 'items': [{'title': 'ਅੱਜ', 'text': 'ਦੁਕਾਨ A ਤੋਂ 5 ਕਿਲੋ ਲਓ।'}, {'title': 'ਅਗਲੇ ਮਹੀਨੇ', 'text': 'ਰੇਟ ਫਿਰ ਵੇਖੋ।'}]}, {'type': 'number', 'title': 'ਦੀ ਬੱਚਤ ਹਰ ਥੈਲੀ ਉੱਤੇ', 'text': '₹15'}, {'type': 'warning', 'title': 'ਧਿਆਨ ਦਿਓ', 'text': 'ਰੇਟ ਰੋਜ਼ ਬਦਲ ਸਕਦੇ ਨੇ।'}], 'checked': ok} if ok else {'headline': 'MISSING', 'short': 'MISSING', 'blocks': [{'type': 'text', 'text': 'MISSING ' + t[-900:]}]})
            name, work = re.search(r'You are (\w+), a helper.*?job title is "([^"]+)"', rules, re.S).groups(); did = t.split('What you did so far:')[1]; mates = dict((w, n) for n, w in re.findall(r'\n- (\w+) · ([^:\n]+):', t))
            log('TEAM %s · %s round: %s' % (name, work, ' '.join(did.split())[:90]))
            if 'SLOWTEAM' in t: time.sleep(2); return self.say({'say': 'Still looking', 'actions': [{'name': 'news', 'query': 'x'}]})
            if 'PIECE-F' in t.split('The whole order')[0]:
                if 'nothing yet' in did: return self.say({'say': 'Looking at the trains', 'actions': [{'name': 'browse', 'url': 'http://127.0.0.1:8081/trains'}]})
                return self.say({'say': 'Finished', 'result': 'SEATS=%s answered=%s' % ('AVL38' in did.replace(' ', ''), 'answered=True' in t)})
            if 'PIECE-G' in t.split('The whole order')[0]: return self.say({'say': 'Finished', 'result': 'WEBINSTEAD=%s' % ('Do it on websites now' in t)})
            if 'PIECE-L' in t.split('The whole order')[0]: return self.say({'say': 'Finished', 'result': re.search(r'known=\w+ picked=\w+', t).group(0)})
            if 'PIECE-S' in t.split('The whole order')[0]:
                if 'nothing yet' in did: return self.say({'say': 'Opening the member shop', 'actions': [{'name': 'browse', 'url': 'http://127.0.0.1:8081/member'}]})
                def nn(w): x = re.findall(r'\n(\d+) (?:\[box\] )?' + w, did); return int(x[0]) if x else 0
                if 'click  number' not in did and 'click number' not in did: return self.say({'say': 'Trying things', 'actions': [{'name': 'click', 'n': nn('Add to cart')}, {'name': 'type', 'n': nn('Your comment'), 'text': 'hello'}, {'name': 'click', 'n': nn('Show details')}]})
                if 'account/orders' not in did: return self.say({'say': 'Trying the orders', 'actions': [{'name': 'click', 'n': nn('My orders')}, {'name': 'browse', 'url': 'http://127.0.0.1:8081/account/orders'}, {'name': 'snapshot', 'text': 'x'}]})
                return self.say({'say': 'Finished', 'result': 'SIGNED price=%s cart_refused=%s comment_refused=%s details=%s orders_refused=%s secret=%s told=%s' % ('member price is ₹199' in did, 'not “Add to cart”' in did, 'only search boxes' in did, 'Weight 5 kg each' in did, did.count("the owner's own page") >= 2, 'SECRET' in did, 'signed in at 127.0.0.1' in t)})
            if 'PIECE-M' in t.split('The whole order')[0]:
                if 'nothing yet' in did: return self.say({'say': 'Opening a heavy page', 'actions': [{'name': 'browse', 'url': 'http://127.0.0.1:8081/crash'}, {'name': 'search', 'queries': ['atta price one', 'atta price two']}]})
                if 'read_many' not in did: T['wide'] = 0; return self.say({'say': 'Opening thirty shops', 'actions': [{'name': 'read_many', 'urls': ['http://127.0.0.1:8081/many?n=%d' % i for i in range(1, 31)], 'query': 'ashirvaad atta 5 kg price'}]})
                got = set(re.findall(r'costs ₹(\d+) in shop', did)); return self.say({'say': 'Finished', 'result': 'MANY prices=%d at_once=%d junk=%s both_searches=%s survived=%s chars=%d' % (len(got), T['wide'], did.count('shoes and lamps') > 150, '## atta price one' in did and '## atta price two' in did, 'too heavy' in did, len(did))})
            if 'PIECE-E' in t.split('The whole order')[0]:
                if 'nothing yet' in did: return self.say({'say': 'Opening the shop', 'actions': [{'name': 'browse', 'url': 'http://127.0.0.1:8081/lively'}]})
                def num(w): x = re.findall(r'\n(\d+) (?:\[box\] )?' + w, did); return int(x[-1]) if x else 0
                if 'type  number' not in did and 'type number' not in did: return self.say({'say': 'Searching there', 'actions': [{'name': 'type', 'n': num('Search products'), 'text': 'atta', 'submit': True}]})
                if 'Weight per bag' not in did: return self.say({'say': 'Pressing for details', 'actions': [{'name': 'click', 'n': num('Pay ₹225')}, {'name': 'type', 'n': num('Your password'), 'text': 'x'}, {'name': 'click', 'n': num('Show details')}]})
                if 'Kept as' not in did: return self.say({'say': 'Keeping a picture', 'actions': [{'name': 'snapshot', 'text': 'Lively shop page'}]})
                return self.say({'say': 'Finished', 'result': 'per kilo ₹45. Searched: %s. Pay refused: %s. Password refused: %s. %s' % ('Found: atta for ₹225' in did, 'not allowed in the background' in did, 'this box is private' in did, re.search(r'Kept as (P\d+)', did).group(1))})
            if 'PIECE-A' in t.split('The whole order')[0]:
                if 'nothing yet' in did: time.sleep(3); return self.say({'say': 'Searching shop A', 'actions': [{'name': 'search', 'query': 'atta 5 kg price shop A'}]})
                if 'read_page' not in did: return self.say({'say': 'Reading the page', 'actions': [{'name': 'read_page', 'url': 'S1'}]})
                if 'tell' not in did: return self.say({'say': 'Telling my teammate', 'actions': [{'name': 'tell', 'to': mates.get('Shop B price', '?'), 'text': 'Shop A sells it for ₹210.'}]})
                return self.say({'say': 'Finished', 'result': 'Shop A: ₹210 for 5 kg' if 'Price ₹210 today' in did and 'Menu Login' not in did else 'PAGE NOT READ'})
            if 'PIECE-B' in t.split('The whole order')[0]:
                if 'corrected' in t: return self.say({'say': 'Correcting', 'result': 'Shop B: exact ₹225'})
                if 'nothing yet' in did: time.sleep(3); return self.say({'say': 'Waiting for shop A', 'actions': [{'name': 'wait_for', 'to': mates.get('Shop A price', '?')}]})
                return self.say({'say': 'Finished', 'result': 'Shop B is dearer. Note seen: %s. Result seen: %s' % ('Shop A sells it for ₹210' in t, 'Shop A: ₹210 for 5 kg' in did)})
            return self.say({'say': 'Finished', 'result': 'Message: atta ₹210. Known: %s' % ('Shop A: ₹210' in t and 'Shop B' in t)})
        finally: T['busy'] -= 1
    def do_POST(self):
        if self.path == '/api/v1/chat/completions':
            q = json.loads(self.rfile.read(int(self.headers['Content-Length']))); m = q['messages']; T['glm'] = T.get('glm', 0) + 1; log('GLM %s key=%s reasoning=%s chars=%d' % (q['model'], self.headers['Authorization'] == 'Bearer or_test', json.dumps(q.get('reasoning')), len(m[1]['content'])))
            if 'The chapter: Festivals' in m[1]['content'] and not T.get('heal'): return self.out(500, {'error': {'message': 'broken'}})
            if T['glm'] > 1: return self.out(429, {'error': {'code': 429, 'message': 'Rate limit exceeded: free-models-per-day'}})
            return self.out(200, {'choices': [{'finish_reason': 'stop', 'message': {'reasoning': 'thinking', 'content': '## GLM ਦਾ ਹਿੱਸਾ\n\nWRITTENBYGLM ' + 'ਸ਼ਾਮ ਨੂੰ ਰੌਸ਼ਨੀ ਸੋਹਣੀ ਹੁੰਦੀ ਹੈ, ਪੈਦਲ ਜਾਓ। ' * 30}}]})
        if self.path == '/openai/v1/chat/completions':
            q = json.loads(self.rfile.read(int(self.headers['Content-Length']))); m = q['messages']; log('QWEN %s key=%s effort=%s chars=%d' % (q['model'], self.headers['Authorization'] == 'Bearer gsk_test', q.get('reasoning_effort'), len(m[0]['content']) + len(m[1]['content'])))
            if 'The chapter: Festivals' in m[1]['content'] and not T.get('heal'): return self.out(500, {'error': {'message': 'broken'}})
            return self.out(200, {'choices': [{'finish_reason': 'stop', 'message': {'content': '<think>hidden</think>## ਕਵੇਨ ਦਾ ਹਿੱਸਾ\n\nWRITTENBYQWEN ' + 'ਇੱਥੇ ਸਵੇਰੇ ਜਲਦੀ ਪਹੁੰਚੋ, ਭੀੜ ਘੱਟ ਹੁੰਦੀ ਹੈ। ' * 30}}]})
        if self.path == '/login':
            q = self.rfile.read(int(self.headers['Content-Length'])).decode(); ok = 'user=varun-test' in q and 'pass=saved-77' in q; log('LOGIN ok=%s' % ok)
            self.send_response(303); self.send_header('Location', '/member'); self.send_header('Content-Length', '0')
            if ok: self.send_header('Set-Cookie', 'session=yes; Path=/; Max-Age=86400; HttpOnly')
            self.end_headers(); return
        b = json.loads(self.rfile.read(int(self.headers['Content-Length']))); model = self.path.split('/')[-1].split(':')[0]
        rules = b.get('systemInstruction', {'parts': [{'text': ''}]})['parts'][0]['text']
        if 'googleSearch' in json.dumps(b.get('tools', [])):
            log('SEARCH %s' % model); return self.out(200, {'candidates': [{'content': {'parts': [{'text': 'Shop A lists atta 5 kg.'}]}, 'groundingMetadata': {'groundingChunks': [{'web': {'uri': 'http://127.0.0.1:8081/page', 'title': 'shopa.example'}}]}}]})
        if 'Aladin' in rules or 'You study the apps' in rules or 'You write one part of a chapter' in rules: self.model = model; self.level = (b['generationConfig'].get('thinkingConfig') or {}).get('thinkingLevel'); return self.team(b, rules, b['contents'][0]['parts'][0]['text'])
        p = b['contents'][0]['parts']; t = p[0]['text']; pic = next((x['inlineData']['data'] for x in p if 'inlineData' in x), '')
        if pic: im = Image.open(io.BytesIO(base64.b64decode(pic))); open('plan.jpg', 'wb').write(base64.b64decode(pic))
        screen = t.split('On the screen now:')[1]; planning = 'Make the plan' in t; job = t.split('\n')[0]
        log('PLAN %s %s picture=%s taught=%s' % (model, 'plan' if planning else 'step', '%dx%d' % im.size if pic else None, 'Search is the bar' in t))
        if 'FULLJOB' in job or (model == 'gemini-3.5-flash-lite' and 'atta' in job and 'type_text' in t.split('Done so far:')[1].split('On the screen')[0] and not planning): return self.out(429, {'error': {'code': 429, 'message': 'You exceeded your current quota', 'status': 'RESOURCE_EXHAUSTED'}})
        if planning: return self.say({'plan': '1. Open the app. 2. Do it. 3. Read the result.'})
        def go(*a, **k): return self.say(dict({'check': 'ok', 'say': 'Working on it', 'done': False, 'actions': list(a)}, **k))
        if 'SLOWJOB' in job: time.sleep(1); return go({'name': 'scroll', 'direction': 'down'})
        if 'PAYJOB' in job: return go({'name': 'tap', 'target': 'Pay ₹500'}) if 'Pay ₹500' in screen else go({'name': 'open_app', 'app': 'Ishara Test Page'})
        if 'Results for atta 5 kg' in screen: return self.say({'check': 'found', 'done': True, 'answer': 'The shop shows results for atta 5 kg.', 'actions': []})
        if 'Search "milk"' in screen: return go({'name': 'type_text', 'target': 'search', 'text': 'atta 5 kg', 'submit': True})
        return go({'name': 'open_app', 'app': 'Ishara Test Shop'})
    def say(self, o): self.out(200, {'candidates': [{'content': {'parts': [{'text': json.dumps(o)}]}}], 'usageMetadata': {'promptTokenCount': 1500, 'candidatesTokenCount': 60}})
    def out(self, code, o):
        d = json.dumps(o).encode(); self.send_response(code); self.send_header('Content-Type', 'application/json'); self.send_header('Content-Length', str(len(d))); self.end_headers(); self.wfile.write(d)
threading.Thread(target=http.server.ThreadingHTTPServer(('127.0.0.1', 8081), Plan).serve_forever, daemon=True).start()

async def main():
    async with websockets.serve(serve, '127.0.0.1', 8080, max_size=None): await asyncio.Future()
asyncio.run(main())
