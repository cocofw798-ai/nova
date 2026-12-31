package com.avenor.nova

import com.avenor.nova.ui.film
import com.avenor.nova.ui.ink
import com.avenor.nova.ui.veil
import com.avenor.nova.ui.hs
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.Nova
import com.avenor.nova.ui.RoomArt
import com.avenor.nova.ui.Signs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * A page a week: her drawings, what she found out, her grade, something that happened to the two of you, glued in on Sunday
 * evening. Only things of hers: nothing you asked for, no messages, no names. Pages stay on the phone.
 */
object Scrapbook {
    enum class Kind { Drawing, Find, Grade, Thing, Grew, Moment }
    data class Piece(val kind: Kind, val text: String, val art: String = "", val small: String = "")
    data class Page(val week: Long, val title: String, val words: String, val pieces: List<Piece>)

    val pages = mutableStateListOf<Page>()
    val open = mutableStateOf(false)
    private class Lived(val time: Long, val what: String)
    private val lived = ArrayDeque<Lived>()
    @Volatile private var loaded = false
    @Volatile private var busy = false
    internal const val WEEK = 7 * 86_400_000L

    private fun file(c: Context) = File(c.filesDir, "nova_scrapbook.json")
    @Synchronized
    fun init(c: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            val o = JSONObject(file(c).readText())
            o.optJSONArray("lived")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { lived.add(Lived(it.getLong("t"), it.getString("w"))) } }
            o.optJSONArray("pages")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { p ->
                val l = p.getJSONArray("p"); pages.add(Page(p.getLong("w"), p.getString("t"), p.optString("s"), (0 until l.length()).map { l.getJSONObject(it) }.mapNotNull { x -> runCatching { Piece(Kind.valueOf(x.getString("k")), x.getString("t"), x.optString("a"), x.optString("s")) }.getOrNull() })) } }
        }
    }
    private fun save(c: Context) = runCatching {
        val o = JSONObject().put("lived", JSONArray().apply { lived.forEach { put(JSONObject().put("t", it.time).put("w", it.what)) } })
            .put("pages", JSONArray().apply { pages.toList().forEach { p -> put(JSONObject().put("w", p.week).put("t", p.title).put("s", p.words).put("p", JSONArray().apply { p.pieces.forEach { put(JSONObject().put("k", it.kind.name).put("t", it.text).put("a", it.art).put("s", it.small)) } })) } })
        val tmp = File(c.filesDir, "nova_scrapbook.tmp"); tmp.writeText(o.toString()); tmp.renameTo(file(c))
    }
    internal fun reset(c: Context) { file(c).delete(); pages.clear(); lived.clear(); open.value = false; loaded = true; busy = false }

    /** Something happened to her (see [Soul.lived]); with its time, for the page. */
    fun note(c: Context, what: String, now: Long = System.currentTimeMillis()) {
        init(c)
        synchronized(this) { lived.addLast(Lived(now, what.take(180))); while (lived.size > 60 || lived.firstOrNull()?.let { now - it.time > 2 * WEEK } == true) lived.removeFirst(); save(c) }
    }

    /** Monday 0:00 of the week [t] is in. */
    fun week(t: Long): Long = Calendar.getInstance().apply { timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); add(Calendar.DAY_OF_YEAR, -((get(Calendar.DAY_OF_WEEK) + 5) % 7)) }.timeInMillis
    internal fun next(week: Long): Long = week(week + WEEK + 12 * 3_600_000L) // not just seven days further: the clock changes twice a year
    /** The page that should be there by now: this week's from Sunday evening on, else last week's. */
    internal fun due(now: Long): Long = week(now).let { w -> val c = Calendar.getInstance().apply { timeInMillis = now }; if (c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY && c.get(Calendar.HOUR_OF_DAY) >= 19) w else week(w - 12 * 3_600_000L) }
    fun dates(w: Long): String { val f = SimpleDateFormat("d MMM", Locale.getDefault()); return "${f.format(Date(w))} – ${f.format(Date(next(w) - 3_600_000L))}" }

    /** Everything of hers from that week that can be glued in. At most seven pieces: a page, not a list. */
    internal fun gather(c: Context, from: Long, to: Long = next(from)): List<Piece> {
        Hobby.init(c); Play.init(c); Room.init(c); Growth.init(c); Exams.init(c)
        fun inIt(t: Long) = t in from until to
        val out = ArrayList<Piece>()
        out += Play.drawings.toList().filter { inIt(it.time) && it.art.isNotEmpty() }.takeLast(2).map { Piece(Kind.Drawing, it.line.ifEmpty { "Made this for you" }, it.art) }
        out += Hobby.finds.toList().filter { inIt(it.time) }.takeLast(2).map { Piece(Kind.Find, it.fact.let { f -> if (f.length > 130) f.take(127).substringBeforeLast(' ') + "…" else f }, it.art, it.about) }
        val f = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        Exams.list.toList().filter { e -> runCatching { inIt(f.parse(e.day)!!.time + 12 * 3_600_000L) }.getOrDefault(false) }.maxByOrNull { it.grade }?.let { out += Piece(Kind.Grade, "${it.right} of ${it.counted.size} right", small = Exams.show(it.grade)) }
        Growth.picks.toList().filter { inIt(it.time) }.lastOrNull()?.let { out += Piece(Kind.Grew, it.what, small = it.why) }
        Room.things.toList().filter { inIt(it.time) }.takeLast(1).forEach { o -> Room.thing(o.id)?.let { out += Piece(Kind.Thing, it.name, small = o.id) } }
        return out
    }
    /** What happened, told by her about herself: "You played…" becomes "I played…". */
    internal fun mine(s: String): String {
        // The human first ("#"), so only she is left to become "I".
        var t = s.replace("Your human", "#You").replace("your human's", "#your").replace("your human", "#you").replace("Their", "#Your").replace(" their ", " #your ").replace(" they ", " #you ")
        t = t.replace(Regex("(?<!#)\\b[Yy]ou were\\b"), "I was").replace(Regex("(?<!#)\\b[Yy]ou've\\b"), "I've").replace(Regex("(?<!#)\\b[Yy]ourself\\b"), "myself").replace(Regex("(?<!#)\\bYour\\b"), "My").replace(Regex("(?<!#)\\byour\\b"), "my")
            .replace(Regex("(?<!#)\\b(for|with|to|at|let|wrote|told|gave|showed) you\\b"), "$1 me").replace(Regex("(?<!#)\\b[Yy]ou\\b"), "I")
        return t.replace("#", "")
    }

    /** The plain page, when no AI is there to write it. */
    internal fun plain(pieces: List<Piece>): Pair<String, String> {
        val find = pieces.firstOrNull { it.kind == Kind.Find }; val grade = pieces.firstOrNull { it.kind == Kind.Grade }
        return (find?.let { "The week of the ${it.small.lowercase()}" } ?: if (pieces.any { it.kind == Kind.Drawing }) "A week with a drawing" else "Our week") to
            listOfNotNull(find?.let { "I couldn't stop thinking about ${it.small.lowercase()}." }, grade?.let { "And I got ${it.small} on my exam!" }).ifEmpty { listOf("A quiet week, but ours.") }.joinToString(" ")
    }
    @Volatile internal var testAnswer: ((String) -> String?)? = null
    private fun ask(c: Context, pieces: List<Piece>, happened: List<String>): JSONObject? {
        val q = """${Room.me(c)}
You keep a scrapbook with your human and glue in one page a week. This is what's on this week's page:
${pieces.joinToString("\n") { p -> "- " + when (p.kind) { Kind.Drawing -> "a drawing you made: ${p.text}"; Kind.Find -> "something you found out about ${p.small}: ${p.text}"; Kind.Grade -> "your best exam grade: ${p.small} out of 10"; Kind.Grew -> "how you changed: ${p.text}"; Kind.Thing -> "new in your room: ${p.text}"; Kind.Moment -> p.text } }}
${if (happened.isEmpty()) "" else "What happened to you this week:\n" + happened.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n")}
Answer with only JSON: {"title": "the page's title, 2 to 6 words, no emoji", "words": "what you write under it, 1 or 2 short sentences to your human, warm and a bit funny, only about what's above", "moment": the number of the funniest or sweetest thing that happened, or 0}"""
        val t = testAnswer
        val cfg = if (t == null) Agent.configFrom(c).takeIf { it.drivers.isNotEmpty() } ?: return null else null
        val raw = (if (t != null) t(q) else runCatching { Agent.askText(cfg!!, q) }.getOrNull()) ?: return null
        return runCatching { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }.getOrNull()
    }

    /** With every half-hourly check. True when a new page was made. */
    fun maybe(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        init(c)
        if (busy) return false
        busy = true
        try {
            val w = due(now)
            // The first time: the weeks before, as far as she still has something of them.
            if (pages.isEmpty()) { var x = w; val old = ArrayList<Page>(); repeat(4) { x = week(x - 12 * 3_600_000L); val l = gather(c, x); if (l.size >= 2) old += plain(l).let { (t, s) -> Page(x, t, s, l) } }; if (old.isNotEmpty()) put(c, old) }
            if (pages.any { it.week == w }) return false
            val l = gather(c, w); val happened = synchronized(this) { lived.filter { it.time in w until next(w) }.map { it.what }.distinct().takeLast(12) }
            if (l.size + minOf(1, happened.size) < 2) return false // an empty page isn't a page
            val j = ask(c, l, happened); val (t0, s0) = plain(l)
            val moment = happened.getOrNull((j?.optInt("moment") ?: 0) - 1) ?: if (j == null) happened.lastOrNull() else null
            val page = Page(w, Room.line(j, "title", 48).ifEmpty { t0 }, Room.line(j, "words", 220).ifEmpty { s0 }, l + listOfNotNull(moment?.let { Piece(Kind.Moment, mine(it)) }))
            put(c, listOf(page))
            ActivityLog.log("ai", "A new page in her scrapbook")
            if (now - next(w) < 3 * 86_400_000L) Visits.come(c, Visits.Visit("scrapbook", Visits.Kind.Show, l.firstOrNull { it.art.isNotEmpty() }?.let { Signs.unpack(it.art) } ?: Signs.of("book"), "I glued in our page of this week: \"${page.title}\". Shall we look?", "Show me", "Later",
                "I made a new page in our scrapbook: **${page.title}**. It's in My room 📖", onNo = { "It's in my room, whenever you like!" }) { open.value = true; Visits.open(it, Tab.Room); "" })
            return true
        } finally { busy = false }
    }
    private fun put(c: Context, l: List<Page>) { synchronized(this) { val all = (pages.toList() + l).distinctBy { it.week }.sortedBy { it.week }.takeLast(60); androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { pages.clear(); pages.addAll(all) }; save(c) } }
}

