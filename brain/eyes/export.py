"""expo.py P.pkl OUTDIR : her eyes for the app (pilot.bin), old steps to keep (pilot_keep.bin), and questions to check the phone's version with."""
import struct,sys,pickle,json,gzip,os,numpy as np
sys.argv=[sys.argv[0],'x','0']+sys.argv[1:]
exec(open('pilot.py').read().split("if __name__=='__main__':")[0].replace("OUT=sys.argv[1]; EP=float(sys.argv[2]); D=int(sys.argv[3]) if len(sys.argv)>3 else 192; NL=int(sys.argv[4]) if len(sys.argv)>4 else 3; LR=float(sys.argv[5]) if len(sys.argv)>5 else 6e-4","P=pickle.load(open(sys.argv[3],'rb')); D=P['ty'].shape[1]; NL=len(P['L']); LR=0"))
O=sys.argv[4]; os.makedirs(O,exist_ok=True)
mats={}; norms={}
for k in('it','gl','hs','mx','fl','bx','o','o2'): mats[k]=P[k]
for k in('ty','kd'): mats[k]=(P[k],np.zeros(D))
for k in('n0','nz'): norms[k]=P[k]
for i,l in enumerate(P['L']):
    for k in 'qkvofg': mats[f'{i}.{k}']=l[k]
    for k in('n1','n2'): norms[f'{i}.{k}']=l[k]
def q(P):
    f=lambda w:(lambda s:np.round(w/s)*s)(np.maximum(np.abs(w).max(1,keepdims=True)/127,1e-12))
    R=dict(P); 
    for k in('it','gl','hs','mx','fl','bx','o','o2'): R[k]=(f(np.asarray(P[k][0])),P[k][1])
    for k in('ty','kd'): R[k]=f(np.asarray(P[k]))
    R['L']=[{k:(f(np.asarray(v[0])),v[1]) if k in 'qkvofg' else v for k,v in l.items()} for l in P['L']]; return R
u=lambda s:struct.pack('>H',len(s))+s.encode()
with open(O+'/pilot.bin','wb') as f:
    f.write(struct.pack('>6i',0x50494c4f,D,HD,NL,E,len(mats)))
    for k,(w,b) in mats.items():
        w=np.asarray(w,np.float32); f.write(u(k)+struct.pack('>2i',*w.shape))
        for r in w: s=max(np.abs(r).max()/127,1e-12); f.write(struct.pack('>f',s)+np.round(r/s).astype(np.int8).tobytes())
        f.write(np.asarray(b,'>f4').tobytes())
    f.write(struct.pack('>i',len(norms)))
    for k,(a,b) in norms.items(): f.write(u(k)+struct.pack('>i',2*D)+np.asarray(a,'>f4').tobytes()+np.asarray(b,'>f4').tobytes())
Q=jax.tree.map(jnp.asarray,q(jax.tree.map(np.asarray,P)))
print('size',os.path.getsize(O+'/pilot.bin')); 
if len(sys.argv)<6:
    va=np.where(z['s']==1)[0]; print('practice',test(P,pr)); print('practice, one byte a number',test(Q,pr)); print('validation',test(Q,va))
# forty questions with everything in them, for the check
TX=json.load(open('texts.json')); va=np.where(z['s']==1)[0][:60]
with open(O+'/check.txt','w') as f:
    for i in va:
        pp=np.asarray(ev(Q,batch(np.array([i]))))[0]; h=[TX[k] for k in z['H'][i] if k>0]; c=lambda s:s.replace('\t',' ').replace('\n',' ')
        f.write('\t'.join(['Q',c(TX[z['G'][i]]),c(TX[z['P'][i]]),str(int(pp.argmax())),f'{pp.max():.4f}',str(int(TT[i]))]+[c(x) for x in h])+'\n')
        for k in range(CN[i]): f.write('\t'.join(['I',c(TX[z['L'][i][k]]),str(z['T'][i][k]),str(z['F'][i][k])]+[f'{v:.3f}' for v in z['B'][i][k]]+[str(z['K'][i][k])])+'\n')
