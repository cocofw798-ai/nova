import com.avenor.nova.*
import java.io.File

/**
 * Nova's own brain at school. "try": learns and sits the practice exam (choices are made on that one). "train": also writes the brain
 * for the app. "exam": the sealed exam, for a mark only. A sentence that's in an exam is thrown out of the lessons first.
 */
class Lessons(val root: File) {
    val assets = File(root, "app/src/main/assets/brain"); val sense = (System.getenv("SENSE")?.let(::File) ?: assets).let { WordSense.read(File(it, "words.txt").inputStream(), File(it, "sense.bin").inputStream()) }
    val canon = School.canon(root); val names = canon.keys.toList() + Judge.OTHER
    val practice = School.rows(File(root, "brain/practice_exam.tsv")); val sealed = School.rows(File(root, "brain/exam_sealed.tsv"))
    private val exams = (practice + sealed).map { School.norm(it.second) }.toSet()
    private fun mine(l: List<Pair<String, String>>) = l.filter { it.first in names && School.norm(it.second).let { s -> s.isNotEmpty() && s !in exams } }.distinctBy { School.norm(it.second) }
    /** The ways to say it that people wrote down, spelled out. */
    fun lines(r: java.util.Random, job: Int = 26, other: Int = 60): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>(); var n = ""
        fun add(l: String, many: Int) { val s = HashSet<String>(); repeat(many * 2) { if (s.size < many) s.add(Cortex.say(l, r)) }; out.addAll(s.map { n to it }) }
        File(root, "brain/lessons.txt").forEachLine { l -> if (l.startsWith("= ")) n = l.drop(2).substringBefore(" |").trim() else if (l.isNotBlank() && l[0] != '#') add(l, job) }
        n = Judge.OTHER; File(root, "brain/other.txt").forEachLine { l -> if (l.isNotBlank() && !l.startsWith("# ")) add(l, other) }
        return mine(out)
    }
    fun written(vararg f: String) = mine(f.flatMap { File(root, "brain/$it").takeIf(File::exists)?.let(School::rows).orEmpty() })
}

