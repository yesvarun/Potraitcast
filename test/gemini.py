# Stands in for Gemini: checks what the app sends and answers in the same form. Its Hindi is only a marker.
import http.server, json, base64, re, time
n = 0; log = open('gemini.txt', 'w')
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def out(self, c, o): b = json.dumps(o).encode(); self.send_response(c); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_GET(self): self.out(200 if self.headers['x-goog-api-key'].startswith('AIzaTEST') else 400, {})
    def do_POST(self):
        global n; n += 1
        q = json.loads(self.rfile.read(int(self.headers['Content-Length']))); m = self.path.split('/')[-1]; p = q['contents'][0]['parts']; t = ''.join(x.get('text', '') for x in p); a = [x['inlineData'] for x in p if 'inlineData' in x]
        for i, x in enumerate(a): open(f'said_{n}_{i}.aac', 'wb').write(base64.b64decode(x['data']))
        log.write(f'{time.time():.1f} CALL {n} {m} sound={len(a)} bytes={len(json.dumps(q))} | ' + t.replace('\n', ' / ') + '\n'); log.flush()
        if n == 1: log.write(q['systemInstruction']['parts'][0]['text'] + '\n' + json.dumps(q['generationConfig']) + '\n')
        if n % 6 == 3 and 'gemini-3.5' in m: return self.out(429, dict(error=dict(message='Quota exceeded', status='RESOURCE_EXHAUSTED', details=[dict(retryDelay='7s')])))
        time.sleep(0.8); w = re.findall(r'^(\d+)\. (.*)$', t.split('Now write:')[1], re.M)
        self.out(200, dict(candidates=[dict(content=dict(parts=[dict(text=json.dumps([dict(n=int(i), t='परखी हुई पंक्ति ' + x.split(' ')[0]) for i, x in w], ensure_ascii=False))]))]))
http.server.ThreadingHTTPServer(('', 8002), H).serve_forever()
