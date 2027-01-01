package com.avenor.nova

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import kotlin.math.abs

/**
 * "tunr on teh flashligth": she reads what you meant. On the phone, no AI. Only words that don't exist are changed, and only
 * into words she uses in jobs. She never touches names, anything in quotes, the words of a message you want to send, or
 * what you're searching for.
 */
object Typos {
    /** What you typed, and how she read it. */
    data class Read(val typed: String, val read: String, val at: Long = System.currentTimeMillis())
    /** The last one she had to fix, so her home screen can show it. */
    val last = mutableStateOf<Read?>(null)

    fun on(c: Context) = c.getSharedPreferences("nova", Context.MODE_PRIVATE).getBoolean("typos", true)

    /** Every real word she knows, and the ones from jobs (the most used first). */
    class Words(real: List<String>, jobs: List<String>) {
        val real = HashSet(real); val jobs = LinkedHashMap<String, Int>().apply { jobs.forEachIndexed { i, w -> putIfAbsent(w, i) } }
        /** Per length: only words about as long can be meant. */
        val byLength: Map<Int, List<String>> = this.jobs.keys.groupBy { it.length }
    }
    @Volatile private var words: Words? = null
    internal fun words(c: Context): Words? = words ?: runCatching {
        fun lines(f: String) = c.assets.open("brain/$f").bufferedReader().useLines { l -> l.map { it.trim() }.filter { it.isNotEmpty() }.toList() }
        Words(lines("words.txt"), lines("commands.txt")).also { words = it }
    }.getOrNull()

