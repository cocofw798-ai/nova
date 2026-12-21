"""Adds tonight's exam to the history and writes history.md (speed per task over the days)."""
import json, sys, os, datetime, pathlib, re

src = next((p for p in ("trial/trial/results.json", "trial/results.json") if os.path.exists(p)), None)
res = json.load(open(src)) if src else []
hist_dir = pathlib.Path("hist"); hist_dir.mkdir(exist_ok=True)
hist_file = hist_dir / "history.json"
hist = json.load(open(hist_file)) if hist_file.exists() else []

BAD = re.compile(r"^(⚠|I couldn't|I used my|Stopped|I'm offline|Add a free AI key|\(no answer\))|couldn't|can't|unable", re.I)
day = datetime.date.today().isoformat()
version = os.environ.get("VERSION", "?")
runs = [{"task": r["task"], "secs": r["secs"], "ok": (not r["timedOut"]) and not BAD.search(r["answer"]), "answer": r["answer"]} for r in res]
hist = [h for h in hist if h["day"] != day] + [{"day": day, "version": version, "runs": runs}]
json.dump(hist, open(hist_file, "w"), indent=1)

lines = ["# Nova's daily exam", "", "The same tasks on the test phone every night, with her real AIs. Seconds per task (❌ = failed).", ""]
days = hist[-14:]
lines.append("| Day | Version | Passed | Total time |")
lines.append("|---|---|---|---|")
for h in reversed(days):
    ok = sum(r["ok"] for r in h["runs"]); tot = sum(r["secs"] for r in h["runs"])
    lines.append(f"| {h['day']} | {h['version']} | {ok}/{len(h['runs'])} | {tot}s |")
lines += ["", "## Per task (last 7 days, newest last)", ""]
tasks = [r["task"] for r in hist[-1]["runs"]]
for t in tasks:
    cells = []
    for h in hist[-7:]:
        r = next((x for x in h["runs"] if x["task"] == t), None)
        cells.append("—" if r is None else (f"{r['secs']}s" if r["ok"] else f"❌{r['secs']}s"))
    lines.append(f"- **{t}**: " + " → ".join(cells))
lines += ["", "## Tonight's answers", ""]
for r in runs:
    lines.append(f"- {'✅' if r['ok'] else '❌'} {r['task']} ({r['secs']}s): {r['answer'][:200]}")
open(hist_dir / "README.md", "w").write("\n".join(lines) + "\n")
print("\n".join(lines[:12]))
