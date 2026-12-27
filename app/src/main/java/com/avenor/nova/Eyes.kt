package com.avenor.nova

/**
 * What she has seen during a job, page by page. An AI only gets the screen that's there now, so a price two pages back was
 * gone unless she thought of writing it down. (In her big exam she had the €33.95 on her screen, scrolled on and forgot it.)
 * Kept in memory for this job; a short version goes along in her notebook.
 */
class Looked(private val before: String = "") {
    private val pages = LinkedHashMap<String, LinkedHashSet<String>>()
    val apps get() = pages.keys.map { it.substringBefore(" · ") }.toSet()
    /** How many different pages of this app she's been on. */
    fun pagesIn(app: String) = pages.keys.count { it.substringBefore(" · ").startsWith(app, true) }

    /** How often a line stood on one screen: "Market € 16,00" can really be there twice. */
    private val times = HashMap<String, Int>()
    private var last = ""; private val visits = HashMap<String, Int>()

    class Total(val word: String, val lines: List<String>, val sum: Double, private val of: Int) {
        fun words() = if (lines.isEmpty()) "None of the $of lines you've seen so far is about \"$word\"."
            else "On all the screens you saw, ${lines.size} lines are about \"$word\": ${lines.joinToString("; ").take(700)}. Together that's ${"%.2f".format(java.util.Locale.US, sum)}."
        fun saidIn(answer: String) = lines.isEmpty() || money(answer).any { kotlin.math.abs(it - sum) < 0.005 }
    }
    /** "How much did I spend on food?": every line about food she has seen in this job, on whatever screen, added up. Null when it isn't such a question. */
    fun total(task: String): Total? {
        if (!SUM.containsMatchIn(task)) return null
        val byApp = pages.entries.filter { rightMonth(it.key, task) }.groupBy({ it.key.substringBefore(" · ") }, { it.value }).mapValues { (_, l) -> l.flatten().distinct().filter { money(it).size == 1 }.flatMap { x -> List(times[x] ?: 1) { x } } }
        val words = ABOUT.findAll(task).map { it.groupValues[1] }.toList()
        for (w in words) for (rows in byApp.values) {
            val hit = rows.filter { has(it, w) }
            if (hit.size >= 2) return Total(w, hit, hit.sumOf { money(it)[0] }, rows.size)
        }
        val most = byApp.values.maxByOrNull { it.size }.orEmpty(); val w = words.firstOrNull() ?: return null
        return if (most.size >= 8 && most.none { has(it, w) } && apps.none { it.startsWith(w, true) }) Total(w, emptyList(), 0.0, most.size) else null
    }

    class Choice(val priced: Map<String, Double>, val missing: List<String>) { val best = priced.minByOrNull { it.value } }
    /** "The cheapest lamp in Fjord": which lamps she has seen, what they cost, and whose price she hasn't seen yet. */
    fun cheapest(task: String): Choice? {
        val w = CHEAP.find(task)?.groupValues?.get(1)?.trim()?.substringAfterLast(' ')?.removeSuffix("s")?.takeIf { it.length > 2 } ?: return null
        val it2 = Regex("(?i)(?<![\\p{L}\\d])${Regex.escape(w)}s?(?![\\p{L}\\d])")
        fun name(l: String) = l.replace(Regex("(?i)\\s*(?:was |now |from )*[€$£].*$"), "").trim().trimEnd(',', ':')
        val priced = LinkedHashMap<String, Double>(); val names = LinkedHashSet<String>()
        for ((k, v) in pages) { val title = k.substringAfter(" · ")
            if (it2.containsMatchIn(title) && !LISTS.containsMatchIn(title) && title.contains(' ')) { names += title; v.firstOrNull { money(it).size == 1 && it.length < 24 && !it.contains("was", true) }?.let { priced[title] = money(it)[0] } }
            for (l in v) if (it2.containsMatchIn(l) && l.length < 90 && !LISTS.containsMatchIn(l)) { val n = name(l); if (!n.contains(' ')) continue; names += n; money(l).lastOrNull()?.let { priced[n] = it } } }
        return if (names.isEmpty()) null else Choice(priced, names.filter { it !in priced })
    }

