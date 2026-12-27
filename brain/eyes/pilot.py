"""pilot.py OUT EPOCHS [D LAYERS LR] : learns what a person would do next: which button, or scroll, type, back, open an app, done."""
import numpy as np,jax,jax.numpy as jnp,optax,sys,time,pickle,os
OUT=sys.argv[1]; EP=float(sys.argv[2]); D=int(sys.argv[3]) if len(sys.argv)>3 else 192; NL=int(sys.argv[4]) if len(sys.argv)>4 else 3; LR=float(sys.argv[5]) if len(sys.argv)>5 else 6e-4
MAX=64;HI=5;NA=8;HD=6;BS=64
z=dict(np.load('pack.npz')); EM=np.load(os.environ.get('EMB','emb.npy')); rg=np.random.default_rng(1); E=EM.shape[1]; FX=np.load('feat.npy')
tr=np.where(z['s']==0)[0]; ep=np.unique(z['e'][tr]); rg.shuffle(ep); hold=set(ep[:400].tolist()); isp=np.array([e in hold for e in z['e'][tr]]); pr=tr[isp]; tr=tr[~isp]
def init(k):
    r=lambda *s:jnp.asarray(rg.normal(0,1/np.sqrt(s[0]),s),jnp.float32); o=lambda n:(jnp.ones(n),jnp.zeros(n))
    p={'it':(r(E,D),jnp.zeros(D)),'gl':(r(E,D),jnp.zeros(D)),'hs':(r(E,D),jnp.zeros(D)),'mx':(r(E,D),jnp.zeros(D)),'ty':r(10,D)*.3,'fl':(r(14,D),jnp.zeros(D)),'bx':(r(8,D),jnp.zeros(D)),'kd':jnp.asarray(rg.normal(0,.02,(3+HI+NA,D)),jnp.float32),'n0':o(D),'L':[],'nz':o(D),'o':(r(D,1),jnp.zeros(1)),'o2':(r(D,D),jnp.zeros(D))}
    for _ in range(NL): p['L'].append({'q':(r(D,D),jnp.zeros(D)),'k':(r(D,D),jnp.zeros(D)),'v':(r(D,D),jnp.zeros(D)),'o':(r(D,D),jnp.zeros(D)),'f':(r(D,4*D),jnp.zeros(4*D)),'g':(r(4*D,D)*.5,jnp.zeros(D)),'n1':o(D),'n2':o(D)})
    return p
