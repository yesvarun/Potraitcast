import json, subprocess
from gtts import gTTS
from vosk import Model, KaldiRecognizer, SetLogLevel
m = Model('vosk-model-small-hi-0.22')
for w in 'इशारा हेलो हैलो हे सुनो सुन चालू शुरू ओके इशारे'.split(): print('VOCAB', w, m.vosk_model_find_word(w))
print(subprocess.run('ls -lR vosk-model-small-hi-0.22 | head -45', shell=True, capture_output=True, text=True).stdout)
yes = [('hi','हेलो इशारा'),('hi','हे इशारा'),('hi','सुनो इशारा'),('hi','इशारा सुनो'),('hi','इशारा चालू हो जाओ'),('hi','इशारा शुरू'),('en','Hello Ishara'),('en','Hey Ishara'),('en','Ok Ishara'),('pa','ਹੈਲੋ ਇਸ਼ਾਰਾ'),('pa','ਸੁਣ ਇਸ਼ਾਰਾ'),('pa','ਇਸ਼ਾਰਾ ਸੁਣ')]
no = [('hi','आज पंजाब में मौसम साफ रहेगा और कल बारिश की संभावना है'),('hi','उसने आँखों से इशारा किया और चला गया'),('hi','सुनो भाई ज़रा इधर आओ'),('hi','हेलो कैसे हो आप सब लोग'),('hi','पुलिस ने इस ओर इशारा किया है कि जाँच जारी है'),('en','Hello everyone, welcome back to the channel'),('en','She asked her sister to hurry up'),('pa','ਅੱਜ ਪੰਜਾਬ ਦੇ ਕਿਸਾਨਾਂ ਨੇ ਧਰਨਾ ਦਿੱਤਾ ਅਤੇ ਸਰਕਾਰ ਨਾਲ ਗੱਲ ਕੀਤੀ'),('hi','हेलो सारा कहाँ हो'),('hi','तुम्हारा इशारा समझ गया मैं सुनो अब घर चलो')]
def pcm(l, t, i, sp):
    f = f'a{i}'
    gTTS(t, lang=l, tld='co.in').save(f+'.mp3')
    subprocess.run(['ffmpeg','-v','error','-y','-i',f+'.mp3','-af',f'atempo={sp},adelay=700,apad=pad_dur=1.2','-ar','16000','-ac','1','-f','s16le',f+'.raw'],check=True)
    return open(f+'.raw','rb').read()
P = ['हेलो इशारा','हैलो इशारा','हे इशारा','सुनो इशारा','सुन इशारा','इशारा सुनो','इशारा सुन','इशारा चालू','इशारा शुरू','ओके इशारा']
G = [None, P+['[unk]'], P+['इशारा किया','इशारा','हेलो','हैलो','सुनो','है','में','और','का','की','ने','से','[unk]']]
i = 0
for kind, L in (('YES', yes), ('NO', no)):
    for l, t in L:
        for sp in (1.0, 1.25):
            i += 1; d = pcm(l, t, i, sp)
            for gi, g in enumerate(G):
                r = KaldiRecognizer(m, 16000) if g is None else KaldiRecognizer(m, 16000, json.dumps(g, ensure_ascii=False))
                r.SetWords(True); out = []
                for k in range(0, len(d), 3200):
                    if r.AcceptWaveform(d[k:k+3200]): out.append(json.loads(r.Result()))
                out.append(json.loads(r.FinalResult()))
                print(kind, f'g{gi}', sp, l, t, '=>', ' / '.join(' '.join('%s:%.2f' % (w['word'], w['conf']) for w in o.get('result', [])) for o in out if o.get('result')))