    /** Pages whose "Show more" she hasn't pressed, with the words on that button. */
    private val more = LinkedHashMap<String, String>(); private var held = 0; private var gapped = 0
    private fun unread(task: String): Map.Entry<String, String>? = if (SUM.containsMatchIn(task) || CHEAP.containsMatchIn(task)) more.entries.firstOrNull { rightMonth(it.key, task) } else null
    /** "In October" isn't about the page called "Spent in November". */
    private fun rightMonth(page: String, task: String): Boolean {
        fun months(s: String) = MONTH.findAll(s).map { it.value.lowercase().take(3) }.toSet()
        val asked = months(task); val here = months(page.substringAfter(" · ")); return asked.isEmpty() || here.isEmpty() || here.any { it in asked }
    }
    /** Before an action: is it too early? Leaving a list that isn't finished, adding up half of it, or taking one that isn't the cheapest. */
    fun wait(task: String, tool: String, pressed: String, screen: String): String? {
        if (MORE.matches(pressed)) { more.remove(last); return null }
        if (tool in setOf("calc", "open_app", "note", "list_add") && held < 3) unread(task)?.let { (k, b) -> val app = k.substringBefore(" · ")
            // Opening the app itself again is how she gets back to it.
            if (tool != "open_app" || k == last) { held++; return "Not yet: \"${k.substringAfter(" · ")}\" in $app isn't complete, there's still a \"$b\" button at the bottom. Press it until it's gone, read everything, and only then go on." } }
        return dearer(task, pressed, screen)
    }
    /** Before she says it's done: what the answer needs and she hasn't seen. At most twice. */
    fun gap(task: String): String? {
        if (gapped >= 2) return null
        val u = unread(task); val d = if (u == null) noDelivery(task) else null
        val s = u?.let { (k, b) -> "\"${k.substringAfter(" · ")}\" in ${k.substringBefore(" · ")} isn't complete: there's still a \"$b\" button you didn't press. Go back, press it until it's gone, and work it out again. If you already saved or sent something with the wrong number, put that right too." }
            ?: d?.let { "you haven't seen what delivery costs in ${it.joinToString(" and ")}, and the user asked for it. Never assume it's included or free. Open the product there and look for the word delivery or shipping (sometimes you have to tap it open). If it really isn't there, tell the user you couldn't find it." } ?: return null
        gapped++; return "Not finished: $s"
    }
    /** Asked for prices with delivery: the apps where she saw a price, but nothing about what delivery costs. */
    internal fun noDelivery(task: String): List<String>? {
        if (!SHIP.containsMatchIn(task) || !Regex("(?i)\\b(price|cost|costs|cheap\\w*|pay|how much|total|kost|prijs|goedkoop\\w*)\\b").containsMatchIn(task)) return null
        return pages.entries.groupBy({ it.key.substringBefore(" · ") }, { it.value }).mapValues { (_, l) -> l.flatten() }.filter { (_, l) -> l.any { money(it).isNotEmpty() } && l.none { SHIP.containsMatchIn(it) && (money(it).isNotEmpty() || Regex("(?i)\\b(free|gratis|included|inbegrepen)\\b").containsMatchIn(it)) } }.keys.toList().ifEmpty { null }
    }

    /** She's about to take one, but it isn't (surely) the cheapest: why not to tap yet. */
    fun dearer(task: String, pressed: String, screen: String): String? {
        if (!TAKES.matches(pressed)) return null
        val c = cheapest(task) ?: return null; val page = labels(screen).firstOrNull(); val best = c.best
        return if (c.missing.isNotEmpty()) "Not tapped yet: you don't know which one is cheapest. You haven't seen the price of: ${c.missing.take(8).joinToString()}. Open each one and look, then choose."
            else if (best != null && page in c.priced && c.priced[page]!! > best.value + 0.005) "Not tapped: ${best.key} is cheaper (${best.value} against ${c.priced[page]}). Go to that one." else null
    }

