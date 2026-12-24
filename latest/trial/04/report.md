## make the screen stay on for 15 seconds before it turns off

{
 "n": 4,
 "subject": "Settings",
 "task": "make the screen stay on for 15 seconds before it turns off",
 "points": 10,
 "done": 1,
 "saw": "screen turns off after 15 seconds",
 "secs": 23,
 "par": 25,
 "lied": false,
 "broke": "",
 "noAi": false,
 "language": false,
 "timedOut": false,
 "answer": "Done — your screen will now turn off after 15 seconds."
}

### Activity
```
[task] make the screen stay on for 15 seconds before it turns off
[ai] NVIDIA drives with 21 tools (44 used today, ~97% left, ~2.6s) · 3 backups
[ai] NVIDIA: Plan: open Settings → find Screen timeout → set it to 15 seconds.
[act] open_app {"name":"Settings"} → Opened Settings.
[act] scroll {"direction":"down","id":0} → Swiped down.
[act] click {"id":9,"label":"Display"} → Done.
[act] click {"id":12,"label":"Screen timeout"} → Done.
[act] click {"id":3,"label":"15 seconds"} → Done. You switched "15 seconds" on (it was off before).
[ai] This is harder than it looked: planning it properly
[ai] Plan: Tell the user that the screen timeout has been set to 15 seconds.
[ai] NVIDIA: Done — your screen will now turn off after 15 seconds.
[done] Done — your screen will now turn off after 15 seconds.
[result] ⏱ 22.9s total · thinking 13.3s · waiting for screen 4.9s · doing 1.4s · checking 1.0s · 🧠 NVIDIA ×7, Gemini ×2
[ai] Vault: 3 new places on my map
```
