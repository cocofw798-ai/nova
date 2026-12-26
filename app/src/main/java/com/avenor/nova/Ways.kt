package com.avenor.nova

import android.content.Context
import kotlinx.coroutines.delay

/**
 * The inside of apps, as pages in her vault: Instagram → Messages → Aliza. The first time she does something in an app
 * the button she used becomes a node; the next time she walks the nodes herself, without an AI. She only walks buttons
 * she has seen lead to another screen, and never ones that do something (send, delete, follow, like…).
 */
object Ways {
    /** Buttons that DO something: shown on the map, never pressed by just walking. */
    private val ACTS = Regex("(?i)\\b(like|save|mute|archive|pin|add|create|new|start|record|play|pause|next|skip|turn|enable|disable|join|leave|restore|empty|react|hide|move|rename|install|update|connect|pair|forget|ring|dial)\\b")
    /** Not places: ways out of a pop-up. */
    private val OUT = Regex("(?i)^(ok(ay)?|yes|no|cancel|close|done|back|navigate up|got it|not now|later|dismiss|more|more options|continue|retry|try again|clear.*|view|button|image|imageview|imagebutton|box|text|list|field|toggle|switch|tab|\\w*(layout|view|viewgroup|item))$")
    private val INBOX = Regex("(?i)^(messages?|chats?|inbox|direct( messages?)?|dms?|messenger|conversations?|berichten)$")
    /** Apps that open on their list of chats. */
    private val CHAT_APPS = Regex("(?i)^(whatsapp|messages|telegram|messenger|signal|google messages|samsung messages)$")

    fun acts(label: String) = Smarts.RISKY_TAP.containsMatchIn(label) || ACTS.containsMatchIn(label)
    /** A button's name, not somebody's post, a price or a whole sentence. */
    fun keep(label: String): Boolean = label.length in 2..24 && label.count { it.isLetter() } >= 2 && label.count { it.isDigit() } <= 2 && label.trim().split(' ').size <= 3 &&
        '@' !in label && '#' !in label && '\n' !in label && !OUT.matches(label.trim()) && !Vault.secret(label)
    internal fun inboxName(s: String) = INBOX.matches(s.trim())
    fun chatApp(name: String) = CHAT_APPS.matches(name)
    fun isInbox(p: Vault.Page) = (p.type == Vault.Type.Spot && !p.chat && INBOX.matches(p.name)) || (p.type == Vault.Type.App && CHAT_APPS.matches(p.name))

    // ---------- Noticing where she goes ----------

    private fun labels(screen: String) = Regex("\"([^\"]{1,1000})\"|\\(([^()]{1,90})\\)").findAll(screen.lines().filter { !it.startsWith("Current app: ") }.joinToString("\n")).map { (it.groupValues[1] + it.groupValues[2]).trim().lowercase() }.toSet()
    private fun app(screen: String) = Regex("^Current app: (.*)").find(screen)?.groupValues?.get(1).orEmpty()
    /** Another screen of the same app? (A like or a small pop-up leaves most of it as it was.) */
    fun moved(before: String, after: String): Boolean {
        if (app(before) != app(after) || after.startsWith("(")) return false
        val a = labels(before); val b = labels(after)
        if (b.isEmpty()) return false
        return a.intersect(b).size < 0.55f * a.union(b).size
    }
    /**
     * Nothing happened yet? A button that was just tapped lights up as "focused": that isn't a new page. (Measured on the
     * test phone: she took it for one, stopped waiting for a slow page, and said she had arrived.) In a text box it does count.
     */
    fun same(a: String, b: String): Boolean = a == b || calm(a) == calm(b)
    /** Nothing moved, except maybe a clock on the page ("Up time 05:32" on About phone: she took every tick for a new screen and kept scrolling at the end). */
    fun still(a: String, b: String): Boolean = same(a, b) || calm(clockless(a)) == calm(clockless(b))
    fun clockless(s: String) = s.replace(CLOCK, "0:00")
    private val CLOCK = Regex("\\b\\d{1,3}(?::\\d{2}){1,2}\\b")
    private val FOCUS = Regex("(?:(?<=\\{)focused,|,focused| \\{focused\\})(?=[^{}]* @\\d+,\\d+$|[^{}]*\\} @\\d+,\\d+$)")
    private fun calm(s: String) = s.lines().map { l -> if ("focused" in l && !Regex("[{,]input[,}]").containsMatchIn(l)) l.replace(FOCUS, "") else l }
    private fun shows(screen: String, label: String) = label.trim().lowercase() in labels(screen)
    /** The top strip of a screen as she reads it: the title, or whose chat it is. */
    internal fun top(screen: String): String {
        val h = Regex("Screen size: \\d+x(\\d+)").find(screen)?.groupValues?.get(1)?.toIntOrNull() ?: 2340
        return screen.lines().filter { l -> (Regex("@\\d+,(\\d+)\\s*$").find(l)?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE) < h * 0.15f }.joinToString("\n")
    }

