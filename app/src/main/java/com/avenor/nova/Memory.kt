package com.avenor.nova

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Fact(val text: String, val kind: String, val time: Long)

/**
 * Nova's long-term memory, kept only on the phone: facts about the user and a
 * "style" note describing how the user talks and likes Nova to talk.
 */
object Memory {
    /** Bumped on every change so screens refresh. */
    val version = mutableIntStateOf(0)
    val kinds = listOf("me", "people", "likes", "habits", "places", "other")

    private const val MOST = 600
    private var facts: MutableList<Fact>? = null
    private var style = ""

    private fun file(ctx: Context) = File(ctx.filesDir, "nova_memory.json")

    @Synchronized
    private fun load(ctx: Context): MutableList<Fact> {
        facts?.let { return it }
        val list = ArrayList<Fact>()
        runCatching {
            val j = JSONObject(file(ctx).readText())
            style = j.optString("style")
            val arr = j.getJSONArray("facts")
            for (i in 0 until arr.length()) {
                val f = arr.getJSONObject(i)
                list.add(Fact(f.getString("t"), f.optString("k", "other"), f.optLong("d")))
            }
        }
        // Old versions kept facts in a simple list.
        val old = ctx.getSharedPreferences("nova_memory", Context.MODE_PRIVATE)
        old.getString("facts", null)?.split('\n')?.filter { it.isNotBlank() }?.forEach { list.add(Fact(it, "other", System.currentTimeMillis())) }
        old.edit().remove("facts").apply()
        facts = list
        return list
    }

    @Synchronized
    private fun save(ctx: Context) {
        val arr = JSONArray()
        load(ctx).forEach { arr.put(JSONObject().put("t", it.text).put("k", it.kind).put("d", it.time)) }
        file(ctx).keep(JSONObject().put("style", style).put("facts", arr).toString())
        version.intValue++
    }

    fun facts(ctx: Context): List<Fact> = synchronized(this) { load(ctx).toList() }
    fun all(ctx: Context): List<String> = facts(ctx).map { it.text }
    fun style(ctx: Context): String = synchronized(this) { load(ctx); style }

    fun add(ctx: Context, text: String, kind: String = "other") {
        val t = text.replace('\n', ' ').trim()
        if (t.length < 3 || Vault.secret(t)) return
        synchronized(this) {
            val list = load(ctx)
            if (list.any { it.text.equals(t, ignoreCase = true) }) return
            list.add(Fact(t, if (kind in kinds) kind else "other", System.currentTimeMillis()))
            while (list.size > MOST) list.removeAt(list.indexOfFirst { it.kind != "me" && !Recall.MUST.containsMatchIn(it.text) }.coerceAtLeast(0)) // who you are goes last
        }
        save(ctx)
        Vault.learnFact(ctx, t, kind)
        Agent.background { Recall.warm(ctx) }
    }

    fun remove(ctx: Context, about: String): Int {
        if (about.isBlank()) return 0
        val n: Int
        synchronized(this) {
            val list = load(ctx)
            val before = list.size
            list.removeAll { it.text.contains(about, ignoreCase = true) }
            n = before - list.size
        }
        if (n > 0) { save(ctx); Agent.background { Recall.warm(ctx) } }
        return n
    }
    /**
     * An AI says these aren't true any more. Only when it names a fact word for word, and it was about something you just said: "The user" would
     * have been in every fact she has. Three at most.
     */
    fun outdated(ctx: Context, texts: List<String>, talk: String): Int {
        fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 && it !in setOf("the", "user", "and", "has", "for", "with", "that", "their", "called") }.map { it.take(5) }.toSet()
        val said = words(talk); val gone = texts.map { it.trim() }.distinct().take(3).mapNotNull { t -> facts(ctx).firstOrNull { it.text.equals(t, true) } }.filter { f -> words(f.text).any { it in said } }
        gone.forEach { delete(ctx, it); Agent.onMain { ActivityLog.log("ai", "Memory: not true any more, so it's gone: \"${it.text}\"") } }
        return gone.size
    }

    fun delete(ctx: Context, fact: Fact) {
        synchronized(this) { load(ctx).removeAll { it.text == fact.text } }
        save(ctx)
        Agent.background { Recall.warm(ctx) }
    }

    fun setStyle(ctx: Context, s: String) {
        synchronized(this) { load(ctx); style = s.trim().take(400) }
        save(ctx)
    }

    fun clear(ctx: Context) {
        synchronized(this) { load(ctx).clear(); style = "" }
        save(ctx)
        Vault.reset(ctx); Recall.forget(ctx)
    }

    /** What matters for this [task]: with a big memory, who you are, what fits the job and the newest; not everything every time. */
    internal fun relevant(list: List<Fact>, task: String): List<Fact> {
        if (list.size <= Recall.FEW || task.isBlank()) return list
        fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 3 }.map { it.trimEnd('s') }.toSet()
        val w = words(task)
        val fits = list.filter { words(it.text).intersect(w).isNotEmpty() }.takeLast(25)
        return (list.filter { it.kind == "me" }.takeLast(15) + fits + list.takeLast(15)).toSet().let { keep -> list.filter { it in keep } }
    }

    /** Memory as text for the AI (nothing about pages you locked). */
    fun asPrompt(ctx: Context, task: String = ""): String {
        val list = Vault.open(ctx, facts(ctx)).let { Recall.pick(it, task) ?: relevant(it, task) }
        val sb = StringBuilder(Vault.peopleLine(ctx))
        if (list.isEmpty()) sb.append("(You don't know anything about the user yet. Learn as you go.)\n")
        kinds.forEach { k ->
            val group = list.filter { it.kind == k }
            if (group.isNotEmpty()) {
                sb.append(k.replaceFirstChar { it.uppercase() }).append(":\n")
                group.takeLast(60).forEach { sb.append("- ").append(it.text).append('\n') }
            }
        }
        return sb.toString()
    }
}

