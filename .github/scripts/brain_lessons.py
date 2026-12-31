"""Asks free AIs how people would say things: lessons for Nova's own brain. (Her exams are fixed files in brain/ and nobody here sees them; what's in an exam is thrown out of the lessons.)"""
import json, os, re, sys, threading, time, urllib.request
KEY = os.environ["NVIDIA_KEY"]; TEACH = ["nvidia/nemotron-3.5-super-vl-120b-a12b", "nvidia/nemotron-3.5-lightning-30b-a3b", "poolside/laguna-xs-2.1"]; EXAM = ["qwen/qwen4-35b-a3b"]
means = [[x.strip() for x in l[2:].split("|")] for l in open("brain/lessons.txt") if l.startswith("= ")]
lock = threading.Lock(); last = [0.0]; glast = [0.0]; bad = {}
START = time.time(); LONG = 60 * float(os.environ.get("MINUTES", "55"))  # after this she takes what's there: the job on GitHub has an end too
def ask(model, q):
    for go in range(4):
        if time.time() - START > LONG: return []
        with lock:
            time.sleep(max(0, last[0] + 2.2 - time.time())); last[0] = time.time()
        try:
            b = json.dumps({"model": model, "messages": [{"role": "user", "content": q}], "temperature": 1.0, "max_tokens": 6000, "chat_template_kwargs": {"enable_thinking": False}}).encode()
            r = urllib.request.Request("https://integrate.api.nvidia.com/v1/chat/completions", b, {"Authorization": "Bearer " + KEY, "Content-Type": "application/json"})
            t = json.load(urllib.request.urlopen(r, timeout=150))["choices"][0]["message"].get("content") or ""
            t = re.sub(r"(?s)<think>.*?</think>", "", t); l = [re.sub(r"^\W*\d*[.)]?\s*|^[-*•\"“]+\s*|[\"”]+$", "", x.strip()).strip() for x in t.split("\n")]
            l = [x for x in l if 2 < len(x) < 110 and "\t" not in x and not x.endswith(":")]
            if len(l) > 8: return l
        except Exception as e:
            with lock: bad[model + " " + str(e)[:60]] = bad.get(model + " " + str(e)[:60], 0) + 1
            time.sleep(6)
    return []
STYLES = ["as commands of one to five words, with as many different words for the same thing as you can find", "casual and short, the way people really talk to their phone",
    "typed badly: missing letters, swapped letters, missing spaces, wrong autocorrect, no punctuation, but still recognisable", "the way a teenager texts: slang, abbreviations, dramatic, funny", "a mix: polite questions, lazy typing, and full sentences"]
# What the brain already had thousands of lessons in: other angles.
MORE = ["the way somebody says it who doesn't know the official name of the function and describes it instead", "as an annoyed or tired person who says it in passing, still clearly asking for exactly this now", "with verbs and phrasings hardly anybody would think of first, all still natural English"]
NEW = {m[0] for m in means if re.match("who_|ev_|call_|about_|rem_drop", m[0])}
# A second helping for the jobs that have few lessons (EXTRA=1): every teacher, every angle.
EXTRA = MORE + ["as a question that is really a request (can, could, may, is there, do, what, how)", "with the reason they want it in the same short sentence", "in one, two or three words only", "starting with the thing itself instead of the verb", "naming the function by other words people use for it, old-fashioned or technical or half wrong", "relaxed, like talking to a friend who holds the phone for them"]
def job(name, what, model, style, out):
    q = f"Somebody talks to an assistant on their Android phone. What they want is exactly this and nothing else: {what}. Write 35 different things they could say, {style}. Every line has to be clear enough that a friend would know they want this. " + ("Use many different apps, well-known and less known ones. " if name == "open_app" else "Use many different times, written in many ways. " if name == "alarm" else "Half of the lines are about Sam or the dentist, the others about all kinds of people (first names, full names, family) and appointments. Now and then name a day. " if re.match("who_|ev_|rem_", name) else "Use many different numbers. " if "#" in what or "exact" in what or "timer" in what else "") + "One per line, English, no numbering, no quotes, nothing else."
    l = ask(model, q)
    with lock: out.extend((name, x) for x in l)
OTHER = ["questions about how a phone function works or how to do it themselves (dark mode, bluetooth, volume, battery saver, notifications)", "messages to be sent to somebody, where the message is about sound, light, battery, wifi or being busy (\"tell Sam my battery is dying\")",
    "two or three jobs in one sentence, for a phone assistant (\"turn on dark mode and text Lisa I'm late\")", "things with a condition or a time (\"when I get home turn on wifi\", \"dark mode at ten\")", "reminders and appointments, and changing, cancelling or asking about alarms that are already set", "playing a certain song, artist, playlist, video or film", "smart home: lamps, heating, television, curtains",
    "general knowledge and small sums", "small talk with an assistant that is a bit of a friend: greetings, feelings, jokes, thanks", "searching, buying and ordering things", "jobs inside apps such as Instagram, TikTok, WhatsApp, YouTube, a shop or a train planner", "settings that are not about volume, brightness, dark mode, wifi, bluetooth, rotation, location, text size, battery saver or do not disturb",
    "lists, notes, contacts, calendar", "things somebody tells about their day, where words like loud, dark, quiet, bright, empty or stop happen to be in it", "a question whether something is on or off, or why something is the way it is", "deleting, cancelling or undoing something", "another device: laptop, TV, car, watch, somebody else's phone", "calls: calling, answering, hanging up, missed calls"]