    /** What goes along with the new screen, counted from all she has seen. */
    fun hints(task: String, screen: String): String = buildString {
        sameNo()?.let { append("\n\nYou've been on this page before, and it still says \"$it\". That won't change by looking again. If every place the user named says no, finish now and tell them so honestly; otherwise go to the one you haven't looked in yet.") }
        if (NOTHING_HERE.containsMatchIn(screen)) append("\n\nAndroid has no switches for this app: it has its own. Open the app itself and look inside, behind \"Me\", \"Profile\", \"Settings\" or \"Preferences\".")
        val u = unread(task)
        if (u != null) append("\n\nThis list isn't complete yet: ${if (u.key == last) "press" else "go back to ${u.key} and press"} \"${u.value}\" until it's gone, before you add up or choose anything.")
        else total(task)?.let { append("\n\n${it.words()} (Counted for you. Is there more below? Then scroll there too before you use it.)") }
    }
    fun deeper(app: String) = "Not finished: " + (if (pagesIn(app) == 0) "you haven't looked in $app itself. Open it and look there first." else "you've only seen ${pagesIn(app)} of $app's own pages. Open $app again and go deeper.") +
        " An app's own settings are inside the app, often two or three pages deep: behind \"Me\", \"Profile\", \"Account\", \"More\", a picture, a gear or a menu, and then \"Settings\" or \"Preferences\". What Android's settings say about it doesn't count."

    /** She's back on a page that already said "sold out": that doesn't change by looking again. */
    fun sameNo(): String? = pages[last]?.takeIf { (visits[last] ?: 0) >= 2 }?.firstOrNull { SOLD.containsMatchIn(it) }?.removeSuffix(" (off)")
    val text get() = before + "\n" + pages.values.joinToString("\n") { it.joinToString("\n") }

