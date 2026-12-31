# How Nova learned to read

The reader (`app/src/main/java/com/avenor/nova/Reader.kt`) is a small transformer: six layers, 384 numbers per word. It starts as
[all-MiniLM-L6-v2](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2) (Apache 2.0) and then goes to Nova's own school.

1. Put the ONNX version of all-MiniLM-L6-v2 (`model.onnx`, `vocab.txt`) in `onnx/` next to these scripts.
2. Write out the lessons: `lines.tsv` (from `lessons.txt` and `other.txt`), `books.tsv` (written lessons), `practice.tsv`, `practice2.tsv` and `names.txt`.
   Every line is `meaning<TAB>sentence`. Nothing from the `exam_sealed*.tsv` files may be in there; `Lessons` in `Trainer.kt` sees to that.
3. `PART=1 python train.py 6 1.5 5e-5 r`, then `PART=2 python train.py 6 2.5 5e-5 r` (needs jax and optax, half an hour or more on four cores).
   It keeps photos of her brain on the way: `r_1000.pkl`, `r_4000.pkl`…
4. `python export.py r_1000 r_1000.bin` for each photo: one byte a number, only the pieces of words she needs.
5. `READER=<folder with the .bin files> FINAL=1 TrainerKt train <repo>` teaches the other half, sits the sealed exam with every photo and writes the files for the app.

## Fourth year: the same words, meaning something else
13,223 new lessons, mostly tricks ("free after the match is over", "turn the volume down on your temper"). `tricky.tsv` holds the 1,757 her old brain
got wrong or doubted. Only the other half (`own.bin`) learned them: `TRICKY=2 AVG=3`, same reader.
The reader took the lessons too, but came out worse at people's own ways of saying things (4.2 instead of 4.9 on `practice_own_words.tsv`), so she
kept the one she had, and her eyes with it. All of that was decided on practice; the sealed exams came after.

| | before | after |
|---|---|---|
| `exam_sealed_hard.tsv` (241, 148 tricks) | 8.73, 10 wrong | 8.92, 7 wrong |
| done alone in it | 78 of 93 | 74 of 93 |
| the sealed exam (607) | 9.08, 11 wrong | 9.09, 11 wrong |
