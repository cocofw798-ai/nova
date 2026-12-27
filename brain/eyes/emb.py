"""emb2.py r.pkl out.npy : every text of the lessons, read by HER OWN reader the way the phone does it: only the words in the app, 32 pieces for a goal, 20 for the rest."""
import json,gzip,numpy as np,jax,jax.numpy as jnp,time,sys,pickle,struct
from multiprocessing import Pool
from net import *
R='/home/user/nova/app/src/main/assets/brain/reader.bin'
f=open(R,'rb'); h=struct.unpack('>6i',f.read(24)); W2=[f.read(struct.unpack('>H',f.read(2))[0]).decode() for _ in range(h[4])]; V2={w:V[w] for w in W2}
def T(x): return tok(x[0],V2,x[1])
if __name__=='__main__':
    L=json.load(open('texts.json')); at={s:i for i,s in enumerate(L)}; goal=set()
    for l in gzip.open('steps.jsonl.gz','rt'): d=json.loads(l); goal.add(d['g']); goal.add(d['n'])
    with Pool(4) as p: ids=p.map(T,[(s,32 if s in goal else 20) for s in L],chunksize=2000)
    P=jax.tree.map(jnp.asarray,pickle.load(open(sys.argv[1],'rb'))['enc']); print(P['pos'].shape,len(V2),flush=True)
    import inspect; s=inspect.getsource(enc).replace('def enc','def both').replace("x=ln(x+drop(y,ks[2*i+1],pd),l['n2'])","x=ln(x+drop(y,ks[2*i+1],pd),l['n2']); half=x if i==1 else (half if i>1 else None)").replace("m=mask[:,:,None]; return (x*m).sum(1)/m.sum(1)","m=mask[:,:,None]; n=lambda v:v/jnp.linalg.norm(v,axis=1,keepdims=True); return jnp.concatenate([n((x*m).sum(1)/m.sum(1)),n((half*m).sum(1)/m.sum(1))],1)"); exec(s,globals())
    f=jax.jit(lambda i,m:both(P,i,m)); o=np.zeros((len(L),768),np.float16); order=sorted(range(len(L)),key=lambda i:len(ids[i])); t=time.time(); i=0
    while i<len(order):
        n=len(ids[order[i]]); n=min([4,6,8,10,12,16,20,24,32],key=lambda q:(q<n,q)); B=2048 if n<=8 else 1024 if n<=16 else 512
        b=[j for j in order[i:i+B] if len(ids[j])<=n]; a=np.zeros((B,n),np.int32); m=np.zeros((B,n),np.float32)
        for r,j in enumerate(b): a[r,:len(ids[j])]=ids[j]; m[r,:len(ids[j])]=1
        m[len(b):,0]=1; e=np.asarray(f(a,m)); o[b]=e[:len(b)]; i+=len(b)
    np.save(sys.argv[2],o); print('read in',round(time.time()-t),'s')
