# How Nova learned to read

The reader (`app/src/main/java/com/avenor/nova/Reader.kt`) is a small transformer: six layers, 384 numbers per word. It starts as
[all-MiniLM-L6-v2](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2) (Apache 2.0) and then goes to Nova's own school.

1. Put the ONNX version of all-MiniLM-L6-v2 (`model.onnx`, `vocab.txt`) in `onnx/` next to these scripts.
2. Write out the lessons: `lines.tsv` (from `lessons.txt` and `other.txt`), `books.tsv` (written lessons), `practice.tsv`, `practice2.tsv` and `names.txt`.
   Every line is `meaning<TAB>sentence`. Nothing from `exam_sealed.tsv` or `exam_sealed2.tsv` may be in there; `Lessons` in `Trainer.kt` sees to that.
3. `PART=1 python train.py 6 1.5 5e-5 r`, then `PART=2 python train.py 6 2.5 5e-5 r` (needs jax and optax, half an hour or more on four cores).
   It keeps photos of her brain on the way: `r_1000.pkl`, `r_4000.pkl`…
4. `python export.py r_1000 r_1000.bin` for each photo: one byte a number, only the pieces of words she needs.
5. `READER=<folder with the .bin files> FINAL=1 TrainerKt train <repo>` teaches the other half, sits the sealed exam with every photo and writes the files for the app.