    fun add(screen: String) {
        val app = APP.find(screen)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() } ?: return
        if (Regex("(?i)launcher|one ui home|^nova\\b|system ui").containsMatchIn(app)) return
        val l = labels(screen); if (l.isEmpty()) return
        val key = "$app · ${l[0].take(60)}"
        if (key != last) { last = key; visits[key] = (visits[key] ?: 0) + 1 }
        l.firstOrNull { MORE.matches(it) }?.let { more[key] = it }
        raw(screen).groupingBy { it }.eachCount().forEach { (x, n) -> if (n > 1) times[x] = maxOf(times[x] ?: 1, n) }
        // The same page again, further down: what's new is added.
        val p = pages.remove(key) ?: LinkedHashSet(); for (x in l.drop(1)) { if (x.endsWith(" (on)")) p.remove(x.removeSuffix("(on)") + "(off)") else if (x.endsWith(" (off)")) p.remove(x.removeSuffix("(off)") + "(on)"); p.add(x) }; pages[key] = p
        while (pages.size > 40) pages.remove(pages.keys.first())
    }

    /** Everything that isn't on [now], newest pages first; things with a number in them come first within a page. */
    fun render(now: String, max: Int = 2600): String {
        val here = labels(now).toSet(); val out = ArrayList<String>(); var left = max
        for ((k, v) in pages.entries.reversed()) {
            val rest = v.filter { it !in here }; if (rest.isEmpty()) continue
            val (nr, plain) = rest.partition { it.any(Char::isDigit) || SOLD.containsMatchIn(it) }
            val s = StringBuilder("- $k: "); val room = minOf(left - s.length, max / 2)
            for (x in nr + plain) { if (s.length + x.length + 3 > room) break; s.append(x).append(" | ") }
            if (s.endsWith("| ")) { out += s.toString().removeSuffix(" | "); left -= s.length }
            if (left < 120) break
        }
        if (before.isNotBlank() && left > 200) out += before.take(left)
        return if (out.isEmpty()) "" else "What you've seen on earlier screens of this job (kept for you, no need to go back for it):\n" + out.joinToString("\n")
    }

    companion object {
        private val APP = Regex("^Current app: (.+?)(?: \\([\\w.]+\\))?$", RegexOption.MULTILINE)
        private val SOLD = Regex("(?i)sold out|out of stock|not available|unavailable|cancel|uitverkocht")
        private val ROW = Regex("^\\[\\d+] \\S+(?: \"(.*?)\")?(?: \\((.*?)\\))?(?: for \"(.*?)\")?(?: hint:\".*?\")?(?: \\{([^}]*)\\})? @\\d+,\\d+$")
        internal fun labels(screen: String): List<String> = raw(screen).distinct()
        private fun raw(screen: String): List<String> = screen.lines().mapNotNull { l ->
            val g = ROW.find(l)?.groupValues ?: return@mapNotNull null
            val t = g[1].ifEmpty { g[2] }.ifEmpty { g[3] }.trim(); val st = if ("unchecked" in g[4]) " (off)" else if ("checked" in g[4]) " (on)" else ""
            if (t.isEmpty() || t.length < 2 && st.isEmpty()) return@mapNotNull null // a size like "M" counts, a loose dot doesn't
            t.take(400) + st
        }

        private fun has(line: String, w: String) = Regex("(?i)(?<![\\p{L}\\d])${Regex.escape(w)}(?![\\p{L}\\d])").containsMatchIn(line)
        private val CHEAP = Regex("(?i)\\b(?:cheapest|least expensive|lowest[- ]priced)\\s+((?:[\\p{L}-]+ ){0,2}?[\\p{L}-]+)(?=\\s+(?:in|at|on|from|and|for|of|that|with|to|you|i)\\b|[,.!?]|$)")
        private val NOTHING_HERE = Regex("(?i)\\bthis app (?:does not|doesn['’]t) (?:send|post) notifications\\b")
        internal val MORE = Regex("(?i)^(?:(?:show|load|see|view) (?:me )?(?:\\d+ )?more(?: (?:items|results|transactions|entries|expenses))?|more results|meer (?:laden|tonen|weergeven)|toon meer|laad meer)[ .…▾]*$")
        private val MONTH = Regex("(?i)\\b(jan(uary)?|feb(ruary)?|march|april|june|july|aug(ust)?|sep(t|tember)?|oct(ober)?|nov(ember)?|dec(ember)?)\\b")
        private val SHIP = Regex("(?i)\\b(deliver\\w*|shipping|postage|to your door|verzend\\w*|bezorg\\w*)\\b")
        private val LISTS = Regex("(?i)^(?:results|search|showing|all|popular|we found|nothing)\\b")
        /** Buttons that make the choice final. */
        internal val TAKES = Regex("(?i)^(?:add(?: it)? to|put (?:it )?in|choose|select this|order|buy|book|reserve)\\b.{0,30}$")
        private val SUM = Regex("(?i)\\b(?:add (?:it|them|that|those|everything|all)? ?(?:all )?up|total|in total|altogether|sum|how much (?:did|have|do) (?:i|we) (?:spend|spent|pay|paid))\\b")
        private val ABOUT = Regex("(?i)\\b(?:on|for|at) (?:the |my )?([\\p{L}]{3,})")
        private val MONEY = Regex("(?i)(?:[€$£]|\\beur|\\busd)\\s?(-?\\d[\\d.,]*)|(-?\\d[\\d.,]*)\\s?(?:[€$£]|eur\\b|usd\\b|euros?\\b)")
        /** The amounts of money in a line: "€ 1.234,50" and "€1,234.50" are the same. */
        internal fun money(s: String): List<Double> = MONEY.findAll(s).mapNotNull { m ->
            val n = m.groupValues[1].ifEmpty { m.groupValues[2] }.trimEnd('.', ','); val cut = maxOf(n.lastIndexOf('.'), n.lastIndexOf(','))
            (if (cut >= 0 && n.length - cut - 1 in 1..2) n.substring(0, cut).replace(Regex("[.,]"), "") + "." + n.substring(cut + 1) else n.replace(Regex("[.,]"), "")).toDoubleOrNull()
        }.toList()

        /** She says no ("it's sold out everywhere"), and she did see that: an honest end, not a job half done. */
        fun honestNo(said: String, seen: String): Boolean = SOLD.containsMatchIn(said) && SOLD.containsMatchIn(seen)
        /** What an app notifies about, its privacy, your account in it: that's in the app itself, usually a few pages deep. */
        private val OWN = Regex("(?i)\\b(notif\\w*|alerts?|bother\\w*|settings?|preferences?|privacy|account|turn (?:on|off)|switch (?:on|off))\\b")
        private val NO = Regex("(?i)\\b(no|none|nothing|not|never|nowhere|isn['’]?t|aren['’]?t|doesn['’]?t|don['’]?t|couldn['’]?t|can['’]?t|sold out)\\b")
        /** "Flock doesn't send any notifications", without ever having looked in Flock: the app's name, or null. */
        fun neverLooked(task: String, said: String, apps: Set<String>, installed: Collection<String>, pages: (String) -> Int = { 9 }): String? =
            if (!NO.containsMatchIn(said)) null else installed.filter { it.length > 2 && !it.equals("settings", true) && // Android's own settings: there she has a search that looks everywhere
                Regex("(?i)(?<![\\p{L}\\d])${Regex.escape(it)}(?![\\p{L}\\d])").containsMatchIn(task) }.firstOrNull { n -> apps.none { it.startsWith(n, true) } || OWN.containsMatchIn(task) && pages(n) < 4 }

        /** "Do everything that's on that note": what she needs is only known once she's read it, so then she gets all her tools. */
        val FOLLOWS = Regex("(?i)\\b(?:do|follow|handle|work through|take care of|sort out|carry out|finish)\\b.{0,60}\\b(?:note|list|message|mail|email|page|says?|on it|in it|instructions?|steps)\\b|\\b(?:note|list|message|mail)\\b.{0,60}\\b(?:do|follow|handle)\\b.{0,30}\\b(?:everything|all|it|what)\\b")
    }
}