ln=lambda x,w:(x-x.mean(-1,keepdims=True))/jnp.sqrt(x.var(-1,keepdims=True)+1e-5)*w[0]+w[1]
A=lambda x,w:x@w[0]+w[1]
def fwd(p,b,r=None,pd=.1):
    dr=(lambda x,i:x) if r is None else (lambda x,i:x*jax.random.bernoulli(jax.random.fold_in(r,i),1-pd,x.shape)/(1-pd))
    g,a,h,l,ty,fl,bx,m,hm=(b[k] for k in('g','a','h','l','ty','fl','bx','m','hm')); B=g.shape[0]
    x=A(l,p['it'])+A(l*g[:,None]*19.6,p['mx'])+p['ty'][ty]+A(fl,p['fl'])+A(bx,p['bx'])
    sc=(l*g[:,None]).sum(-1)
    top=jnp.concatenate([(A(g,p['gl'])+p['kd'][0])[:,None],(A(a,p['hs'])+p['kd'][1])[:,None],A(h,p['hs'])+p['kd'][3:3+HI]],1)
    ac=jnp.broadcast_to(p['kd'][3+HI:],(B,NA,D))+A(g,p['gl'])[:,None]*.5
    x=ln(jnp.concatenate([top,ac,x],1),p['n0']); x=dr(x,99); mk=jnp.concatenate([jnp.ones((B,2)),hm,jnp.ones((B,NA)),m],1); neg=(1-mk)[:,None,None]*-1e9; T=x.shape[1]
    for i,q in enumerate(p['L']):
        y=ln(x,q['n1']); s=lambda k:A(y,q[k]).reshape(B,T,HD,D//HD).transpose(0,2,1,3)
        t=jax.nn.softmax(s('q')@s('k').transpose(0,1,3,2)/np.sqrt(D//HD)+neg); x=x+dr(A((t@s('v')).transpose(0,2,1,3).reshape(B,T,D),q['o']),2*i)
        x=x+dr(A(jax.nn.relu(A(ln(x,q['n2']),q['f'])),q['g']),2*i+1)
    x=ln(x,p['nz']); s=A(jax.nn.relu(A(x,p['o2'])),p['o'])[...,0]; c=2+HI
    return jnp.concatenate([s[:,c:c+NA],jnp.where(m>0,s[:,c+NA:],-1e9)],1)   # the eight other things, then the buttons
bits=(1<<np.arange(10))
def size(n): return 16 if n<=16 else 28 if n<=28 else 44 if n<=44 else MAX
CN=(z['L']>=0).sum(1); SZ=np.array([size(n) for n in CN])
def batch(ix,train=False,M=MAX):
    g=EM[z['G'][ix]].astype(np.float32); h=z['H'][ix]; hh=h.copy()
    if train: # now and then a small instruction instead of the whole goal
        u=rg.random(len(ix))<.15; g[u]=EM[z['N'][ix][u]]; hh[u]=0
    fx=FX[0][ix][:,:M].astype(np.float32)
    if train: fx[u]=FX[1][ix[u]][:,:M]
    L=z['L'][ix][:,:M]; m=(L>=0).astype(np.float32); B=z['B'][ix][:,:M]
    bx=np.concatenate([B,(B[...,:1]+B[...,2:3])/2,(B[...,1:2]+B[...,3:4])/2,B[...,2:3]-B[...,:1],B[...,3:4]-B[...,1:2]],-1)
    return {'g':g,'a':EM[z['P'][ix]].astype(np.float32),'h':EM[hh].astype(np.float32),'hm':(hh>0).astype(np.float32),'l':EM[np.maximum(L,0)].astype(np.float32)*m[...,None],'ty':z['T'][ix][:,:M].astype(np.int32),'fl':np.concatenate([((z['F'][ix][:,:M,None]&bits)>0).astype(np.float32),fx],-1),'bx':bx.astype(np.float32),'m':m}
ev=jax.jit(lambda p,b:jax.nn.softmax(fwd(p,b)))
TT=np.where(z['t']>=MAX,z['t']-MAX,z['t']+NA).astype(np.int32)
def test(p,ix,full=False):
    b=np.zeros(len(ix),np.int32); c=np.zeros(len(ix),np.float32)
    for M in np.unique(SZ[ix]):
        w=np.where(SZ[ix]==M)[0]
        for i in range(0,len(w),256):
            j=w[i:i+256]; q=np.pad(ix[j],(0,256-len(j)),mode='edge'); P=np.asarray(ev(p,batch(q,M=int(M))))[:len(j)]; b[j]=P.argmax(1); c[j]=P.max(1)
    t=TT[ix]; ok=b==t; r=f"right {ok.mean()*100:.1f}% (buttons {ok[t>=NA].mean()*100:.1f}%, other {ok[t<NA].mean()*100:.1f}%)"
    for q in(.5,.7,.9): r+=f" | sure>{q}: {(c>q).mean()*100:.0f}% of steps, {ok[c>q].mean()*100:.1f}% right"
    return (r,ok,c,b) if full else r
if __name__=='__main__':
    p=init(0); steps=int(EP*len(tr)/BS); sch=optax.warmup_cosine_decay_schedule(0,LR,300,steps,LR*.03); op=optax.chain(optax.clip_by_global_norm(1.),optax.adamw(sch,weight_decay=.05)); o=op.init(p); avg=p
    print(sum(x.size for x in jax.tree.leaves(p)),'numbers,',len(tr),'lessons,',steps,'steps',flush=True)
    @jax.jit
    def step(p,o,avg,b,t,r):
        def L(p): lp=jax.nn.log_softmax(fwd(p,b,r)); return -(.95*jnp.take_along_axis(lp,t[:,None],1)[:,0]).mean()-.05*(jnp.where(lp>-1e8,lp,0).sum(1)/(lp>-1e8).sum(1)).mean()
        l,g=jax.value_and_grad(L)(p); u,o=op.update(g,o,p); p=optax.apply_updates(p,u); return p,o,jax.tree.map(lambda a,b:a*.998+b*.002,avg,p),l
    k=0; t0=time.time(); key=jax.random.PRNGKey(0); tot=0
    while k<min(steps,int(os.environ.get('STOP','999999'))):
        BB=[]
        for M in (16,28,44,MAX):
            w=tr[SZ[tr]==M]; rg.shuffle(w); BB+=[(M,w[i:i+BS]) for i in range(0,len(w)-BS+1,BS)]
        BB=[BB[i] for i in rg.permutation(len(BB))]
        for M,ix in BB:
            M=int(M); ix=np.asarray(ix); key,r=jax.random.split(key); p,o,avg,l=step(p,o,avg,batch(ix,True,M),jnp.asarray(TT[ix]),r); tot+=float(l) if k%20==0 else 0; k+=1
            if k in(200,) or k%1000==0 or k==steps: print(f'{k} {time.time()-t0:.0f}s loss {tot/50:.3f} practice: {test(avg if k>1500 else p,pr)}',flush=True); tot=0; pickle.dump(jax.tree.map(np.asarray,avg),open(OUT,'wb'))
            if k>=steps or k>=int(os.environ.get('STOP','999999')): break
