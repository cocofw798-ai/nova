package com.avenor.nova

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import kotlinx.coroutines.delay

/**
 * "Text my girlfriend that I'll be late": done by hand, without an AI. She walks her vault (girlfriend → Aliza →
 * @aliza.x → Instagram), opens that chat, checks it's the right one, types your words and sends them. What she
 * doesn't know she asks once and keeps. She never guesses who you mean.
 */
object Messenger {
    data class Msg(val who: String, val app: String?, val text: String)

    sealed class Out {
        /** Sent, and seen in the chat. */ class Sent(val said: String) : Out()
        /** Something to ask or tell you; nothing was sent. */ class Say(val said: String) : Out()
        /** Couldn't by hand; her AI may go on from this screen. */ class Stuck(val why: String) : Out()
    }

    // ---------- Understanding ----------

    private val VERB = Regex("(?i)^(?:(?:hey|hi|ok|okay) )?(?:nova,? )?(?:(?:can|could|will) you )?(?:please )?(?:quickly )?(let|tell|(?:text|message|msg|dm|whatsapp|sms)|send(?: (?:a|an))?(?: quick)?(?: (?:text message|message|text|dm|msg|whatsapp|sms)) to|send)\\s+(.+)$")
    private val NOBODY = Regex("(?i)^(me|us|him|her|them|it|everyone|everybody|someone|somebody|you|the|a|an|this|that|my|all|people|anyone|no one)$")
    private val THIRD = Regex("(?i)\\b(she|he|her|his|him|hers|they|them|their|theirs|she's|he's|they're|herself|himself)\\b")

    /** Only a clear "text WHO (on APP) that WORDS", in words that can be sent as they are. Anything else is for her AI. */
    fun parse(c: Context, said: String): Msg? {
        val t = Vault.clean(said)
        val m = VERB.find(t) ?: return null
        val verb = m.groupValues[1].lowercase()
        var rest = m.groupValues[2]
        val known = Vault.people(c).flatMap { p -> listOf(p.name, p.name.substringBefore(' ')).distinct() } + Regex("(?i)^((?:my )?(?:${Vault.REL}))\\b").find(rest)?.value.let { listOfNotNull(it) }
        val who = known.filter { n -> rest.startsWith(n, true) && rest.getOrNull(n.length).let { it == null || !(it.isLetterOrDigit() || it == '\'') } }.maxByOrNull { it.length }
            ?: Regex("^(?:my )?(\\p{L}[\\p{L}-]*(?: \\p{Lu}[\\p{L}-]*)?)(?= (?:(?i)(?:on|via|through) (?:${Vault.APP}) )?(?i)(?:that|saying|know)\\b|:| (?i)(?:a|an) (?i)(?:message|text|dm))").find(rest)?.value
            ?: return null
        if (NOBODY.matches(who)) return null
        rest = rest.substring(who.length).trim()
        if (verb == "let") rest = Regex("(?i)^know\\b[, ]*(.*)$").find(rest)?.groupValues?.get(1) ?: return null
        rest = rest.replace(Regex("(?i)^(?:a |an )?(?:quick )?(?:message|text|dm|whatsapp)\\b\\s*(?=on |via |through |that|saying|:)"), "")
        var app: String? = if (Regex("(?i)whatsapp").containsMatchIn(verb)) "whatsapp" else if (Regex("(?i)\\bsms\\b").containsMatchIn(verb)) "sms" else null
        Regex("(?i)^(?:on|via|through|in) (${Vault.APP})\\b[, ]*").find(rest)?.let { app = Vault.appKey(it.groupValues[1]); rest = rest.substring(it.value.length) }
        val linked = Regex("(?i)^(?:that|saying|to say|:|,)\\s*").find(rest)?.also { rest = rest.substring(it.value.length) } != null
        if (app == null) Regex("(?i)[, ]+(?:on|via|through) (${Vault.APP})$").find(rest)?.let { app = Vault.appKey(it.groupValues[1]); rest = rest.substring(0, it.range.first) }
        rest = rest.trim().let { if (it.length > 2 && it.first() == '"' && it.last() == '"') it.drop(1).dropLast(1) else it }.trim()
        if (rest.length < 2 || rest.length > 600 || verb == "send" && !linked) return null
        // "to call me", "about dinner", "if she's home", "that I love her": the words need turning around first.
        if (!linked && Regex("(?i)^(to|about|if|whether|for|what|when|where|why|how|who|my|the|a|an)\\b").containsMatchIn(rest) || linked && Regex("(?i)^(if|whether)\\b").containsMatchIn(rest) || THIRD.containsMatchIn(rest)) return null
        if (Smarts.multiStep(t)) return null
        return Msg(who, app, rest.replaceFirstChar { it.uppercase() })
    }