private val INK = Color(0xFF4A2A3F)
private val PAPER = Color(0xFFFFF6E6)

/** In her room: the book, with the last page peeking out. */
@Composable
fun ScrapbookCard() {
    val ctx = LocalContext.current
    remember { Scrapbook.init(ctx); 0 }
    val l = Scrapbook.pages.toList()
    Column(Modifier.fillMaxWidth().padding(top = 14.dp).clip(RoundedCornerShape(22.dp)).background(film(0x26FFFFFF)).clickable(enabled = l.isNotEmpty()) { Scrapbook.open.value = true }.padding(14.dp)) {
        Text("Our scrapbook", color = ink(0xFFE3B6D6), fontSize = 12.sp, fontFamily = Nova.Sans)
        val p = l.lastOrNull()
        if (p == null) Text("Still empty. On Sunday evening she glues in the first page: her drawings, what she found out, her grade.", color = ink(0xFFD9BFD8), fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp))
        else Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(92.dp, 76.dp)) {
                Box(Modifier.offset(6.dp, 4.dp).size(80.dp, 66.dp).rotate(5f).clip(RoundedCornerShape(5.dp)).background(Color(0xFFE9D3B8)))
                Box(Modifier.size(80.dp, 66.dp).rotate(-3f).clip(RoundedCornerShape(5.dp)).background(PAPER), contentAlignment = Alignment.Center) { val art = p.pieces.firstOrNull { it.art.isNotEmpty() }; VisitOverlay.Pic(remember(p) { art?.let { Signs.unpack(it.art) } ?: Signs.of("book") }, 44.dp) }
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(p.title, color = Nova.Text, fontFamily = Nova.Serif, fontSize = 20.hs, lineHeight = 23.hs)
                Text("${Scrapbook.dates(p.week)} · ${l.size} ${if (l.size == 1) "page" else "pages"}", color = ink(0xFFD9BFD8), fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
            }
            Text("Open", color = Nova.Pink, fontSize = 13.sp)
        }
    }
}

