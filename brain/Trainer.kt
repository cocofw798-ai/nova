import com.avenor.nova.*
import java.io.File

/** Trains Nova's own brain and examines it on sentences it never saw. "train": writes the brain; "try": learns from half of the ways to say it and is tested on the other half. */
fun main(args: Array<String>) {
    val root = File(args[1]); val r = java.util.Random(11); val assets = File(root, "app/src/main/assets/brain")
    val sense = WordSense.read(File(assets, "words.txt").inputStream(), File(assets, "sense.bin").inputStream())
    val names = ArrayList<String>(); val lines = ArrayList<Pair<Int, String>>()
    File(root, "brain/lessons.txt").forEachLine { l -> if (l.startsWith("= ")) names.add(l.drop(2).substringBefore(" |").trim()) else if (l.isNotBlank() && l[0] != '#') lines.add(names.lastIndex to l) }
    names.add("other"); File(root, "brain/other.txt").forEachLine { l -> if (l.isNotBlank() && !l.startsWith("# ")) lines.add(names.lastIndex to l) }
    fun file(n: String) = File(root, "brain/$n").takeIf { it.exists() }?.readLines().orEmpty().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 && it[0] in names }?.let { names.indexOf(it[0]) to it[1] } }
    val half = args[0] == "try"; val learn = ArrayList<Pair<Int, String>>(); val test = ArrayList<Pair<Int, String>>()
    lines.forEachIndexed { i, (n, l) -> val out = half && i % 4 == 3; val many = if (n == names.lastIndex) 60 else 26; val s = HashSet<String>(); repeat(many * 2) { if (s.size < many) s.add(Cortex.say(l, r)) }; (if (out) test else learn).addAll(s.take(if (out) 6 else many).map { n to it }) }
    // "tune": choices are made on written sentences kept apart, so the exam stays a real exam.
    val tune = args[0] == "tune"; val hidden = System.getenv("HIDDEN")?.toInt() ?: 64; val clean = System.getenv("CLEAN") == "1"; val times = System.getenv("TIMES")?.toInt() ?: 3; val rate = System.getenv("RATE")?.toFloat() ?: 0.05f
    var written = file("written.tsv"); if (tune) { val (a, b) = written.partition { Math.floorMod(it.second.lowercase().hashCode(), 7) != 0 }; written = a; test.addAll(b) } else if (!half) test.addAll(file("exam.tsv"))
    val t0 = System.currentTimeMillis()
    // The AIs that wrote them get some wrong ("turn on the flashlight" as an example of something else). Learned without a sentence, does the rest say loudly that it means something else? Then it's out.
    if (clean && written.isNotEmpty()) {
        val out = (0 until 4).toList().parallelStream().map { k ->
            val b = Cortex.new(names, sense); val rr = java.util.Random(k + 3L); val l = (learn + written.filterIndexed { i, _ -> i % 4 != k }.flatMap { listOf(it, it) }).map { it.first to b.see(it.second) }.toMutableList()
            repeat(4) { l.shuffle(rr); for ((n, s) in l) b.learn(s, n, 0.05f, rr) }
            written.filterIndexed { i, _ -> i % 4 == k }.filter { (n, s) -> b.guess(s)[0].let { it.first != names[n] && it.second > 0.75f } } }.toList().flatten().toSet()
        println("${out.size} muddled lessons left out, like: " + out.take(6).joinToString(" | ") { "${it.second} (${names[it.first]})" }); written = written.filter { it !in out }
    }
    learn.addAll(written.flatMap { x -> List(times) { x } })
    val brain = Cortex.new(names, sense, hidden); val seen = learn.map { it.first to brain.see(it.second) }.toMutableList()
    val rounds = args.getOrNull(2)?.toInt() ?: 8
    for (k in 1..rounds) { seen.shuffle(r); var miss = 0f; for ((n, s) in seen) miss += brain.learn(s, n, rate, r); if (k == 1 || k == rounds) println("round $k: surprised %.3f".format(miss / seen.size)) }
    println("${learn.size} sentences learned in ${System.currentTimeMillis() - t0} ms, ${names.size} meanings")
    val out = java.io.ByteArrayOutputStream(); brain.write(out); val small = Cortex.read(out.toByteArray().inputStream(), sense); println("brain: ${out.size() / 1024} kB")
    data class T(val want: String, val got: String, val p: Float, val s: String)
    val g = test.map { (n, s) -> small.guess(s)[0].let { T(names[n], it.first, it.second, s) } }; val jobs = g.filter { it.want != "other" }; val oth = g.filter { it.want == "other" }
    println("test: ${g.size} sentences (${jobs.size} jobs, ${oth.size} other) · first guess right: jobs ${100 * jobs.count { it.want == it.got } / maxOf(1, jobs.size)}%, other ${100 * oth.count { it.got == "other" } / maxOf(1, oth.size)}%")
    for (t in listOf(0.5f, 0.7f, 0.8f, 0.9f, 0.95f)) { val act = g.filter { it.got != "other" && it.p >= t }; println("  sure from $t: does ${100 * jobs.count { it.got == it.want && it.p >= t } / maxOf(1, jobs.size)}% of the jobs herself; wrong ${act.count { it.got != it.want }} of ${act.size} times (${act.count { it.want == "other" }} on 'other')") }
    g.filter { it.got != "other" && it.p >= 0.8f && it.got != it.want }.sortedByDescending { it.p }.take(40).forEach { println("   ✗ %.2f %s, was %s: %s".format(it.p, it.got, it.want, it.s)) }
    if (args.getOrNull(3) == "low") jobs.filter { it.got != it.want || it.p < 0.8f }.take(60).forEach { println("   ? %.2f %s, was %s: %s".format(it.p, it.got, it.want, it.s)) }
    if (args[0] == "train") {
        File(assets, "own.bin").writeBytes(out.toByteArray())
        File(assets, "meanings.txt").writeText(File(root, "brain/lessons.txt").readLines().filter { it.startsWith("= ") }.joinToString("\n") { it.drop(2).split("|").joinToString("|") { x -> x.trim() } })
        // What she repeats while she learns something new, so she doesn't lose it.
        File(assets, "keep.tsv").writeText(names.indices.flatMap { n -> learn.filter { it.first == n }.map { it.second }.distinct().shuffled(r).take(if (n == names.lastIndex) 120 else 9).map { names[n] to it } }.joinToString("\n") { "${it.first}\t${it.second}" })
    }
}