    // ---------- Asking what's missing ----------

    /** [words]: the message is in your own words (hers are always shown to you first). */
    class Need(val msg: Msg, val said: String, val what: String, val page: String?, val words: Boolean, val time: Long = System.currentTimeMillis())
    @Volatile var need: Need? = null
    private val STOP = Regex("(?i)^(no|nope|never ?mind|cancel|stop|forget it|don'?t|leave it|nah)\\b.{0,20}$")

    /** Your answer to "What's Aliza's Instagram?". Saved, and the message goes on. Null: it wasn't an answer. */
    fun answer(c: Context, said: String): Pair<Need, Msg?>? {
        val n = need ?: return null
        need = null
        if (System.currentTimeMillis() - n.time > 10 * 60_000) return null
        val t = Vault.clean(said).trimEnd('.', '!')
        if (STOP.matches(t)) return n to null
        when (n.what) {
            "name" -> {
                val name = Regex("(?i)^(?:(?:(?:her|his|their) name|it|she|he)(?: is|'s) )?(?:called )?(?-i:(\\p{L}[\\p{L}'-]*(?: \\p{Lu}[\\p{L}'-]*)?))$").find(t)?.groupValues?.get(1)
                if (name != null) { Vault.personNamed(c, name, Vault.relation(n.msg.who.replace(Regex("(?i)^my "), ""))); return n to n.msg }
                // "Her name is Aliza and her Instagram is…", or "Aliza, her Instagram is…"
                val rel = Vault.relation(n.msg.who.replace(Regex("(?i)^my "), ""))
                val full = t.replace(Regex("(?i)^(?:her|his|their|the) name"), "my $rel's name").replace(Regex("^(\\p{Lu}[\\p{L}'-]*)(?:,| and) (?=(?i:her|his|their)\\b)"), "my $rel is called $1 and ")
                if (Vault.teach(c, full) != null) return n to n.msg
            }
            "way" -> {
                val p = n.page?.let { Vault.get(c, it) } ?: return null
                Vault.number(t)?.let { Vault.way(c, p.id, "phone", it); return n to n.msg.copy(app = n.msg.app?.takeIf { a -> a == "whatsapp" || a == "sms" }) }
                val m = Regex("(?i)^(?:(?:her|his|their|on|it's|its) )?(${Vault.APP})(?: is|:)? +(.+)$").find(t)?.let { it.groupValues[1] to it.groupValues[2] }
                    ?: Regex("(?i)^(?:it's |it is |she's |he's )?(.+?) on (${Vault.APP})$").find(t)?.let { it.groupValues[2] to it.groupValues[1] }
                val app = m?.first?.let { Vault.appKey(it) } ?: n.msg.app ?: "instagram"
                val raw = (m?.second ?: t.replace(Regex("(?i)^(?:it's|it is|she's|he's) "), ""))
                if (app == "whatsapp" || app == "sms") return null
                val user = Vault.username(raw)?.takeIf { ' ' !in raw.trim() || Regex("(?i)\\b(dot|punt|underscore)\\b").containsMatchIn(raw) }
                    ?.takeIf { !Regex("(?i)(undo|stop|hello|hi|hey|thanks|what|why|who|yes|yeah|ok|okay|nvm|later|wait|idk|help|home|back|pause|play|next)").matches(it) } ?: return null
                Vault.way(c, p.id, app, user)
                return n to n.msg.copy(app = app)
            }
            "app" -> Vault.appKey(t.replace(Regex("(?i)^(?:on|via|use) "), ""))?.let { return n to n.msg.copy(app = it) }
        }
        return null
    }

    // ---------- Sending ----------