def gemini(q):
    for go in range(5):
        if time.time() - START > LONG: return []
        with lock:
            time.sleep(max(0, glast[0] + 6.5 - time.time())); glast[0] = time.time()
        try:
            b = json.dumps({"contents": [{"parts": [{"text": q}]}], "generationConfig": {"temperature": 1.0, "maxOutputTokens": 4000}}).encode()
            r = urllib.request.Request("https://generativelanguage.googleapis.com/v1beta/models/" + os.environ.get("GEMINI_MODEL", "gemini-flash-lite-latest") + ":generateContent", b, {"x-goog-api-key": os.environ["GEMINI_KEY"], "Content-Type": "application/json"})
            t = "".join(p.get("text", "") for p in json.load(urllib.request.urlopen(r, timeout=120))["candidates"][0]["content"]["parts"])
            l = [re.sub(r"^\W*\d*[.)]?\s*|^[-*•\"“]+\s*|[\"”]+$", "", x.strip()).strip() for x in t.split("\n")]; l = [x for x in l if 2 < len(x) < 110 and "\t" not in x and not x.endswith(":")]
            if len(l) > 5: return l
        except Exception as e:
            with lock: bad["gemini " + str(e)[:60]] = bad.get("gemini " + str(e)[:60], 0) + 1
            time.sleep(10)
    return []
# The sealed exam for new jobs: written by an AI that never teaches her. People and appointments are the made-up ones of Judge.AROUND.
def sealed(name, what, out):
    l = gemini(f"Somebody talks to the assistant on their Android phone. What they want is exactly this and nothing else: {what}. Write 9 things real people could say, every one worded differently: some short, some casual, some lazy typing, some a full question. " + ("Instead of Sam use one of these people: Sam, Lisa Jansen, Tom, Mum, Emma de Vries, Daan Visser, Grandma, Noah, Dr. Patel, Julia. Instead of the dentist use one of these: dentist, haircut, flight to Rome, job interview, yoga, maths exam, doctor, gym, driving lesson, dinner with Emma. " if name.startswith(("who_", "ev_")) else "Instead of the dentist it can be about: watering the plants, calling the plumber, paying the rent, taking out the trash, the dentist, buying milk. " if name == "rem_drop" else "") + "One per line, English, no numbering, no quotes, nothing else.")
    with lock: out.extend((name, x) for x in l)
def sealed_other(out):
    for k in range(3):
        l = gemini("An assistant on an Android phone can look up these things for its user: contacts' numbers and addresses, appointments in the calendar, who called, reminders, and the phone's model and version. Write 14 things somebody could say to it that sound a bit like that, but where they want something ELSE: calling or texting somebody, making, moving or cancelling an appointment, general knowledge, somebody else's business, small talk, changing a contact. Every line has to be clearly none of the things in the first list. " + ["Short ones.", "Casual ones with names of people.", "Longer ones."][k] + " One per line, English, no numbering, no quotes, nothing else.")
        with lock: out.extend(("other", x) for x in l)
def near(name, what, model, out):
    l = ask(model, f"An assistant on an Android phone can do this: {what}. Write 30 things somebody could say to it that have the same words or the same subject in them, but where they do NOT want this done now: a question about how it works or whether it's on, something that happened, a message to somebody else about it, the same thing on another device or in another app, or at a later moment. Every line has to be clearly something else. One per line, English, no numbering, no quotes, nothing else.")
    with lock: out.extend(("other", x) for x in l)
# The same words in a sentence that has nothing to do with the job. (She heard "light", "back" or "next" and got up for it.)
TRAPS = ["where the most important words of that request mean something completely different: sayings, figures of speech, songs, films, food, sports, history, the body, nature, houses, cars",
    "that people say out loud about their day, their family, their work or how they feel, and that happen to have one or two of the same words in them, without asking the phone for anything", "that ask the assistant for something else (a recipe, a fact, a text to write, advice, a search, something at home) with one or two of the same words in them",
    "that say it is already done, was done by somebody else, must NOT be done, is only being talked about, or ask whether it is on or why it is so"]
ROUND = ["without naming the function: they say what is going on around them and what they need the phone to do about it right now", "as a short everyday saying or a figure of speech that still clearly asks the phone for exactly this", "the way older people, children or people whose first language isn't English say it, still correct enough to understand"]
def trap(cmd, what, model, kind, out):
    l = ask(model, f"An assistant on an Android phone does this when somebody says \"{cmd}\": {what}. It must learn when NOT to do that. Write 30 short things people really say {kind}. In none of them may the speaker want the phone to do \"{cmd}\" or any other phone setting now. Every line different, natural, 3 to 14 words. One per line, English, no numbering, no quotes, nothing else.")
    with lock: out.extend(("other", x) for x in l)
