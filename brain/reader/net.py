import numpy as np, jax, jax.numpy as jnp, onnx, re, unicodedata
from onnx import numpy_helper as H
D=__file__.rsplit('/',1)[0]
VOC=[l.rstrip('\n') for l in open(D+'/onnx/vocab.txt',encoding='utf-8')]; V={w:i for i,w in enumerate(VOC)}
def base(s):
    s=s.lower().replace('\u2019',"'"); s=''.join(c for c in unicodedata.normalize('NFD',s) if unicodedata.category(c)!='Mn')
    return re.findall(r"[a-z0-9]+|[^\sa-z0-9]",s)
def pieces(w,v):
    o=[];i=0
    while i<len(w):
        j=len(w)
        while j>i and (('##' if i else '')+w[i:j]) not in v: j-=1
        if j==i: return ['[UNK]']
        o.append(('##' if i else '')+w[i:j]); i=j
    return o
def tok(s,v=V,n=24):
    t=['[CLS]']+[p for w in base(s)[:30] for p in pieces(w,v)][:n-2]+['[SEP]']; return [v[x] for x in t]
def weights(layers):
    m=onnx.load(D+'/onnx/model.onnx'); W={i.name:H.to_array(i) for i in m.graph.initializer}
    # MatMul weights lose their names in some exports: find them through the node names
    byout={}
    for n in m.graph.node:
        if n.op_type=='MatMul':
            for x in n.input:
                if x in W: byout[n.name]=W[x]
    def mm(k):
        r=[v for a,v in byout.items() if k in a]; assert len(r)==1,(k,len(r),list(byout)[:5]); return r[0]
    p={'emb':W['embeddings.word_embeddings.weight'],'pos':W['embeddings.position_embeddings.weight'][:32]+0,'typ':W['embeddings.token_type_embeddings.weight'][0],'ln':(W['embeddings.LayerNorm.weight'],W['embeddings.LayerNorm.bias'])}
    p['L']=[]
    for i in range(layers):
        a=f'encoder.layer.{i}.'; g=lambda k:W[a+k]; q=lambda k:W.get(a+k+'.weight').T if a+k+'.weight' in W else mm(f'layer.{i}/'+k.replace('.','/')+'/MatMul')
        p['L'].append({k:(q(n),g(n+'.bias')) for k,n in dict(q='attention.self.query',k='attention.self.key',v='attention.self.value',o='attention.output.dense',f='intermediate.dense',g='output.dense').items()}|{'n1':(g('attention.output.LayerNorm.weight'),g('attention.output.LayerNorm.bias')),'n2':(g('output.LayerNorm.weight'),g('output.LayerNorm.bias'))})
    return jax.tree.map(lambda x:jnp.asarray(x,jnp.float32),p)
def ln(x,w): m=x.mean(-1,keepdims=True); s=((x-m)**2).mean(-1,keepdims=True); return (x-m)/jnp.sqrt(s+1e-12)*w[0]+w[1]
def drop(x,r,p): return x if r is None else x*jax.random.bernoulli(r,1-p,x.shape)/(1-p)
def enc(p,ids,mask,r=None,pd=.1):
    x=ln(p['emb'][ids]+p['pos'][:ids.shape[1]]+p['typ'],p['ln']); B,T,C=x.shape; ks=[None]*20 if r is None else list(jax.random.split(r,20)); x=drop(x,ks[-1],pd)
    neg=(1-mask[:,None,None,:])*-1e9
    for i,l in enumerate(p['L']):
        h=lambda k:(x@l[k][0]+l[k][1]).reshape(B,T,12,C//12).transpose(0,2,1,3)
        a=jax.nn.softmax(h('q')@h('k').transpose(0,1,3,2)/np.sqrt(C//12)+neg); y=(a@h('v')).transpose(0,2,1,3).reshape(B,T,C)
        x=ln(x+drop(y@l['o'][0]+l['o'][1],ks[2*i],pd),l['n1']); y=jax.nn.gelu(x@l['f'][0]+l['f'][1],approximate=False)@l['g'][0]+l['g'][1]; x=ln(x+drop(y,ks[2*i+1],pd),l['n2'])
    m=mask[:,:,None]; return (x*m).sum(1)/m.sum(1)