/** Typing the way people type: one or two letters gone, doubled, swapped, or the neighbour's. */
fun sloppy(s: String, r: java.util.Random): String {
    val w = s.split(' ').toMutableList(); val at = w.indices.filter { w[it].length > 3 && w[it].all(Char::isLetter) }; if (at.isEmpty()) return s
    repeat(if (at.size > 3 && r.nextInt(3) == 0) 2 else 1) { val i = at[r.nextInt(at.size)]; val x = StringBuilder(w[i]); if (x.length > 3) { val k = 1 + r.nextInt(x.length - 2)
        when (r.nextInt(4)) { 0 -> x.deleteCharAt(k); 1 -> x.insert(k, x[k]); 2 -> { val c = x[k]; x.setCharAt(k, x[k + 1]); x.setCharAt(k + 1, c) }; else -> { val row = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").first { x[k].lowercaseChar() in it || it[0] == 'z' }; val p = row.indexOf(x[k].lowercaseChar()); if (p >= 0) x.setCharAt(k, row[if (p == 0) 1 else p - 1]) } }; w[i] = x.toString() } }
    return w.joinToString(" ")
}
private val BEFORE = listOf("hey", "hey nova", "ok", "um", "please", "can you", "could you", "could you maybe", "hey can u", "yo", "nova", "pls", "i want you to", "can you please", "hi")
private val AFTER = listOf("please", "pls", "thanks", "thx", "for me", "real quick", "now", "lol", "ok", "if you don't mind", "right now", "asap", "nova", "would you", "thank you")
fun wrapped(s: String, r: java.util.Random) = (if (r.nextBoolean()) BEFORE[r.nextInt(BEFORE.size)] + " " else "") + s.trimEnd('.', '!') + (if (r.nextInt(3) > 0) " " + AFTER[r.nextInt(AFTER.size)] else "")

class Plan(val hidden: Int, val buckets: Int, val rate: Float, val rounds: Int, val times: Int, val typos: Int, val wrap: Int, val seed: Long, val blur: Float, val avg: Int)

fun school(l: Lessons, p: Plan, base: List<Pair<String, String>>, extra: List<Pair<String, String>>, soft: Map<String, FloatArray> = emptyMap(), step: (Int, Cortex) -> Unit = { _, _ -> }): Cortex {
    val r = java.util.Random(p.seed); val b = Cortex.new(l.names, l.sense, p.hidden, p.seed, p.buckets)
    fun see(x: Pair<String, String>, from: String = x.second) = Triple(l.names.indexOf(x.first), b.see(x.second), soft[from])
    val fixed = base.map { see(it) } + extra.map { see(it) }.let { e -> List(p.times) { e }.flatten() }; var mean: Cortex? = null; var read = 0; step(0, b)
    for (k in 1..p.rounds) {
        // Every round other typos and other words around it: the meaning is what stays the same.
        val fresh = (extra + base.filter { r.nextInt(3) == 0 }).flatMap { x -> val o = ArrayList<Triple<Int, Seen, FloatArray?>>(); if (r.nextInt(100) < p.typos) o += see(x.first to sloppy(x.second, r), x.second); if (r.nextInt(100) < p.wrap && x.first != Judge.OTHER) o += see(x.first to wrapped(x.second, r), x.second); o }
        for ((n, s, w) in (fixed + fresh).shuffled(r)) { b.learn(s, n, p.rate, r, w, p.blur); step(++read, b) }
        if (k > p.rounds - p.avg) { val m = mean; if (m == null) mean = b.copy() else m.blend(b, 1f / (k - (p.rounds - p.avg))) }
    }
    return mean ?: b
}
fun small(l: Lessons, b: Cortex): Pair<Cortex, ByteArray> { val o = java.io.ByteArrayOutputStream(); b.write(o); return Cortex.read(o.toByteArray().inputStream(), l.sense) to o.toByteArray() }

/**
 * Classmates: each learns from three quarters of the written lessons and says what it makes of the last quarter. Where they loudly say something
 * else, the AI that wrote the lesson had it wrong, and it goes out. Where they doubt, so may she ([trust]: how much the label still counts).
 */
fun classmates(l: Lessons, p: Plan, base: List<Pair<String, String>>, extra: List<Pair<String, String>>, trust: Float, loud: Float, mates: Int = 4): Pair<List<Pair<String, String>>, Map<String, FloatArray>> {
    val o = java.util.concurrent.ConcurrentHashMap<String, FloatArray>()
    (0 until mates).toList().parallelStream().forEach { k -> val b = school(l, Plan(p.hidden, p.buckets, p.rate, 5, p.times, p.typos, p.wrap, p.seed + 31 + k, p.blur, 0), base, extra.filterIndexed { i, _ -> i % mates != k }); extra.filterIndexed { i, _ -> i % mates == k }.forEach { o[it.second] = b.odds(b.see(it.second)) } }
    val good = extra.filter { (n, s) -> val q = o[s]!!; val top = q.indices.maxByOrNull { q[it] }!!; !(l.names[top] != n && q[top] >= loud) }
    return good to if (trust >= 1f) emptyMap() else good.associate { (n, s) -> val q = o[s]!!; val x = l.names.indexOf(n); s to FloatArray(q.size) { (1 - trust) * q[it] + if (it == x) trust else 0f } }
}

/** What she keeps on the phone to refresh old things with while she learns new ones. */
fun keep(l: Lessons, all: List<Pair<String, String>>, each: Int, other: Int): List<Pair<String, String>> { val r = java.util.Random(4); return l.names.flatMap { n -> all.filter { it.first == n }.shuffled(r).take(if (n == Judge.OTHER) other else each) } }

fun main(a: Array<String>) {
    val l = Lessons(File(a[1])); fun env(k: String, d: String) = System.getenv(k) ?: d
    val p = Plan(env("HIDDEN", "64").toInt(), env("BUCKETS", "16384").toInt(), env("RATE", "0.05").toFloat(), env("ROUNDS", "6").toInt(), env("TIMES", "2").toInt(), env("TYPOS", "60").toInt(), env("WRAP", "60").toInt(), env("SEED", "7").toLong(), env("BLUR", "0").toFloat(), env("AVG", "0").toInt())
    val base = l.lines(java.util.Random(11)); val books = l.written(*env("BOOKS", "written.tsv").split(',').toTypedArray())
    when (System.getenv("MODE") ?: a[0]) {
        "try" -> { val t0 = System.currentTimeMillis(); val b = small(l, school(l, p, base, books)); println(env("TAG", "") + " " + School.say(Judge.exam(b.first, l.canon, l.practice)) + " · ${b.second.size / 1024} kB, ${(System.currentTimeMillis() - t0) / 1000}s") }
        // The brain for the app, and the line she climbed: the sealed exam after so many sentences. Nothing is chosen by looking at it.
        "train" -> { val at = listOf(0, 250, 500, 1000, 2000, 4000, 8000, 16000, 32000, 64000, 128000); val line = ArrayList<String>()
            fun mark(n: Int, b: Cortex) = Judge.exam(b, l.canon, l.sealed).let { m -> println("after $n sentences: " + School.say(m)); line += java.lang.String.format(java.util.Locale.US, "%d\t%.2f\t%.1f\t%.1f\t%d", n, m.mark, 100f * m.right / m.asked, 100f * m.alone / m.jobs, m.oops) }
            var last = 0; val b = small(l, school(l, p, base, books) { n, b -> last = n; if (n in at) mark(n, b) }); mark(last, b.first)
            File(l.assets, "own.bin").writeBytes(b.second); File(l.assets, "school.tsv").writeText(line.joinToString("\n") + "\n"); File(l.assets, "exam.tsv").writeText(l.sealed.joinToString("\n") { "${it.first}\t${it.second}" } + "\n")
            File(l.assets, "keep.tsv").writeText(keep(l, base + books, env("KEEP", "26").toInt(), env("KEEPO", "400").toInt()).joinToString("\n") { "${it.first}\t${it.second}" })
            println("practice: " + School.say(Judge.exam(b.first, l.canon, l.practice))) }
        // Lessons on the phone: half of the practice exam plays a person who teaches her one sentence at a time, the other half says what that did.
        "teach" -> { val r = java.util.Random(env("SEED", "7").toLong()); val (person, rest) = l.practice.shuffled(r).let { it.take(it.size / 2) to it.drop(it.size / 2) }
            var b = Cortex.read(File(l.assets, "own.bin").inputStream(), l.sense); val k = keep(l, base + books, env("KEEP", "26").toInt(), env("KEEPO", "400").toInt()); val had = ArrayList<Pair<String, String>>(); val born = b
            val need = person.filter { (n, s) -> n != Judge.OTHER && Judge.fits(s) && Judge.fill(l.canon[n].orEmpty(), s) != null && b.guess(s)[0].let { it.first != n || it.second < Judge.need(n) } }
            print(env("TAG", "") + " 0: %.2f".format(Judge.exam(b, l.canon, rest).mark)); val t = System.currentTimeMillis()
            for (x in need.take(60)) { val c = b.copy(); c.practise(had.takeLast(30) + x, k, born); b = c; had += x; if (had.size in listOf(5, 15, 30, 60)) print(" · ${had.size}: %.2f".format(Judge.exam(b, l.canon, rest).mark)) }
            println(" · knows ${had.count { b.guess(it.second)[0].first == it.first }} of ${had.size} taught · " + School.say(Judge.exam(b, l.canon, rest)) + " · ${(System.currentTimeMillis() - t) / had.size} ms a lesson") }
    }
}