    /** One job's walk through apps, noted while she works and kept when the job worked. */
    class Walk {
        class Step(val label: String, val way: Boolean, val after: String)
        private var at: List<Step> = emptyList()
        internal val seen = ArrayList<List<Step>>()

        fun open(app: String, screen: String) { at = if (app.isBlank()) emptyList() else listOf(Step(app, true, screen)); if (at.isNotEmpty()) seen.add(at) }
        fun lost() { at = emptyList() }
        fun back() { at = if (at.size > 1) at.dropLast(1) else emptyList() }
        fun walked(path: List<Vault.Page>, screen: String) { at = path.map { Step(it.tap.ifEmpty { it.name }, true, "") }.dropLast(1) + Step(path.last().let { it.tap.ifEmpty { it.name } }, true, screen) }
        /** [moved]: it led to another screen. Null: she couldn't tell. */
        fun tap(label: String, moved: Boolean?, screen: String) {
            if (at.isEmpty()) return
            val inbox = at.size > 1 && INBOX.matches(at.last().label) || at.size == 1 && CHAT_APPS.matches(at[0].label)
            if (inbox && moved == true && shows(top(screen), label)) { val s = at + Step(label, true, screen); seen.add(s); at = s; return }
            if (!keep(label) || inbox && !INBOX.matches(label) && moved == true && at.size > 1 && !shows(at[0].after, label)) { if (moved != false) lost(); return }
            // A tab at the bottom belongs to the app, not to the tab she happened to come from.
            val from = at.indexOfFirst { shows(it.after, label) }.let { if (it >= 0) at.take(it + 1) else at }
            val s = from + Step(label, moved == true && !acts(label), screen)
            seen.add(s)
            if (s.last().way) at = s else if (moved != false) lost()
        }
        /** Into the vault. How many new nodes that made. */
        fun keepIn(c: Context): Int {
            val before = Vault.all(c).size
            for (path in seen) {
                var p = Vault.appPage(c, path[0].label)
                for (s in path.drop(1)) p = (if (isInbox(p)) chat(c, p, s) else null) ?: Vault.spot(c, p.id, s.label, way = s.way)
            }
            seen.clear()
            return Vault.all(c).size - before
        }
        /** A chat under Messages: linked to the person's own page when she knows them. */
        private fun chat(c: Context, inbox: Vault.Page, s: Step): Vault.Page? {
            if (!s.way || s.after.isEmpty() && Vault.children(c, inbox.id).none { it.tap.equals(s.label, true) || it.name.equals(s.label, true) }) return null
            val head = top(s.after)
            if (s.after.isNotEmpty() && !shows(head, s.label)) return null
            val key = Vault.APPS.entries.firstOrNull { it.value.equals(Vault.root(c, inbox).name, true) }?.key
            val who = Vault.people(c).firstOrNull { p -> key != null && p.ways[key]?.let { u -> shows(head, u) || shows(head, "@$u") } == true } ?: Vault.person(c, s.label)
            return Vault.chat(c, inbox.id, who, who?.name ?: s.label, s.label, way = true)
        }
    }

