"""prep.py : turns the people's jobs into lessons: a goal, what was done so far, a screen, and what the person did next."""
import json,gzip,glob,numpy as np,random,sys,re
from multiprocessing import Pool
MAX=64; HIST=5; TYPES=['Text','Image','Button','Field','Box','List','Toggle','Slider','WebView','other']; TI={t:i for i,t in enumerate(TYPES)}; FL='thisScufdp'
ACT=['scroll down','scroll up','scroll left','scroll right','type','back','open','done']
def items(E,W,H):
    """[label, type, flags, l,t,r,b, pickable]"""
    I=[]; A=W*H
    for k,e in enumerate(E):
        ty,tx,ds,nm,hint,fl,l,t,r,b=e[:10]; vid=e[10] if len(e)>10 else ''
        I.append([k,ty,tx,ds,nm,hint,fl,max(l,0),max(t,0),min(r,W),min(b,H),vid,[]])
    act=[x for x in I if any(c in x[6] for c in 'thcui')]; act.sort(key=lambda x:(x[9]-x[7])*(x[10]-x[8])); aid={x[0] for x in act}; out=[]; home={}
    for x in I:
        if x[0] in aid: continue
        if not x[2] and not x[3]:
            continue
        cx,cy=(x[7]+x[9])/2,(x[8]+x[10])/2
        for a in act:
            if a[7]<=cx<=a[9] and a[8]<=cy<=a[10]:
                if (a[9]-a[7])*(a[10]-a[8])<.6*A: a[12].append(x[2] or x[3]); home[x[0]]=a[0]
                break
    for x in I:
        if x[0] in home or x[0] not in aid and not x[2] and not x[3]: continue
        big=(x[9]-x[7])*(x[10]-x[8])>=.6*A
        if x[0] in aid and big and not x[2] and not x[3]: continue
        ps=[]
        for s in [x[2],x[3],x[4] if not x[12] else '',x[5]]+x[12][:5]:
            s=s.strip()
            if s and all(s.lower()!=q.lower() for q in ps): ps.append(s)
        lab=', '.join(ps)[:90] or x[11]
        out.append([lab,TI.get(x[1],9),sum(1<<i for i,c in enumerate(FL) if c in x[6]),x[7],x[8],x[9],x[10],int(x[0] in aid)])
    if len(out)>MAX:
        keep=sorted(range(len(out)),key=lambda i:(-out[i][7],i))[:MAX]; out=[out[i] for i in sorted(keep)]
    return out
def hit(I,x,y):
    c=[(-(a[7]),(a[5]-a[3])*(a[6]-a[4]),i) for i,a in enumerate(I) if a[3]<=x<=a[5] and a[4]<=y<=a[6]]
    if c: return min(c)[2]
    c=[(max(a[3]-x,x-a[5],0)+max(a[4]-y,y-a[6],0),i) for i,a in enumerate(I) if a[7]]
    if c and min(c)[0]<30: return min(c)[1]
    return -1
def part(f):
    R=[]
    for l in gzip.open(f,'rt'):
        d=json.loads(l); W,H=d['W'],d['H']; h=[]; n=d['n']
        for i,s in enumerate(d['s']):
            a=d['a'][i] if i<len(d['a']) else {'action_type':'done'}; k=a['action_type']
            if k=='wait': continue
            I=items(s[1],W,H) if s else []; tgt=None; say=''; arg=''
            if k in('click','long_press'):
                j=hit(I,a['x'],a['y']) if I else -1
                if j>=0: tgt=j; say=('tapped ' if k=='click' else 'held ')+(I[j][0][:50] or 'a button')
                else: say='tapped something'
            elif k=='scroll': tgt=-1-ACT.index('scroll '+a['direction']); say='scrolled '+a['direction']
            elif k=='input_text': tgt=-1-ACT.index('type'); arg=a['text']; say='typed '+arg[:50]
            elif k=='navigate_back': tgt=-1-ACT.index('back'); say='went back'
            elif k=='open_app': tgt=-1-ACT.index('open'); arg=a['app_name']; say='opened '+arg
            elif k=='done': tgt=-1-ACT.index('done')
            elif k=='navigate_home': say='went home'
            if tgt is not None and I: R.append({'e':d['id'],'i':i,'g':' '.join(d['g'].split())[:300],'p':s[0],'h':h[-HIST:],'I':[[x[0],x[1],x[2],round(x[3]/W,3),round(x[4]/H,3),round(x[5]/W,3),round(x[6]/H,3),x[7]] for x in I],'t':tgt,'a':arg,'n':n[i] if i<len(n) else ''})
            if say: h=h+[say]
    return R
if __name__=='__main__':
    fs=sorted(glob.glob('out/s*.jsonl.gz')); 
    with Pool(4) as p, gzip.open('steps.jsonl.gz','wt',compresslevel=3) as o:
        k=0
        for R in p.imap(part,fs):
            for r in R: o.write(json.dumps(r,ensure_ascii=False)+'\n'); k+=1
    print(k,'steps')