/** The book itself. */
@Composable
fun ScrapbookSheet(onClose: () -> Unit) {
    val ctx = LocalContext.current
    remember { Scrapbook.init(ctx); 0 }
    val l = Scrapbook.pages.toList()
    var at by remember { mutableIntStateOf(l.lastIndex) }
    val p = l.getOrNull(at.coerceIn(0, maxOf(0, l.lastIndex))) ?: run { LaunchedEffect(Unit) { onClose() }; return }
    Over(onClose) {
        BookPage(p, Modifier.weight(1f, fill = false))
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (at > 0) QuietPill("‹ Before") { at-- }
            if (at < l.lastIndex) QuietPill("Next ›") { at++ }
            Spacer(Modifier.weight(1f)); Text("${at + 1} / ${l.size}", color = Nova.Muted, fontSize = 12.sp); QuietPill("Close", onClose)
        }
    }
}

@Composable
internal fun BookPage(p: Scrapbook.Page, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PAPER).drawBehind {
        // Dotted paper, like a bullet journal.
        val s = 17.dp.toPx(); var y = s; while (y < size.height) { var x = s; while (x < size.width) { drawCircle(Color(0x1F8A5A4A), 1.1.dp.toPx(), Offset(x, y)); x += s }; y += s }
    }.verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text(Scrapbook.dates(p.week), color = Color(0xFFB0788E), fontSize = 11.sp, fontFamily = Nova.Sans)
        Text(p.title, color = INK, fontFamily = FontFamily.Cursive, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 35.sp, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
        // Little pieces two by two, wide ones on their own, all a bit crooked.
        val small = p.pieces.filter { it.kind in setOf(Scrapbook.Kind.Drawing, Scrapbook.Kind.Grade, Scrapbook.Kind.Thing) }; val wide = p.pieces - small.toSet()
        var n = 0
        small.chunked(2).forEachIndexed { i, row ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) { row.forEach { Glued(it, n++, Modifier.width(134.dp)) } }
            wide.getOrNull(i)?.let { Glued(it, n++, Modifier.fillMaxWidth().padding(top = 14.dp)) }
        }
        wide.drop((small.size + 1) / 2).forEach { Glued(it, n++, Modifier.fillMaxWidth().padding(top = 14.dp)) }
        Text(p.words, color = INK, fontFamily = FontFamily.Cursive, fontSize = 21.sp, lineHeight = 26.sp, modifier = Modifier.padding(top = 18.dp))
        Text("Nova ♡", color = Color(0xFFC2418F), fontFamily = FontFamily.Cursive, fontWeight = FontWeight.Bold, fontSize = 22.sp, modifier = Modifier.align(Alignment.End).padding(top = 2.dp, bottom = 4.dp))
    }
}

