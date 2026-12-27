"""feat.py : do the words on a button stand in the goal? Was it pressed just now? Four numbers for every button, counted, not guessed."""
import json,numpy as np,re
from net import base
STOP=set('the a an of to in on for and or is are my me i you your with at by from it this that be app apps open go tap click select button'.split())
z=dict(np.load('pack.npz')); L=json.load(open('texts.json')); W=[None]*len(L)
def ws(i):
    if W[i] is None: W[i]=[w for w in base(L[i]) if w[0].isalnum()]
    return W[i]
wt=lambda w:0 if w in STOP else min(len(w),8)
def feats(gi,hist,labs,out):
    g=ws(gi); gs=set(g); gj=' '+' '.join(g)+' '; gt=sum(wt(w) for w in gs) or 1; hs={' '.join(ws(h)[1:]) for h in hist if h>0}
    for k,l in enumerate(labs):
        if l<0: break
        w=ws(l); s=set(w); t=sum(wt(x) for x in s); m=sum(wt(x) for x in s if x in gs); j=' '.join(w)
        out[k]=(m/t if t else 0, min(1,3*m/gt), 1. if t and ' '+j+' ' in gj else 0, 1. if j and ' '.join(base_cut(l)) in hs else 0)
C={}
def base_cut(l):
    if l not in C: C[l]=[w for w in base(L[l][:50]) if w[0].isalnum()]
    return C[l]
n=len(z['G']); X=np.zeros((2,n,64,4),np.float32)
for r in range(n):
    feats(z['G'][r],z['H'][r],z['L'][r],X[0,r]); feats(z['N'][r],[],z['L'][r],X[1,r])
np.save('feat.npy',X.astype(np.float16)); t=z['t']<64
i=np.where(t)[0]; right=X[0][i,z['t'][i]]; al=X[0][i][z['L'][i]>=0]; print('right buttons',right.mean(0),'all buttons',al.mean(0))
p=open('pilot.py').read()
for a,b in [("rg=np.random.default_rng(1)\n","rg=np.random.default_rng(1); E=EM.shape[1]; FX=np.load('feat.npy')\n"),("'it':(r(384,D)","'it':(r(E,D)"),("'gl':(r(384,D)","'gl':(r(E,D)"),("'hs':(r(384,D)","'hs':(r(E,D)"),("'mx':(r(384,D)","'mx':(r(E,D)"),("'fl':(r(10,D)","'fl':(r(14,D)"),
 ("    L=z['L'][ix][:,:M];","    fx=FX[0][ix][:,:M].astype(np.float32)\n    if train: fx[u]=FX[1][ix[u]][:,:M]\n    L=z['L'][ix][:,:M];"),("'fl':((z['F'][ix][:,:M,None]&bits)>0).astype(np.float32)","'fl':np.concatenate([((z['F'][ix][:,:M,None]&bits)>0).astype(np.float32),fx],-1)"),
 ("if k>=steps: break","if k>=steps or k>=int(os.environ.get('STOP','999999')): break"),("    while k<steps:","    while k<min(steps,int(os.environ.get('STOP','999999'))):")]:
    assert p.count(a)==1,(p.count(a),a); p=p.replace(a,b)
open('pilot.py','w').write(p)
