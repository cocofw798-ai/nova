"""ext.py SHARD : streams one part of AndroidControl; keeps what Nova would read on each screen, and what the person did."""
import sys,json,zlib,struct,subprocess,gzip,os
D=os.path.dirname(os.path.abspath(__file__)); sys.path.insert(0,D+'/pb')
import ex_pb2 as ex; from android_env.proto.a11y import android_accessibility_forest_pb2 as F
n=int(sys.argv[1]); LIM=int(sys.argv[2]) if len(sys.argv)>2 else 10**9
URL=f'https://storage.googleapis.com/gresearch/android_control/android_control-{n:05d}-of-00020'
T={}
for k,v in {"Text":"TextView AppCompatTextView","Image":"ImageView AppCompatImageView","Button":"ImageButton AppCompatImageButton Button AppCompatButton MaterialButton","Field":"EditText AppCompatEditText AutoCompleteTextView","Box":"View ViewGroup FrameLayout LinearLayout RelativeLayout ConstraintLayout CardView","List":"RecyclerView ListView ScrollView HorizontalScrollView NestedScrollView ViewPager","Toggle":"CheckBox Switch SwitchCompat SwitchMaterial ToggleButton RadioButton"}.items():
    for c in v.split(): T[c]=k
def short(c): c=c.split('.')[-1]; return T.get(c,c or 'Box')
cl=lambda s:' '.join(s.split())
def screen(forest,W,H):
    # the app in front: the active application window, plus a pop-up of the system on top of it
    ws=[w for w in forest.windows if w.window_type==1 and w.tree.nodes] or [w for w in forest.windows if w.tree.nodes]
    if not ws: return None
    act=[w for w in ws if w.is_active] or [max(ws,key=lambda w:w.layer)]
    w=act[0]; N={x.unique_id:x for x in w.tree.nodes}; out=[]; seen=set(); par={}; been=set()
    for x in w.tree.nodes:
        for c in x.child_ids: par[c]=x.unique_id
    root=[x for x in w.tree.nodes if x.unique_id not in par]
    def first(x,skip,d):
        if d>4 or x.unique_id==skip: return None
        if x.text.strip(): return cl(x.text)
        if x.content_description.strip(): return cl(x.content_description)
        for c in x.child_ids:
            if c in N:
                r=first(N[c],skip,d+1)
                if r: return r
    def row(x):
        for c in x.child_ids:
            if c in N:
                r=first(N[c],x.unique_id,1)
                if r: return r
        p=par.get(x.unique_id)
        for _ in range(2):
            if p is None or p not in N: return None
            q=N[p]
            if q.is_scrollable or len(q.child_ids)>4: return None
            r=first(q,x.unique_id,0)
            if r: return r
            p=par.get(p)
    def walk(x,named,d):
        if not x.is_visible_to_user or d>60 or x.unique_id in been: return
        been.add(x.unique_id)
        t=cl(x.text); ds=cl(x.content_description); b=x.bounds_in_screen; inter=x.is_clickable or x.is_editable or x.is_scrollable or x.is_checkable; rn=named
        w_,h_=b.right-b.left,b.bottom-b.top; cx,cy=(b.left+b.right)//2,(b.top+b.bottom)//2
        on=w_>1 and h_>1 and b.bottom>0 and b.right>0 and b.top<H and b.left<W; key=(t+'|'+ds,cx//24,cy//24)
        if (inter or t or ds) and on and not (not inter and key in seen) and len(out)<300 and not (not inter and not ds and named is not None and t==named):
            seen.add(key); nm=''
            if not t and not ds and (x.is_checkable or x.is_clickable):
                nm=(row(x) or '')[:60]
                if nm: rn=nm
            vid='' if (t or ds or nm) else ' '.join(x.view_id_resource_name.split('/')[-1].replace('_',' ').split())[:40]
            fl=''.join(k for k,v in (('t',x.is_clickable),('h',x.is_long_clickable),('i',x.is_editable),('s',x.is_scrollable),('S',x.is_selected),('c',x.is_checkable and x.is_checked),('u',x.is_checkable and not x.is_checked),('f',x.is_focused),('d',not x.is_enabled),('p',x.is_password)) if v)
            out.append([short(x.class_name),t[:90],ds[:90] if ds!=t else '',nm,cl(x.hint_text)[:60] if x.is_editable else '',fl,b.left,b.top,b.right,b.bottom]+([vid] if vid else []))
        for c in x.child_ids:
            if c in N: walk(N[c],rn,d+1)
    for r in root: walk(r,None,0)
    pk=next((x.package_name for x in w.tree.nodes if x.package_name),'')
    kb=any(v.window_type==2 for v in forest.windows)
    return pk,out,kb
def recs(f):
    z=zlib.decompressobj(31); buf=bytearray()
    def need(k):
        nonlocal z
        while len(buf)<k:
            c=f.read(1<<20)
            if not c: return False
            buf.extend(z.decompress(c))
            while z.eof and z.unused_data: u=z.unused_data; z=zlib.decompressobj(31); buf.extend(z.decompress(u))
        return True
    while need(12):
        l=struct.unpack('<Q',buf[:8])[0]
        if not need(16+l): return
        r=bytes(buf[12:12+l]); del buf[:16+l]; yield r
p=subprocess.Popen(['curl','-s','--retry','5',URL],stdout=subprocess.PIPE); k=0
with gzip.open(f'{D}/out/s{n:02d}.jsonl.gz','wt',compresslevel=4) as o:
    for r in recs(p.stdout):
        e=ex.Example.FromString(r).features.feature; g=e['goal'].bytes_list.value[0].decode(); W=list(e['screenshot_widths'].int64_list.value); H=list(e['screenshot_heights'].int64_list.value)
        acts=[json.loads(a) for a in e['actions'].bytes_list.value]; tr=e['accessibility_trees'].bytes_list.value; ins=[s.decode() for s in e['step_instructions'].bytes_list.value]; sc=[]
        for i,t in enumerate(tr): sc.append(screen(F.AndroidAccessibilityForest.FromString(t),W[i],H[i]))
        o.write(json.dumps({'id':e['episode_id'].int64_list.value[0],'g':g,'W':W[0],'H':H[0],'a':acts,'s':sc,'n':ins},ensure_ascii=False)+'\n'); k+=1
        if k>=LIM: p.kill(); break
print(n,k)
