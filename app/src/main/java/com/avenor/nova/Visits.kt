package com.avenor.nova

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityWindowInfo
import com.avenor.nova.ui.RoomArt
import com.avenor.nova.ui.Signs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Calendar

/**
 * She isn't a chat bot: when she wants something she doesn't send a text, she comes over. She peeks in from the side of
 * the screen, over any app, and holds up a picture. A tap brings her in, a swipe sends her away. When she comes and what
 * for is up to her ([think]); help in the moment comes from [Moments]. Never during a call, a full-screen video or while
 * you type, never over a bank app, never while you focus. And never twice within ten seconds.
 */
object Visits {
    enum class Kind { Wish, Show, Explore, Help, News, Hobby, Play, /** Something you asked her to look out for. */ Watch, /** You called her with two taps on the back. */ Called }
    enum class End { Yes, No, Swiped, Ignored, Interrupted }
    /** [line]: the one short thing she says once she's in. [yes]/[no]: what you can tap. [after]: what she says to your answer. [chat]: what goes in the chat when she can't come over. */
    class Visit(val key: String, val kind: Kind, val art: RoomArt.Px, val line: String, val yes: String, val no: String = "Not now", val chat: String = "",
                val until: Long = Long.MAX_VALUE, val game: Play.Game? = null, val find: Hobby.Find? = null, val onNo: (Context) -> String = { "" }, val onYes: (Context) -> String) {
        internal var tries = 0
        internal var notBefore = 0L
    }

    const val GAP = 10_000L
    /** So many times a day she may ask her AI what she feels like. Coming over costs nothing; thinking does. */
    const val THOUGHTS = 24

