import json,os,re,time,urllib.request,threading,sys
Q=json.load(open(sys.argv[1])); OT=['scroll down','scroll up','scroll left','scroll right','type','back','open app','done']
def prompt(q):
    L='\n'.join(f"{8+i}: {l}{'' if t else ' (not tappable)'} @{int((b[0]+b[2])*50)}%,{int((b[1]+b[3])*50)}%" for i,(l,t,b) in enumerate(q['items']))
    return f"You control an Android phone for someone. Goal: {q['goal']}\nApp now: {q['app']}\nDone so far: {'; '.join(q['done']) or 'nothing yet'}\n\nWhat's the very next step? Choose one number.\n"+'\n'.join(f'{i}: {o}' for i,o in enumerate(['scroll down','scroll up','scroll left','scroll right','type text in the field that has the focus','press back','open another app','nothing: the goal is reached']))+f"\nor tap one of the things on the screen:\n{L}\n\nAnswer with only the number."
def post(u,h,b):
    r=urllib.request.Request(u,json.dumps(b).encode(),{**h,'content-type':'application/json','user-agent':'Mozilla/5.0'}); return json.load(urllib.request.urlopen(r,timeout=60))
def oai(url,key,model,extra): return lambda p:post(url+'/chat/completions',{'authorization':'Bearer '+key},{'model':model,'messages':[{'role':'user','content':p}],'max_tokens':1500,'temperature':0,**extra})['choices'][0]['message'].get('content') or ''
G=os.environ.get('GEMINI_KEY',''); 
def gem(model): return lambda p:''.join(x.get('text','') for x in post(f'https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent',{'x-goog-api-key':G},{'contents':[{'parts':[{'text':p}]}],'generationConfig':{'temperature':0}})['candidates'][0]['content']['parts'])
A={'Groq gpt-oss-120b':(oai('https://api.groq.com/openai/v1',os.environ.get('GROQ_KEY',''),'openai/gpt-oss-120b',{'reasoning_effort':'low'}),6),
   'NVIDIA nemotron-3.5-super':(oai('https://integrate.api.nvidia.com/v1',os.environ.get('NVIDIA_KEY',''),'nvidia/nemotron-3.5-super-vl-120b-a12b',{'chat_template_kwargs':{'enable_thinking':False}}),2)}
for m in sys.argv[2].split(','): A['Gemini '+m]=(gem(m),6.5)
out={}
def go(n,f,gap):
    r=[]; bad=''
    for q in Q:
        a=None
        for t in range(3):
            try: s0=time.time(); x=f(prompt(q)); m=re.findall(r'\d+',x); a=(int(m[-1]) if m else -1,round(time.time()-s0,2)); break
            except Exception as e:
                bad=re.sub(r'key=\S+','',str(e))[:80]; time.sleep(15 if '429' in bad else 4)
        r.append(a)
        if len(r)>=6 and not any(r[-6:]): break
        time.sleep(gap)
    out[n]=(r,bad)
T=[threading.Thread(target=go,args=(n,*v)) for n,v in A.items()]; [t.start() for t in T]; [t.join() for t in T]
R=['her own eyes: '+str(sum(q['her']==q['right'] for q in Q))+f" of {len(Q)} | unseen apps {sum(q['her']==q['right'] for q in Q if q['unseen'])} of {sum(q['unseen'] for q in Q)}"]
for n,(r,bad) in out.items():
    k=[(q,a) for q,a in zip(Q,r) if a]; ok=lambda f:sum(a[0]==q['right'] for q,a in k if f(q)); R.append(f"{n}: {ok(lambda q:1)} of {len(k)} answered | her on the same: {sum(q['her']==q['right'] for q,a in k)} | unseen apps {ok(lambda q:q['unseen'])} (her {sum(q['her']==q['right'] for q,a in k if q['unseen'])}) of {sum(q['unseen'] for q,a in k)} | {sum(a[1] for q,a in k)/max(1,len(k)):.1f}s each {bad}")
print('\n'.join('MATCH '+x for x in R))