    /** From steps in words ("open Instagram", "tap \"Messages\""): skills she had before, or that you showed her. */
    fun fromSteps(c: Context, steps: List<String>, shown: Boolean = false) {
        val w = Walk()
        steps.forEachIndexed { i, s ->
            when {
                s.startsWith("open settings page") -> w.lost()
                s.startsWith("open ") -> w.open(s.removePrefix("open ").trim(), "")
                s.startsWith("tap \"") -> { val l = s.substringAfter('"').substringBeforeLast('"')
                    // Without the screens she can't be sure it led somewhere, unless you showed it and went on from there.
                    if (shown && i < steps.lastIndex && steps[i + 1].startsWith("tap \"") && !acts(l)) w.tap(l, true, "") else { w.tap(l, false, "") ; if (i < steps.lastIndex) w.lost() } }
                s == "press back" -> w.back()
                s.startsWith("scroll") || s.startsWith("switch") -> {}
                else -> w.lost()
            }
        }
        w.keepIn(c)
    }

    // ---------- Walking ----------

    /** From the app to [p], when every step of it is one she can walk. */
    fun path(c: Context, p: Vault.Page): List<Vault.Page>? {
        val out = ArrayList<Vault.Page>(); var x: Vault.Page? = p
        while (x != null && out.size < 8) { out.add(0, x); if (x.type == Vault.Type.App) return out.takeIf { l -> l.drop(1).all { it.way } }; x = Vault.get(c, x.parent) }
        return null
    }

    /** Opens the app and taps her way there. Returns how many steps worked (all of [path] when it's complete). */
    suspend fun go(svc: AgentService, path: List<Vault.Page>): Int {
        if (!svc.openApp(path[0].name, front = true).startsWith("Opened")) return 0
        svc.settledScreen(svc.lastOpenedPkg); svc.lastOpenedPkg = null
        val pkg = svc.currentPackage()
        for ((i, p) in path.withIndex().drop(1)) {
            val label = Regex(Regex.escape(p.tap.ifEmpty { p.name }), RegexOption.IGNORE_CASE)
            Agent.setStatus(svc, "going to ${p.name}")
            var before = svc.read()
            var ok = svc.tapPlace(label) != null
            // Further down the page ("Display" in Settings).
            var down = 0
            while (ok == false && down < 4 && svc.composer() == null) { if (!svc.scroll(null, "down", again = false).startsWith("Swiped down.")) break; down++; before = svc.read(); ok = svc.tapPlace(label) != null }
            // The app came back somewhere deeper than its first page: step back and look again.
            var backs = 0
            while (!ok && i == 1 && backs < 2) { svc.press("back"); svc.settledScreen(); backs++; if (svc.currentPackage() != pkg) break; before = svc.read(); ok = svc.tapPlace(label) != null }
            if (!ok) { Vault.unsure(svc, p.id); return i }
            val now = svc.settledScreen(null, 4000, before) // this button surely leads somewhere: a slow page gets the time it needs
            // Still the same page: she isn't there, so she doesn't say so. (A tab that was already open is fine.)
            if (same(now, before) && before.lines().none { l -> "selected" in l.substringAfterLast('{') && Regex("[\"(]([^\"()]+)[\")]").findAll(l).any { label.find(it.groupValues[1].trim())?.range?.first == 0 } }) return i
        }
        return path.size
    }