    /** What you meant, or the same text. Quick: only words that don't exist cost anything. */
    fun fix(c: Context, said: String): String {
        if (!on(c) || said.length !in 3..400 || Vault.secret(said)) return said
        val w = words(c) ?: return said
        val apps = runCatching { AgentService.instance?.launchableApps()?.values?.toList() }.getOrNull().orEmpty()
        val names = runCatching { Vault.all(c).map { it.name } }.getOrDefault(emptyList()) + runCatching { names(c) }.getOrDefault(emptyList())
        val r = fix(said, w, apps, names)
        if (r != said) { last.value = Read(said, r); ActivityLog.log("info", "Read \"${r.take(80)}\" where you typed \"${said.take(80)}\"") }
        return r
    }
    @Volatile private var book: Pair<Long, List<String>> = 0L to emptyList()
    /** The names in your contacts: those are never a typo. */
    private fun names(c: Context): List<String> {
        if (c.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return emptyList()
        if (System.currentTimeMillis() - book.first < 10 * 60_000L) return book.second
        val l = ArrayList<String>()
        c.contentResolver.query(android.provider.ContactsContract.Contacts.CONTENT_URI, arrayOf(android.provider.ContactsContract.Contacts.DISPLAY_NAME), null, null, null)?.use { while (it.moveToNext() && l.size < 3000) it.getString(0)?.let(l::add) }
        book = System.currentTimeMillis() to l
        return l
    }

    /** Typos so common that they're in every word list. */
    private val KNOWN = ("teh the,hte the,thw the,tge the,adn and,nad and,taht that,thta that,wich which,whcih which,waht what,wath what,whta what,wat what,cna can,si is,ot to,fo of,fro for,ofr for,yuo you,oyu you,yoru your,yuor your,mkae make,amke make," +
        "tiem time,tme time,wehn when,whe when,hwo how,ohw how,nto not,noe now,nwo now,jsut just,thsi this,tihs this,hvae have,ahve have,haev have,wiht with,wtih with,whit with,form from,recieve receive,tommorow tomorrow,tommorrow tomorrow,tomorow tomorrow,tomorro tomorrow,tmrw tomorrow," +
        "tmr tomorrow,2moro tomorrow,tonite tonight,alot a lot,trn turn,remeber remember,rember remember,remmeber remember,untill until,minuts minutes,mins minutes,tunr turn,trun turn,turnon turn on,turnoff turn off,opne open,oepn open,opn open,palying playing,paly play,plya play," +
        "vidoe video,vedio video,msuic music,muisc music,mesage message,massage message,messege message,calender calendar,wheather weather,wether weather,scren screen,sceen screen,screenshoot screenshot,birghtness brightness,volum volume,volme volume,alram alarm,alrm alarm,wifii wifi,blutooth bluetooth," +
        "bluethooth bluetooth,insta instagram,ig instagram,yt youtube,watsapp whatsapp,whatsap whatsapp,whatapp whatsapp,snap snapchat,setings settings,settigns settings,serach search,seach search,sned send,snd send,clal call,cal call,timr timer,tiemr timer,shwo show,hsow show,wkae wake,wak wake,stpo stop,tetx text,appt appointment,appts appointments").split(',')
        .associate { it.substringBefore(' ') to it.substringAfter(' ') }
    /** Real too, but rare enough to be missing from her list. */
    private val REAL = "evernote slack obsidian vlc relive flap recents evernight toggle handheld earbuds unpair autorotate powersave standby quota metrics digits notifs readout luminance onenote trello notion waze strava duolingo signal threads canva capcut roblox minecraft twitch shazam deezer tidal bixby gemini groq avenor nova coco".split(' ').toSet()
    private val END = listOf("s", "er", "ed", "ing", "ly", "'s")
    private val GLUED = setOf("on", "off", "me", "the", "my", "up", "down", "to")
    /** Real words that are only a typo when the word next to it says so. */
    private val ONLY = mapOf("form" to Regex("(?i)^(?:youtube|spotify|the|my|instagram|whatsapp|google)$"), "massage" to Regex("(?i)^(?:from|to|on|mum|mom|dad|him|her|my)$"), "cal" to Regex("(?i)^(?:mum|mom|dad|my|him|her|back)$"),
        "wether" to Regex("(?i)^(?:in|today|tomorrow|like|for|now|tonight|outside)$"), "snap" to Regex("(?!)"), "wat" to Regex("(?i)^(?:is|time|did|do|are|day|the)$"), "whe" to Regex("(?i)^(?:is|do|does|did|will)$"), "si" to Regex("(?i)^(?:the|it|my|there)$"),
        "ot" to Regex("(?i)^(?:the|my|\\d+.*)$"), "fo" to Regex("(?i)^(?:the|my)$"), "fro" to Regex("(?i)^(?:the|my|a|\\d+.*)$"), "nto" to Regex("(?i)^(?:the|now|working)$"), "mins" to Regex(".*"), "insta" to Regex("(?!)"), "ig" to Regex("(?!)"), "yt" to Regex("(?!)"), "wak" to Regex("(?i)^me$"))

    /** From here on it's your message, or something you quote: hers to pass on, not to correct. */
    private val MESSAGE = Regex("(?i)[\"“”«:]|\\b(?:saying|sayin|says|say|that says)\\b|\\b(?:text|tell|message|msg|whatsapp|dm|reply to|email|ask|write)\\b(?:\\s+\\S+){1,3}?\\s+(?:that|back|if|whether|to|i|i'm|im|we|he|she|they|hi|hey|hello)\\b")
    /** What you search for, play, note down: only the times and app names around it. */
    private val FREE = Regex("(?i)\\b(?:search(?: up)?(?: for)?|look up|google|find|play|watch|listen to|note(?: down)?|write(?: down)?|remember|remind me(?: to)?|add|put|call it|named?|called|type|translate|spell|define|who is|what is an?|buy)\\b")
    /** After these comes somebody's name. */
    private val WHO = setOf("text", "call", "message", "tell", "ask", "email", "dm", "ring", "phone", "facetime", "whatsapp", "follow", "msg", "to", "with", "from", "contact", "named", "called", "mr", "mrs", "ms", "dr", "aunt", "uncle")
    private val TIMES = setOf("tomorrow", "tonight", "today", "morning", "evening", "afternoon", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "weekend", "minutes", "minute", "hours", "midnight", "january", "february", "april", "august", "september", "october", "november", "december")
    private val APPS = setOf("youtube", "instagram", "whatsapp", "tiktok", "spotify", "netflix", "snapchat", "facebook", "telegram", "discord", "google", "chrome", "messenger", "pinterest", "reddit", "gmail")

    private const val ROWS = "qwertyuiop asdfghjkl  zxcvbnm"
    private fun near(a: Char, b: Char): Boolean { val i = ROWS.indexOf(a); val j = ROWS.indexOf(b); if (i < 0 || j < 0 || a == ' ' || b == ' ') return false
        val (r, x) = when { i < 10 -> 0 to i * 2; i < 21 -> 1 to (i - 11) * 2 + 1; else -> 2 to (i - 22) * 2 + 3 }; val (s, y) = when { j < 10 -> 0 to j * 2; j < 21 -> 1 to (j - 11) * 2 + 1; else -> 2 to (j - 22) * 2 + 3 }
        return abs(r - s) <= 1 && abs(x - y) <= 2 }

    /** How far a typed word is from a real one: 1 for each slip, a little less for the slips fingers make (two letters swapped, the key next to it, a letter twice). */
    internal fun cost(a: String, b: String, max: Float): Float {
        val n = a.length; val m = b.length; if (abs(n - m) > max + 0.5f) return 9f
        var p2 = FloatArray(m + 1); var p1 = FloatArray(m + 1) { it.toFloat() }
        for (i in 1..n) {
            val cur = FloatArray(m + 1); cur[0] = i.toFloat(); var low = cur[0]
            for (j in 1..m) {
                val x = a[i - 1]; val y = b[j - 1]
                var v = p1[j - 1] + if (x == y) 0f else if (near(x, y)) 0.75f else if (x in "aeiou" && y in "aeiou") 0.8f else 1f
                v = minOf(v, p1[j] + if (i > 1 && a[i - 2] == x) 0.6f else 0.9f) // one too many
                v = minOf(v, cur[j - 1] + if (j > 1 && b[j - 2] == y) 0.6f else 0.9f) // one missing
                if (i > 1 && j > 1 && x == b[j - 2] && y == a[i - 2]) v = minOf(v, p2[j - 2] + 0.7f)
                cur[j] = v; if (v < low) low = v
            }
            if (low > max) return 9f
            p2 = p1; p1 = cur
        }
        return p1[m]
    }

    /** The word that was meant, or null when that would be a guess. */
    internal fun word(w: String, words: Words, allowed: Set<String>? = null, apps: Set<String> = emptySet()): String? {
        val n = w.length
        val max = when { n <= 2 -> return null; n == 3 -> 0.76f; n <= 5 -> 0.95f; n <= 7 -> 1.45f; else -> 1.85f }
        var best: String? = null; var bc = 9f; var second = 9f
        fun look(c: String, rank: Int) {
            if (n >= 3 && c.length < 3) return
            var d = cost(w, c, max); if (d > max) return
            // People get the first letter right, unless they swap it.
            if (c[0] != w[0]) { if (n <= 4 && !(c.length == n && c[0] == w[1] && c[1] == w[0])) return; d += 0.25f }
            d += rank * 0.0002f
            if (d < bc) { second = bc; bc = d; best = c } else if (d < second) second = d
        }
        for (l in n - 2..n + 2) for (c in words.byLength[l].orEmpty()) if (allowed == null || c in allowed) look(c, words.jobs[c] ?: 0)
        for (a in apps) if (a !in words.jobs && abs(a.length - n) <= 2 && n >= 4) look(a, 200)
        if (allowed != null) for (a in allowed) if (a !in words.jobs && abs(a.length - n) <= 2) look(a, 100)
        if (best == null || bc > max + 0.25f || second - bc < 0.03f) return null
        return best
    }

    internal fun fix(said: String, words: Words, apps: List<String> = emptyList(), names: List<String> = emptyList()): String {
        val own = names.flatMap { it.lowercase().split(Regex("[^\\p{L}]+")) }.filter { it.length > 1 }.toSet()
        val labels = apps.flatMap { it.lowercase().split(' ') }.filter { it.length >= 4 && it.all(Char::isLetter) }.toSet()
        var message = false
        val tokens = Regex("[\\p{L}\\p{N}'’@#._-]+").findAll(said).toList()
        val out = StringBuilder(); var at = 0; var free = false; var prev = ""
        for ((i, m) in tokens.withIndex()) {
            out.append(said, at, m.range.first); at = m.range.last + 1
            // (The colon in 7:30 isn't one that starts a message.)
            if (!message) message = MESSAGE.findAll(out).any { it.value != ":" || it.range.first == 0 || !out[it.range.first - 1].isDigit() }
            val raw = m.value; val low = raw.lowercase(); val next = tokens.getOrNull(i + 1)?.value.orEmpty()
            val name = prev in WHO && prev != "to" && prev != "with" && prev != "from" || prev in WHO && low !in KNOWN && word(low, words)?.let { cost(low, it, 1f) <= 0.7f } != true
            fun done(): String {
                if (message || !low.all { it in 'a'..'z' || it in '0'..'9' } || low.length < 2 || low in own || low in labels) return raw
                // A capital halfway a sentence is a name.
                if (i > 0 && raw[0].isUpperCase() && raw.drop(1).any { it.isLowerCase() }) return raw
                KNOWN[low]?.let { k ->
                    val when2 = ONLY[low]
                    if (low == "mins" ) return if (tokens.getOrNull(i - 1)?.value?.any(Char::isDigit) == true) k else raw
                    if (when2 != null && !when2.matches(next)) return raw
                    if (free && k !in TIMES && k !in APPS) return raw
                    return if (name && low !in setOf("teh", "hte", "thw", "tge", "yoru", "yuor")) raw else k
                }
                if (low in words.real || low in words.jobs || low in REAL || END.any { low.length > it.length + 2 && low.endsWith(it) && low.dropLast(it.length).let { w -> w in words.real || w in words.jobs || w + "e" in words.real } } || low.any(Char::isDigit) || name) return raw
                val r = if (free) word(low, words, TIMES + APPS) else word(low, words, null, labels)
                if (r != null) return r
                // "turnon", "wakeme": two words with the space forgotten.
                if (!free && low.length >= 5) for (k in 2..low.length - 2) { val a = low.substring(0, k); val b = low.substring(k)
                    if ((b in GLUED && a.length > 2 || a == "the" && b.length > 3) && a in words.jobs && b in words.jobs) return "$a $b" }
                return raw
            }
            val r = done().let { if (it != raw && raw[0].isUpperCase()) it.replaceFirstChar(Char::uppercase) else it }
            out.append(r); prev = r.lowercase()
            if (!free) { val soFar = out.toString(); FREE.find(soFar.takeLast(28))?.let { f -> if (f.range.last == soFar.takeLast(28).length - 1) free = true } }
        }
        out.append(said, at, said.length)
        return out.toString()
    }
}
