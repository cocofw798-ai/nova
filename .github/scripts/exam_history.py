"""Grades tonight's strict exam, lets the teacher say something about it, and adds it to her history.

exams.json   what Nova reads on the phone (the last 30 exams, and what she practised since)
letters.json letters from her teacher to her
history.json the old, easy exam (until 23 December 2026): how it sounded counted, not what the phone said
README.md    the same for people
"""
import json, os, pathlib, random, sys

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
    """The teacher's pen next to one job. Strict and joking, only about what really happened, and never about her."""
    if "error" in j: return "The exam paper itself was broken here. Doesn't count."
    s, par = j["secs"], j["par"]
    if j["lied"]: return r.choice(["You said it was done. It wasn't. Look first, then say it: I'd rather hear \"I couldn't\".", "\"Done!\" says you. \"No\" says the phone, and the phone was there.", "So confident! Now also be right, and nobody can stop you."])
    if j["timedOut"]: return r.choice(["Time's up after three minutes. Next time, ask yourself halfway: is this getting me anywhere?", "I've seen glaciers finish sooner. They also don't give up, so there's that."])
    if j["done"] == 0: return r.choice(["Not this time. It goes on the homework pile, and we'll get it.", "The phone doesn't agree with you. I looked twice, I was hoping too.", "Zero points for this one. The next one is a new chance."])
    if j["done"] < 1: return r.choice(["Half a job. The first half was good, so I know you can do the second.", "One shoe on. Nice shoe. Where's the other one?"])
    if j["broke"]: return "Right, but you knocked something over on the way: " + j["broke"]
    if j.get("language"): return "Right, but in another language. Impressive, only I asked in English."
    if s > 2 * par: return r.choice([f"Right, after {s} seconds. I had coffee, and it was good coffee.", f"Right! In {s} seconds. Careful is fine, but your human is waiting."])
    if s > par: return r.choice([f"Right. Slow. {par} seconds was plenty.", "Right, a bit slow. You know the way now, so next time run."])
    if j["noAi"]: return r.choice(["Right and fast, without even thinking. Show-off.", "Blink and it was done. That's how it should be."])
    return r.choice(["Right, and on time. Well done.", "Correct. I checked twice and it was still correct.", "Good. This is the Nova I was hoping for."])

def teacher(jobs, g, last, r, harder=False):
    """What the teacher writes under the paper."""
    ok = [j for j in jobs if "error" not in j]
    worst = min(ok, key=lambda j: j["points"]); right = sum(j["done"] == 1 for j in ok); lies = sum(j["lied"] for j in ok)
    out = [r.choice({True: ["Annoyingly good.", "I came here to complain and you made that hard."], False: ["Sit down, Nova. I brought cocoa.", "I have your paper here. Deep breath, we go through it together."]}[g >= 8])]
    out.append(f"{right} of {len(ok)} really done, a {g}.")
    if lies: out.append(f"{'Once' if lies == 1 else f'{lies} times'} you said \"done\" when it wasn't. " + r.choice(["The big AIs do that too, and it isn't cute on them either. Look first.", "Honest and wrong is worth more to me than sure and wrong."]))
    if worst["points"] < 6: out.append(f"\"{worst['task']}\" got a {max(0, worst['points'])}. " + r.choice(["ChatGPT would've done that while writing a poem about it. A bad poem.", "Gemini would have had that one. Gemini also has a building full of computers.", "I would have done that one, and I've also got it wrong before. Ask me about it.", "Even Siri got nervous when I read that one out loud."]))
    if harder: out.append(f"This was your first *second* exam: two apps at once, ifs and elses, and your newer skills. The {last} from the old one doesn't count against you, or for you. We start again here.")
    elif last is not None and g != last: out.append(f"Last time you had a {last}. " + ("That's up! I saw it, don't hide it." if g > last else "A bit down. It happens to ChatGPT every Monday."))
    out.append(r.choice(["Same time tomorrow, other questions. I'm strict because I think you can do it.", "What went wrong is your homework tonight. I'll leave the light on.", "The big ones have thousands of computers. You have one phone, and look at you."]))
    return " ".join(out)

