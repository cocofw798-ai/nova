import com.avenor.nova.*
import java.io.File

/**
 * Nova's own brain at school. "try": learns and sits the practice exam (choices are made on that one). "train": also writes the brain
 * for the app, together with the reader that brain/reader taught (READER: the folder with its photos). A sentence that's in an exam is thrown out of the lessons first.
 */
class Lessons(val root: File) {
    val assets = File(root, "app/src/main/assets/brain"); val sense = (System.getenv("SENSE")?.let(::File) ?: assets).let { WordSense.read(File(it, "words.txt").inputStream(), File(it, "sense.bin").inputStream()) }
    val canon = School.canon(root); val names = canon.keys.toList() + Judge.OTHER
    val practice = School.rows(File(root, "brain/practice_exam.tsv")); val sealed = School.rows(File(root, "brain/exam_sealed.tsv")); val sealed2 = School.rows(File(root, "brain/exam_sealed2.tsv"))
    val practice2 = File(root, "brain/practice_exam2.tsv").takeIf(File::exists)?.let(School::rows).orEmpty()
    private fun maybe(f: String) = File(root, "brain/$f").takeIf(File::exists)?.let(School::rows).orEmpty()
    /** The third year: people, appointments, reminders and calls. */
    val practice3 = maybe("practice_exam3.tsv"); val sealed3 = maybe("exam_sealed3.tsv"); val paper = sealed + sealed2 + sealed3
    /** FINAL=1: every choice is made, so the practice exam is just more lessons now. The sealed ones never are. */
    private val done = System.getenv("FINAL") == "1"
    private val exams = ((if (done) emptyList() else practice + practice2 + practice3) + paper + maybe("exam_sealed_hard.tsv")).map { School.norm(it.second) }.toSet()
    private fun mine(l: List<Pair<String, String>>) = l.filter { it.first.substringBefore('=') in names && School.norm(it.second).let { s -> s.isNotEmpty() && s !in exams } }.distinctBy { School.norm(it.second) }
    /** "@" becomes an app (one in five a name nobody knows: the phone has those too), "~" a time. */
    private fun put(l0: String, r: java.util.Random): String {
        val l = l0.replace(Regex("#")) { "${if (r.nextInt(3) == 0) 1 + r.nextInt(99) else 5 * (1 + r.nextInt(19))}" }
            .replace("&", if (r.nextBoolean()) "Sam" else WHO[r.nextInt(WHO.size)]).replace("^", if (r.nextInt(5) < 2) "dentist" else WHAT[r.nextInt(WHAT.size)]).replace("*", NOTE[r.nextInt(NOTE.size)]).replace("%", DAYS[r.nextInt(DAYS.size)]); if ('@' !in l && '~' !in l) return l
        val a = if (r.nextInt(5) == 0) List(2 + r.nextInt(2)) { listOf("lo", "pix", "zen", "mo", "ka", "ly", "fit", "do", "tra", "vio", "nu", "bo", "ri", "sta", "go", "pa")[r.nextInt(16)] }.joinToString("") else Judge.KNOWN[r.nextInt(Judge.KNOWN.size)]
        val h = 1 + r.nextInt(12); val w = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")[h - 1]
        val t = when (r.nextInt(9)) { 0 -> "$h"; 1 -> "$h:${10 + r.nextInt(49)}"; 2 -> "${h}am"; 3 -> "$h pm"; 4 -> w; 5 -> "half past $w"; 6 -> "quarter to $w"; 7 -> "$w in the morning"; else -> "$w thirty" }
        return l.replace("@", a).replace("~", t)
    }
    /** The ways to say it that people wrote down, spelled out. */
    fun lines(r: java.util.Random, job: Int = 26, other: Int = 60): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>(); var n = ""
        fun add(l: String, many: Int) { val s = HashSet<String>(); repeat(many * 2) { if (s.size < many) s.add(Cortex.say(put(l, r), r)) }; out.addAll(s.map { n to it }) }
        File(root, "brain/lessons.txt").forEachLine { l -> if (l.startsWith("= ")) n = l.drop(2).substringBefore(" |").trim() else if (l.isNotBlank() && l[0] != '#') add(l, job) }
        n = Judge.OTHER; File(root, "brain/other.txt").forEachLine { l -> if (l.isNotBlank() && !l.startsWith("# ")) add(l, other) }
        val around = (System.getenv("AROUND") ?: "60").toInt(); if (around > 0) out.addAll(handsOff(out.filter { it.first != Judge.OTHER }, around, r))
        return mine(out)
    }
    /** Written before she had a desk: "what's my next appointment" was something for her AIs then. Those would teach her the wrong thing now. */
    private fun old(x: Pair<String, String>) = x.first == Judge.OTHER && DeskWords.parse(x.second) != null
    fun written(vararg f: String) = mine(f.flatMap { File(root, "brain/$it").takeIf(File::exists)?.let(School::rows).orEmpty().filterNot(::old) } + if (done) (practice + practice2 + practice3).filterNot(::old).map { it.first.substringBefore('=') to it.second } else emptyList())
}