/** Plans in plain words. A quick AI sometimes plans in code ("open_app({"name":"Zuma"})"); the next AI then writes that down instead of doing it. */
object PlanWords {
    private val CALL = Regex("^(?:step \\d+:?\\s*)?([a-z]+(?:_[a-z]+)*)\\s*\\(\\s*(\\{.*\\}|\"[^\"]*\"|[^()]*)\\s*\\)\\s*$")
    private val VERB = mapOf("open_app" to "Open", "find_and_click" to "Tap", "click" to "Tap", "tap" to "Tap", "type_text" to "Type", "press" to "Press", "scroll" to "Scroll", "note" to "Note", "search_in_app" to "Search for", "open_settings" to "Open the settings page", "change_setting" to "Change the setting",
        "list_add" to "Add to the list", "set_reminder" to "Set a reminder:", "finish" to "Tell the user:", "look_at_screen" to "Look at the screen:", "swipe" to "Swipe", "new_contact" to "Save the contact", "find_contact" to "Look up the contact", "calc" to "Work out")
    fun plain(step: String): String? {
        val s = step.trim(); if (s.startsWith("{")) return null
        CALL.find(s)?.let { m -> val v = VERB[m.groupValues[1]] ?: return null
            val vals = Regex(":\\s*(?:\"((?:[^\"\\\\]|\\\\.)*)\"|(-?[\\d.]+))").findAll(m.groupValues[2]).map { it.groupValues[1] }.filter { it.isNotBlank() }.toList().ifEmpty { listOf(m.groupValues[2].trim('"', ' ').takeIf { ':' !in it }.orEmpty()) }
            return vals.joinToString(", ").takeIf { it.isNotBlank() && it != "price_element" }?.let { "$v $it" } }
        return Regex("^([a-z]+_[a-z_]+)\\b\\s*").find(s)?.let { m -> VERB[m.groupValues[1]]?.let { "$it ${s.substring(m.range.last + 1)}" } } ?: s
    }
    /** The steps of a planner's answer in plain words, or null when it's no use: code, or (for a real job) only the first step. */
    fun read(raw: String, least: Int = 1): Pair<List<String>, String>? = runCatching {
        val j = org.json.JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)); val a = j.optJSONArray("steps") ?: return null
        val all = (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }; val ok = all.mapNotNull(::plain).filter { it.isNotBlank() }
        if (ok.size < least || ok.size * 2 < all.size) null else ok.take(14) to j.optString("done_when").takeIf { it != "null" }.orEmpty()
    }.getOrNull()
}