    private val PKG = mapOf("instagram" to "com.instagram.android", "whatsapp" to "com.whatsapp", "telegram" to "org.telegram.messenger")
    /** The phone test plays Instagram with a small app of its own. */
    internal var testPkg: String? = null
    private val SEND = listOf("send", "send message", "send sms", "send mms", "send encrypted message", "send rcs message", "verzenden", "versturen")

    private fun installed(c: Context, pkg: String) = runCatching { c.packageManager.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)

    suspend fun send(svc: AgentService, msg: Msg, said: String, words: Boolean = true): Out {
        var p = Vault.person(svc, msg.who)
        val rel = Vault.relation(msg.who.replace(Regex("(?i)^my "), ""))
        if (p == null) {
            // Someone in your contacts with exactly this name ("Mum", "Sam").
            contact(svc, msg.who.replace(Regex("(?i)^my "), ""))?.let { (name, num) -> p = Vault.way(svc, Vault.personNamed(svc, name, rel).id, "phone", num) }
        }
        val who = p ?: run {
            if (rel != null && Vault.people(svc).count { it.rel == rel } > 1) return Out.Say("You have more than one $rel in the vault: ${Vault.people(svc).filter { it.rel == rel }.joinToString(" or ") { it.name }}. Who do you mean?")
            if (rel != null) { need = Need(msg, said, "name", null, words); return Out.Say("I don't know your $rel yet. What's the name? I'll keep it in the vault.") }
            val made = Vault.personNamed(svc, msg.who.replace(Regex("(?i)^my "), ""))
            need = Need(msg, said, "way", made.id, words)
            return Out.Say("I don't know ${made.name} yet. What's the ${msg.app?.takeIf { it != "whatsapp" && it != "sms" }?.let { Vault.appName(it) + " username" } ?: "Instagram username or phone number"}? I'll keep it in the vault.")
        }
        val app = pick(svc, who, msg.app)
        if (app == null) {
            if (msg.app == null && who.ways.isEmpty()) contact(svc, who.name)?.let { (_, num) -> Vault.way(svc, who.id, "phone", num); return send(svc, msg, said, words) }
            val several = msg.app == null && who.ways.size > 1
            need = Need(msg, said, if (several) "app" else "way", who.id, words)
            return Out.Say(if (several) "Where shall I text ${who.name}: ${options(svc, who).joinToString(" or ") { Vault.appName(it) }}? I'll remember it."
                else if (msg.app == "whatsapp" || msg.app == "sms") "I don't have ${who.name}'s number yet. What is it? I'll keep it in the vault."
                else "How do I reach ${who.name}? Tell me the ${msg.app?.let { Vault.appName(it) + " username" } ?: "Instagram username or phone number"} and I'll keep it in the vault.")
        }
        val value = who.ways[if (app == "whatsapp" || app == "sms") "phone" else app]!!
        val page = Vault.appPage(svc, Vault.appName(app))
        Vault.trail.value = listOf(Vault.YOU, who.id, page.id)
        chatTitle = null
        val shown = if (app == "whatsapp" || app == "sms") value else "@$value"
        ActivityLog.log("ai", "Vault: " + listOfNotNull("you", who.rel.takeIf { it.isNotEmpty() }, who.name, shown, Vault.appName(app)).joinToString(" → "))
        // The first message to a new username or number gets one yes: a typo must never reach a stranger.
        val key = (if (app == "whatsapp" || app == "sms") "phone" else app) + ":" + value
        val firstTime = key !in who.trusted
        if (draftOnly && firstTime) return Out.Say("I've never written to ${who.name} there before")
        if (firstTime || !words) {
            val ok = Agent.confirm(svc, (if (firstTime) "First message to ${who.name} ($shown on ${Vault.appName(app)})" else "Send to ${who.name} on ${Vault.appName(app)}") + ": “${msg.text}”. Send it?", if (firstTime) "first_message" else "own_words")
            if (!ok.startsWith("The user said YES") && !ok.startsWith("Approved")) return Out.Say(if (ok.contains("said NO")) "Okay, I didn't send it." + (if (firstTime) " If $shown is wrong, just tell me the right one." else "") else "I didn't send it: you didn't answer. Ask me again when you're ready.")
            if (firstTime) Vault.trust(svc, who.id, key)
        }
        val out = when (app) {
            "instagram" -> instagram(svc, who, value, msg.text)
            "whatsapp" -> prefilled(svc, who, app, Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${international(svc, value).filter { it.isDigit() }}?text=" + Uri.encode(msg.text))).setPackage(PKG["whatsapp"]), msg.text)
            "sms" -> prefilled(svc, who, app, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(value))).putExtra("sms_body", msg.text), msg.text)
            "telegram" -> prefilled(svc, who, app, Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?domain=$value&text=" + Uri.encode(msg.text))).setPackage(PKG["telegram"]), msg.text)
            else -> Out.Stuck("Message ${who.name} on ${Vault.appName(app)}, username $value")
        }
        if (out is Out.Sent) Vault.messaged(svc, who.id, app, chatTitle)
        return out
    }