    fun on(c: Context) = c.getSharedPreferences("nova", Context.MODE_PRIVATE).getBoolean("visits", true)
    private fun prefs(c: Context) = c.getSharedPreferences("nova_visits", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val queue = ArrayList<Visit>()
    private var pump: Job? = null
    /** When she last left (phone clock since it started). */
    @Volatile internal var leftAt = -GAP
    /** Tests: what's waiting, and her answer instead of a real AI. */
    internal fun waiting(): List<String> = synchronized(queue) { queue.map { it.key } }
    internal fun waitingFor(key: String): Visit? = synchronized(queue) { queue.firstOrNull { it.key == key } }
    @Volatile internal var testAnswer: ((String) -> String?)? = null
    internal fun reset(c: Context) { synchronized(queue) { queue.clear() }; pump?.cancel(); pump = null; leftAt = -GAP; prefs(c).edit().clear().commit(); thinking = false }

    /** She wants to come over. Can't she (no access to the phone, or switched off), then it's a line in the chat, as before. */
    fun come(c: Context, v: Visit) {
        if (AgentService.instance == null || !on(c)) { if (v.chat.isNotEmpty()) { Agent.init(c); Agent.say(v.chat) }; return }
        synchronized(queue) { queue.removeAll { it.key == v.key }; if (v.kind == Kind.Help || v.kind == Kind.Watch) queue.add(0, v) else queue.add(v); while (queue.size > 8) queue.removeAt(queue.lastIndex) }
        wake()
    }
    /** Something about her, on one of her own pages: she shows it instead of telling it. */
    fun news(c: Context, key: String, art: RoomArt.Px, line: String, tab: Tab, chat: String) =
        come(c, Visit(key, Kind.News, art, line.replace("**", "").replace(Regex("\\s+"), " ").trim().let { if (it.length > 150) it.take(147).substringBeforeLast(' ') + "…" else it }, "Show me", "Later", chat) { open(it, tab); "" })

    internal fun open(c: Context, tab: Tab) {
        MainActivity.openTab.value = tab
        if (!MainActivity.inFront) runCatching { c.startActivity(Intent(c, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, tab.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Somebody else needs the screen (a job, a bank app): she's gone at once, and comes back later. */
    fun leave() = Agent.onMain { VisitOverlay.end(End.Interrupted) }

    /** The phone was unlocked, or another app came up. */
    fun awake(c: Context) { runCatching { Season.check(c) }; runCatching { Evening.check(c) }; runCatching { Hobby.show(c) }; if (synchronized(queue) { queue.isNotEmpty() }) wake(); if (due(c)) Agent.background { runCatching { think(c) }.onFailure { thinking = false; ActivityLog.log("warn", "What she wants: ${it.javaClass.simpleName}") } } }

    private fun wake() = Agent.onMain {
        if (pump?.isActive != true) pump = scope.launch {
            while (true) {
                val svc = AgentService.instance ?: break
                val now = System.currentTimeMillis()
                synchronized(queue) { queue.removeAll { it.until < now } }
                if (synchronized(queue) { queue.isEmpty() }) break
                val gap = GAP - (SystemClock.elapsedRealtime() - leftAt)
                if (gap > 0) { delay(gap); continue }
                val why = blocked(svc)
                if (why == "locked") break // the unlock wakes her again
                val v = if (why == null) synchronized(queue) { queue.firstOrNull { it.notBefore <= now }?.also { queue.remove(it) } } else null
                if (v == null) { delay(if (why == null) 30_000 else 4000); continue }
                ActivityLog.log("ai", "Came over: ${v.key}")
                var gone = "a job"
                val end = VisitOverlay.show(svc, v) { blocked(svc, there = true).also { if (it != null) gone = it } == null }
                ActivityLog.log("ai", "Her visit (${v.key}): $end" + if (end == End.Interrupted) ", $gone" else "")
                leftAt = SystemClock.elapsedRealtime()
                ended(svc, v, end)
            }
        }
    }

    private fun ended(c: Context, v: Visit, end: End) {
        val now = System.currentTimeMillis()
        if (v.kind != Kind.Help && v.kind != Kind.Watch) remember(c, v, end, now)
        when (end) {
            End.Yes, End.No -> {}
            // Not a no, just not now. What she wanted to show is still on its own page.
            End.Swiped -> if (v.kind == Kind.Help) v.onNo(c)
            End.Interrupted -> { v.notBefore = now + 15_000; if (++v.tries < 6) synchronized(queue) { if (queue.none { it.key == v.key }) queue.add(v) } }
            End.Ignored -> if (v.kind != Kind.Help && ++v.tries < 3) { v.notBefore = now + v.tries * 10 * 60_000L; synchronized(queue) { if (queue.none { it.key == v.key }) queue.add(v) } }
        }
    }

    // ---------- When you call her ----------

    private var calling: Job? = null
    private val HELLO = listOf("You called?", "Did you call me?", "Knock knock! You called?", "That tickles! You called?", "Here I am! You called?")
    /** Two taps on the back of the phone. No ten seconds this time, and a full-screen video or the keyboard doesn't stop her: you asked. */
    fun called(svc: AgentService, felt: FloatArray? = null) = Agent.onMain {
        val why = when {
            testBlocked?.invoke()?.let { it == "locked" } ?: svc.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked -> "locked"
            MiniPanel.isOpen || calling?.isActive == true || Agent.running.value || Agent.pending.value != null || Teach.active.value || Agent.testing || OwnTest.running.value -> "busy"
            MainActivity.inFront -> "already with you"
            HomeActivity.inFront -> "already with you".also { HomeActivity.typeRequests.intValue++ }
            svc.getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL -> "call"
            else -> null
        }
        ActivityLog.log("info", "Two taps on the back" + if (why != null) ", $why" else "")
        if (why == null) calling = scope.launch {
            val pkg = kotlinx.coroutines.withContext(Dispatchers.Default) { svc.currentPackage() }
            if (pkg != null && private(svc, pkg)) return@launch
            // She was here already for something else: that can wait.
            if (VisitOverlay.isOpen) { VisitOverlay.end(End.Interrupted); while (VisitOverlay.isOpen) delay(50); delay(80) }
            val end = VisitOverlay.show(svc, Visit("called", Kind.Called, Signs.of("heart"), HELLO.random(), "Yes", if (felt == null) "" else "That wasn't me", onNo = { BackTap.wasCall(it, felt, false) }) { "" }) { !Agent.running.value && !svc.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked }
            leftAt = SystemClock.elapsedRealtime()
            if (end == End.Yes || end == End.Ignored) BackTap.wasCall(svc, felt, if (end == End.Yes) true else null)
            if (end == End.Yes) MiniPanel.show(svc, chat = true)
        }
    }

    // ---------- When it's all right to come ----------

    @Volatile internal var testBlocked: (() -> String?)? = null
    /** Has this phone ever shown a status bar in its list of windows? Only then does a missing one mean "full screen". */
    @Volatile private var barSeen = false
    @Volatile private var barGone = 0L
    /** Why she stays away right now; null when she may come. */
    internal fun blocked(svc: AgentService, there: Boolean = false): String? {
        testBlocked?.let { return it() }
        if (svc.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked || !svc.getSystemService(android.os.PowerManager::class.java).isInteractive) return "locked"
        if (Agent.running.value || Agent.pending.value != null || MiniPanel.isOpen || Teach.active.value || Agent.testing || OwnTest.running.value || Dreams.asleep.value) return "busy"
        if (Focus.isOn(svc)) return "focus"
        if (svc.getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL) return "call"
        val m = svc.resources.displayMetrics
        val ws = runCatching { svc.windows }.getOrNull().orEmpty()
        if (ws.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }) return "typing"
        // Sideways is a video or a game. (A tablet or an unfolded phone is allowed to be wide.)
        if (m.widthPixels > m.heightPixels && minOf(m.widthPixels, m.heightPixels) / m.density < 600) return "full screen"
        val r = android.graphics.Rect()
        val bar = ws.any { w -> w.type == AccessibilityWindowInfo.TYPE_SYSTEM && run { w.getBoundsInScreen(r); r.top <= 0 && r.width() >= m.widthPixels * 0.9 && r.height() in 1..(60 * m.density).toInt() } }
        if (bar) { barSeen = true; barGone = 0L } else if (barSeen && ws.isNotEmpty()) {
            // While windows come and go the list misses one for a moment: when she's already there, only believe it the second time.
            val now = SystemClock.elapsedRealtime(); if (barGone == 0L) barGone = now ; if (!there || now - barGone > 900) return "full screen"
        }
        val pkg = svc.currentPackage() ?: return null
        if (pkg != svc.packageName && private(svc, pkg)) return "private"
        return null
    }
    /** Money, passwords, health, the camera and the phone app: nobody wants her there. */
    internal fun private(svc: AgentService, pkg: String): Boolean {
        val label = svc.launchableApps()[pkg] ?: pkg
        return Explore.off(label, pkg) || Regex("(?i)permissioncontroller|incallui|telecom|credentialmanager").containsMatchIn(pkg)
    }

    // ---------- What she feels like ----------

    data class Lived(val what: String, val end: End, val time: Long)
    private fun lived(c: Context): List<Lived> = prefs(c).getString("lived", "").orEmpty().lines().mapNotNull { l -> l.split('\t').takeIf { it.size == 3 }?.let { p -> runCatching { Lived(p[2], End.valueOf(p[1]), p[0].toLong()) }.getOrNull() } }
    private fun remember(c: Context, v: Visit, end: End, now: Long) {
        if (end == End.Interrupted) return
        val what = when (v.kind) { Kind.Wish -> "to ask for something for your room"; Kind.Explore -> "to ask if you could go exploring"; Kind.Show -> "to show your human something in your room"; Kind.Hobby -> "to show what you found out for your hobby"; Kind.Play -> when { v.game != null -> "to play a little game"; v.key == "drawing" -> "to give a drawing you made"; else -> "to guess something about your human's day" }; else -> "with news about yourself" }
        prefs(c).edit().putString("lived", (lived(c) + Lived(what, end, now)).takeLast(6).joinToString("\n") { "${it.time}\t${it.end}\t${it.what}" }).apply()
        if (end == End.Swiped) Soul.lived(c, "You came over $what and were waved away.") else if (end == End.Yes && v.kind == Kind.Show) Soul.lived(c, "Your human came along to look at your room with you.")
    }

    @Volatile private var thinking = false
    internal fun day(now: Long) = Calendar.getInstance().apply { timeInMillis = now }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
    internal fun due(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        if (thinking || !on(c) || !Nudges.on(c) || AgentService.instance == null || Room.stage.intValue < 2 || Focus.isOn(c) || Agent.testing || Agent.running.value) return false
        val p = prefs(c)
        if (!p.contains("next")) { p.edit().putLong("next", now + 90_000).apply(); return false }
        return now >= p.getLong("next", 0L) && (p.getInt("day", 0) != day(now) || p.getInt("thoughts", 0) < THOUGHTS) && synchronized(queue) { queue.isEmpty() }
    }

    /** She decides herself whether she comes over, what for, and when she'll think about it again. Blocking. */
    fun think(c: Context, now: Long = System.currentTimeMillis()) {
        synchronized(this) { if (thinking) return; thinking = true }
        try {
            val p = prefs(c); val today = day(now)
            val n = if (p.getInt("day", 0) == today) p.getInt("thoughts", 0) else 0
            p.edit().putInt("day", today).putInt("thoughts", n + 1).putLong("next", now + 60 * 60_000L).commit()
            val can = LinkedHashMap<String, String>()
            val open = Room.wishes.lastOrNull { it.state == "asked" }
            if (open != null) can["again"] = "bring up the ${open.what} you asked for once more, because you never got an answer"
            else if (Room.wishes.count { it.state == "yes" } < 5) can["wish"] = "ask for something new for your room"
            can["room"] = "take your human by the hand to your room and show them one of your things: ${Room.things.mapNotNull { o -> Room.thing(o.id)?.let { "${o.id} (${it.name})" } }.joinToString("; ")}"
            val svc = AgentService.instance
            if (svc != null && Explore.on(c) && Explore.todo(c, svc).isNotEmpty()) can["explore"] = "ask if you may go exploring in the apps for ten minutes"
            val quiz = Play.quiz(c, now); val guess = Play.guess(c, now)
            can["game"] = "play a tiny game together, just for fun (${if (quiz != null) "a question about ${quiz.about}" else "rock, paper, scissors, or find the star under the cups"})"
            if (guess != null) can["guess"] = "make a playful guess about your human's day"
            can["draw"] = "make a little drawing for your human, as a present, for no reason at all"
            can["nothing"] = "stay in your room for now"
            val j = answer(c, question(c, can, now)) ?: return
            val next = j.optInt("next", 90).coerceIn(1, 720)
            p.edit().putLong("next", now + next * 60_000L).commit()
            act(c, j, can.keys, now)
        } finally { thinking = false }
    }
    private fun answer(c: Context, q: String): JSONObject? {
        val t = testAnswer
        val raw = (if (t != null) t(q) else Agent.configFrom(c).takeIf { it.drivers.isNotEmpty() }?.let { runCatching { Agent.askText(it, q) }.getOrNull() }) ?: return null
        return runCatching { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }.getOrNull()
    }

    internal fun question(c: Context, can: Map<String, String>, now: Long): String {
        fun ago(t: Long) = ((now - t) / 60_000).let { if (it < 60) "$it minutes ago" else if (it < 48 * 60) "${it / 60} hours ago" else "${it / 1440} days ago" }
        val l = lived(c)
        val before = if (l.isEmpty()) "You've never come over by yourself before." else "Your last visits: " + l.joinToString("; ") { "${ago(it.time)} you came ${it.what} and " + when (it.end) { End.Yes -> "it was a yes"; End.No -> "the answer was no"; End.Swiped -> "you were waved away"; else -> "nobody noticed" } } + "."
        val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        return """
            ${Room.me(c)} ${Soul.forPrompt(c)}
            You're not a chat bot. When you want something you walk over yourself: you peek in at the edge of your human's screen and hold up a picture. It's $hour o'clock and they're using their phone.
            $before
            What do you feel like right now? Choose one:
            ${can.entries.joinToString("\n") { "- ${it.key}: ${it.value}" }}
            It's your own choice. Don't pick the same thing every time, only come over when you really want to, it's fine to want nothing, and asking for things all the time gets old: it's nice to just do something together or give something.
            - "line": what you say when you're there, in your own voice, first person, at most 14 words, no names of people, never guilt-tripping
            - "next": in how many minutes you'd like to think about coming over again (1 to 720). You may come as often as you like, but nobody likes being pestered either.
            For "draw" also give "picture": what you draw, 2 to 8 words, one thing you can see (cute, funny or beautiful; not your human).
            For "room" also give "thing": the id. For "wish" also give "what" (a thing to have in a room, 2 to 6 words, no person, brand or text), "looks" (colours and shape, at most 25 words), "why" (first person, at most 20 words) and ${Signs.HOW}.
            ${Room.not()}
            Answer with JSON only: {"do":"one of the words above","line":"...","next":60}
        """.trimIndent()
    }

    internal fun act(c: Context, j: JSONObject, can: Set<String>, now: Long) {
        val line = Room.line(j, "line", 140)
        when (j.optString("do").trim().lowercase().takeIf { it in can }) {
            "wish" -> Room.wish(c, j, now, line)
            "again" -> Room.wishes.lastOrNull { it.state == "asked" }?.let { come(c, wish(it, line)) }
            "room" -> { val id = j.optString("thing").trim().lowercase().takeIf { id -> Room.things.any { it.id == id } } ?: Room.things.randomOrNull()?.id ?: return
                come(c, Visit("room", Kind.Show, RoomArt.alone(id), line.ifEmpty { "Come with me? I want to show you something." }, "Coming!", onNo = { "Okay. It'll still be there later." }) { Room.guide.value = id; open(it, Tab.Room); "" }) }
            "game" -> { val q = Play.quiz(c, now); if (q != null) Play.asked(c, q)
                val g = if (q != null) Play.Game.Quiz else Play.pick(c)
                come(c, Play.game(g, line.ifEmpty { if (q != null) "Quiz time! It's about ${q.about}." else if (g == Play.Game.Cups) "I hid a star. Bet you can't find it!" else "Rock, paper, scissors?" }, q)) }
            "guess" -> Play.guess(c, now)?.let { come(c, Play.guessed(c, it, now)) } // her line would give the guess away wrongly: what she guesses is worked out on the phone
            "draw" -> { val art = Signs.pack(j.optJSONObject("draw")).ifEmpty { Room.line(j, "picture", 80).let { if (it.isEmpty()) "" else Sketch.of(c, it) } }; if (art.isEmpty()) return; Play.keep(c, art, line, now); come(c, Play.drawn(art, line, now)) }
            "explore" -> come(c, explore(line.ifEmpty { "Can I go exploring for ten minutes?" }))
            else -> ActivityLog.log("ai", "Stayed in her room")
        }
    }

    /** She holds up her own drawing. Without one it's a present: you'll have to come and see. */
    fun wish(w: Room.Wish, line: String = "") = Visit("wish${w.id}", Kind.Wish, Signs.unpack(w.art) ?: Signs.of("gift"), line.ifEmpty { "Can I have ${w.what}? ${w.why}" }.trim(), "Yes", "No, sorry",
        "🏠 Can I ask for something? I'd love **${w.what}** for my room. ${w.why} You can say yes or no in **My room** 🥺", onNo = { Room.answer(it, w.id, false) }) { Room.answer(it, w.id, true).ifEmpty { "We already talked about it!" } }

    fun explore(line: String) = Visit("explore", Kind.Explore, Signs.of("compass"), line, "10 minutes", "Not today", onNo = { Explore.refused(it) }) { c ->
        Explore.accepted(c); Agent.init(c)
        // You put the phone down first: she starts when she has left the screen.
        scope.launch { delay(4000); if (!Agent.running.value) Agent.run("explore for 10 minutes", Agent.configFrom(c)) }
        "Yes!! Put the phone down, I'm going!"
    }
}