/** The conversation, kept between sessions. */
object ChatStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "nova_chat.json")

    fun load(ctx: Context): List<ChatMsg> = runCatching {
        val arr = JSONArray(file(ctx).readText())
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            ChatMsg(o.getBoolean("u"), o.getString("t"), o.optLong("i", System.nanoTime() + it))
        }
    }.getOrDefault(emptyList())

    fun save(ctx: Context, msgs: List<ChatMsg>) {
        val arr = JSONArray()
        msgs.takeLast(200).forEach { arr.put(JSONObject().put("u", it.fromUser).put("t", it.text).put("i", it.id)) }
        runCatching { file(ctx).keep(arr.toString()) }
    }
}

/**
 * After a conversation, Nova quietly reflects: what did I learn about the user,
 * what's outdated, and how do they like me to talk? Runs in the background.
 */
object Learner {
    /**
     * The user corrected her ("no, the other one"): work out what went wrong and keep
     * it as a lesson for that app, so she doesn't make the same mistake again.
     */
    fun lesson(ctx: Context, cfg: AiConfig, task: String, steps: List<String>, correction: String) {
        val prompt = """
            An assistant controlling an Android phone did this task: "$task"
            Its steps (action → result):
            ${steps.takeLast(15).joinToString("\n") { it.take(160) }}
            The user then said: "$correction"
            Work out the mistake and write ONE short, general lesson for next time (no personal content),
            e.g. "In YouTube, open a video by tapping its title, not the channel name".
            Use the app's plain name, e.g. "youtube". Set wrong_steps true if the steps themselves were wrong.
            Return only JSON: {"app":"...","lesson":"...","wrong_steps":true}
        """.trimIndent()
        val raw = runCatching {
            Agent.askText(cfg, prompt) ?: throw Exception("no AI answered")
        }.getOrNull() ?: return
        runCatching {
            val j = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
            val app = j.optString("app"); val lesson = j.optString("lesson")
            if (app.isNotBlank() && lesson.isNotBlank()) {
                Procedures.addTip(ctx, app, lesson)
                android.os.Handler(android.os.Looper.getMainLooper()).post { ActivityLog.log("ai", "Lesson learned ($app): $lesson") }
            }
            if (j.optBoolean("wrong_steps")) Procedures.all(ctx).filter { it.task == task }.forEach { Procedures.delete(ctx, it) }
        }
    }

