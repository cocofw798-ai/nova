"""quiz.py P.pkl out.json : 80 sealed screens for her and for the AIs. The same goal, the same screen, the same past steps. Half of them in apps nobody showed her (only the half that wasn't given up)."""
import sys; ARG=list(sys.argv); sys.argv=["x",ARG[1],"dev"]; s=open('learn.py').read(); s=s[:s.index("SKIP=")]; exec(s)
q=np.random.default_rng(77); sealed=np.array([i for i in unseen if half.get(E_[i],0)==1 and i>=0]); other=np.where((z['s']==2)&(z['q'][:,2]==0))[0]
one=lambda l,n:(lambda p:[p[k] for k in np.unique(E_[p],return_index=True)[1]][:n])(q.permutation(l[(CN[l]<=40)]))   # one step per job at most
pick=np.array(one(sealed,10**6)); pick=q.permutation(pick)[:40]; p2=q.permutation(np.array(one(other,10**6)))[:40]; ix=np.concatenate([pick,p2]); TX=json.load(open('texts.json')); OT=['scroll down','scroll up','scroll left','scroll right','type','back','open app','done']
r,ok,c,b=test(P,ix,True); print('her:',r,'| unseen apps',ok[:40].mean(),'others',ok[40:].mean())
KT="Text Image Button Field Toggle List Box Other X Y".split()
json.dump([{'goal':TX[z['G'][i]],'app':TX[z['P'][i]],'done':[TX[k] for k in z['H'][i] if k>0],'items':[[TX[z['L'][i][k]],bool(z['K'][i][k]),[round(float(v),2) for v in z['B'][i][k]]] for k in range(CN[i])],'right':int(TT[i]),'her':int(b[n]),'unseen':bool(n<40)} for n,i in enumerate(ix)],open(ARG[2],'w'),ensure_ascii=False)