/** One piece on the page, with a strip of tape. */
@Composable
private fun Glued(p: Scrapbook.Piece, n: Int, modifier: Modifier) {
    val turn = listOf(-2.6f, 2.2f, -1.2f, 1.6f, -2f, 1f)[n % 6]; val tape = listOf(Color(0x99F6A9CF), Color(0x99A9D8F6), Color(0x99F6E0A0), Color(0x99B9E8C0))[n % 4]
    if (p.kind == Scrapbook.Kind.Grade) {
        val g = p.small.toDoubleOrNull() ?: 0.0; val c = if (g >= 7.5) Color(0xFF2E9C82) else if (g >= 5.5) Color(0xFFCC7A1E) else Color(0xFFC94A62)
        Box(modifier, contentAlignment = Alignment.Center) { Column(Modifier.size(112.dp).rotate(-9f).border(3.dp, c, CircleShape).padding(5.dp).border(1.dp, c, CircleShape), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("Exam", color = c, fontSize = 11.sp, fontFamily = Nova.Sans); Text(p.small, color = c, fontSize = 32.hs, lineHeight = 34.hs, fontWeight = FontWeight.Bold, fontFamily = Nova.Serif); Text(p.text, color = c, fontSize = 11.sp, textAlign = TextAlign.Center) } }
        return
    }
    val wide = p.kind == Scrapbook.Kind.Find
    Box(modifier.rotate(if (p.kind == Scrapbook.Kind.Drawing || p.kind == Scrapbook.Kind.Thing) turn else turn / 3), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.fillMaxWidth().padding(top = 7.dp).border(1.dp, Color(0x22000000), RoundedCornerShape(4.dp)).background(if (wide) Color(0xFFFDE9F1) else if (p.kind == Scrapbook.Kind.Moment) Color(0xFFFFF3C4) else Color.White, RoundedCornerShape(4.dp)).padding(11.dp)) {
            when (p.kind) {
                Scrapbook.Kind.Drawing, Scrapbook.Kind.Thing -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    VisitOverlay.Pic(remember(p) { if (p.kind == Scrapbook.Kind.Thing) RoomArt.alone(p.small) else Signs.unpack(p.art) ?: Signs.of("heart") }, 78.dp)
                    Text(if (p.kind == Scrapbook.Kind.Thing) "New: ${p.text}" else p.text, color = INK, fontFamily = FontFamily.Cursive, fontSize = 15.sp, lineHeight = 17.sp, maxLines = 3, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                }
                Scrapbook.Kind.Find -> Row(verticalAlignment = Alignment.CenterVertically) {
                    if (p.art.isNotEmpty()) VisitOverlay.Pic(remember(p) { Signs.unpack(p.art) ?: Signs.of("book") }, 54.dp)
                    Column(Modifier.padding(start = if (p.art.isEmpty()) 0.dp else 11.dp)) { Text(p.small, color = Color(0xFFB03A78), fontSize = 12.sp, fontWeight = FontWeight.Bold); Text(p.text, color = INK, fontSize = 13.sp, lineHeight = 17.sp) }
                }
                Scrapbook.Kind.Grew -> Column { Text("I changed!", color = Color(0xFFB03A78), fontSize = 12.sp, fontWeight = FontWeight.Bold); Text(p.text.replaceFirstChar { it.uppercase() } + if (p.small.isEmpty()) "" else ". “${p.small}”", color = INK, fontSize = 13.sp, lineHeight = 17.sp) }
                else -> Text(p.text, color = INK, fontFamily = FontFamily.Cursive, fontSize = 18.sp, lineHeight = 21.sp)
            }
        }
        Box(Modifier.size(52.dp, 15.dp).rotate(turn * 1.6f).background(tape))
    }
}