    fun reflect(ctx: Context, cfg: AiConfig, exchange: String, steps: List<String> = emptyList()) {
        val known = Vault.open(ctx, Memory.facts(ctx))
        val prompt = """
            You are the memory of Nova, a personal AI that lives in the user's phone.
            Read the conversation and decide what is worth remembering long-term about the user:
            who they are (name, job, language), people in their life (names, relations, numbers),
            likes and dislikes, habits and routines, places (home city, work), and how they like Nova to behave.
            Rules:
            - Only durable facts. Skip one-off tasks ("opened YouTube") unless it shows a habit.
              What they asked for just now (who to text, what to open or look up) is a task, not a fact about them.
            - Never store passwords, codes, card or bank numbers.
            - Write each fact as a short sentence about the user. Don't repeat facts already known.
            - If a known fact is now wrong, list its exact text in "remove".
            - Update "style": max 50 words on how the user talks and how Nova should talk to them
              (tone, length, language, humour, nicknames). Keep what's still true from the current style.
            - "tips": only if the phone steps below show something non-obvious about using an app
              (where a button is, a path that worked, something that didn't work). Max 2, short, general
              (no personal content). Use the app's plain name, e.g. "instagram". Usually empty.
            - "rules": if the USER explained how to do something or how they want it done ("on TikTok swipe up
              to scroll, not left", "always use Spotify for music", "when it asks for cookies tap reject"), keep it
              as a rule, close to their words. app = the app's plain name, or "general" if it's about everything.
              Max 3. Empty if the user didn't explain anything.
            - "people": someone in the user's life, when the USER told you who they are or how to reach them. Copy names,
              usernames and numbers exactly from the user's words; leave a field empty if they didn't say it. Usually empty.
            - "room_wish": only if NOVA herself said, in her newest reply, that she wants a certain new thing in her OWN little room.
              what = the thing in 2 to 6 of her words, looks = how it should look, why = her reason. Leave what empty otherwise. Usually empty.
            Return only JSON: {"add":[{"kind":"me|people|likes|habits|places|other","text":"..."}],"remove":["..."],"style":"...","tips":[{"app":"...","tip":"..."}],"rules":[{"app":"...","rule":"..."}],"people":[{"name":"","relation":"","app":"","username":"","phone":""}],"room_wish":{"what":"","looks":"","why":""}}

            Known facts:
            ${if (known.isEmpty()) "(none)" else known.joinToString("\n") { "- " + it.text }}

            Current style: ${Memory.style(ctx).ifEmpty { "(none yet)" }}

            Conversation:
            $exchange

            Phone steps Nova took (action → result):
            ${if (steps.isEmpty()) "(none)" else steps.takeLast(25).joinToString("\n") { it.take(200) }}
        """.trimIndent()

        val raw = runCatching {
            Agent.askText(cfg, prompt) ?: throw Exception("no AI answered")
        }.getOrNull() ?: return  // askText already tried every AI

        runCatching {
            val j = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
            j.optJSONArray("remove")?.let { r -> Memory.outdated(ctx, (0 until r.length()).map { r.optString(it) }, exchange) }
            j.optJSONArray("add")?.let { a ->
                for (i in 0 until a.length()) {
                    val f = a.getJSONObject(i)
                    Memory.add(ctx, f.optString("text"), f.optString("kind", "other"))
                }
            }
            j.optJSONArray("tips")?.let { t ->
                for (i in 0 until minOf(t.length(), 2)) {
                    val o = t.getJSONObject(i)
                    Procedures.addTip(ctx, o.optString("app"), o.optString("tip"))
                }
            }
            j.optJSONArray("rules")?.let { t ->
                for (i in 0 until minOf(t.length(), 3)) {
                    val o = t.getJSONObject(i)
                    val rule = o.optString("rule")
                    if (rule.isNotBlank()) {
                        Procedures.addTip(ctx, o.optString("app").ifBlank { "general" }, "The user said: $rule")
                        android.os.Handler(android.os.Looper.getMainLooper()).post { ActivityLog.log("ai", "Rule kept (${o.optString("app")}): $rule") }
                    }
                }
            }
            Room.heard(ctx, j.optJSONObject("room_wish"), exchange.substringAfterLast("\nNova: ", ""))
            val yours = exchange.lines().filter { it.startsWith("User: ") }.joinToString("\n")
            j.optJSONArray("people")?.let { a -> for (i in 0 until minOf(a.length(), 3)) Vault.learnPerson(ctx, a.getJSONObject(i), yours) }
            val style = j.optString("style")
            if (style.isNotBlank()) Memory.setStyle(ctx, style)
        }
    }
}

/** Recent notifications (see [Ears]), with the ability to reply. */
object Notifications {
    data class Item(val time: Long, val app: String, val title: String, val text: String, val canReply: Boolean, val ongoing: Boolean = false)
    private data class N(val time: Long, val app: String, val title: String, val text: String, val n: Notification?, val ongoing: Boolean, val key: String = "", val pkg: String = "")
    private val list = ArrayDeque<N>()
    /** Bumped on every change so screens refresh. */
    val version = mutableIntStateOf(0)

