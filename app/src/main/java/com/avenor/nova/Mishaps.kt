package com.avenor.nova

import android.content.Context
import android.os.Build
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What went wrong before: next time she tries another way instead of making the same mistake twice. */
object Mishaps {
    data class Slip(val time: Long, val task: String, val steps: List<String>, val end: String, val times: Int = 1)

    private var list: MutableList<Slip>? = null
    private fun file(c: Context) = File(c.filesDir, "nova_mishaps.json")
    @Synchronized private fun load(c: Context): MutableList<Slip> = list ?: ArrayList<Slip>().also { l ->
        runCatching { val a = JSONArray(file(c).readText()); for (i in 0 until a.length()) a.getJSONObject(i).let { o -> val s = o.getJSONArray("s"); l.add(Slip(o.getLong("t"), o.getString("w"), (0 until s.length()).map { s.getString(it) }, o.optString("e"), o.optInt("n", 1))) } }
        list = l
    }
    private fun save(c: Context) = runCatching { file(c).writeText(JSONArray().apply { load(c).forEach { put(JSONObject().put("t", it.time).put("w", it.task).put("s", JSONArray(it.steps)).put("e", it.end).put("n", it.times)) } }.toString()) }
    internal fun reset(c: Context) { file(c).delete(); list = null; lastMsg.value = null }

    private fun same(a: String, b: String): Boolean { val x = Procedures.taskKey(a).toSet(); val y = Procedures.taskKey(b).toSet(); return x.isNotEmpty() && x.intersect(y).size >= 0.7 * x.union(y).size }

    /** Under which of her replies "Report a problem" stands. */
    val lastMsg = mutableStateOf<Long?>(null)

    /** It went wrong (she failed, or you said so). */
    @Synchronized
    fun note(c: Context, task: String, steps: List<String>, end: String) {
        if (task.isBlank() || Vault.secret(task)) return
        val l = load(c); val old = l.firstOrNull { same(it.task, task) }
        if (old != null) l.remove(old)
        l.add(Slip(System.currentTimeMillis(), task.take(160), steps.filter { !it.startsWith("read") }.takeLast(8).map { it.take(110) }, end.replace(Regex("\\s+"), " ").take(160), (old?.times ?: 0) + 1))
        while (l.size > 25) l.removeAt(0)
        save(c)
    }
    /** It worked this time: nothing to warn her about any more. */
    @Synchronized
    fun solved(c: Context, task: String) { if (load(c).removeAll { same(it.task, task) }) { save(c); ActivityLog.log("ai", "Got it right this time: \"${task.take(60)}\"") } }

    /** For her AI, before she starts on a task like that again. */
    @Synchronized
    fun forPrompt(c: Context, task: String): String {
        val s = load(c).lastOrNull { same(it.task, task) } ?: return ""
        return "This went WRONG last time${if (s.times > 1) " (${s.times} times now)" else ""}. What you did then:\n" + (s.steps.ifEmpty { listOf("(nothing on screen)") }).joinToString("\n") { "- $it" } + "\nIt ended with: ${s.end}\n" +
            "Don't repeat that. Look carefully at the screen and take another way: another button or menu, the app's search, a settings page, or scrolling further. " +
            (if (s.times > 1) "If that way is blocked too, stop early and tell the user exactly what is in the way." else "") + "\n\n"
    }
    fun count(c: Context) = synchronized(this) { load(c).size }
}

/**
 * "Report a problem": what she tapped and where she got stuck, for whoever makes Nova. Every word that isn't on a list
 * of ordinary words (or the name of an app) is left out, so names, messages, addresses and keys can't be in it. You read
 * it before you send it.
 */
object Report {
    val open = mutableStateOf(false)
    val ASK = Regex("(?i)^(?:hey )?(?:nova,? )?(?:i want to |can i |let me )?(?:report|send) (?:a |the |this )?(?:problem|bug|issue|report)[.!? ]*$")

