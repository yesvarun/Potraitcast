import sys, json, time, glob, unicodedata, re, collections, soundfile as sf, sherpa_onnx as S
name = sys.argv[1]; items = json.load(open('data/list.json'))
g = lambda p: (sorted(glob.glob('model/**/' + p, recursive=True)) or [''])[0]
print([(f, __import__('os').path.getsize(f) >> 20) for f in glob.glob('model/**/*.*', recursive=True) if 'test_wavs' not in f])
N = 4
def norm(s):
    s = unicodedata.normalize('NFKC', s).lower()
    return ''.join(c for c in s if unicodedata.category(c)[0] in 'LMN')
def ed(a, b):
    p = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        q = [i]
        for j, y in enumerate(b, 1): q.append(min(p[j] + 1, q[-1] + 1, p[j-1] + (x != y)))
        p = q
    return p[-1]
tok = g('*tokens.txt'); auto = name.endswith('-auto'); online = 'nemotron' in name; slid = None
if online:
    r = S.OnlineRecognizer.from_transducer(tokens=tok, encoder=g('encoder*'+'onnx'), decoder=g('decoder*onnx'), joiner=g('joiner*onnx'), num_threads=N, decoding_method='greedy_search')
elif 'whisper' in name:
    r = S.OfflineRecognizer.from_whisper(encoder=g('*encoder.int8.onnx'), decoder=g('*decoder.int8.onnx'), tokens=tok, language='', num_threads=N)
    slid = S.SpokenLanguageIdentification(S.SpokenLanguageIdentificationConfig(whisper=S.SpokenLanguageIdentificationWhisperConfig(encoder=g('*encoder.int8.onnx'), decoder=g('*decoder.int8.onnx')), num_threads=N))
elif 'omni' in name: r = S.OfflineRecognizer.from_omnilingual_asr_ctc(model=g('model*onnx'), tokens=tok, num_threads=N)
elif 'sense' in name: r = S.OfflineRecognizer.from_sense_voice(model=g('model*onnx'), tokens=tok, num_threads=N)
elif 'cohere' in name:
    print([m for m in dir(S.OfflineRecognizer) if m.startswith('from')])
    r = S.OfflineRecognizer.from_cohere_transcribe(encoder=g('*encoder*onnx'), decoder=g('*decoder*onnx'), tokens=tok, num_threads=N)
E_ = collections.defaultdict(lambda: [0, 0, 0., 0., 0, 0]); shown = collections.Counter()
for it in items:
    a, sr = sf.read(it['wav'], dtype='float32'); k = it['lang']; t = time.time(); lid = ''
    s = r.create_stream()
    if not auto and ('nemotron' in name or 'cohere' in name or 'whisper' in name):
        s.set_option('language', k)
    s.accept_waveform(sr, a)
    if online:
        s.accept_waveform(sr, [0.] * int(sr * 1.5)); s.input_finished()
        while r.is_ready(s): r.decode_stream(s)
        h = r.get_result(s); h = h if isinstance(h, str) else h.text
    else:
        r.decode_stream(s); h = s.result.text
    dt = time.time() - t
    if slid:
        x = slid.create_stream(); x.accept_waveform(sr, a[:sr * 6]); lid = slid.compute(x)
    A, B = norm(it['ref']), norm(h); e = E_[k]
    e[0] += ed(A, B); e[1] += len(A); e[2] += dt; e[3] += len(a) / sr; e[4] += lid == k; e[5] += 1
    if shown[k] < 2: shown[k] += 1; print(f'{k} {lid}\n  REF {it["ref"]}\n  HYP {h}', flush=True)
for k, e in E_.items(): print(f'RESULT {name:22} {k} CER {100*e[0]/e[1]:5.1f}%  RTF {e[2]/e[3]:.3f}  LID {e[4]}/{e[5]}')
