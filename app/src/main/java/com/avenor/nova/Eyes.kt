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

    class Total(val word: String, val lines: List<String>, val sum: Double) {
        fun words() = "On all the screens you saw, ${lines.size} lines are about \"$word\": ${lines.joinToString("; ").take(700)}. Together that's ${"%.2f".format(java.util.Locale.US, sum)}."
        fun saidIn(answer: String) = money(answer).any { kotlin.math.abs(it - sum) < 0.005 }
    }
    /** "How much did I spend on food?": every line about food she has seen in this job, on whatever screen, added up. Null when it isn't such a question. */
    fun total(task: String): Total? {
        if (!SUM.containsMatchIn(task)) return null
        val byApp = pages.entries.groupBy({ it.key.substringBefore(" · ") }, { it.value }).mapValues { (_, l) -> l.flatten().distinct().filter { money(it).size == 1 } }
        for (w in ABOUT.findAll(task).map { it.groupValues[1] }) for (rows in byApp.values) {
            val hit = rows.filter { Regex("(?i)(?<![\\p{L}\\d])${Regex.escape(w)}(?![\\p{L}\\d])").containsMatchIn(it) }
            if (hit.size >= 2) return Total(w, hit, hit.sumOf { money(it)[0] })
        }
        return null
    }
    val text get() = before + "\n" + pages.values.joinToString("\n") { it.joinToString("\n") }

    fun add(screen: String) {
        val app = APP.find(screen)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() } ?: return
        if (Regex("(?i)launcher|one ui home|^nova\\b|system ui").containsMatchIn(app)) return
        val l = labels(screen); if (l.isEmpty()) return
        val key = "$app · ${l[0].take(60)}"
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
        internal fun labels(screen: String): List<String> = screen.lines().mapNotNull { l ->
            val g = ROW.find(l)?.groupValues ?: return@mapNotNull null
            val t = g[1].ifEmpty { g[2] }.ifEmpty { g[3] }.trim(); val st = if ("unchecked" in g[4]) " (off)" else if ("checked" in g[4]) " (on)" else ""
            if (t.isEmpty() || t.length < 2 && st.isEmpty()) return@mapNotNull null // a size like "M" counts, a loose dot doesn't
            t.take(400) + st
        }.distinct()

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
