import re,sys
name=None; rows=[]; sec=[]
for l in open(sys.argv[1],errors='replace'):
    m=re.match(r'\s*(\d+\.\d+)\s+\d+\s+\d+ (\w) (\S+?)\s*: (.*)',l)
    if not m: continue
    t,lv,tag,msg=float(m[1]),m[2],m[3],m[4]
    if msg.startswith('== '): sec.append((msg[3:],t,[],[])); continue
    if not sec: continue
    if tag=='SmoothWheel' and msg.startswith('y '): sec[-1][2].append((t,int(msg[2:])))
    else: sec[-1][3].append(tag[:12]+' '+msg)
prev=None
for n,t0,ys,o in sec:
    if ys:
        start=prev if prev is not None else ys[0][1]
        gaps=[(b[0]-a[0])*1000 for a,b in zip(ys,ys[1:])]
        steps=[b[1]-a[1] for a,b in zip([(0,start)]+ys,ys)]
        print(f"{n:18} moved {ys[-1][1]-start:6}px in {(ys[-1][0]-ys[0][0])*1000:5.0f}ms frames={len(ys):3} maxstep={max(map(abs,steps))} gaps>40ms={[round(g) for g in gaps if g>40]}")
        print("   steps", steps[:90])
        prev=ys[-1][1]
    else: print(f"{n:18} no movement")
    for x in o[:14]: print("   *",x)

if '--check' in sys.argv:
    # 3 lines = 60dp at 2.625 px/dp = 157 px, at 80 dp/s
    ok=True
    for n,t0,ys,o in sec:
        if n!='one-click': continue
        d=max(y for _,y in ys)-min(y for _,y in ys) if ys else 0; ms=(ys[-1][0]-ys[0][0])*1000 if ys else 0
        back=min([b[1]-a[1] for a,b in zip(ys,ys[1:])] or [0]); good=120<=d<=175 and ms>=600 and back>=-2
        print('CHECK one-click distance',d,'px, duration',round(ms),'ms, backward step',back,'OK' if good else 'FAILED: too long or too quick'); ok&=good
    sys.exit(0 if ok else 1)
