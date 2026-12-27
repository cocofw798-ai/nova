"""train.py LAYERS ROUNDS RATE out [part] : teaches the small reader her lessons. PART=1 is the first half of the year, PART=2 goes on from its last photo (with more lessons, if there are)."""
import glob
import sys,time,random,numpy as np,jax,jax.numpy as jnp,optax,pickle,os
from net import *
L,EP,LR,OUT=int(sys.argv[1]),float(sys.argv[2]),float(sys.argv[3]),sys.argv[4]; T=20; BS=64; random.seed(3); np.random.seed(3)
names=open(D+'/names.txt').read().split('\n'); N={n:i for i,n in enumerate(names)}
rd=lambda f:[(N[a],b) for a,b in (l.rstrip('\n').split('\t') for l in open(D+'/'+f) if '\t' in l) if a in N]
base_,books=rd('lines.tsv'),rd('books.tsv'); prac=rd('practice.tsv')+rd('practice2.tsv'); print(len(base_),len(books),len(prac),flush=True)
ROW=["qwertyuiop","asdfghjkl","zxcvbnm"]
def sloppy(s):
    w=s.split(' '); at=[i for i,x in enumerate(w) if len(x)>3 and x.isalpha()]
    for i in random.sample(at,min(len(at),1+(random.random()<.3))):
        x=list(w[i]);k=random.randint(1,len(x)-2);z=random.randrange(4)
        if z==0:x.pop(k)
        elif z==1:x.insert(k,x[k])
        elif z==2:x[k],x[k+1]=x[k+1],x[k]
        else:
            r=next((r for r in ROW if x[k].lower() in r),None)
            if r:x[k]=r[max(0,r.index(x[k].lower())-1)]
        w[i]=''.join(x)
    return ' '.join(w)
PRE=["hey","hey nova","ok","um","please","can you","could you","yo","nova","pls","can you please","hi"];POST=["please","pls","thanks","for me","real quick","now","lol","if you don't mind","right now","asap","nova"]
def wrap(s): return (random.choice(PRE)+' ' if random.random()<.5 else '')+s.rstrip('.!')+(' '+random.choice(POST) if random.random()<.6 else '')
oth=N['other']
def arr(ts):
    i=np.zeros((len(ts),T),np.int32)
    n=0
    for k,s in enumerate(ts): t=tok(s,n=T); i[k,:len(t)]=t; n=max(n,len(t))
    i=i[:,:next(x for x in (8,11,14,20) if n<=x)]; return i,(i>0).astype(np.float32)
p={'enc':weights(L),'o':(jax.random.normal(jax.random.PRNGKey(1),(384,len(names)))*.02,jnp.zeros(len(names)))}
PART=os.environ.get('PART','0'); had=0
if PART=='2': last=max(glob.glob(D+'/r_*.pkl'),key=lambda f:int(f.split('_')[-1][:-4])); had=int(last.split('_')[-1][:-4]); p=jax.tree.map(jnp.asarray,pickle.load(open(last,'rb'))); random.seed(4)
steps=int(EP*(len(base_)+2*len(books))/BS); sch={'0':lambda:optax.warmup_cosine_decay_schedule(0,LR,steps//12,steps,LR*.02),'1':lambda:optax.join_schedules([optax.linear_schedule(0,LR,300),optax.constant_schedule(LR)],[300]),'2':lambda:optax.join_schedules([optax.linear_schedule(LR*.2,LR,100),optax.cosine_decay_schedule(LR,steps-100,.02)],[100])}[PART]()
tx=optax.multi_transform({'e':optax.adamw(sch,weight_decay=.01),'h':optax.adamw(lambda s:sch(s)*10,weight_decay=.01)},{'enc':jax.tree.map(lambda _:'e',p['enc']),'o':('h','h')}); st=tx.init(p)
def loss(p,i,m,y,r):
    a,b=jax.random.split(r); e=drop(enc(p['enc'],i,m,a),b,.1); q=jax.nn.log_softmax(e@p['o'][0]+p['o'][1]); return -jnp.take_along_axis(q,y[:,None],1).mean()
@jax.jit
def step(p,st,i,m,y,r): l,g=jax.value_and_grad(loss)(p,i,m,y,r); g,_=optax.clip_by_global_norm(1.).update(g,optax.EmptyState()); u,st=tx.update(g,st,p); return optax.apply_updates(p,u),st,l
@jax.jit
def pred(p,i,m): e=enc(p['enc'],i,m); return jax.nn.softmax(e@p['o'][0]+p['o'][1]),e
def test(p,rows):
    Q=[]
    for k in range(0,len(rows),256): i,m=arr([s for _,s in rows[k:k+256]]+['x']*max(0,256-len(rows[k:k+256]))); Q.append(np.array(pred(p,i,m)[0])[:len(rows[k:k+256])])
    return np.concatenate(Q)
def show(Q,rows,tag):
    y=np.array([a for a,_ in rows]); g=Q.argmax(1); c=Q.max(1); job=y!=oth; o=f'{tag} understood {(g==y).mean()*100:.1f}%'
    for t in (.8,.9,.95): d=(g!=oth)&(c>=t); o+=f' | @{t}: alone {(d&(g==y)).sum()/job.sum()*100:.1f}% wrong {(d&(g!=y)).sum()} of {d.sum()}'
    print(o,flush=True)
if __name__=='__main__':
    snap={} if had else {0:0,15:1000,62:4000,250:16000,1000:64000,2000:128000}
    def photo(n): pickle.dump(jax.tree.map(np.asarray,p),open(f'{D}/r_{n}.pkl','wb'))
    had or photo(0); t0=time.time(); key=jax.random.PRNGKey(5); k=0; ep=0
    while k<steps:
        ep+=1; data=base_+books+[(a,sloppy(b) if random.random()<.5 else wrap(b) if a!=oth else b) for a,b in books]; random.shuffle(data); data=[x for q in range(0,len(data),BS*40) for x in sorted(data[q:q+BS*40],key=lambda x:len(x[1]))]; zs=list(range(0,len(data)-BS+1,BS)); random.shuffle(zs)
        for z in zs:
            b=data[z:z+BS]; i,m=arr([s for _,s in b]); key,r=jax.random.split(key); p,st,l=step(p,st,i,m,jnp.array([a for a,_ in b]),r); k+=1
            if k in snap: photo(snap[k])
            if k==200: print(f'{200/(time.time()-t0):.1f} steps/s incl. start, {steps} steps',flush=True)
            if k>=steps: break
        show(test(p,prac),prac,f'{sys.argv[4]} round {ep} {time.time()-t0:.0f}s')
    photo(had+k*BS)
