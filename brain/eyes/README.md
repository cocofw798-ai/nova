# Nova's own eyes

`app/src/main/java/com/avenor/nova/Pilot.kt`: a small transformer (three layers, about 1.9 million numbers) that looks at a goal, the last five steps and everything
on the screen, and says what a person would do next: which button, or scroll, type, back, open an app, done. It runs on the phone.

It learned from people, not from Nova's AIs: [AndroidControl](https://github.com/google-research/google-research/tree/master/android_control)
(Google Research, Apache 2.0): 15,283 jobs people did by hand on real phones in 868 different apps and phone screens, 89,507 steps.

1. `ext.py N` streams part N (0 to 19) and keeps what Nova would read on each screen. (Needs the compiled `.proto` files of `android_env` and `tf.Example` in `pb/`.)
2. `prep.py` makes the lessons, `emb.py reader.pkl out.npy` has Nova's own reader read every text (after two layers and at the end), `pack.py` packs it, `feat.py` counts words.
3. `EMB=out.npy pilot.py p.pkl 8` is school: half an hour on four cores. 400 jobs are held back to see how it's going.
4. `export.py p.pkl folder` writes `pilot.bin` and `check.txt`, with which the phone's version is compared to the one from school.

The dataset's own test part is sealed: used for a mark once, never to choose anything. One exception, decided beforehand: half of the apps in "unseen apps" went to
finding out whether she could learn an app from a few jobs on the phone (`learn.py`). She couldn't: 51.8% before, 52.7% after at best. So that isn't in the app.
What does make her better on your phone is `Apprentice.kt`: whole jobs she watched, practised, and proved.