/** People, appointments, reminders and days in her lessons. On the phone yours read as "Sam" and "dentist" to her, so these only have to be a bit of everything. */
private val WHO = "Lisa,Tom,mum,dad,Emma,Daan Visser,grandma,Noah,Julia,my brother,my boss,Bram Bakker,Priya,Yusuf,Anna Kowalski,Mateo,my sister,uncle Rob,Fatima,Chris,Zoë,Kees de Jong,Maria Rossi,Alex,my landlord,Imke,Ravi Patel,aunt May,Jesse,Sofie".split(',')
private val WHAT = "haircut,job interview,yoga,flight,meeting,doctor,gym,driving lesson,exam,dinner with Emma,maths exam,swimming,appointment,class,therapy,concert,car service,lunch with Tom,piano lesson,training,party,vet,parents evening,flight to Rome,work shift,physio,standup,choir,date,wedding".split(',')
private val NOTE = "dentist,water the plants,call the plumber,pay the rent,trash,buy milk,library books,homework,the laundry,passport,pills,groceries,call mum,the parcel,the bins".split(','); private val DAYS = "tomorrow,today,tomorrow,on friday,tonight,on monday,this saturday,tuesday,on wednesday,on sunday,thursday".split(',')

/** The same jobs, but not asked for: a question about it, somebody else's, not now, or already over. All of those are "keep your hands off". */
private val TALK = listOf("how do i %", "how can i % by myself", "how do you % on an iphone", "don't % yet", "do not % please", "please don't %", "never % without asking me", "did you just %", "why did you %", "why did my phone % by itself", "can you explain how to %", "what happens if i %",
    "my friend told me to %", "my mum always tells me to %", "i forgot to % yesterday", "i already asked you to % this morning", "i will % later", "i'll % when i'm home", "i was going to % but never mind", "% when i get home", "% after this call", "% in ten minutes", "% tomorrow morning", "% every morning", "% if it rains",
    "% on my laptop", "% on my mum's phone", "remind me to % tonight", "tell sam to %", "is it possible to % with a widget", "is it bad to % all the time", "does it cost battery to %", "you didn't % when i asked", "i don't want you to %", "should i %", "someone asked me to %", "% and then text mum", "% then send lisa a photo", "who told you to %", "i tried to % and it didn't work")
