"""learn.py P.pkl tune|exam : does she get better in an app by herself, from the jobs she saw there? Same sums as Pilot.lesson on the phone.
tune: held-back training jobs (to choose the settings). exam: sealed jobs in apps nobody ever showed her."""
import sys,pickle,json,collections,numpy as np
A0=sys.argv; sys.argv=['x','x','0']; Pf=A0[1]; mode=A0[2]
src=open('pilot.py').read().split("if __name__=='__main__':")[0]; P=pickle.load(open(Pf,'rb')); 
exec(src.replace("OUT=sys.argv[1]; EP=float(sys.argv[2]); D=int(sys.argv[3]) if len(sys.argv)>3 else 192; NL=int(sys.argv[4]) if len(sys.argv)>4 else 3; LR=float(sys.argv[5]) if len(sys.argv)>5 else 6e-4","D=P['ty'].shape[1]; NL=len(P['L'])"))
FW=src[src.index('def fwd'):src.index('bits=')].replace('def fwd','def look').replace("x=ln(x,p['nz']); s=A(jax.nn.relu(A(x,p['o2'])),p['o'])[...,0]; c=2+HI","x=ln(x,p['nz']); return jax.nn.relu(A(x,p['o2']))[:,2+HI:]"); exec(FW[:FW.index('    return jnp.concatenate([s[:,c')] if '    return jnp.concatenate([s[:,c' in FW else FW)
lk=jax.jit(look); O=np.asarray(P['o'][0])[:,0]
def marks(ix):
    out={}
    for M in np.unique(SZ[ix]):
        w=ix[SZ[ix]==M]
        for i in range(0,len(w),128):
            j=w[i:i+128]; m=np.asarray(lk(P,batch(np.pad(j,(0,128-len(j)),mode='edge'),M=int(M))))
            for r,k in enumerate(j): out[k]=m[r][:NA+CN[k]].copy()
    return out
def pack(ks,mk): n=max(len(mk[k]) for k in ks); X=np.zeros((len(ks),n,D),np.float32); m=np.zeros((len(ks),n),bool); 
def pack(ks,mk):
    n=max(len(mk[k]) for k in ks); X=np.zeros((len(ks),n,D),np.float32); m=np.zeros((len(ks),n),bool)
    for r,k in enumerate(ks): X[r,:len(mk[k])]=mk[k]; m[r,:len(mk[k])]=1
    return X,m,TT[ks]
def pr_(S_,mine): X,m,t=S_; s=np.where(m,X@(O+mine),-1e9); s-=s.max(1,keepdims=True); e=np.exp(s); return e/e.sum(1,keepdims=True)
def right(S_,mine): return pr_(S_,mine).argmax(1)==S_[2]
def lesson(new,keep,rate,hold,rounds=30,cost=.01):
    n=len(new[2]); k=min(1,n/len(keep[2])); W=n+k*len(keep[2]); mine=np.zeros(D,np.float32); fast=np.zeros(D,np.float32)
    for _ in range(rounds):
        g=0
        for S_,w in((new,1),(keep,k)): p=pr_(S_,mine); p[np.arange(len(p)),S_[2]]-=1; g=g+w*np.einsum('nk,nkd->d',p,S_[0])
        fast=.8*fast-rate*(g/W+hold*mine); mine=mine+fast
    return mine if right(keep,mine).mean()>=right(keep,mine*0).mean()-cost else None
st=[json.loads(l)['p'] for l in __import__('gzip').open('steps.jsonl.gz','rt')]
E_=z['e']; q=np.random.default_rng(5); eps=np.unique(E_[pr]); q.shuffle(eps); kp=set(eps[:100].tolist()); keep=np.array([i for i in pr if E_[i] in kp])[:160]
import zlib
unseen=np.where((z['s']==2)&(z['q'][:,2]==1))[0]; ap_of={}
for i in unseen:
    if st[i] not in('com.google.android.apps.nexuslauncher','android',''): ap_of.setdefault(E_[i],collections.Counter())[st[i]]+=1
half={e:zlib.crc32(c.most_common(1)[0][0].encode())%2 for e,c in ap_of.items()}   # whole apps go to one side
if mode=='tune': ix=np.array([i for i in pr if E_[i] not in kp])
else: ix=np.array([i for i in unseen if half.get(E_[i],0)==(0 if mode=='dev' else 1)])
SKIP={'com.google.android.apps.nexuslauncher','android',''}
mk=marks(np.concatenate([keep,ix])); K=pack(keep,mk); by=collections.defaultdict(lambda:collections.defaultdict(list))
for i in ix:
    if st[i] not in SKIP: by[st[i]][E_[i]].append(i)
apps={a:e for a,e in by.items() if len(e)>=(4 if mode=='tune' else 6)}; print(len(apps),'apps',sum(len(e) for e in apps.values()),'jobs')
def sim(rate,hold,rep=3,frac=.5):
    b=a=n=0; q=np.random.default_rng(1); ks=[]; sb=sa=nb=na_=0
    for _ in range(rep):
        for ap,e in apps.items():
            l=list(e); q.shuffle(l); c=max(2,int(len(l)*frac)); new=[i for x in l[:c] for i in e[x]]; t=[i for x in l[c:] for i in e[x]]
            if not t: continue
            m=lesson(pack(new,mk),K,rate,hold); m=np.zeros(D,np.float32) if m is None else m; T_=pack(t,mk); r0=right(T_,m*0); r1=right(T_,m); b+=r0.sum(); a+=r1.sum(); n+=len(t); ks.append(right(K,m).mean()-right(K,m*0).mean())
    return f"before {b/n*100:.1f}% after {a/n*100:.1f}% ({n} steps), what she knew: {np.mean(ks)*100:+.1f}"
if mode in('tune','dev'):
    for rate in(.01,.03,.1,.3):
        for hold in(.003,.03): print(rate,hold,sim(rate,hold),flush=True)
else: print('sealed, apps nobody showed her:',sim(float(A0[3]),float(A0[4]),1))