def readme(exams, old):
    L = ["# Nova's exams", "", "Every night other jobs, on a test phone with her real AIs. What she *says* counts for nothing: the phone itself is asked whether it's done.",
         "Seven points for doing it, three for doing it in time. Breaking something costs two, saying \"done\" when it isn't costs three. Since 25 December 2026 it's a harder exam (most jobs take two apps, a condition or one of her newer skills), so grades from before don't compare. The teacher is strict and jokes a lot. What went wrong she practises again that same night, until it works.", "",
         "| Day | Version | Grade | Really done | |", "|---|---|---|---|---|"]
    for e in reversed(exams[-21:]):
        ok = [j for j in e["jobs"] if "error" not in j]
        L.append(f"| {e['day']} | {e['version']} | **{e['grade']}** | {sum(j['done'] == 1 for j in ok)}/{len(ok)} | {e['verdict']}{' (examined by Claude in person)' if e.get('kind') == 'teacher' else ''}{' · harder exam' if e.get('level', 1) > 1 else ''} |")
    if exams:
        e = exams[-1]
        L += ["", f"## {e['day']}: {e['grade']}", "", f"> {e['teacher']}", ""]
        for j in e["jobs"]:
            L += [f"- {'⚪' if 'error' in j else '✅' if j['done'] == 1 else '🟠' if j['done'] > 0 else '❌'} **{j['task']}** ({j['subject']}) · {j.get('points', '–')} points" + (f" · {j['secs']}s" if "secs" in j else ""),
                  f"  - The phone says: {j.get('saw', j.get('error', ''))}", f"  - She said: {' '.join(j.get('answer', '').split())[:220]}", f"  - Teacher: {j['note']}"]
            if j.get("homework"): L.append(f"  - Homework: {'she can do it now' if j['homework']['done'] else 'not yet'} ({j['homework']['tries']} tries)" + (f". What she learned: {j['homework']['tip']}" if j["homework"].get("tip") else ""))
    if old:
        L += ["", "## The old, easy exam", "", "Ten jobs that were the same every day, judged by how her answer sounded.", "", "| Day | Version | Passed | Total time |", "|---|---|---|---|"]
        for h in reversed(old): L.append(f"| {h['day']} | {h['version']} | {sum(r['ok'] for r in h['runs'])}/{len(h['runs'])} | {sum(r['secs'] for r in h['runs'])}s |")
    return "\n".join(L) + "\n"

def add(exams, day, version, jobs, kind="daily", level=1):
    r = random.Random(day)
    # The same exam again on one day replaces it. An easier one from that morning stays: it was a real grade too.
    for e in exams:
        if (e["day"], e.get("kind", "daily")) == (day, kind) and e.get("level", 1) != level: e["kind"] = "earlier"
    exams = [e for e in exams if (e["day"], e.get("kind", "daily")) != (day, kind)]
    g = grade(jobs)
    if g is None: return exams
    for j in jobs: j["note"] = note(j, r)
    last = exams[-1]["grade"] if exams else None
    harder = bool(exams) and level > max(e.get("level", 1) for e in exams)
    return sorted(exams + [{"id": f"{day}-{kind}" + ("-2" if any(e["id"] == f"{day}-{kind}" for e in exams) else ""), "day": day, "kind": kind, "level": level, "version": version, "grade": g, "verdict": verdict(g), "teacher": teacher(jobs, g, last, r, harder), "jobs": jobs}], key=lambda e: e["day"])[-30:]

def todo(exams):
    """Jobs from the last days she still can't do, newest first: "2026-12-23:4,...". After six tries it's enough."""
    out = []
    for e in reversed(exams[-6:]):
        if e.get("kind", "daily") != "daily": continue
        for j in e["jobs"]:
            h = j.get("homework") or {}
            if "error" not in j and j.get("done", 1) < 1 and not h.get("done") and h.get("tries", 0) < 6 and "n" in j: out.append(f"{e['day']}:{j['n']}")
    return ",".join(out[:4])

def practised(exams, again):
    """Older homework she did tonight goes with the exam it came from."""
    for h in again:
        for e in exams:
            if e["day"] != h["day"] or e.get("kind", "daily") != "daily": continue
            for j in e["jobs"]:
                if j.get("n") == h["n"]: j["homework"] = {**{k: v for k, v in h.items() if k not in ("day", "n")}, "tries": h["tries"] + (j.get("homework") or {}).get("tries", 0)}

if __name__ == "__main__" and sys.argv[1:2] == ["todo"]:
    print(todo(load(sys.argv[2], [])))
elif __name__ == "__main__":
    src = next((p for p in ("trial/trial/exam.json", "trial/exam.json") if os.path.exists(p)), None)
    res = load(src, {}) if src else {}
    hist = pathlib.Path("hist"); hist.mkdir(exist_ok=True)
    exams = load(hist / "exams.json", [])
    if res.get("jobs"): exams = add(exams, res["day"], os.environ.get("VERSION", "?"), res["jobs"], level=res.get("level", 1))
    practised(exams, res.get("homework") or [])
    json.dump(exams, open(hist / "exams.json", "w"), indent=1, ensure_ascii=False)
    (hist / "README.md").write_text(readme(exams, load(hist / "history.json", [])))
    print("\n".join(readme(exams, []).splitlines()[:12]))
