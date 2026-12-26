"""A stand-in for Gemini. Each test task has a fixed script of actions."""
import json, re, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
state = {}
MSG = "ਮੈਂ ਲੇਟ ਹਾਂ"

def item(screen, pat):
    m = re.search(r'\[(\d+)\] [^\n]*' + pat, screen)
    return int(m.group(1)) if m else -1

def xy():
    try: return [int(v) for v in open('nextxy.txt').read().split()]
    except Exception: return [500, 500]

def script(task, n, scr, last):
    F = lambda m, ok=True: ('finish', {'message': m, 'success': ok})
    page = ('open_app', {'name': 'Ishara Test Page', 'note': 'ਐਪ ਖੋਲ੍ਹ ਰਿਹਾ ਹਾਂ'})
    if task in ('send yes', 'send no'):
        return [page,
                ('type_text', {'id': item(scr, 'Message'), 'text': MSG, 'note': 'ਸੁਨੇਹਾ ਲਿਖ ਰਿਹਾ ਹਾਂ'}),
                ('tap', {'id': item(scr, '"Send"'), 'note': 'ਗੁਰਪ੍ਰੀਤ ਨੂੰ ਸੁਨੇਹਾ ਭੇਜੋ'}),
                ('tap', {'id': item(scr, '"Send"'), 'note': 'again'}) if task == 'send no' else F('ਸੁਨੇਹਾ ਭੇਜ ਦਿੱਤਾ।'),
                F('ਠੀਕ ਹੈ, ਨਹੀਂ ਭੇਜਿਆ।')][n]
    if task == 'next':
        return [page, ('tap', {'id': item(scr, 'Next page'), 'note': 'Next'}), F('saw second=' + str('Second page' in scr))][n]
    if task == 'pin':
        return [page, ('type_text', {'id': item(scr, 'UPI PIN'), 'text': '9999', 'note': 'pin'}), F('pin: ' + last)][n]
    if task == 'private':
        return [('open_app', {'name': 'Clock', 'note': 'Clock'}), F('private: ' + last)][n]
    if task == 'own':
        return [('open_app', {'name': 'Ishara', 'note': 'x'}), F('own: ' + last)][n]
    if task == 'hidden':
        return F('hidden=' + str('(Hidden' in scr))
    if task == 'look':
        x, y = xy()
        return [page, ('look', {'note': 'Looking'}), ('tap_xy', {'x': x, 'y': y, 'note': 'Next page button'}),
                F('look second=' + str('Second page' in scr))][n]
    if task == 'scroll':
        state.setdefault('s0', '')
        if n == 1: state['s0'] = scr
        return [('open_app', {'name': 'setings', 'note': 'Settings'}), ('scroll', {'direction': 'down', 'note': 'Scrolling'}),
                F('scrolled=' + str(scr != state['s0'] and len(scr) > 200))][n]
    if task == 'alarm':
        return [('set_alarm', {'hour': 5, 'minute': 30, 'note': 'अलार्म'}), F('अलार्म लग गया।')][n]
    if task == 'slow':
        import time; time.sleep(8); return F('too late')
    return F('unknown task ' + task)

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self): self.out(200, {'name': 'model'})
    def out(self, code, o):
        b = json.dumps(o).encode()
        self.send_response(code); self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(b))); self.end_headers()
        try: self.wfile.write(b)
        except Exception: pass
    def do_POST(self):
        raw = self.rfile.read(int(self.headers['Content-Length'])).decode()
        q = json.loads(raw)
        log = open('requests.txt', 'a')
        first = q['contents'][0]['parts'][0]
        if 'inlineData' in first:
            log.write('AUDIO %s %d\n' % (first['inlineData']['mimeType'], len(first['inlineData']['data']))); log.close()
            return self.out(200, {'candidates': [{'content': {'role': 'model', 'parts': [{'text': 'next'}]}}]})
        text = first['text']
        task = re.search(r"Owner's request: (.*)", text).group(1).strip()
        n = sum(1 for c in q['contents'] if c['role'] == 'model')
        scr, last, shot = text, '', 0
        if n:
            f = q['contents'][-1]['parts'][0]['functionResponse']
            scr, last = f['response'].get('screen', ''), f['response']['result']
            shot = len(f.get('parts', [{}])[0].get('inlineData', {}).get('data', ''))
            # first try with the picture inside is refused, as an older model might
        if shot and not state.get('refused'):
            state['refused'] = 1
            return self.out(400, {'error': {'message': 'function response parts not supported'}})
        shot = shot or sum(len(p['inlineData']['data']) for p in q['contents'][-1]['parts'] if 'inlineData' in p) if n else 0
        assert f['id'] == 'c%d' % (n - 1) and q['contents'][-2]['parts'][0]['thoughtSignature'] == 'sig'
        old = raw.count('App: ')
        log.write('--- %s step %d bytes=%d screens=%d shot=%d last=%s\n%s\n' % (task, n, len(raw), old, shot, last, scr)); log.close()
        name, args = script(task, n, scr, last)
        self.out(200, {'candidates': [{'content': {'role': 'model', 'parts': [
            {'functionCall': {'name': name, 'args': args, 'id': 'c%d' % n}, 'thoughtSignature': 'sig'}]}}],
            'usageMetadata': {'promptTokenCount': len(raw) // 4, 'candidatesTokenCount': 20}})
HTTPServer(('127.0.0.1', 8080), H).serve_forever()
