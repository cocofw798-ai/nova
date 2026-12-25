package com.avenor.nova

/**
 * What you ask for in TikTok, Instagram and YouTube, understood without an AI: "open TikTok, search for red pandas, play the
 * first one and scroll to the next". Only when every part of it is one of these moves; anything else is for her AIs.
 * No Android in here. [VideoLane] does the moving.
 */
object Lane {
    enum class Tab(val names: List<String>) { Reels(listOf("Reels")), Shorts(listOf("Shorts")), Home(listOf("Home", "For You", "Startpagina", "Voor jou")) }
    sealed class Move {
        data class Open(val app: String) : Move()
        data class Search(val q: String) : Move()
        data class Go(val tab: Tab) : Move()
        data class Pick(val n: Int) : Move()
        data class Next(val times: Int, val back: Boolean = false) : Move()
    }
    data class Plan(val app: String?, val moves: List<Move>)

    private const val APP = "(tiktok|tik tok|youtube|yt|instagram|insta|ig)"
    private const val IN = "(?: (?:on|in) (?:the |my )?$APP(?: app)?)?"
    private const val KIND = "(?:one|video|vid|result|clip|reel|short|tiktok|post)"
    private val NTH = mapOf("first" to 1, "1st" to 1, "top" to 1, "second" to 2, "2nd" to 2, "third" to 3, "3rd" to 3, "fourth" to 4, "4th" to 4)
    private val NUM = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "a couple of" to 2, "a couple" to 2, "a few" to 3)
    private val OPEN = Regex("^(?:open|go to|launch|start|get on)(?: up)? (?:the |my )?$APP(?: app)?$")
    private val TAB = Regex("^(?:open|go to|watch|show me|play|start)(?: up)?(?: the| my| some)? (reels|shorts|for you(?: page)?|fyp)(?: (?:tab|page|feed))?$IN$")
    private val PICK = Regex("^(?:open|play|watch|click(?: on)?|tap(?: on)?|put on|start)(?: on)? the (${NTH.keys.joinToString("|")})(?: $KIND)?(?: (?:you (?:see|find)|there|that (?:comes up|shows up)))?$IN$")
    private val PICK_IT = Regex("^(?:play|watch|open|start) (?:it|one)$")
    private val SEARCH = Regex("^(?:search|look|find|search up|look up)(?: (?:for|up))? (.{2,60}?)$IN$")
    private val SEARCH_IN = Regex("^search (?:on |in )?$APP for (.{2,60})$")
    private val PLAY = Regex("^(?:play|put on|watch|show me) (.{2,60}?)(?: videos?)? on (youtube|yt|tiktok)$")
    private val NEXT = Regex("^(?:(?:scroll|swipe|go|skip|move)(?: (?:down|on|up))?(?: to)? )?(?:the )?next(?: $KIND)?$")
    private val PREV = Regex("^(?:(?:scroll|swipe|go|move) )?(?:(?:up|back) )?(?:to )?(?:the )?previous(?: $KIND)?$")
    private val MANY = Regex("^(?:scroll|swipe|skip|go)(?: (?:past|through|down|by))? (\\d{1,2}|${NUM.keys.joinToString("|")}) (?:more )?(?:videos|vids|reels|shorts|tiktoks|clips|posts|times|video|reel|short|time)(?: (?:down|further|on))?$")
    private val SCROLL = Regex("^(?:scroll|swipe)(?: (?:down|on))?(?: (?:once|one|a bit|again))?$")

    fun name(a: String) = when (a) { "yt", "youtube" -> "YouTube"; "insta", "ig", "instagram" -> "Instagram"; else -> "TikTok" }
    private val CUT = Regex("(?:, | )?(?:and then |and |then )|, ")

    fun parse(said: String): Plan? {
        val t = QuickCommands.clean(said).replace(Regex("\\btik tok\\b"), "tiktok")
        if (t.length > 160 || '?' in said) return null
        var app: String? = null
        val moves = ArrayList<Move>(); var here = false
        fun at(a: String): Boolean { if (a.isEmpty()) return true; val n = name(a); if (app != null && app != n) return false; app = n; return true }
        for (part0 in CUT.split(t).map { it.trim() }.filter { it.isNotEmpty() }) {
            // "Search for tiny houses here": in the app that's open.
            val part = part0.replace(Regex("^((?:search|look|find)\\b.*?) (?:in )?here$"), "$1").also { if (it != part0) here = true }
            val m = one(part)
            if (m == null) {
                // "search for salt and pepper": still what to look for.
                val last = moves.lastOrNull() as? Move.Search ?: return null
                val end = Regex("^(.{2,40}?)(?: (?:on|in) $APP)?$").find(part) ?: return null
                if (Regex("^(?:like|follow|comment|send|share|save|tell|post|message|subscribe|open|play|tap|click|download|turn|set|close|go|show|read|watch|mute|pause|stop)\\b").containsMatchIn(part) || !at(end.groupValues[2])) return null
                moves[moves.lastIndex] = Move.Search(last.q + " and " + end.groupValues[1]); continue
            }
            if (!at(m.first)) return null
            moves += m.second
        }
        // A plain "open TikTok" or "scroll down" already has its own quick way.
        if (moves.isEmpty() || moves.size == 1 && (moves[0] is Move.Open || (moves[0] as? Move.Next)?.times == 1)) return null
        if (moves.drop(1).any { it is Move.Open }) return null
        // Instagram has no straight way to its search results, and "play it" needs something to play.
        if (app == "Instagram" && moves.any { it is Move.Search }) return null
        // Reels are Instagram's, Shorts are YouTube's.
        if (app == null) (moves.firstOrNull { it is Move.Go } as? Move.Go)?.let { app = when (it.tab) { Tab.Reels -> "Instagram"; Tab.Shorts -> "YouTube"; else -> return null } }
        if (app == null && moves.any { it is Move.Search } && !(here && moves[0] is Move.Search && moves.size > 1)) return null
        return Plan(app, moves)
    }
    private fun one(p: String): Pair<String, List<Move>>? {
        OPEN.find(p)?.let { return it.groupValues[1] to listOf(Move.Open(name(it.groupValues[1]))) }
        TAB.find(p)?.let { m -> return m.groupValues[2] to listOf(Move.Go(when (m.groupValues[1]) { "reels" -> Tab.Reels; "shorts" -> Tab.Shorts; else -> Tab.Home })) }
        Regex("^(?:open|go to|watch|start) $APP (shorts|reels)$").find(p)?.let { return it.groupValues[1] to listOf(Move.Go(if (it.groupValues[2] == "reels") Tab.Reels else Tab.Shorts)) }
        PICK.find(p)?.let { return it.groupValues[2] to listOf(Move.Pick(NTH.getValue(it.groupValues[1]))) }
        if (PICK_IT.matches(p)) return "" to listOf(Move.Pick(1))
        if (NEXT.matches(p)) return "" to listOf(Move.Next(1)); if (PREV.matches(p)) return "" to listOf(Move.Next(1, true))
        MANY.find(p)?.let { m -> val n = m.groupValues[1].toIntOrNull() ?: NUM[m.groupValues[1]] ?: return null; return if (n in 1..20) "" to listOf(Move.Next(n)) else null }
        if (SCROLL.matches(p)) return "" to listOf(Move.Next(1))
        SEARCH_IN.find(p)?.let { return it.groupValues[1] to listOf(Move.Search(it.groupValues[2])) }
        PLAY.find(p)?.let { m -> val q = m.groupValues[1]; if (Regex("^(?:it|that|this|something|some|a|the (?:next|last|previous|latest|newest).*|my .*|.*\\b(?:latest|newest|last|nieuwste)\\b.*)$").matches(q)) return null; return m.groupValues[2] to listOf(Move.Search(q), Move.Pick(1)) }
        SEARCH.find(p)?.let { m -> if (Regex("^(?:my|a new|the best|someone|it|that)\\b").containsMatchIn(m.groupValues[1])) return null; return m.groupValues[2] to listOf(Move.Search(m.groupValues[1])) }
        return null
    }
    fun list(l: List<String>) = if (l.size < 2) l.joinToString() else l.dropLast(1).joinToString(", ") + " and " + l.last()
    fun say(m: Move): String = when (m) {
        is Move.Open -> "opened ${m.app}"; is Move.Search -> "searched for \"${m.q}\""; is Move.Go -> "went to ${if (m.tab == Tab.Home) "For You" else m.tab.name}"
        is Move.Pick -> "opened the ${NTH.entries.first { it.value == m.n }.key} video"; is Move.Next -> if (m.back) "went back one" else if (m.times == 1) "went to the next one" else "went ${m.times} videos on"
    }
    /** What still has to be done, in words for her AIs. */
    fun ask(m: Move): String = when (m) {
        is Move.Open -> "open ${m.app}"; is Move.Search -> "search for \"${m.q}\""; is Move.Go -> "go to ${m.tab.names[0]}"
        is Move.Pick -> "open the ${NTH.entries.first { it.value == m.n }.key} video"; is Move.Next -> if (m.back) "go back to the previous video" else "scroll to the next video" + if (m.times > 1) ", ${m.times} times" else ""
    }

    // ---------- Which one is a video ----------

    /** One thing on the screen: its place, everything written in it. */
    class Item(val at: Int, val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int, val tappable: Boolean) {
        val w get() = right - left; val h get() = bottom - top
        fun holds(o: Item) = o !== this && o.left >= left && o.top >= top && o.right <= right && o.bottom <= bottom && (o.w < w || o.h < h)
    }
    private val PLAYS = Regex("(?i)(?:play video|video afspelen|- play short|short afspelen)\\s*$")
    private val NOT = Regex("(?i)\\b(sponsored|gesponsord|advertentie|\\d* ?followers|volgers|follow|volgen|shop now|install|installeren|visit site|people also|live now|filters?|subscribe|abonneren)\\b|^ad\\b|\\bad ·")
    /** The videos in a list or grid, in reading order. */
    fun videos(all: List<Item>, w: Int, h: Int): List<Item> {
        fun inView(i: Item) = (i.top + i.bottom) / 2 in (h * 0.1f).toInt()..(h * 0.93f).toInt() && i.w > 0
        fun order(l: List<Item>) = l.sortedWith(compareBy({ it.top / maxOf(1, h / 16) }, { it.left }))
        // YouTube says it itself.
        val named = all.filter { PLAYS.containsMatchIn(it.text) && inView(it) && !NOT.containsMatchIn(it.text) }
        val long = named.filter { !Regex("(?i)short( afspelen)?\\s*$").containsMatchIn(it.text) }
        (long.ifEmpty { named }).takeIf { it.isNotEmpty() }?.let { return order(it.filter { a -> it.none { b -> a.holds(b) } }) }
        val cards = all.filter { it.tappable && inView(it) && it.w in (w * 0.28f).toInt()..w && it.h in (h * 0.085f).toInt()..(h * 0.62f).toInt() && !NOT.containsMatchIn(it.text) }
        return order(cards.filter { a -> cards.none { b -> a.holds(b) } })
    }
}
