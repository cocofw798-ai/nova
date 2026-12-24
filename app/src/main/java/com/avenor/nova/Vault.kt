package com.avenor.nova

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Nova's vault: pages that link to each other, in two worlds. Yours holds people, places and notes; hers holds the
 * apps she uses and what she learned in them. She walks the links to do a job: "my girlfriend" → Aliza → @aliza.x →
 * Instagram. What she knows about you (Memory) and her app tips stay where they are and show up on the pages they mention.
 * Everything here is worked out on the phone, without an AI.
 */
object Vault {
    enum class Type(val title: String, val hers: Boolean) { You("You", false), Person("Person", false), Place("Place", false), Note("Note", false), App("App", true), Nova("Nova", true), /** A screen, button or chat inside an app. */ Spot("Inside", true) }

    data class Page(
        val id: String, val name: String, val type: Type,
        /** Who someone is to you: "girlfriend". */ val rel: String = "",
        /** How to reach them: app → username or number. */ val ways: Map<String, String> = emptyMap(),
        /** Usernames and numbers you said yes to once ("instagram:aliza.x"). */ val trusted: Set<String> = emptySet(),
        val notes: List<String> = emptyList(), val links: Set<String> = emptySet(),
        /** Locked: what's on this page never goes to an AI. */ val locked: Boolean = false,
        val via: String = "", val sent: Int = 0, val last: Long = 0, val made: Long = 0,
        /** Inside an app: what it's in, the button's own name, whether she has walked it, and whether it's a chat (see [Ways]). */
        val parent: String = "", val tap: String = "", val way: Boolean = false, val chat: Boolean = false,
    )
    data class Edge(val a: String, val b: String, val label: String)

    const val YOU = "you"; const val NOVA = "nova"
    val version = mutableIntStateOf(0)
    /** The links she walked last ("You → Aliza → Instagram"), lit up on the map. */
    val trail = mutableStateOf<List<String>>(emptyList())
    /** A page to open when the vault is shown. */
    val open = mutableStateOf<String?>(null)

    private var pages: LinkedHashMap<String, Page>? = null
    private var lastId = 0L
    private fun file(c: Context) = File(c.filesDir, "nova_vault.json")
    private fun newId(): String { lastId = maxOf(System.currentTimeMillis(), lastId + 1); return "v" + lastId.toString(36) }

    // ---------- Storage ----------