    /** The first time in an app's messages: finds the button (it's called something else in every app) and keeps it. */
    suspend fun findInbox(svc: AgentService, app: Vault.Page): Boolean {
        val prefs = svc.getSharedPreferences("nova", Context.MODE_PRIVATE); val key = "inbox_tries_${app.id}"
        if (prefs.getInt(key, 0) >= 2 || !svc.openApp(app.name, front = true).startsWith("Opened")) return false
        prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).apply()
        svc.settledScreen(svc.lastOpenedPkg); svc.lastOpenedPkg = null
        val pkg = svc.currentPackage()
        for (t in 0..2) {
            val before = svc.read()
            val label = svc.tapPlace(Regex("(?i)messages?|chats?|inbox|direct|direct messages?|messenger|dms?|berichten"))
            if (label != null) {
                if (!moved(before, svc.settledScreen(null, before = before))) return false
                Vault.spot(svc, app.id, label, way = true); prefs.edit().remove(key).apply()
                ActivityLog.log("ai", "Vault: found ${app.name} → $label, that's a new place on my map")
                return true
            }
            svc.press("back"); svc.settledScreen()
            if (svc.currentPackage() != pkg) return false
        }
        return false
    }

    private val FILL = setOf("open", "go", "to", "and", "then", "the", "my", "on", "in", "of", "page", "tab", "screen", "chat", "chats", "with", "me", "show", "section", "app", "please", "nova", "hey", "take", "into", "from")
    private fun words(s: String) = Vault.clean(s).lowercase().replace(Regex("'s\\b"), "").split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    /** "Open my messages on Instagram", "open Instagram and go to Aliza's chat": a place she can walk to, or null. */
    fun asked(c: Context, said: String): List<Vault.Page>? {
        val w = words(said).dropWhile { it == "hey" || it == "nova" || it == "please" || it == "can" || it == "you" }
        if (w.isEmpty() || w.size > 12 || w[0] !in setOf("open", "go", "show", "take") || said.trim().endsWith("?")) return null
        val all = Vault.all(c)
        for (a in all.filter { it.type == Vault.Type.App }.sortedByDescending { it.name.length }) {
            val n = words(a.name); val i = w.windowed(n.size).indexOf(n); if (i < 0) continue
            val left = w.take(i) + w.drop(i + n.size)
            fun same(p: Vault.Page): Boolean { val x = words(p.name); if (p.chat && x.isNotEmpty() && left - FILL - setOf("messages", "message", "dms", "dm") == x) return true; return x.isNotEmpty() && (left - FILL == x - FILL && (x - FILL).isNotEmpty() || left.dropWhile { it in FILL && it !in x } == x) }
            val hits = all.filter { it.type == Vault.Type.Spot && Vault.root(c, it).id == a.id && same(it) }.mapNotNull { path(c, it) }.filter { it.size > 1 }
            return hits.singleOrNull() ?: hits.minByOrNull { it.size }?.takeIf { m -> hits.count { it.size == m.size } == 1 }
        }
        return null
    }

    /** For her AI's go_to: [place] in [app], by name. */
    fun find(c: Context, app: String, place: String): List<Vault.Page>? {
        val a = Vault.all(c).firstOrNull { it.type == Vault.Type.App && it.name.equals(app.trim(), true) } ?: return null
        val last = place.split(">", "→").last().trim()
        return Vault.all(c).filter { it.type == Vault.Type.Spot && it.name.equals(last, true) && Vault.root(c, it).id == a.id }.mapNotNull { path(c, it) }.minByOrNull { it.size }
    }

    private fun apps(c: Context, task: String) = Vault.all(c).filter { it.type == Vault.Type.App && Vault.says(Vault.clean(task), it.name) }
    /** Does she know her way in an app this is about? (Then her AI gets the go_to tool.) */
    fun known(c: Context, task: String) = apps(c, task).any { a -> Vault.children(c, a.id).any { it.way } }
    fun forPrompt(c: Context, task: String): String {
        fun tree(p: Vault.Page, depth: Int): String = Vault.children(c, p.id).filter { it.way && !Vault.hides(c, it.name) }.take(12).joinToString(", ") { k -> k.name + if (depth > 0) tree(k, depth - 1).let { if (it.isEmpty()) "" else " > ($it)" } else "" }
        val l = apps(c, task).mapNotNull { a -> tree(a, 2).takeIf { it.isNotEmpty() }?.let { "- ${a.name}: $it" } }
        return if (l.isEmpty()) "" else "Places you've been before (go_to takes you there in one step):\n" + l.joinToString("\n") + "\n\n"
    }
}