    @Synchronized
    fun items(): List<Item> = list.reversed().map {
        Item(it.time, it.app, it.title, it.text, it.n?.actions?.any { a -> a.remoteInputs?.isNotEmpty() == true } == true, it.ongoing)
    }

    @Synchronized
    fun add(app: String, text: String, n: Notification? = null, time: Long = System.currentTimeMillis(), key: String = "", pkg: String = "") {
        if (text.isBlank()) return
        // A download at 41%, 42%, 43%: one thing, with its newest words.
        val moving = n != null && ((n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE)) != 0 || n.extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0)
        if (key.isNotEmpty() && moving) list.removeAll { it.key == key }
        val title = n?.extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?: n?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        // (What was up already when she started listening goes in at its own time.)
        val at = list.indexOfLast { it.time <= time } + 1
        list.add(at, N(time, app, title, text.take(400), n, (n?.flags ?: 0) and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0, key, pkg))
        while (list.size > 150) list.removeFirst()
        // Older ones keep their words, not the whole notification with its pictures.
        if (list.size > 40) list[list.size - 41].let { if (it.n != null) list[list.size - 41] = it.copy(n = null) }
        android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ }
    }

    @Synchronized
    fun summary(): String {
        if (list.isEmpty()) return "No notifications seen since Nova was switched on."
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        // Bank apps and login codes are nobody's business, not even her AI's.
        return list.reversed().filter { !Missed.secret(it.app, it.text) }.take(20).joinToString("\n") {
            val canReply = it.n?.actions?.any { a -> a.remoteInputs?.isNotEmpty() == true } == true
            "${fmt.format(Date(it.time))} ${it.app}: ${it.text}" + if (canReply) "  (can reply)" else ""
        }
    }

    /** One window on her home screen: everything from one chat or one app, with its newest words. */
    class Card(val id: String, val time: Long, val app: String, val pkg: String, val title: String, val text: String, val count: Int, internal val n: Notification?) {
        val canReply: Boolean get() = n?.actions?.any { a -> a.remoteInputs?.isNotEmpty() == true } == true
        val open: android.app.PendingIntent? get() = n?.contentIntent
    }
    /** What's new, newest first. Things that just run along (a download, music) aren't news. */
    @Synchronized
    fun cards(): List<Card> = list.filter { !it.ongoing }.groupBy { it.key.ifEmpty { it.app + "|" + it.title } }.map { (id, l) ->
        val m = l.last(); val words = m.n?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty().ifEmpty { m.text.removePrefix(m.title + ": ") }
        Card(id, m.time, m.app, m.pkg, m.title.trim(), words.take(600), l.map { it.text }.distinct().size, m.n)
    }.sortedByDescending { it.time }
    @Synchronized
    internal fun forget(id: String) { list.removeAll { it.key.ifEmpty { it.app + "|" + it.title } == id }; android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ } }

    /** Your answer, right from the notification. True when Android took it. */
    fun answer(ctx: Context, card: Card, text: String): Boolean {
        val action = card.n?.actions?.firstOrNull { it.remoteInputs?.isNotEmpty() == true } ?: return false
        return runCatching {
            val intent = Intent(); val results = Bundle()
            action.remoteInputs.forEach { results.putCharSequence(it.resultKey, text) }
            RemoteInput.addResultsToIntent(action.remoteInputs, intent, results)
            action.actionIntent.send(ctx, 0, intent)
        }.isSuccess
    }

    @Synchronized
    fun reply(ctx: Context, to: String, text: String): String {
        val who = to.trim().lowercase()
        val match = list.reversed().firstOrNull { item ->
            val hasReply = item.n?.actions?.any { it.remoteInputs?.isNotEmpty() == true } == true
            hasReply && (item.title.lowercase().contains(who) || item.app.lowercase().contains(who) || item.text.lowercase().contains(who))
        } ?: return "No recent message from \"$to\" that can be answered from its notification. Open the app and reply there instead."
        val action = match.n!!.actions.first { it.remoteInputs?.isNotEmpty() == true }
        return runCatching {
            val intent = Intent()
            val results = Bundle()
            action.remoteInputs.forEach { results.putCharSequence(it.resultKey, text) }
            RemoteInput.addResultsToIntent(action.remoteInputs, intent, results)
            action.actionIntent.send(ctx, 0, intent)
            list.remove(match)
            "Replied to ${match.title.ifEmpty { match.app }}."
        }.getOrElse { "Couldn't reply from the notification (${it.message}). Open the app and reply there instead." }
    }
}
