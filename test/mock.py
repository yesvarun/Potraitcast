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
        r = await asyncio.wait_for(f, 20)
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
    log('SETUP %d key=%s search=%s handle=%s model=%s tools=%d behavior=%s system=%d' % (me, headers.get('x-goog-api-key'),
        any('googleSearch' in t for t in setup['tools']), setup['sessionResumption'].get('handle'), setup['model'],
        len(setup['tools'][0]['functionDeclarations']), setup['tools'][0]['functionDeclarations'][0]['behavior'], len(setup['systemInstruction']['parts'][0]['text'])))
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
            if 'audio' in r: S['audio'] += 1; open('audio.tmp', 'w').write(str(S['audio'])); os.replace('audio.tmp', 'audio.txt')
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

async def main():
    async with websockets.serve(serve, '127.0.0.1', 8080, max_size=None): await asyncio.Future()
asyncio.run(main())
