"""export.py name out : packs the reader and its own decision head for the phone (one byte a number)."""
import sys,pickle,struct,numpy as np
from net import *
p=pickle.load(open(f'{D}/{sys.argv[1]}.pkl','rb')); e=p['enc']; names=open(D+'/names.txt').read().split('\n')
use=set(range(0,0)); 
for f in ('lines.tsv','books.tsv'):
    for l in open(D+'/'+f): 
        if '\t' in l: use.update(tok(l.rstrip('\n').split('\t')[1],n=24))
common=[i for i,w in enumerate(VOC) if i>=999 and i<20000 and re.fullmatch(r'(##)?[a-z0-9]+',w)]
chars=[i for i,w in enumerate(VOC) if re.fullmatch(r"(##)?[\x21-\x7e]",w)]
ids=sorted(use|set(common)|set(chars)|{V[x] for x in('[UNK]','[CLS]','[SEP]')})
o=open(sys.argv[2],'wb'); W=lambda f,*a:o.write(struct.pack('>'+f,*a))
dim=384; far=24
W('6i',0x4e4f5641,dim,12,len(e['L']),len(ids),far)
for i in ids: b=VOC[i].encode(); W('H',len(b)); o.write(b)
fl=lambda x:o.write(np.asarray(x,'>f4').tobytes())
def rows(m):
    m=np.asarray(m)
    for r in m: k=float(np.abs(r).max())/127 or 1e-9; W('f',k); o.write(np.clip(np.round(r/k),-127,127).astype(np.int8).tobytes())
mat=lambda w:(rows(w[0]),fl(w[1]))
rows(e['emb'][ids]); [fl(r) for r in (np.asarray(e['pos'])[:far]+np.asarray(e['typ']))]; fl(e['ln'][0]); fl(e['ln'][1]); W('i',e['L'][0]['f'][0].shape[1])
for l in e['L']:
    for k in 'qkvofg': mat(l[k])
    for x in (*l['n1'],*l['n2']): fl(x)
W('i',len(names)); [ (W('H',len(n)),o.write(n.encode())) for n in names]; mat(p['o'])
o.close(); import os; print(len(ids),'pieces',os.path.getsize(sys.argv[2])/1e6,'MB')
