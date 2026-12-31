# First 15 clips per language of the public FLEURS dev set (CC BY 4.0).
import urllib.request, tarfile, csv, io, os, json
L = dict(ko='ko_kr', ja='ja_jp', zh='cmn_hans_cn', es='es_419', fr='fr_fr', de='de_de', it='it_it', pt='pt_br', ru='ru_ru', tr='tr_tr',
         ar='ar_eg', fa='fa_ir', ur='ur_pk', ta='ta_in', te='te_in', ml='ml_in', kn='kn_in', bn='bn_in', pa='pa_in', hi='hi_in', en='en_us')
B = 'https://huggingface.co/datasets/google/fleurs/resolve/main/data/'
out = []
for k, v in L.items():
    t = urllib.request.urlopen(B + v + '/dev.tsv').read().decode()
    ref = {r[1]: r[2] for r in csv.reader(io.StringIO(t), delimiter='\t', quoting=csv.QUOTE_NONE) if len(r) > 3}
    n = 0; os.makedirs('data/' + k, exist_ok=True)
    with tarfile.open(fileobj=urllib.request.urlopen(B + v + '/audio/dev.tar.gz'), mode='r|gz') as z:
        for m in z:
            b = os.path.basename(m.name)
            if m.isfile() and b in ref:
                p = f'data/{k}/{n}.wav'; open(p, 'wb').write(z.extractfile(m).read())
                out.append(dict(lang=k, wav=p, ref=ref[b])); n += 1
                if n == 15: break
    print(k, n, flush=True)
json.dump(out, open('data/list.json', 'w'), ensure_ascii=False)