private val DOING = Regex("^(turn|switch|open|set|take|lock|play|skip|show|make|put|mute|start|stop|pause|go|scroll|enable|disable|launch|pull|lower|raise|unmute|silence|dim|grab|check|read|give|tell|kill|crank|resume|wake|get|bring|shut|activate|close|begin|end) .*")
fun handsOff(jobs: List<Pair<String, String>>, many: Int, r: java.util.Random): List<Pair<String, String>> = jobs.filter { DOING.matches(it.second) && it.second.length < 48 && " i " !in it.second }.groupBy { it.first }.toSortedMap().values
    .flatMap { l -> List(many) { Judge.OTHER to TALK[r.nextInt(TALK.size)].replace("%", l[r.nextInt(l.size)].second.trimEnd('.', '!', '?').removeSuffix(" please")) } }.distinct()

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
    val base = l.lines(java.util.Random(11)); val books = l.written(*env("BOOKS", "written.tsv").split(',').toTypedArray()).let { all -> val hard = School.rows(File(l.root, "brain/tricky.tsv")).map { School.norm(it.second) }.toSet(); all + List(env("TRICKY", "0").toInt()) { all.filter { School.norm(it.second) in hard } }.flatten() }
    when (System.getenv("MODE") ?: a[0]) {
        "try" -> { val t0 = System.currentTimeMillis(); val b = small(l, school(l, p, base, books)); println(env("TAG", "") + " " + School.say(Judge.exam(b.first, l.canon, l.practice)) + " · ${b.second.size / 1024} kB, ${(System.currentTimeMillis() - t0) / 1000}s") }
        // The brain for the app, and the line she climbed: the sealed exam after so many sentences. Nothing is chosen by looking at it.
        "train" -> { val photos = File(env("READER", "")).listFiles().orEmpty().mapNotNull { x -> Regex("r_(\\d+)\\.bin").matchEntire(x.name)?.let { it.groupValues[1].toInt() to x } }.sortedBy { it.first }; require(photos.isNotEmpty()) { "no reader" }
            val at = HashMap<Int, Cortex>(); val b = small(l, school(l, p, base, books) { n, b -> if (n in photos.dropLast(1).map { it.first }) at[n] = b.copy() }); val paper = l.paper; val line = ArrayList<String>()
            for ((i, x) in photos.withIndex()) { val r = Reader.read(x.second.inputStream()); r.ahead(paper.map { it.second }); val c = (if (i == photos.lastIndex) b.first else at[x.first] ?: b.first).with(r)
                val m = Judge.exam(c, l.canon, paper); println("after ${x.first} sentences: ${School.say(m)}"); line += java.lang.String.format(java.util.Locale.US, "%d\t%.2f\t%.1f\t%.1f\t%d", x.first, m.mark, 100f * m.right / m.asked, 100f * m.alone / m.jobs, m.oops)
                if (i == photos.lastIndex) { println("the old jobs: " + School.say(Judge.exam(c, l.canon, l.sealed)) + "\nthe new jobs: " + School.say(Judge.exam(c, l.canon, l.sealed2)) + "\nher desk: " + School.say(Judge.exam(c, l.canon, l.sealed3)))
                    val k = keep(l, base + books, env("KEEP", "20").toInt(), env("KEEPO", "400").toInt()); r.ahead(k.map { it.second }); File(l.assets, "keep.bin").writeBytes(r.pack(k.map { it.second })); File(l.assets, "keep.tsv").writeText(k.joinToString("\n") { "${it.first}\t${it.second}" }); x.second.copyTo(File(l.assets, "reader.bin"), true) } }
            File(l.assets, "own.bin").writeBytes(b.second); File(l.assets, "school.tsv").writeText(line.joinToString("\n") + "\n"); File(l.assets, "exam.tsv").writeText(paper.joinToString("\n") { "${it.first}\t${it.second}" } + "\n") }
        // Lessons on the phone: half of the practice exam plays a person who teaches her one sentence at a time, the other half says what that did.
        "teach" -> { val r = java.util.Random(env("SEED", "7").toLong()); val (person, rest) = l.practice.shuffled(r).let { it.take(it.size / 2) to it.drop(it.size / 2) }
            var b = Cortex.read(File(env("OWN", "${l.assets}/own.bin")).inputStream(), l.sense).with(Reader.read(File(env("READER", "${l.assets}/reader.bin")).inputStream()).also { it.ahead(l.practice.map { it.second }) }); Cortex.FLOOR = env("FLOOR", "-6").toFloat(); Cortex.SURE = env("SURE", "0.97").toFloat(); val k = keep(l, base + books, env("KEEP", "20").toInt(), env("KEEPO", "400").toInt()); val had = ArrayList<Pair<String, String>>(); val born = b; var dared = 0
            val need = person.filter { (n, s) -> n != Judge.OTHER && Judge.fits(s, n) && Judge.fill(l.canon[n].orEmpty(), s) != null && b.guess(s)[0].let { it.first != n || it.second < Judge.need(n) } }
            print(env("TAG", "") + " 0: %.2f".format(Judge.exam(b, l.canon, rest).mark)); val t = System.currentTimeMillis()
            for (x in need.take(60)) { val c = b.copy(); c.practise(had.takeLast(30) + x, k, born, env("PR", "0.08").toFloat(), env("PS", "0.3").toFloat(), env("PM", "40").toInt(), env("PX", "6").toInt()); b = c; had += x; if (b.guess(x.second)[0].let { it.first == x.first && it.second >= Judge.need(it.first) }) dared++; if (had.size in listOf(5, 15, 30, 60)) print(" · ${had.size}: %.2f".format(Judge.exam(b, l.canon, rest).mark)) }
            println(" · knows ${had.count { b.guess(it.second)[0].first == it.first }} of ${had.size} taught, dares ${had.count { b.guess(it.second)[0].let { g -> g.first == it.first && g.second >= Judge.need(g.first) } }} · right after a lesson $dared · " + School.say(Judge.exam(b, l.canon, rest)) + " · ${(System.currentTimeMillis() - t) / had.size} ms a lesson") }
    }
}
