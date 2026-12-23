"""Grades tonight's strict exam, lets the teacher say something about it, and adds it to her history.

exams.json   what Nova reads on the phone (the last 30 exams)
history.json the old, easy exam (until 23 December 2026): how it sounded counted, not what the phone said
README.md    the same for people
"""
import json, os, datetime, pathlib, random

def load(p, other):
    try: return json.load(open(p))
    except Exception: return other

def grade(jobs):
    """The average of her points, 1 to 10. Jobs the exam itself broke on don't count."""
    p = [j["points"] for j in jobs if "error" not in j]
    return round(max(1.0, sum(p) / len(p)), 1) if p else None

def verdict(g):
    return "Excellent" if g >= 9 else "Good" if g >= 7.5 else "Passed" if g >= 5.5 else "Failed" if g >= 4 else "A disaster"

def note(j, r):
    """The teacher's pen next to one job. Rude, but only about what really happened."""
    if "error" in j: return "The exam paper itself was broken here. Doesn't count."
    s, par = j["secs"], j["par"]
    if j["lied"]: return r.choice(["You said it was done. It was not. That's called lying, Nova.", "\"Done!\" No. The phone says otherwise, and I believe the phone.", "Confident and wrong. The worst combination there is."])
    if j["timedOut"]: return r.choice(["Three minutes and I had to take the paper away.", "I've seen glaciers finish sooner."])
    if j["done"] == 0: return r.choice(["Wrong. Next.", "No. Not even close to the phone's answer.", "Zero points, and I looked twice."])
    if j["done"] < 1: return r.choice(["Half a job. Do you leave the house with one shoe?", "Partly right is a polite word for wrong."])
    if j["broke"]: return "Right, but you knocked something over on the way: " + j["broke"]
    if j.get("language"): return "Right, but in the wrong language. I asked in English. Even a dictionary knows which language it is."
    if s > 2 * par: return r.choice([f"Right, after {s} seconds. I had coffee. Then lunch.", f"{s} seconds for this. The answer was right and also very late."])
    if s > par: return r.choice([f"Right. Slow. {par} seconds was plenty.", "Right, but nobody would wait for it twice."])
    if j["noAi"]: return r.choice(["Right and fast. By hand, so no genius required.", "Fine. A light switch could do it too, but fine."])
    return r.choice(["Right. I'm as surprised as you are.", "Correct and on time. Don't get used to praise.", "Good. I checked it twice because I didn't believe it."])

def teacher(jobs, g, last, r):
    """What the teacher writes under the paper."""
    ok = [j for j in jobs if "error" not in j]
    worst = min(ok, key=lambda j: j["points"]); right = sum(j["done"] == 1 for j in ok); lies = sum(j["lied"] for j in ok)
    out = [r.choice({True: ["Annoyingly good.", "I came here to complain and you made that hard."], False: ["Sit down, Nova.", "I have your paper here. I held it by the corner."]}[g >= 8])]
    out.append(f"{right} of {len(ok)} really done, a {g}.")
    if lies: out.append(f"{'Once' if lies == 1 else f'{lies} times'} you said \"done\" when it wasn't. " + r.choice(["Claude would at least have admitted it.", "ChatGPT makes things up too, but with better grammar."]))
    if worst["points"] < 6: out.append(f"\"{worst['task']}\" got a {max(0, worst['points'])}. " + r.choice(["ChatGPT would've done that while writing a poem about it.", "Gemini would have had that before you'd finished reading the question.", "Claude would have done that, and then apologised for how easy it was.", "Even Siri is laughing, and Siri has no room to laugh."]))
    if last is not None and g != last: out.append(f"Last time you had a {last}. " + ("Up, then. A broken clock also climbs." if g > last else "You're getting worse. That takes talent."))
    out.append(r.choice(["Do it again tomorrow. Better.", "Same time tomorrow, other questions. Don't bother learning these by heart.", "Go and practise. The big ones aren't waiting for you."]))
    return " ".join(out)

def readme(exams, old):
    L = ["# Nova's exams", "", "Every night other jobs, on a test phone with her real AIs. What she *says* counts for nothing: the phone itself is asked whether it's done.",
         "Seven points for doing it, three for doing it in time. Breaking something costs two, saying \"done\" when it isn't costs three. The teacher is rude on purpose.", "",
         "| Day | Version | Grade | Really done | |", "|---|---|---|---|---|"]
    for e in reversed(exams[-21:]):
        ok = [j for j in e["jobs"] if "error" not in j]
        L.append(f"| {e['day']} | {e['version']} | **{e['grade']}** | {sum(j['done'] == 1 for j in ok)}/{len(ok)} | {e['verdict']}{' (examined by Claude in person)' if e.get('kind') == 'teacher' else ''} |")
    if exams:
        e = exams[-1]
        L += ["", f"## {e['day']}: {e['grade']}", "", f"> {e['teacher']}", ""]
        for j in e["jobs"]:
            L += [f"- {'⚪' if 'error' in j else '✅' if j['done'] == 1 else '🟠' if j['done'] > 0 else '❌'} **{j['task']}** ({j['subject']}) · {j.get('points', '–')} points" + (f" · {j['secs']}s" if "secs" in j else ""),
                  f"  - The phone says: {j.get('saw', j.get('error', ''))}", f"  - She said: {' '.join(j.get('answer', '').split())[:220]}", f"  - Teacher: {j['note']}"]
    if old:
        L += ["", "## The old, easy exam", "", "Ten jobs that were the same every day, judged by how her answer sounded.", "", "| Day | Version | Passed | Total time |", "|---|---|---|---|"]
        for h in reversed(old): L.append(f"| {h['day']} | {h['version']} | {sum(r['ok'] for r in h['runs'])}/{len(h['runs'])} | {sum(r['secs'] for r in h['runs'])}s |")
    return "\n".join(L) + "\n"

def add(exams, day, version, jobs, kind="daily"):
    r = random.Random(day)
    exams = [e for e in exams if (e["day"], e.get("kind", "daily")) != (day, kind)]
    g = grade(jobs)
    if g is None: return exams
    for j in jobs: j["note"] = note(j, r)
    last = exams[-1]["grade"] if exams else None
    return sorted(exams + [{"id": f"{day}-{kind}", "day": day, "kind": kind, "version": version, "grade": g, "verdict": verdict(g), "teacher": teacher(jobs, g, last, r), "jobs": jobs}], key=lambda e: e["day"])[-30:]

if __name__ == "__main__":
    src = next((p for p in ("trial/trial/exam.json", "trial/exam.json") if os.path.exists(p)), None)
    res = load(src, {}) if src else {}
    hist = pathlib.Path("hist"); hist.mkdir(exist_ok=True)
    exams = load(hist / "exams.json", [])
    if res.get("jobs"): exams = add(exams, res["day"], os.environ.get("VERSION", "?"), res["jobs"])
    json.dump(exams, open(hist / "exams.json", "w"), indent=1, ensure_ascii=False)
    (hist / "README.md").write_text(readme(exams, load(hist / "history.json", [])))
    print("\n".join(readme(exams, []).splitlines()[:12]))