    private val TOOLS = Regex("^(?:open_app|open_settings|open_link|find_and_click|long_click|type_text|search_in_app|web_search|look_at_screen|look_at_photo|send_message|reply_to_message|recent_notifications|go_to|set_alarm|set_timer|calendar_events|phone_info|find_contact|call_number|list_add|list_show|start_focus|stop_focus|scroll_until|read_screen|new_contact|share_photo|switch_named|quick_switch|use_camera|copy_text)$")
    private val WORDS: Set<String> = ("a an the and or but not no yes i me my you your it its this that these those is are was were be been being am do does did done have has had will would can could should may might must " +
        "to of in on at for from with without by about into onto over under up down out off again already still just only also too very more most less then than so if when while after before because what which who where why how there here all any some each every other another same next last first second one two three four five six seven eight nine ten " +
        "stuck much many level levels stop error open opened opening close closed tap tapped tapping click clicked press pressed swipe swiped scroll scrolled find found search searched searching look looked looking read see show shows showing shown go going went come came back home get got set setting settings turn turned switch switched flip on off change changed choose chosen pick picked select selected add added make made take took put play playing played pause paused stop stopped start started send sent type typed write wrote call message messages text chat chats inbox reply replied post posts share shared save saved delete deleted remove removed move moved like follow story stories reel reels video videos photo photos picture pictures music song songs playlist album artist " +
        "screen page app apps phone button buttons menu tab tabs list lists row item items box field label icon image name number numbers title top bottom left right side middle center corner page pages window dialog popup keyboard overlay element elements position scrollable checked unchecked enabled disabled empty visible nothing something anything everything " +
        "display battery storage sound sounds vibration volume brightness wifi wi fi bluetooth data mobile network internet airplane mode dark light theme location security privacy notification notifications accessibility permission permissions account accounts profile library downloads history subscriptions explore discover browse activity alarm alarms clock timer stopwatch bedtime calendar event events reminder reminders note notes weather map maps route contacts contact email mail camera gallery files file folder language time date day today tomorrow tonight morning afternoon evening night week month year hour hours minute minutes second seconds monday tuesday wednesday thursday friday saturday sunday " +
        "task tasks step steps plan planning way walk walked skill skills learned lesson memory vault routine habit focus done failed fail error warning wrong right good bad slow fast quick quickly slower wait waited waiting busy ready late early new old big small high low long short full max min percent degrees " +
        "couldn't couldnt can't cant didn't didnt don't dont won't wont isn't isnt wasn't unable sorry ok okay please thanks help need needs want wants try tried trying work works worked working know knows think thinking thought ask asked asking answer answered tell told say said says keep kept let use used using used check checked checking allow allowed deny cancel confirm continue skip retry finish finished missing instead maybe really actually probably properly directly " +
        "nova ai ais gemini groq nvidia openrouter openai driver drives tools tool backup backups brain model limit limits rate quota key http timeout timed connection offline online unavailable took total result results exception null java kotlin android samsung google version build server request response code " +
        "exploring explored places place touch yours mine device page nothing found report problem yours user user's nova's task's screen's it's that's there's what's didn").split(' ').filter { it.isNotEmpty() }.toSet()

    /** "Come home tonight" is made of ordinary words too. So where messages are involved, only words about buttons and errors stay. */
    private val FEW: Set<String> = ("open opened opening tap tapped click clicked scroll scrolled search searching find found look looking read send sent type typed chat chats inbox message messages reply profile button buttons menu tab screen page app apps list row settings back box field " +
        "stuck error failed fail nothing not isn't didn't couldn't can't no yes done finished try trying again wrong right step steps task plan check skipped skill learned vault walked walk by hand over after before with drives tools backup backups took ai ais gemini groq nvidia openrouter unavailable switching limit rate http timeout timed out slow internet new said asking you nova i the a to in on of is was and").split(' ').toSet()
    private val TALK = Regex("(?i)\\b(?:text|texts|tell|told|message|messages|msg|reply|replies|answer|say|says|said|write|send|post|comment|caption|e?mails?|dm|dms|chats?|whatsapp|snap|notes?|remind\\w*|read|notifications?|calendar|appointments?|call|who|list|remember|note down|stuur|zeg|schrijf|bericht\\w*)\\b")
    /** Tools where the words on a button matter. With every other tool the words are yours, not the phone's. */
    private val BUTTONS = Regex("^(?:find_and_click|long_click|switch_named|quick_switch|open_app|open_settings|scroll_until|go_to|click|scroll|press)\\b")
    private val READS = Regex("^(?:recent_notifications|read_screen|look_at_screen|look_at_photo|copy_text|calendar_events|find_contact|list_show|web_search|open_link)\\b")