def main():
    teach, th, exam = [], [], []
    extra = os.environ.get("EXTRA", ""); some = [m for m in means if (m[0] in NEW) == (extra == "1")]
    if extra == "1": th = [(m[0], m[2], t, st, teach) for m in some for st in EXTRA for t in TEACH]
    if extra == "2": th = [(m[0], m[2], TEACH[(i + k + j) % 3], st, teach) for i, m in enumerate(some) for k, st in enumerate(EXTRA[3:]) for j in range(2)]
    for i, m in enumerate(means if not extra else []):
        for k, st in enumerate(STYLES + MORE[:1] if m[0] in NEW else MORE): th.append((m[0], m[2], TEACH[(i + k) % 3], st, teach))
    def oth(o, model, out): 
        l = ask(model, f"Write 45 different things somebody could say to the assistant on their phone, all of this kind: {o}. Short, natural, varied. One per line, English, no numbering, no quotes, nothing else.")
        with lock: out.extend(("other", x) for x in l)
    ts = [threading.Thread(target=job, args=x) for x in th] + [threading.Thread(target=oth, args=(o, TEACH[(i + k) % 3], teach)) for i, o in enumerate(OTHER) for k in range(2)] + [threading.Thread(target=near, args=(m[0], m[2], TEACH[i % 3], teach)) for i, m in enumerate(means)] + [threading.Thread(target=job, args=(m[0], m[2], EXAM[0], st, exam)) for m in means if m[0] in NEW for st in STYLES[1:3]] + [threading.Thread(target=near, args=(m[0], m[2], EXAM[0], exam)) for m in means if m[0] in NEW]
    if extra == "3":  # her fourth year: the same words, meaning something else
        ts = [threading.Thread(target=trap, args=(m[1], m[2], TEACH[(i + k) % 3], t, teach)) for i, m in enumerate(means) for k, t in enumerate(TRAPS)] + [threading.Thread(target=job, args=(m[0], m[2], TEACH[(i + k) % 3], st, teach)) for i, m in enumerate(means) for k, st in enumerate(ROUND)]
    elif extra: ts = ts[:len(th)] + [threading.Thread(target=near, args=(m[0], m[2], t, teach)) for i, m in enumerate(some) for t in (TEACH if extra == "1" else TEACH[i % 3:][:1])]
    paper = []
    if extra == "1":
        ts += [threading.Thread(target=job, args=(m[0], m[2], EXAM[0], st, exam)) for m in some for st in STYLES[1:3]]
        ts += [threading.Thread(target=sealed, args=(m[0], m[2], paper)) for m in some] + [threading.Thread(target=sealed_other, args=(paper,))]
    sem = threading.Semaphore(16)
    def run(t):
        with sem: t.start(); t.join()
    rs = [threading.Thread(target=run, args=(t,)) for t in ts]; [r.start() for r in rs]; [r.join() for r in rs]
    os.makedirs("out", exist_ok=True)
    for n, l in (("written", teach), ("practice", exam), ("sealed", paper)):
        s = sorted(set(l)); open(f"out/{n}.tsv", "w").write("\n".join("\t".join(x) for x in s) + "\n"); print(n, len(s), "sentences;", len({x[0] for x in s}), "of", len(means) + 1, "meanings")
    print("trouble:", bad)
def models():
    """Which AIs NVIDIA has now, and whether they answer. (extra = models)"""
    d = [m["id"] for m in json.load(urllib.request.urlopen(urllib.request.Request("https://integrate.api.nvidia.com/v1/models", headers={"Authorization": "Bearer " + KEY}), timeout=60))["data"]]; print(len(d), "models"); print("\n".join(sorted(d)))
    tool = [{"type": "function", "function": {"name": "tap", "description": "Tap a button", "parameters": {"type": "object", "properties": {"id": {"type": "integer"}}, "required": ["id"]}}}]
    for m in [x for x in d if re.search(r"nemotron-3|nemotron-4|qwen4|qwen3|laguna|glm|kimi|deepseek|gpt-oss|mistral-(small|medium|large)|llama-4", x)]:
        time.sleep(2); t = time.time()
        try:
            b = json.dumps({"model": m, "messages": [{"role": "user", "content": "On the screen: [3] OK, [4] Cancel. Tap OK."}], "tools": tool, "max_tokens": 400}).encode()
            c = json.load(urllib.request.urlopen(urllib.request.Request("https://integrate.api.nvidia.com/v1/chat/completions", b, {"Authorization": "Bearer " + KEY, "Content-Type": "application/json"}), timeout=60))["choices"][0]["message"].get("tool_calls")
            print(f"ANSWERS {m} {time.time() - t:.1f}s", c[0]["function"]["arguments"] if c else "no tool call")
        except Exception as e: print("NO", m, str(e)[:60])
models() if os.environ.get("EXTRA") == "models" else main()