    private fun options(c: Context, p: Vault.Page): List<String> = p.ways.keys.flatMap { k -> if (k == "phone") (if (installed(c, PKG["whatsapp"]!!)) listOf("whatsapp", "sms") else listOf("sms")) else listOf(k) }
    /** Where: the app you named, else where she reached them last, else the only place there is. */
    private fun pick(c: Context, p: Vault.Page, asked: String?): String? {
        val o = options(c, p)
        if (asked != null) return asked.takeIf { it in o || (it == "whatsapp" || it == "sms") && p.ways["phone"] != null }
        if (p.via in o) return p.via
        return if (p.ways.size == 1) o.first() else null
    }

    private suspend fun open(svc: AgentService, i: Intent): Boolean {
        val r = svc.arrive { runCatching { svc.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)); "ok" }.getOrElse { "no: ${it.message}" } }
        return r == "ok"
    }

    /** On every profile, so it says nothing about whose chat it is. */
    private val COMMON = Regex("(?i)(message|follow(ing|ers| back)?|posts?|reels|tagged|back|options|more|contact|email|call|audio call|video call|profile|similar accounts|search|home|new|see (all|translation)|instagram|subscribe|highlights|photos?|active.*|\\d.*)")

    /**
     * Is the chat with [top] at its top really this person's? It has to show the username, the name you know them by,
     * or the name on the profile she came from. Text standing in the same spot on both screens (the app's own title
     * bar) proves nothing: on the test phone that once let a message go to the wrong chat.
     */
    internal fun rightChat(profile: String, top: String, user: String, name: String): Boolean {
        if (userIn(top, user) ||
            // Her name, but not the start of somebody else's username ("aliza.xy").
            Vault.says(top.replace(Regex("[\\p{L}\\p{N}]*[._\\d][\\p{L}\\p{N}._]*"), " "), name.substringBefore(' '))) return true
        fun texts(s: String) = s.lines().flatMap { l -> val at = l.substringAfterLast(" @", ""); Regex("\"([^\"]{2,60})\"").findAll(l).map { it.groupValues[1].trim() to at }.toList() }
        val shown = texts(profile).filter { (t, _) -> t.count(Char::isLetter) >= 2 && !COMMON.matches(t) }
        val same = shown.toSet()
        val names = shown.map { it.first }.toSet()
        return texts(top).any { it !in same && it.first in names }
    }

    /** What their chat is called in the app ("Ali ❀"), so she can find it in the list next time. */
    private var chatTitle: String? = null

    /** Somebody she texted before: app → Messages → their chat, the way you'd do it. True only with their username on top. */
    private suspend fun throughMessages(svc: AgentService, who: Vault.Page, user: String): Boolean {
        val app = Vault.appPage(svc, "Instagram")
        val node = Vault.all(svc).firstOrNull { it.chat && who.id in it.links && Vault.root(svc, it).id == app.id } ?: return false
        val up = Vault.get(svc, node.parent) ?: return false
        if (node.way && !up.way && Ways.isInbox(up) && up.type == Vault.Type.Spot) Ways.findInbox(svc, app)
        val path = Vault.get(svc, node.id)?.let { Ways.path(svc, it) } ?: return false
        if (Ways.go(svc, path) != path.size) return false
        // Names can be copied, usernames can't: without the username in sight she takes the sure way, over the profile.
        val ok = svc.waitFor(3000) { svc.composer() != null && userIn(svc.topText(), user) } != null
        if (!ok && svc.composer() != null) { ActivityLog.log("warn", "That chat has the same name, but it isn't @$user. Going over the profile."); Vault.wrongChat(svc, node.id) }
        if (ok) { chatTitle = node.tap; Vault.trail.value = listOf(Vault.YOU, who.id) + path.map { it.id }; ActivityLog.log("ai", "Walked ${path.joinToString(" → ") { it.name }}") }
        return ok
    }
    private fun userIn(top: String, user: String) = Regex("(?i)(?<![A-Za-z0-9._])" + Regex.escape(user) + "(?![A-Za-z0-9_]|\\.[A-Za-z0-9_])").containsMatchIn(top)

    /** Profile → is this really that username? → Message → is this really that chat? → type → send → is it there? */
    private suspend fun instagram(svc: AgentService, who: Vault.Page, user: String, text: String): Out {
        val pkg = testPkg ?: PKG["instagram"]!!
        if (testPkg == null && !installed(svc, pkg)) return Out.Say("Instagram isn't on this phone, so I can't text ${who.name} there.")
        if (throughMessages(svc, who, user)) return write(svc, who, text)
        Agent.setStatus(svc, "opening ${who.name}'s Instagram")
        if (!open(svc, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.instagram.com/$user/")).setPackage(pkg)) &&
            !open(svc, Intent(Intent.ACTION_VIEW, Uri.parse("instagram://user?username=$user")).setPackage(pkg))) return Out.Stuck("Instagram didn't open the profile of @$user")
        val name = Regex("(?i)(?<![A-Za-z0-9._])" + Regex.escape(user) + "(?![A-Za-z0-9_]|\\.[A-Za-z0-9_])")
        fun here() = svc.currentPackage() == pkg
        val gone = Regex("(?i)(page isn.t available|user not found|link you followed may be broken)")
        val profile = svc.waitFor(9000) { here() && (gone.containsMatchIn(it) || name.containsMatchIn(it) && Regex("\"Message\"|\\(Message\\)").containsMatchIn(it) || Smarts.signInWall(it)) }
            ?: return Out.Stuck("The Instagram profile of @$user (${who.name}) should be open; its Message button didn't show up. Their profile: https://www.instagram.com/$user/")
        if (Smarts.signInWall(profile)) return Out.Say("Instagram wants you to sign in first. You do that part, then ask me again.")
        if (gone.containsMatchIn(profile)) { Vault.removeWay(svc, who.id, "instagram"); need = Need(Msg(who.name, "instagram", text), "", "way", who.id, true); return Out.Say("Instagram doesn't know @$user. What's ${who.name}'s right username?") }
        Agent.setStatus(svc, "opening the chat")
        if (!svc.tapExactly("message")) return Out.Stuck("@$user's profile is open, but tapping Message didn't work")
        svc.waitFor(9000) { here() && svc.composer() != null && !Regex("\"Message\" \\{|\\(Message\\) \\{").containsMatchIn(it) } ?: return Out.Stuck("I tapped Message on @$user's profile, but no chat opened")
        if (!rightChat(profile, svc.topText(), user, who.name))
            return Out.Say("A chat opened, but I can't see that it's really ${who.name}'s, so I didn't type anything.")
        chatTitle = title(profile, svc.topText(), user)
        return write(svc, who, text)
    }

    /** The name on top of the chat that's also on their profile (not the username, not the app's own title). */
    internal fun title(profile: String, top: String, user: String): String? {
        fun texts(s: String) = s.lines().flatMap { l -> val at = l.substringAfterLast(" @", ""); Regex("\"([^\"]{2,40})\"").findAll(l).map { it.groupValues[1].trim() to at }.toList() }
        val shown = texts(profile).toSet(); val names = shown.map { it.first }.toSet()
        return texts(top).firstOrNull { it !in shown && it.first in names && !it.first.equals(user, true) && !COMMON.matches(it.first) }?.first
    }

    private suspend fun write(svc: AgentService, who: Vault.Page, text: String): Out {
        Agent.setStatus(svc, "typing")
        val typed = svc.type(null, text, false)
        if (!typed.startsWith("Typed")) return Out.Stuck("${who.name}'s chat is open, but the text box didn't take the message: $typed")
        return press(svc, who, "instagram", text)
    }

    /** The link opens the right chat with your words already in the box: she only sends when they are really there. */
    private suspend fun prefilled(svc: AgentService, who: Vault.Page, app: String, i: Intent, text: String): Out {
        i.`package`?.let { if (!installed(svc, it)) return Out.Say("${Vault.appName(app)} isn't on this phone, so I can't text ${who.name} there.") }
        Agent.setStatus(svc, "opening ${who.name}'s chat")
        if (!open(svc, i)) return Out.Stuck("${Vault.appName(app)} didn't open")
        svc.waitFor(9000) { core(svc.composer().orEmpty()).contains(core(text)) || Regex("(?i)isn.t on whatsapp|not on whatsapp|invalid").containsMatchIn(it) }
        if (Regex("(?i)isn.t on whatsapp|not on whatsapp").containsMatchIn(svc.readScreen())) return Out.Say("That number isn't on WhatsApp. Shall I text ${who.name} as a normal SMS? Say \"text ${who.name} on sms that…\"")
        if (!core(svc.composer().orEmpty()).contains(core(text))) return Out.Stuck("${Vault.appName(app)} is open for ${who.name}, but the message isn't in the text box")
        return press(svc, who, app, text)
    }

    private fun core(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()

    /** In her evening test: write it, look at it, wipe it. Send stays untouched. */
    @Volatile internal var draftOnly = false
    @Volatile internal var writtenAt = 0L; private set
    internal const val WRITTEN = "Written, not sent."
    private suspend fun press(svc: AgentService, who: Vault.Page, app: String, text: String): Out {
        if (draftOnly) { val there = svc.waitFor(3000) { core(svc.composer().orEmpty()).contains(core(text)) } != null; writtenAt = System.currentTimeMillis()
            svc.type(null, "", false); val gone = svc.waitFor(2500) { !core(svc.composer().orEmpty()).contains(core(text)) } != null
            return Out.Say(if (!there) "the words weren't in the box" else if (gone) WRITTEN else "it's written, but I couldn't wipe it: take a look at ${who.name}'s chat") }
        Agent.setStatus(svc, "sending")
        svc.settledScreen()
        var pressed = false
        for (t in 0 until 4) { if (svc.tapExactly(*SEND.toTypedArray())) { pressed = true; break }; delay(400) }
        if (!pressed) return Out.Say("Your message to ${who.name} is typed and ready, but I can't find the send button. One tap and it's gone.")
        // Sent means: out of the box, and in the chat.
        val done = svc.waitFor(6000) { s -> !core(svc.composer().orEmpty()).contains(core(text)) && core(s).contains(core(text).take(40)) }
        return if (done != null && Regex("(?i)not sent|couldn.t send|failed to send|not delivered|tap to retry").containsMatchIn(done)) Out.Say("${Vault.appName(app)} says the message to ${who.name} wasn't sent. Take a look?")
        else if (done != null) Out.Sent("Sent to ${who.name} on ${Vault.appName(app)}: “$text”")
        else Out.Say("I tapped send for ${who.name}, but I can't see the message in the chat. Take a quick look.")
    }

    // ---------- Contacts ----------

    /** Exactly one contact with this name and one number, or null. */
    private fun contact(c: Context, name: String): Pair<String, String>? = runCatching {
        if (c.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return null
        val n = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME; val num = ContactsContract.CommonDataKinds.Phone.NUMBER
        val hits = LinkedHashMap<String, String>()
        c.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(n, num), "$n = ? COLLATE NOCASE", arrayOf(name), null)?.use { q ->
            while (q.moveToNext()) Vault.number(q.getString(1).orEmpty())?.let { hits.putIfAbsent(it.takeLast(8), it) }
        }
        hits.values.singleOrNull()?.let { name.replaceFirstChar { ch -> ch.uppercase() } to it }
    }.getOrNull()

    /** 0612345678 → +31612345678, with the country of your SIM card. */
    private fun international(c: Context, n: String): String {
        if (n.startsWith("+")) return n
        if (n.startsWith("00")) return "+" + n.drop(2)
        val tm = c.getSystemService(android.telephony.TelephonyManager::class.java)
        val iso = tm?.simCountryIso?.ifBlank { tm.networkCountryIso }?.ifBlank { null } ?: Locale()
        return android.telephony.PhoneNumberUtils.formatNumberToE164(n, iso.uppercase()) ?: n
    }
    private fun Locale() = java.util.Locale.getDefault().country
}