    /** One line of her log, made safe. [talk]: the job is about messages, notes, mail or something she read out. */
    internal fun line(e: ActivityLog.Entry, talk: Boolean, apps: Collection<String>, names: Collection<String>, more: Set<String> = emptySet()): String {
        var t = e.text.take(400)
        if (e.kind == "act") {
            if (READS.containsMatchIn(t)) return t.substringBefore(' ').substringBefore('{') + " → […]"
            if (!BUTTONS.containsMatchIn(t) && !t.startsWith("by hand") && !t.startsWith("looked at")) t = t.replace(Regex("\"(?:[^\"\\\\]|\\\\.)*\"(?!\\s*:)|“[^”]*”"), "\u0002").replace(Regex("\"[^\"]*$"), "\u0002").let { if (it.contains("→")) it.substringBefore("→") + "→ " + scrub(it.substringAfter("→"), apps, names, FEW) else it }
        }
        if (t.startsWith("Auto look") || t.startsWith("Found \"")) return t.substringBefore(' ') + " […]"
        return scrub(t.replace("\u0002", "\u0001"), apps, names, if (talk) FEW + more else if (more.isNotEmpty()) WORDS + more else if (e.kind == "done") FEW else WORDS)
    }

    /** Only ordinary words and app names stay; whatever else was there becomes […]. */
    fun scrub(text: String, apps: Collection<String>, names: Collection<String> = emptyList(), words: Set<String> = WORDS): String {
        val private = names.flatMap { it.lowercase().split(Regex("[^\\p{L}\\p{N}]+")) }.filter { it.length > 1 }.toSet()
        val app = apps.filter { !Explore.off(it, "") }.flatMap { it.lowercase().split(Regex("[^\\p{L}\\p{N}]+")) }.filter { it.isNotEmpty() }.toSet()
        // Links, addresses, @names and long numbers go first, in one piece.
        val t = text.replace(Regex("(?i)\\b[a-z]+://\\S+|\\S+@\\S+|@\\S+|\\b[\\w-]+(?:\\.[\\w-]+){1,}/\\S*|\\bwww\\.\\S+"), "\u0001")
            .replace(Regex("\\+?\\d(?:[ .\\-/()]{0,2}\\d){5,}"), "\u0001")
        val out = Regex("[\\p{L}\\p{N}\\p{M}_'’]+").replace(t) { m ->
            val w = m.value.replace('’', '\''); val l = w.lowercase()
            when {
                l in private || l.removeSuffix("'s") in private -> "\u0001"
                TOOLS.matches(w) || l in words || l in app -> w
                Regex("\\d{1,3}(?:ms|s|m|h|gb|mb|xp)?").matches(l) || Regex("\\d{4,5}ms").matches(l) -> w
                else -> "\u0001"
            }
        }
        return out.replace(Regex("[^\\p{L}\\p{N}\\p{P}\\p{S}\\p{Zs}\\n\u0001]"), "").replace(Regex("\u0001(?:[\\s,.'\"’:;&+/\\-]*\u0001)*"), "[…]")
    }

    /** Her last jobs, newest first: where each starts in the log. */
    fun jobs(): List<ActivityLog.Entry> = ActivityLog.entries.toList().filter { it.kind == "task" }.takeLast(4).reversed()

    fun text(c: Context, job: ActivityLog.Entry?): String {
        val all = ActivityLog.entries.toList(); val from = all.indexOf(job)
        val apps = AgentService.instance?.launchableApps()?.values.orEmpty() + COMMON_APPS
        val names = Vault.people(c).flatMap { listOf(it.name) + it.ways.values }
        val lines = if (from < 0) emptyList() else listOf(all[from]) + all.drop(from + 1).takeWhile { it.kind != "task" }
        val t0 = lines.firstOrNull()?.time ?: 0L
        val talk = lines.any { (it.kind == "task" && TALK.containsMatchIn(it.text)) || Regex("^(?:type_text|send_message|reply_to_message|recent_notifications|calendar_events|new_contact|list_add)\\b").containsMatchIn(it.text) }
        return "Nova problem report\nNova ${BuildConfig.VERSION_NAME} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} · ${SimpleDateFormat("d MMM HH:mm", Locale.US).format(Date())}\n\n" +
            (if (lines.isEmpty()) "(no job in her log)" else lines.take(60).joinToString("\n") { "+${(it.time - t0) / 1000}s [${it.kind}] ${line(it, talk, apps, names)}" })
    }
    private val COMMON_APPS = listOf("Instagram", "WhatsApp", "YouTube", "TikTok", "Snapchat", "Spotify", "Telegram", "Messenger", "Facebook", "Chrome", "Gmail", "Clock", "Settings", "Netflix", "Discord", "Reddit", "Pinterest", "Twitter")
}