    @Synchronized
    private fun load(c: Context): LinkedHashMap<String, Page> {
        pages?.let { return it }
        val m = LinkedHashMap<String, Page>()
        pages = m
        val f = file(c)
        val had = f.exists()
        runCatching {
            val a = JSONArray(f.readText())
            for (i in 0 until a.length()) runCatching {
                val o = a.getJSONObject(i)
                fun list(k: String) = o.optJSONArray(k)?.let { x -> (0 until x.length()).map { x.getString(it) } }.orEmpty()
                val p = Page(o.getString("id"), o.getString("n"), Type.valueOf(o.getString("t")), o.optString("r"),
                    o.optJSONObject("w")?.let { w -> w.keys().asSequence().associateWith { w.getString(it) } }.orEmpty(), list("tr").toSet(),
                    list("no"), list("l").toSet(), o.optBoolean("lock"), o.optString("via"), o.optInt("s"), o.optLong("d"), o.optLong("m"),
                    o.optString("p"), o.optString("tap"), o.optBoolean("way"), o.optBoolean("chat"))
                m[p.id] = p
            }
        }
        // A vault that can't be read is kept aside, never overwritten.
        if (had && m.isEmpty()) runCatching { f.copyTo(File(c.filesDir, "nova_vault_broken.json"), overwrite = true) }
        if (YOU !in m) m[YOU] = Page(YOU, "You", Type.You, made = System.currentTimeMillis())
        if (!had) {
            // First time: the people, places and apps she already knows get their pages.
            Memory.facts(c).forEach { learnFact(c, it.text, it.kind) }
            Procedures.allTips(c).keys.filter { it != "general" }.forEach { appPage(c, it.replaceFirstChar { ch -> ch.uppercase() }) }
            save(c)
        }
        // What she learned in apps before this version: on the map once, as places she still has to walk.
        val prefs = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("ways_from_skills", false)) { prefs.edit().putBoolean("ways_from_skills", true).apply(); runCatching { Procedures.all(c).forEach { Ways.fromSteps(c, it.steps) } } }
        return m
    }

    @Synchronized
    private fun save(c: Context) {
        val a = JSONArray()
        load(c).values.forEach { p ->
            a.put(JSONObject().put("id", p.id).put("n", p.name).put("t", p.type.name).put("r", p.rel).put("w", JSONObject(p.ways)).put("tr", JSONArray(p.trusted.toList()))
                .put("no", JSONArray(p.notes)).put("l", JSONArray(p.links.toList())).put("lock", p.locked).put("via", p.via).put("s", p.sent).put("d", p.last).put("m", p.made)
                .apply { if (p.type == Type.Spot) put("p", p.parent).put("tap", p.tap).put("way", p.way).put("chat", p.chat) })
        }
        runCatching {
            // Written next to it first: a phone that dies halfway never leaves half a vault.
            val tmp = File(c.filesDir, "nova_vault.tmp"); tmp.writeText(a.toString()); if (!tmp.renameTo(file(c))) file(c).writeText(a.toString())
        }
        Agent.onMain { version.intValue++ }
    }

    @Synchronized private fun put(c: Context, p: Page): Page { load(c)[p.id] = p; save(c); return p }

    fun all(c: Context): List<Page> = synchronized(this) { load(c).values.toList() }
    fun get(c: Context, id: String): Page? = if (id == NOVA) Page(NOVA, "Nova", Type.Nova) else synchronized(this) { load(c)[id] }
    fun people(c: Context) = all(c).filter { it.type == Type.Person }

    /** "Forget everything": the vault goes too. */
    fun reset(c: Context) = synchronized(this) { pages = null; file(c).delete(); trail.value = emptyList(); lastPerson = null; Agent.onMain { version.intValue++ } }

    @Synchronized
    private fun drop(c: Context, id: String) {
        val m = load(c); m.remove(id)
        // What's inside goes along, and so do somebody's chats.
        m.values.filter { it.type == Type.Spot && (it.parent == id || (it.chat && id in it.links)) }.map { it.id }.forEach { drop(c, it) }
        m.values.toList().forEach { p -> if (id in p.links) m[p.id] = p.copy(links = p.links - id) }
        trail.value = trail.value.filter { it != id }
        save(c)
    }
    /** The page goes, and with it what she remembers about them (a memory about another person too stays). */
    fun delete(c: Context, id: String) {
        val p = get(c, id)?.takeIf { it.type != Type.You && it.type != Type.Nova } ?: return
        if (p.type == Type.Person || p.type == Type.Place) lines(c, p).filter { it.second == "memory" }.map { it.first }.filter { t -> all(c).none { it.id != id && it.type == Type.Person && says(t, it.name) } }
            .let { gone -> Memory.facts(c).filter { it.text in gone }.forEach { Memory.delete(c, it) } }
        drop(c, id)
    }
    fun lock(c: Context, id: String, on: Boolean) { get(c, id)?.takeIf { it.type != Type.Nova && it.type != Type.App }?.let { put(c, it.copy(locked = on)) } }
    fun removeNote(c: Context, id: String, note: String) { get(c, id)?.let { put(c, it.copy(notes = it.notes - note)) } }
    fun removeWay(c: Context, id: String, app: String) { get(c, id)?.let { p -> put(c, p.copy(ways = p.ways - app, via = if (p.via == app) "" else p.via, trusted = p.trusted.filter { !it.startsWith("$app:") }.toSet())) } }

    // ---------- Things that are never kept ----------

    private val SECRET = Regex("(?i)\\b(pass ?words?|pass ?codes?|passphrase|pin(?: ?code)?|cvv|cvc|2fa|(?:login|security|verification|recovery) codes?|wachtwoord|pincode)\\b[^.]{0,20}?(?:\\bis\\b|=|:)\\s*(?!(?:not|wrong|incorrect|invalid|required|too|the same|working|broken|gone|missing|in|on|at|saved|safe)\\b)\\S+")
    /** A password, a code or a card number: she never keeps those. */
    fun secret(t: String): Boolean = SECRET.containsMatchIn(t) || Regex("(?:\\d[ -]?){13,19}").findAll(t).any { luhn(it.value.filter(Char::isDigit)) }
    private fun luhn(d: String): Boolean = d.length in 13..19 && d.reversed().mapIndexed { i, ch -> (ch - '0').let { if (i % 2 == 0) it else (it * 2).let { x -> if (x > 9) x - 9 else x } } }.sum() % 10 == 0
    const val NO_SECRETS = "I don't keep passwords, codes or card numbers, not even in the vault. A password app is the safe place for that 🔒"

    // ---------- Who is who ----------

    private val REL_WORDS = linkedMapOf(
        "best friend" to "best friend", "bestie" to "best friend", "girlfriend" to "girlfriend", "gf" to "girlfriend", "boyfriend" to "boyfriend", "bf" to "boyfriend",
        "fiancee" to "fiancé", "fiancée" to "fiancé", "fiance" to "fiancé", "fiancé" to "fiancé", "wife" to "wife", "husband" to "husband", "partner" to "partner",
        "mum" to "mum", "mom" to "mum", "mother" to "mum", "mama" to "mum", "dad" to "dad", "father" to "dad", "papa" to "dad",
        "brother" to "brother", "sister" to "sister", "son" to "son", "daughter" to "daughter", "grandma" to "grandma", "grandmother" to "grandma", "grandpa" to "grandpa", "grandfather" to "grandpa",
        "aunt" to "aunt", "uncle" to "uncle", "cousin" to "cousin", "boss" to "boss", "manager" to "boss", "colleague" to "colleague", "coworker" to "colleague", "roommate" to "roommate",
        "neighbour" to "neighbour", "neighbor" to "neighbour", "teacher" to "teacher", "landlord" to "landlord", "doctor" to "doctor", "dentist" to "dentist", "friend" to "friend",
    )
    /** You have one of these at a time: a new one takes the old one's place, so "my girlfriend" never means the wrong person. */
    private val ONE = setOf("girlfriend", "boyfriend", "fiancé", "wife", "husband", "partner", "mum", "dad", "best friend", "boss")
    internal val REL = REL_WORDS.keys.joinToString("|") { Regex.escape(it) }
    fun relation(word: String): String? = REL_WORDS[word.lowercase().trim()]

    val APPS = linkedMapOf("instagram" to "Instagram", "whatsapp" to "WhatsApp", "sms" to "Messages", "telegram" to "Telegram", "snapchat" to "Snapchat", "messenger" to "Messenger",
        "tiktok" to "TikTok", "facebook" to "Facebook", "discord" to "Discord", "phone" to "Phone")
    private val APP_WORDS = mapOf("instagram" to "instagram", "insta" to "instagram", "ig" to "instagram", "whatsapp" to "whatsapp", "whats app" to "whatsapp", "sms" to "sms", "text message" to "sms", "messages" to "sms",
        "telegram" to "telegram", "snapchat" to "snapchat", "snap" to "snapchat", "messenger" to "messenger", "tiktok" to "tiktok", "tik tok" to "tiktok", "facebook" to "facebook", "discord" to "discord")
    internal val APP = APP_WORDS.keys.sortedByDescending { it.length }.joinToString("|")
    fun appKey(word: String): String? = APP_WORDS[word.lowercase().trim()]
    fun appName(key: String) = APPS[key] ?: key.replaceFirstChar { it.uppercase() }

    internal fun clean(s: String) = s.replace('’', '\'').replace('‘', '\'').replace('“', '"').replace('”', '"').replace(Regex("\\s+"), " ").trim()
    private fun nice(name: String) = name.trim().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    /** "aliza dot x" (said out loud) → "aliza.x"; null when it can't be a username. */
    fun username(raw: String): String? = clean(raw).trim(' ', '"', '\'', '!', ',').removePrefix("@")
        .replace(Regex("(?i)\\s*\\b(?:dot|punt|period)\\b\\s*"), ".").replace(Regex("(?i)\\s*\\bunderscore\\b\\s*"), "_").trimEnd('.')
        .takeIf { Regex("[A-Za-z0-9._]{2,30}").matches(it) }
    /** Written differently, still the same: "06 1234 5678" and "+31612345678". */
    fun sameNumber(a: String, b: String): Boolean { val x = a.filter(Char::isDigit); val y = b.filter(Char::isDigit); return x.length >= 6 && y.length >= 6 && (x == y || x.length >= 9 && y.length >= 9 && x.takeLast(9) == y.takeLast(9)) }
    fun number(raw: String): String? = Regex("\\+?[\\d ()./-]{8,20}").matchEntire(raw.trim().trimEnd('.'))?.value
        ?.let { (if (it.trim().startsWith("+")) "+" else "") + it.filter(Char::isDigit) }?.takeIf { it.count(Char::isDigit) in 8..15 }

    /** Names that are also everyday words only count with a capital ("Will is late" but not "I will"). */
    private val EVERYDAY = setOf("will", "may", "mark", "rose", "grace", "hope", "art", "bill", "april", "june", "august", "sunny", "summer", "joy", "faith", "angel", "frank", "rob", "pat", "sue", "dawn", "jack", "max", "chase", "miles", "drew", "home", "work", "gym", "school")
    internal fun says(text: String, name: String): Boolean {
        if (name.length < 2) return false
        val strict = name.lowercase() in EVERYDAY
        return Regex((if (strict) "" else "(?i)") + "(?<![\\p{L}\\p{N}@._])" + Regex.escape(name) + "(?![\\p{L}\\p{N}])").containsMatchIn(text)
    }

    /** The one person meant by "my girlfriend", "Aliza" or "aliza"; null when she isn't sure. Never a guess. */
    fun person(c: Context, who: String): Page? {
        val w = clean(who).trim(' ', '.', ',', '!', '?', ':').replace(Regex("(?i)^(my|the)\\s+"), "").replace(Regex("(?i)'s$"), "")
        if (w.isEmpty()) return null
        val l = people(c)
        l.filter { it.name.equals(w, true) }.let { if (it.size == 1) return it[0] }
        relation(w)?.let { r -> return l.filter { it.rel == r }.singleOrNull() }
        return l.filter { it.name.substringBefore(' ').equals(w, true) }.singleOrNull()
    }
    fun find(c: Context, name: String): Page? {
        val w = clean(name).trim(' ', '.', ',', '!', '?').replace(Regex("(?i)^(my|the)\\s+"), "")
        return person(c, name) ?: all(c).filter { it.type != Type.You && it.type != Type.Spot && it.name.equals(w, true) }.singleOrNull()
    }

    private var lastPerson: String? = null

    /** A person's page: the one that exists, or a new one. A new relation or name lands on the right page. */
    @Synchronized
    private fun meet(c: Context, name: String?, rel: String?): Page {
        val m = load(c)
        val byName = name?.let { n -> people(c).filter { it.name.equals(n, true) }.singleOrNull() ?: people(c).filter { ' ' !in n && it.name.substringBefore(' ').equals(n, true) }.singleOrNull() }
        val byRel = rel?.let { r -> people(c).filter { it.rel == r }.singleOrNull() }
        // "My girlfriend's Instagram is x" came before her name: that page now gets its name.
        val nameless = byRel?.takeIf { it.name.equals(it.rel, true) }
        var p = when {
            byName != null && nameless != null && byName.id != nameless.id -> { m.remove(nameless.id); byName.copy(ways = nameless.ways + byName.ways, notes = nameless.notes + byName.notes, trusted = nameless.trusted + byName.trusted) }
            byName != null -> byName
            nameless != null && name != null -> nameless.copy(name = nice(name))
            name == null && byRel != null -> byRel
            else -> Page(newId(), nice(name ?: rel ?: "Someone"), Type.Person, made = System.currentTimeMillis())
        }
        if (rel != null) {
            if (rel in ONE) people(c).filter { it.rel == rel && it.id != p.id }.forEach { m[it.id] = it.copy(rel = "") }
            p = p.copy(rel = rel)
        }
        lastPerson = p.id
        return put(c, p)
    }

    /** Remember how to reach someone. A changed username has to be confirmed again before anything is sent to it. */
    fun way(c: Context, id: String, app: String, value: String): Page? = get(c, id)?.let { p ->
        val k = if (app == "whatsapp" || app == "sms") "phone" else app
        if (k != "phone") appPage(c, appName(k))
        put(c, p.copy(ways = p.ways + (k to value), trusted = if (p.ways[k] == value) p.trusted else p.trusted.filter { !it.startsWith("$k:") }.toSet()))
    }
    fun trust(c: Context, id: String, key: String) { get(c, id)?.let { put(c, it.copy(trusted = it.trusted + key)) } }
    /** She reached this person here: next time she goes straight there. Only that, never what the message said. */
    fun messaged(c: Context, id: String, app: String, title: String? = null) {
        val page = appPage(c, appName(app)); val p = get(c, id) ?: return
        put(c, p.copy(via = app, sent = p.sent + 1, last = System.currentTimeMillis()))
        // Under Messages, a chat of their own: the first time makes the node.
        val inbox = if (Ways.isInbox(page)) page else children(c, page.id).filter { Ways.isInbox(it) }.maxByOrNull { it.way } ?: spot(c, page.id, "Messages", way = false)
        chat(c, inbox.id, p, p.name, title, way = title != null)
    }
    fun personNamed(c: Context, name: String, rel: String? = null) = meet(c, name, rel)

    // ---------- Told in plain words ----------

    private const val NAME = "[\\p{L}][\\p{L}'-]*(?: \\p{Lu}[\\p{L}'-]*){0,2}"
    private const val IGNORE_LEAD = "(?i)^(?:(?:hey|hi|ok|okay|so)[, ]+)?(?:nova[, ]+)?(?:please )?(?:(?:can you )?(?:remember|save|note)(?: that)?[:, ]+|just so you know[:, ]+|fyi[:, ]+|btw[:, ]+|by the way[:, ]+)?"
    private val NOT_NAMES = Regex("(?i)^(this|that|she|he|it|they|who|here|there|what|where|when|not|a|an|the|my|your|her|his|very|so|really|also|now|just|still|going|coming|called|named|over|at|in|on|sick|ill|angry|mad|happy|sad|pregnant|late|home|asleep|busy|cute|beautiful|pretty|amazing|awesome|great|nice|sleeping|working|calling|nova|nobody|everyone|instagram|username|user|name|number|phone)\\b.*")
    private val NATION = Regex("(?i)(ish|ese|ian|ican|dutch|french|german|greek|thai|swiss|czech|turk|arab|black|white|muslim|jewish|catholic|hindu)$")

    /**
     * "My girlfriend is called Aliza and her Instagram is aliza.x": understood on the phone, saved at once.
     * Null when any part of it isn't clearly this kind of sentence (then her AI reads it).
     */
    fun teach(c: Context, said: String): String? {
        val t = clean(said).replace(Regex(IGNORE_LEAD), "").trim().trimEnd('.', '!')
        if (t.isEmpty() || t.length > 200 || clean(said).endsWith("?")) return null
        val parts = clauses(t)
        val jobs = parts.map { parse(it) ?: return null }
        // "Her Instagram is…" with nobody named yet: she has to know who.
        if (jobs[0].who == Who.Last && lastPerson?.let { get(c, it) } == null) return null
        var p: Page? = null
        val got = ArrayList<String>()
        for (j in jobs) p = apply(c, j, p)?.also { got.add(j.words(it)) } ?: return null
        val who = p ?: return null
        trail.value = listOf(YOU, who.id).distinct() + who.ways.keys.lastOrNull()?.let { k -> all(c).firstOrNull { it.type == Type.App && it.name == appName(k) }?.id }.let { listOfNotNull(it) }
        val hint = if (who.type == Type.Person && who.ways.isNotEmpty() && who.sent == 0) " Now you can say \"text ${if (who.rel in ONE) "my ${who.rel}" else who.name} that…\"" else ""
        return "Got it 💜 " + got.distinct().joinToString(" ") + hint
    }

    private fun clauses(t: String) = t.split(Regex("(?i)(?:,\\s*(?:and\\s+)?|\\s+and\\s+)(?=(?:her|his|their|my|she|he)\\b|[\\p{L}]+'s\\b|(?:$APP|phone|number|(?:phone |mobile )?number)\\b)")).map { it.trim() }.filter { it.isNotEmpty() }

    private enum class Who { Rel, Name, Last, Me }
    private class Job(val who: Who, val word: String, val name: String? = null, val app: String? = null, val value: String? = null) {
        fun words(p: Page): String = when {
            app == "phone" -> "${p.name}'s number is saved."
            app != null -> (if (p.type == Type.You) "Your" else "${p.name}'s") + " ${appName(app)} is @$value."
            p.rel.isNotEmpty() -> "${p.name} is your ${p.rel}."
            else -> "${p.name} has a page now."
        }
    }

    private fun whoOf(raw: String): Pair<Who, String>? {
        val w = raw.trim().replace(Regex("(?i)'s?$"), "").trim()
        return when {
            Regex("(?i)her|his|their|she|he|they").matches(w) -> Who.Last to ""
            Regex("(?i)my").matches(w) || Regex("(?i)i").matches(w) -> Who.Me to ""
            Regex("(?i)(?:my )($REL)").matches(w) -> Who.Rel to relation(w.substring(3))!!
            // "Mum's number is…": that's your mum, not somebody called Mum.
            relation(w) != null -> Who.Rel to relation(w)!!
            Regex(NAME).matches(w) && !NOT_NAMES.matches(w) -> Who.Name to w
            else -> null
        }
    }

    private fun parse(x: String): Job? {
        val isIt = "(?: is|'s|:| =)"
        // my girlfriend('s name) is (called) Aliza
        Regex("(?i)^(my )?($REL)('s name)?(?:$isIt)( called| named)? (?-i:($NAME))$").find(x)?.let { m ->
            val name = m.groupValues[5]
            val sure = m.groupValues[3].isNotEmpty() || m.groupValues[4].isNotEmpty()
            if (!sure && m.groupValues[1].isEmpty()) return null
            // "My girlfriend is Dutch" is not a name; "my girlfriend is aliza" could be anything: her AI decides.
            if (NOT_NAMES.matches(name) || (!sure && (!name[0].isUpperCase() || NATION.containsMatchIn(name)))) return null
            return Job(Who.Rel, relation(m.groupValues[2])!!, name = name)
        }
        // Aliza is my girlfriend
        Regex("(?i)^(?-i:($NAME)) is my ($REL)$").find(x)?.let { m -> return if (NOT_NAMES.matches(m.groupValues[1])) null else Job(Who.Rel, relation(m.groupValues[2])!!, name = m.groupValues[1]) }
        // her name is Aliza
        Regex("(?i)^(?:her|his|their) name$isIt (?-i:($NAME))$").find(x)?.let { m -> return Job(Who.Last, "", name = m.groupValues[1]) }
        // her number is 06… / phone number: …
        Regex("(?i)^(?:(.+?)(?:'s?)? )?(?:phone |mobile |cell |whatsapp |telephone )?(?:number|phone|mobile)(?:$isIt)? (\\+?[\\d ()./-]{8,20})$").find(x)?.let { m ->
            val w = if (m.groupValues[1].isEmpty()) Who.Last to "" else whoOf(m.groupValues[1])?.takeIf { owns(x, it) } ?: return null
            return number(m.groupValues[2])?.let { Job(w.first, w.second, app = "phone", value = it) }
        }
        // Aliza's Instagram (username) is x / her insta: x
        Regex("(?i)^(?:(.+?)(?:'s?)? )?($APP)(?: (?:user ?name|user|handle|name|account|tag))?$isIt (.+)$").find(x)?.let { m -> return wayJob(m.groupValues[1], m.groupValues[2], m.groupValues[3], x) }
        // Aliza's username on Instagram is x
        Regex("(?i)^(.+?)(?:'s?)? (?:user ?name|user|handle|name|account)(?: name)? (?:on|for) ($APP)$isIt (.+)$").find(x)?.let { m -> return wayJob(m.groupValues[1], m.groupValues[2], m.groupValues[3], x) }
        // she's x on Instagram
        Regex("(?i)^(.+?)(?: is|'s) (.+?) on ($APP)$").find(x)?.let { m ->
            val v = m.groupValues[2]
            // "She's active on Instagram" is not a username.
            return if (v.startsWith("@") || Regex(".*[._\\d].*|.* (dot|underscore) .*").matches(v)) wayJob(m.groupValues[1], m.groupValues[3], v) else null
        }
        return null
    }
    /** "Aliza's number is…", with the 's: "call number 06…" is a job, not somebody called Call. */
    private fun owns(x: String, w: Pair<Who, String>) = w.first != Who.Name || Regex(Regex.escape(w.second) + "(?:'s|s'|')", RegexOption.IGNORE_CASE).containsMatchIn(x)
    private fun wayJob(who: String, app: String, value: String, x: String? = null): Job? {
        val w = if (who.isBlank()) Who.Last to "" else whoOf(who)?.takeIf { x == null || owns(x, it) } ?: return null
        val k = appKey(app) ?: return null
        if (k == "whatsapp" || k == "sms") return number(value)?.let { Job(w.first, w.second, app = "phone", value = it) }
        // "Her Instagram is private / cool / great"
        if (Regex("(?i)(private|public|cool|great|nice|down|better|broken|down|gone|hacked|empty|funny|new|old|not .*)").matches(value.trim())) return null
        return username(value)?.let { Job(w.first, w.second, app = k, value = it) }
    }

    private fun apply(c: Context, j: Job, before: Page?): Page? {
        val base = when (j.who) {
            Who.Me -> get(c, YOU)!!
            Who.Rel -> meet(c, j.name, j.word)
            Who.Name -> meet(c, j.word, null)
            Who.Last -> {
                val p = (before ?: lastPerson?.let { get(c, it) })?.takeIf { it.type == Type.Person } ?: return null
                if (j.name != null) put(c, p.copy(name = nice(j.name))) else p
            }
        }
        return if (j.app != null) way(c, base.id, j.app, j.value!!) else base
    }

    /** A fact she remembered ("Girlfriend is called Aliza, number +31…") also draws the links it holds. Anything unclear is left alone. */
    fun learnFact(c: Context, fact: String, kind: String = "other") = runCatching {
        val me = Regex("(?i)^(?:the )?(?:user|${Regex.escape(userName(c) ?: "user")})(?:'s| s) ")
        var t = clean(fact).trimEnd('.').replace(me, "my ")
        if (Regex("(?i)^($REL)(?:'s)? ").containsMatchIn(t)) t = "my $t"
        var p: Page? = null
        // Facts come as lists too: "Best friend is Sam, lives in Rotterdam, loves chess".
        for (x in clauses(t).flatMap { it.split(Regex(",\\s+")) }) { val j = parse(x) ?: continue; if (j.who == Who.Last && p == null) continue; p = apply(c, j, p) ?: p }
        Regex("(?:[Ll]ives|[Ww]orks|[Ss]tudies|[Gg]oes to school) (?:in|at) (\\p{Lu}[\\p{L}'-]+(?: \\p{Lu}[\\p{L}'-]+)?)").find(t)?.let { place(c, it.groupValues[1]) }
    }
    private fun place(c: Context, name: String) { if (all(c).none { it.name.equals(name, true) }) put(c, Page(newId(), name, Type.Place, made = System.currentTimeMillis())) }

    /** Something her AI noticed in what YOU said; only what is literally in your words. */
    fun learnPerson(c: Context, o: JSONObject, yourWords: String) {
        fun word(k: String) = o.optString(k).trim().takeIf { it.isNotEmpty() && it != "null" && yourWords.contains(it.removePrefix("@"), true) }
        val rel = word("relation")?.let { relation(it.replace(Regex("(?i)^my "), "")) }
        val name = word("name")?.takeIf { Regex(NAME).matches(it) && !NOT_NAMES.matches(it) && relation(it) == null }
        if (name == null && rel == null) return
        val p = meet(c, name, rel)
        val app = o.optString("app").let { appKey(it) }
        if (app != null && app != "whatsapp" && app != "sms" && p.ways[app] == null) word("username")?.let { username(it) }?.let { way(c, p.id, app, it) }
        if (p.ways["phone"] == null) word("phone")?.let { number(it) }?.let { way(c, p.id, "phone", it) }
    }

    // ---------- Her own world: apps, and what's inside them ----------

    fun children(c: Context, id: String): List<Page> = all(c).filter { it.type == Type.Spot && it.parent == id }
    /** The app a place is in. */
    fun root(c: Context, p: Page): Page { var x = p; var n = 0; while (x.type == Type.Spot && n++ < 10) x = get(c, x.parent) ?: return x; return x }
    /** A place in an app: the one that's there, or a new node. Once she has walked it, she can walk it again. */
    @Synchronized
    fun spot(c: Context, parent: String, label: String, way: Boolean): Page {
        val now = System.currentTimeMillis()
        children(c, parent).firstOrNull { !it.chat && it.name.equals(label.trim(), true) }?.let { return put(c, it.copy(way = it.way || way, sent = it.sent + 1, last = now)) }
        // "Messages" was only a guess until she found the real button: that one takes its place.
        if (way && Ways.inboxName(label)) children(c, parent).firstOrNull { !it.way && Ways.isInbox(it) }?.let { return put(c, it.copy(name = label.trim(), tap = label.trim(), way = true, sent = it.sent + 1, last = now)) }
        // A page stays readable: what she used longest ago makes room.
        children(c, parent).takeIf { it.size >= 24 }?.filter { k -> children(c, k.id).isEmpty() }?.minWithOrNull(compareBy({ it.way }, { it.last }))?.let { drop(c, it.id) }
        return put(c, Page(newId(), label.trim(), Type.Spot, parent = parent, tap = label.trim(), way = way, last = now, made = now))
    }
    /** Another chat has the same name: she never walks to this one, she goes over the profile. */
    private const val NOT_THIS = "?"
    fun wrongChat(c: Context, id: String) { get(c, id)?.let { put(c, it.copy(way = false, tap = NOT_THIS)) } }
    /** Somebody's chat, under Messages. */
    @Synchronized
    fun chat(c: Context, inbox: String, who: Page?, name: String, title: String?, way: Boolean): Page {
        val now = System.currentTimeMillis(); val links = setOfNotNull(who?.id)
        children(c, inbox).firstOrNull { it.chat && (if (who != null) who.id in it.links else it.links.isEmpty()) && (who != null || it.name.equals(name, true)) || it.chat && it.links.isEmpty() && title != null && it.tap.equals(title, true) }
            ?.let { return put(c, it.copy(name = name, links = it.links + links, tap = if (it.tap == NOT_THIS) it.tap else title ?: it.tap, way = it.tap != NOT_THIS && (it.way || way), last = now)) }
        return put(c, Page(newId(), name, Type.Spot, parent = inbox, tap = title ?: name, way = way, chat = true, links = links, last = now, made = now))
    }
    /** A step that didn't work any more: she finds the way again before she trusts it. */
    fun unsure(c: Context, id: String) { get(c, id)?.takeIf { it.way }?.let { put(c, it.copy(way = false)) } }

    @Synchronized
    fun appPage(c: Context, name: String): Page {
        all(c).firstOrNull { it.type == Type.App && it.name.equals(name, true) }?.let { return it }
        return put(c, Page(newId(), name, Type.App, made = System.currentTimeMillis()))
    }
    /** She opened an app: it's part of her world now. */
    fun usedApp(c: Context, label: String) = runCatching { appPage(c, label).let { p -> if (System.currentTimeMillis() - p.last > 60_000) put(c, p.copy(last = System.currentTimeMillis(), sent = p.sent + 1)) } }

    // ---------- Notes ----------

    private val NOTE = Regex("(?i)^(?:hey )?(?:nova,? )?(?:please )?(?:(?:make|take|save|add|new|write)(?: (?:this|a|down a|down this))?(?: new)? note(?: that| about| to self)?|note(?: to self| down)?|(?:save|put|write)(?: this| down)? (?:in|to) (?:the|my|your) vault)\\s*[:,]?\\s+(.+)$", RegexOption.DOT_MATCHES_ALL)
    fun noteIn(said: String): String? = NOTE.find(said.trim())?.groupValues?.get(1)?.trim()?.replace(Regex("(?i)^that "), "")?.takeIf { it.length > 3 }
        // "A note in my lists: eggs, then take milk off again" is a job for her lists, not a page.
        ?.takeIf { !Regex("(?i)^(?:in|on|to|for) (?:my |the |a )?(?:\\p{L}+ )?lists?\\b").containsMatchIn(it) && !Regex("(?i)[,.;]? (?:and )?then (?:take|remove|delete|add|open|set|send|remind|tick|cross)\\b").containsMatchIn(it) }

    fun addNote(c: Context, text: String): String {
        if (secret(text)) return NO_SECRETS
        val t = text.trim()
        val title = t.lines().first().split(Regex("\\s+")).take(5).joinToString(" ").trimEnd('.', ',', ':', '!').let { if (it.length > 34) it.take(33) + "…" else it }.replaceFirstChar { it.uppercase() }
        val hits = mentioned(c, t)
        val p = put(c, Page(newId(), unique(c, title), Type.Note, notes = listOf(t.replaceFirstChar { it.uppercase() }), links = hits.map { it.id }.toSet(), made = System.currentTimeMillis()))
        trail.value = listOf(p.id) + hits.map { it.id }
        return "Saved in the vault ✦" + if (hits.isEmpty()) "" else " Linked to ${hits.joinToString(", ") { it.name }}."
    }
    private fun unique(c: Context, title: String): String { val n = all(c).map { it.name.lowercase() }.toSet(); return if (title.lowercase() !in n) title else (2..99).map { "$title $it" }.first { it.lowercase() !in n } }

    /** Typed on a page: a way to reach them ("instagram aliza.x"), or a line. */
    fun addTo(c: Context, id: String, text: String): String? {
        val t = clean(text); if (t.isEmpty()) return null
        if (secret(t)) return NO_SECRETS
        val p = get(c, id) ?: return null
        if (p.type == Type.Person || p.type == Type.You) {
            number(t)?.let { way(c, id, "phone", it); return null }
            Regex("(?i)^($APP)(?: is|:| =)? +(.+)$").find(t)?.let { m ->
                val k = appKey(m.groupValues[1])!!
                (if (k == "whatsapp" || k == "sms") number(m.groupValues[2]) else username(m.groupValues[2]))?.let { way(c, id, k, it); return null }
            }
        }
        val hits = mentioned(c, t).filter { it.id != id }.map { it.id }
        put(c, get(c, id)!!.let { it.copy(notes = it.notes + t, links = it.links + hits) })
        return null
    }

    // ---------- Walking the links ----------

    /** The pages a text is about: people (by name or "my girlfriend"), places, apps and notes. */
    fun mentioned(c: Context, text: String): List<Page> {
        val t = clean(text)
        val rels = Regex("(?i)\\bmy ($REL)\\b").findAll(t).mapNotNull { relation(it.groupValues[1]) }.toSet()
        return all(c).filter { p ->
            when (p.type) {
                Type.You, Type.Nova, Type.Spot -> false
                Type.Person -> says(t, p.name) || (' ' in p.name && says(t, p.name.substringBefore(' ')) && people(c).count { it.name.substringBefore(' ').equals(p.name.substringBefore(' '), true) } == 1) || (p.rel.isNotEmpty() && p.rel in rels && person(c, p.rel)?.id == p.id)
                Type.Note -> p.name.length > 5 && says(t, p.name)
                else -> says(t, p.name)
            }
        }
    }

    /** Does this text touch a page you locked? */
    fun hides(c: Context, text: String): Boolean = open(c, listOf(Fact(text, "other", 0))).isEmpty()
    /** Facts she may share with her AIs: nothing that mentions a locked page. */
    fun open(c: Context, facts: List<Fact>): List<Fact> {
        val shut = runCatching { all(c).filter { it.locked } }.getOrDefault(emptyList())
        return if (shut.isEmpty()) facts else facts.filter { f -> shut.none { p -> says(f.text, p.name) || (p.type == Type.Person && says(f.text, p.name.substringBefore(' '))) || (p.rel.isNotEmpty() && Regex("(?i)\\b${Regex.escape(p.rel)}\\b").containsMatchIn(f.text)) } }
    }

    private fun day(t: Long) = SimpleDateFormat("d MMM", Locale.US).format(Date(t))
    fun reach(p: Page) = p.ways.entries.joinToString(", ") { (k, v) -> if (k == "phone") "phone $v" else "${appName(k)} @$v" }

    /** What her AI gets to read for this job: only the pages it's about, one link further, and notes on the same thing. */
    fun forPrompt(c: Context, task: String): String {
        val hits = mentioned(c, task).filter { it.type != Type.App }
        val notes = searchNotes(c, task).filter { n -> !n.locked && hits.none { it.id == n.id } }.take(2)
        if (hits.isEmpty() && notes.isEmpty()) return ""
        return "From your vault (your own linked pages; trust these, and never guess a username or number that isn't here: ask):\n" + (hits + notes).take(6).joinToString("\n") { p ->
            if (p.locked) "- ${p.name}: this page is locked, you can't read it. To message them, use send_message with this name."
            else "- ${p.name}" + (if (p.rel.isNotEmpty()) ", the user's ${p.rel}" else "") + (if (p.ways.isNotEmpty()) ". Reach: ${reach(p)}" else "") +
                (if (p.via.isNotEmpty()) ". You last messaged them on ${appName(p.via)} (${day(p.last)})" else "") + (if (p.notes.isNotEmpty()) ". " + p.notes.joinToString(" ").take(300) else "") +
                linked(c, p).filter { it.type != Type.App && !it.locked }.takeIf { it.isNotEmpty() }?.let { l -> ". Linked to: ${l.take(4).joinToString { it.name }}" }.orEmpty()
        } + "\n\n"
    }
    /** Always known, in one line, so "tell her" makes sense to her AI. */
    fun peopleLine(c: Context): String = people(c).filter { !it.locked && it.rel.isNotEmpty() }.take(12).takeIf { it.isNotEmpty() }?.let { l -> "Their people: " + l.joinToString { "${it.name} (${it.rel})" } + "\n" }.orEmpty()

    /** What's written on a page: its own lines, and everything she knows that mentions it. */
    fun lines(c: Context, p: Page): List<Pair<String, String>> = allLines(c, p).distinctBy { it.first.lowercase().trimEnd('.') }
    private fun allLines(c: Context, p: Page): List<Pair<String, String>> {
        val own = p.notes.map { it to "note" }
        return own + when (p.type) {
            Type.You -> Memory.facts(c).filter { it.kind != "people" }.map { it.text to "memory" }
            Type.App -> Procedures.allTips(c).filter { it.key.equals(p.name, true) }.values.flatten().map { it to "tip" } +
                Procedures.all(c).filter { r -> says(r.task, p.name) || r.steps.any { it.equals("open ${p.name}", true) } }.map { it.task to "skill" }
            Type.Nova, Type.Spot -> emptyList()
            else -> Memory.facts(c).filter { f -> says(f.text, p.name) || (p.rel.isNotEmpty() && Regex("(?i)\\b${Regex.escape(p.rel)}\\b").containsMatchIn(f.text) && people(c).none { it.id != p.id && says(f.text, it.name) }) }.map { it.text to "memory" }
        }
    }

    /** Every link on the map, each pair once. */
    fun edges(c: Context): List<Edge> {
        val l = all(c); val byId = l.associateBy { it.id }
        val apps = l.filter { it.type == Type.App }.associateBy { it.name.lowercase() }
        val out = LinkedHashMap<Pair<String, String>, Edge>()
        fun add(a: String, b: String, label: String) { if (a != b) { val k = if (a < b) a to b else b to a; if (k !in out) out[k] = Edge(a, b, label) } }
        add(NOVA, YOU, "")
        l.forEach { p ->
            when (p.type) { Type.Person -> add(YOU, p.id, p.rel); Type.Place -> {}; Type.App -> add(NOVA, p.id, ""); Type.Spot -> add(p.parent, p.id, ""); else -> {} }
            p.ways.forEach { (k, v) -> apps[appName(k).lowercase()]?.let { add(p.id, it.id, if (k == "phone") "" else "@$v") } }
            if (p.via.isNotEmpty()) apps[appName(p.via).lowercase()]?.let { add(p.id, it.id, "") }
            p.links.filter { it in byId }.forEach { add(p.id, it, "") }
        }
        // Pages a memory mentions together ("Aliza lives in Utrecht") belong together.
        val named = l.filter { it.type == Type.Person || it.type == Type.Place }
        if (named.size in 2..80) Memory.facts(c).forEach { f -> named.filter { says(f.text, it.name) }.let { h -> for (i in h.indices) for (j in i + 1 until h.size) add(h[i].id, h[j].id, "") } }
        // A note or place that touches nothing yet hangs on you.
        l.filter { (it.type == Type.Note || it.type == Type.Place) && out.values.none { e -> e.a == it.id || e.b == it.id } }.forEach { add(YOU, it.id, "") }
        return out.values.toList()
    }
    fun linked(c: Context, p: Page): List<Page> = edges(c).mapNotNull { e -> if (e.a == p.id) e.b else if (e.b == p.id) e.a else null }.mapNotNull { get(c, it) }

    @Synchronized
    fun link(c: Context, a: String, b: String): Boolean {
        if (a == b || get(c, a) == null || get(c, b) == null || edges(c).any { (it.a == a && it.b == b) || (it.a == b && it.b == a) }) return false
        put(c, get(c, a)!!.let { it.copy(links = it.links + b) }); return true
    }

    // ---------- Finding ----------

    private val SMALL = setOf("the", "a", "an", "my", "i", "me", "is", "are", "was", "and", "or", "to", "of", "in", "on", "at", "for", "that", "this", "it", "with", "what", "did", "say", "about", "tell", "do", "you", "know", "have", "any", "note", "notes", "nova", "can", "could", "please", "her", "his", "she", "he", "open", "find", "send", "text", "turn", "set")
    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 && it !in SMALL }.map { if (it.length > 4) it.trimEnd('s') else it }.toSet()
    fun searchNotes(c: Context, q: String): List<Page> {
        val w = words(q); if (w.isEmpty()) return emptyList()
        return all(c).filter { it.type == Type.Note }.map { it to words(it.name + " " + it.notes.joinToString(" ")).intersect(w).size }
            .filter { it.second >= minOf(2, w.size) }.sortedByDescending { it.second }.map { it.first }
    }
    fun search(c: Context, q: String): List<Page> {
        val s = clean(q).lowercase(); if (s.isEmpty()) return all(c)
        return all(c).filter { p -> p.name.lowercase().contains(s) || p.rel.contains(s) || p.ways.values.any { it.lowercase().contains(s) } || lines(c, p).any { it.first.lowercase().contains(s) } }
    }

    private val OPEN = Regex("(?i)^(?:open|show(?: me)?|go to|let me see) (?:the |your |my )?(?:vault|map of your mind)[.! ]*$")
    private val SAID = Regex("(?i)^(?:what did i (?:say|note|write|tell you|save) about|(?:find|show me|read) my notes? (?:about|on)|search (?:the |my |your )?vault for) (.+?)[?.! ]*$")
    private val WHO = Regex("(?i)^(?:who is|who's|what do you know about|tell me about|what's on the page of) (.+?)[?.! ]*$")
    private val WAY = Regex("(?i)^(?:what is|what's|whats) (.+?)(?:'s?)? (?:($APP)(?: user ?name| handle| name)?|(?:phone |mobile )?number)[?.! ]*$")
    private val ADD_APP = Regex("(?i)(?:remember|add|save|learn|know) (?:the )?($APP)(?: app)?(?: (?:to|in) (?:the|your|my) vault)?[.! ]*")
    private val LOCK = Regex("(?i)^(un)?lock (?:the page (?:of|about) )?(.+?)(?:'s)?(?: page)?[.! ]*$")

    /** Questions the vault answers by itself. Null: not about the vault. */
    fun ask(c: Context, said: String): String? {
        val t = clean(said).replace(Regex("(?i)^(?:hey )?nova,? "), "")
        if (OPEN.matches(t)) { MainActivity.openTab.value = Tab.Vault; if (!MainActivity.inFront) runCatching { c.startActivity(android.content.Intent(c, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "Vault").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }; return "Here it is ✦" }
        SAID.find(t)?.let { m ->
            val q = m.groupValues[1]
            val pages = (searchNotes(c, q) + mentioned(c, q)).distinctBy { it.id }.ifEmpty { search(c, q).filter { it.type != Type.You && it.type != Type.Spot } }.take(3)
            trail.value = pages.map { it.id }
            return if (pages.isEmpty()) "There's nothing in the vault about that yet. Say \"note: …\" and I'll keep it." else pages.joinToString("\n") { p -> "✦ ${p.name}: " + lines(c, p).map { it.first }.ifEmpty { listOf(card(c, p)) }.joinToString(" · ").take(400) }
        }
        WAY.find(t)?.let { m ->
            val p = (if (m.groupValues[1].equals("my", true)) get(c, YOU) else person(c, m.groupValues[1])) ?: return null
            val k = m.groupValues[2].let { if (it.isEmpty()) "phone" else appKey(it)!! }.let { if (it == "whatsapp" || it == "sms") "phone" else it }
            val v = p.ways[k] ?: return if (p.type == Type.You) null else "I don't have ${p.name}'s ${if (k == "phone") "number" else appName(k)} yet. Tell me and I'll keep it."
            return if (k == "phone") "${if (p.type == Type.You) "Your" else "${p.name}'s"} number is $v." else "${if (p.type == Type.You) "You're" else "${p.name} is"} @$v on ${appName(k)}."
        }
        ADD_APP.matchEntire(t)?.let { m ->
            val p = appPage(c, appName(appKey(m.groupValues[1])!!)); val l = linked(c, p).filter { it.type == Type.Person }
            trail.value = listOf(NOVA, p.id) + l.map { it.id }
            return "${p.name} has a page in my world now ✦" + if (l.isEmpty()) " Tell me who you talk to there, like \"my friend Sam's ${p.name} is …\"." else " Linked to ${l.joinToString { it.name }}."
        }
        // "Tell me about Utrecht" is a question for her AI; "what do you know about Utrecht" is one for the vault.
        WHO.find(t)?.let { m -> return find(c, m.groupValues[1])?.takeIf { it.type == Type.Person || it.type != Type.App && t.contains("know", true) }?.let { p -> trail.value = listOf(YOU, p.id); card(c, p) } }
        LOCK.find(t)?.let { m -> val p = find(c, m.groupValues[2])?.takeIf { it.type != Type.App } ?: return null; val on = m.groupValues[1].isEmpty(); lock(c, p.id, on)
            return if (on) "🔒 ${p.name}'s page is locked. What's on it never goes to my AIs." else "🔓 ${p.name}'s page is open again." }
        return null
    }

    /** Her notes, told to you: "The user's best friend…" becomes "Your best friend…", and nothing is said twice. */
    internal fun said(lines: List<String>, p: Page): List<String> {
        val small = setOf("the", "user", "users", "your", "s", "is", "called", "named", "a", "an", "my", "and", "he", "she", "they", "in")
        fun core(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() && it !in small }.toSet()
        val known = core("${p.name} ${p.rel} " + p.ways.values.joinToString(" "))
        val out = ArrayList<Pair<String, Set<String>>>()
        lines.sortedByDescending { core(it).size }.forEach { l -> val w = core(l); if ((w - known).isNotEmpty() && out.none { it.second.containsAll(w) }) out.add(l to w) }
        return out.map { it.first.trimEnd('.').replace(Regex("(?i)\\b(?:the )?user'?s\\b"), "your").replace(Regex("(?i)\\bthe user\\b"), "you").replaceFirstChar { ch -> ch.uppercase() } }
    }

    private fun card(c: Context, p: Page): String = (when { p.rel.isNotEmpty() -> "${p.name} is your ${p.rel}."; p.type == Type.Person -> "${p.name}."; else -> "${p.name} (${p.type.title.lowercase()})." }) +
        (if (p.ways.isNotEmpty()) " ${reach(p).replaceFirstChar { it.uppercase() }}." else "") +
        (if (p.via.isNotEmpty()) " I last messaged them on ${appName(p.via)}, ${day(p.last)}." else "") +
        said(lines(c, p).map { it.first }, p).takeIf { it.isNotEmpty() }?.let { " " + it.take(6).joinToString(". ") + "." }.orEmpty()
}
