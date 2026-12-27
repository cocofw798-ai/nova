"""pack.py : the lessons as numbers."""
import json,gzip,numpy as np
MAX=64;HIST=5
st={s:i for i,s in enumerate(json.load(open('texts.json')))}
sp=json.load(open('splits.json')); sub=json.load(open('sub.json')); tr=set(sp['train']); va=set(sp['validation'])
G=[];N=[];P=[];Hh=[];Lb=[];Ty=[];Fl=[];Bx=[];Pk=[];Tg=[];Sp=[];E=[];St=[]
for l in gzip.open('steps.jsonl.gz','rt'):
    d=json.loads(l); I=d['I']; n=len(I); t=d['t']
    G.append(st[d['g']]);N.append(st[d['n']]);P.append(st[d['p'].split('.')[-1] if d['p'] else '']); h=[st[x] for x in d['h']]; Hh.append([0]*(HIST-len(h))+h)
    Lb.append([st[x[0]] for x in I]+[-1]*(MAX-n)); Ty.append([x[1] for x in I]+[0]*(MAX-n)); Fl.append([x[2] for x in I]+[0]*(MAX-n)); Bx.append([x[3:7] for x in I]+[[0]*4]*(MAX-n)); Pk.append([x[7] for x in I]+[0]*(MAX-n))
    Tg.append(t if t>=0 else MAX-1-t); E.append(d['e']); St.append(d['i']); e=d['e']
    Sp.append(0 if e in tr else 1 if e in va else 2)
S={k:set(v) for k,v in sub.items()}
q=np.array([[int(e in S[k]) for k in('IDD','task_unseen','app_unseen','category_unseen')] for e in E],np.int8)
np.savez('pack.npz',G=np.array(G,np.int32),N=np.array(N,np.int32),P=np.array(P,np.int32),H=np.array(Hh,np.int32),L=np.array(Lb,np.int32),T=np.array(Ty,np.int8),F=np.array(Fl,np.int16),B=np.array(Bx,np.float32),K=np.array(Pk,np.int8),t=np.array(Tg,np.int16),s=np.array(Sp,np.int8),q=q,e=np.array(E,np.int32),i=np.array(St,np.int16))
print(len(G),np.bincount(Sp))
