package com.avenor.nova

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import com.avenor.nova.DeskWords.Do

/**
 * Jobs with your own people, appointments, reminders and calls, done by hand: she looks it up on the phone and does it. No AI, no internet,
 * and nothing about anybody leaves the phone. (Her AIs took up to two minutes for these, and one of them once looked a friend up on the
 * internet and made up where they live.) What she can't find without doubt isn't hers: then it's null, and an AI reads it as before.
 */
object Desk {
    /** What has to be done, and [why] when that depended on something ("Your battery is at 43%."). No [hands]: [why] is all there is to say. */
    class Found(val hands: List<Pair<String, Smarts.Hand>>, val why: String = "")
    /** What she said about it, how to undo it, and what undo can't take away. */
    class Did(val said: String, val back: List<Pair<String, Smarts.Hand>> = emptyList(), val stays: List<String> = emptyList())

    private val LOOKS = setOf(Do.Number, Do.Address, Do.Map, Do.When, Do.Long, Do.Where, Do.Free, Do.Day, Do.Next, Do.Between, Do.Caller, Do.Missed, Do.Build, Do.Model, Do.Android)
    /** Only looks something up: nothing to undo afterwards. */
    fun looks(j: DeskWords.Job) = j.what in LOOKS

    /** Who and what there is right now, for her own brain. */
    @Volatile var known: DeskWords.Around? = null; private set
    fun around(c: Context): DeskWords.Around { val now = System.currentTimeMillis()
        return DeskWords.Around(PhoneData.people(c), PhoneData.agenda(c, now - 43_200_000L, now + 14 * 86_400_000L).orEmpty().map { it.title }.distinct(), Reminders.all(c).map { it.text }).also { known = it } }

    fun hands(c: Context, said: String): Found? {
        val j = DeskWords.parse(said) ?: return null
        fun one(x: DeskWords.Job) = Found(listOf(said to Smarts.Hand.Errand(x)))
        fun contact(nr: String, why: String) = Found(listOf("save ${j.who} with the number $nr" to Smarts.Hand.Contact(j.who, nr)), why)
        val who = if (j.who.isEmpty() || j.what in setOf(Do.If, Do.SaveCaller, Do.EventNumber)) null else person(c, j.who) ?: return null
        return when (j.what) {
            Do.If -> choose(c, j)
            Do.SaveCaller -> { val r = PhoneData.rings(c)?.firstOrNull { it.number.isNotEmpty() } ?: return null
                if (r.name.isNotEmpty() && PhoneData.knows(c, r.number) == true) Found(emptyList(), "The last one who called is ${r.name} (${r.number}), and they're in your contacts already.") else contact(r.number, "") }
            Do.EventNumber -> { val e = events(c, j.day)?.filter { DeskWords.fits(j.about, it.title) || DeskWords.fits(j.about, it.note) } ?: return null
                val nr = e.flatMap { x -> PHONE.findAll("${x.title}\n${x.place}\n${x.note}").map { it.value.trim() } }.filter { it.count(Char::isDigit) in 8..15 }.distinctBy { it.filter(Char::isDigit) }.singleOrNull() ?: return null; contact(nr, "") }
            Do.Number -> if (PhoneData.numberOf(c, who!!)?.second.isNullOrEmpty()) null else one(j.copy(who = who))
            Do.NumberNote, Do.NumberList -> if (PhoneData.numberOf(c, who!!)?.second?.size != 1) null else one(j.copy(who = who))
            Do.Address, Do.Map -> if (PhoneData.addresses(c, who!!).isEmpty()) Found(emptyList(), "There's no address with $who in your contacts.") else one(j.copy(who = who))
            Do.DropReminder -> notes(c, j.about).singleOrNull()?.let { one(j) }
            Do.When, Do.Long, Do.Where, Do.Alarm, Do.Remind -> event(c, j.about, j.day)?.let { one(j) }
            Do.Between -> if (event(c, j.about, j.day) == null || event(c, j.more, j.day) == null) null else one(j)
            Do.Free -> if (j.about.isEmpty()) events(c, j.day)?.let { one(j) } else event(c, j.about, j.day)?.takeIf { !it.allDay && it.end > it.begin }?.let { one(j) }
            Do.Day, Do.Next, Do.RemindAll -> events(c, j.day)?.let { one(j) }
            Do.People -> events(c, j.day)?.takeIf { names(c, it).isNotEmpty() }?.let { one(j) }
            Do.Caller, Do.Missed -> PhoneData.rings(c)?.let { one(j) }
            Do.NewList -> one(j)
            Do.DropContact -> null
            Do.Build, Do.Model, Do.Android -> one(j)
        }
    }

    /** The one contact who's called that. */
    private fun person(c: Context, who: String): String? = PhoneData.called(c, who)?.distinct()?.let { l -> l.singleOrNull() ?: l.singleOrNull { it.equals(who, true) } }
    private fun notes(c: Context, about: String) = Reminders.all(c).filter { DeskWords.fits(about, it.text) }
    private val PHONE = Regex("\\+?\\d[\\d ()/-]{6,17}\\d")

    // ---------- The calendar ----------

    private fun midnight(plus: Int = 0) = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); add(Calendar.DAY_OF_YEAR, plus) }.timeInMillis
    /** How many days from now "tomorrow" or "friday" is. */
    private fun ahead(day: String): Int = when (day) { "today", "" -> 0; "tomorrow" -> 1; else -> ((AlarmDays.dayNumber(day) ?: 1) - Calendar.getInstance().get(Calendar.DAY_OF_WEEK) + 7) % 7 }
    /** Everything on that day, or in the next two weeks when no day was said. */
    private fun events(c: Context, day: String): List<PhoneData.Event>? { val from = midnight(ahead(day)); val to = if (day.isEmpty()) midnight(14) else midnight(ahead(day) + 1)
        // (An appointment that takes all day is kept in Greenwich time: tomorrow's can look like it starts today.)
        return PhoneData.agenda(c, from, to - 1)?.filter { e -> if (e.allDay) utcDay(e.begin) in from until to else e.begin in from until to } }
    private fun utcDay(t: Long): Long { val u = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = t }; return Calendar.getInstance().apply { clear(); set(u.get(Calendar.YEAR), u.get(Calendar.MONTH), u.get(Calendar.DAY_OF_MONTH)) }.timeInMillis }
    /** The first appointment that fits and isn't over yet. */
    private fun event(c: Context, about: String, day: String): PhoneData.Event? = events(c, day)?.filter { DeskWords.fits(about, it.title) }?.let { l -> l.firstOrNull { it.allDay || it.end > System.currentTimeMillis() } ?: l.lastOrNull().takeIf { day == "today" } }

    private fun hm(t: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))
    private fun at(e: PhoneData.Event) = if (e.allDay) onDay(utcDay(e.begin)) + ", all day" else Reminders.words(Reminders.Reminder(0, "", e.begin, ""))
    private fun onDay(t: Long) = when (Math.round((t - midnight()) / 86_400_000.0).toInt()) { 0 -> "today"; 1 -> "tomorrow"; in 2..6 -> "on " + SimpleDateFormat("EEEE", Locale.getDefault()).format(Date(t)); else -> "on " + SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(t)) }
    private fun day(j: DeskWords.Job) = onDay(midnight(ahead(j.day)) + 1)
    /** "1 hour and 25 minutes (85 minutes)". */
    internal fun lasts(ms: Long): String { val m = Math.round(ms / 60_000.0).toInt(); val h = m / 60; val r = m % 60; fun n(x: Int, w: String) = "$x $w" + if (x == 1) "" else "s"
        return if (h == 0) n(r, "minute") else if (r == 0) n(h, "hour") else "${n(h, "hour")} and ${n(r, "minute")} ($m minutes)" }
    /** Who you're meeting: the names after "with", or a contact who's in the title. */
    private fun names(c: Context, l: List<PhoneData.Event>): List<String> = l.flatMap { e -> Regex("\\bwith ((?:\\p{Lu}[\\p{L}'-]+)(?: \\p{Lu}[\\p{L}'-]+)*(?:(?:, | and |, and )(?:\\p{Lu}[\\p{L}'-]+)(?: \\p{Lu}[\\p{L}'-]+)*)*)").find(e.title)?.groupValues?.get(1)?.split(Regex(", and |, | and ")) ?: listOfNotNull(PhoneData.mentioned(c, e.title)) }.distinct()

    /** "If my battery is under 50% … otherwise …": looks how it is, and gives back the half that counts. */
    private fun choose(c: Context, j: DeskWords.Job): Found? {
        val (yes, why) = when (val q = j.cond ?: return null) {
            is DeskWords.Cond.Battery -> Stats.battery(c).percent.let { p -> (if (q.under) p < q.percent else p > q.percent) to "Your battery is at $p%." }
            is DeskWords.Cond.Busy -> { val from = midnight(ahead(q.day)) + q.minute * 60_000L; val hit = events(c, q.day)?.filter { e -> !e.allDay && if (q.before) e.begin < from else e.end > from && e.begin >= from - 60_000 } ?: return null
                val what = "${if (q.before) "before" else "after"} ${hm(from)} ${onDay(from)}"; hit.isNotEmpty() to if (hit.isEmpty()) "You have nothing $what." else "You have ${hit[0].title} at ${hm(hit[0].begin)} ${onDay(from)}." }
            is DeskWords.Cond.Known -> { val there = PhoneData.called(c, q.who) ?: return null
                return if (there.any { it.equals(q.who, true) }) Found(emptyList(), "Yes, ${there.first { it.equals(q.who, true) }} is in your contacts already, so I left them as they are.")
                    else if (there.isNotEmpty()) null else Smarts.handParts(j.items[1])?.let { Found(it, "${q.who} wasn't in there yet.") } }
        }
        val both = j.items.map { x -> Smarts.handParts(x) ?: return null }
        return Found(if (yes) both[0] else both[1], why)
    }

    // ---------- Doing it ----------

    suspend fun run(svc: AgentService, j: DeskWords.Job): Did? = withContext(Dispatchers.IO) { runCatching { doIt(svc, j) }.onFailure { ActivityLog.log("warn", "Her desk: ${it.message}") }.getOrNull() }

    private suspend fun doIt(c: AgentService, j: DeskWords.Job): Did? {
        val now = System.currentTimeMillis()
        fun numbers() = PhoneData.numberOf(c, j.who)?.second.orEmpty()
        fun say(s: String) = Did(s)
        fun remind(text: String, ms: Long): Pair<String, Pair<String, Smarts.Hand>>? { val id = Reminders.newId(c); val r = Reminders.add(c, JSONObject().put("text", text).put("ms", ms).put("id", id))
            return if (r.startsWith("Reminder set")) r to ("delete the reminder" to Smarts.Hand.Skill("delete_reminder", JSONObject().put("id", id))) else null }
        return when (j.what) {
            Do.Number -> say("${j.who}: ${numbers().ifEmpty { return null }.joinToString(" or ")}")
            Do.Address -> say("${j.who} lives at ${PhoneData.addresses(c, j.who).ifEmpty { return null }.joinToString(" or ")}.")
            Do.Map -> { val a = PhoneData.addresses(c, j.who).firstOrNull() ?: return null
                val i = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val ok = runCatching { c.startActivity(Intent(i).setPackage("com.google.android.apps.maps")) }.isSuccess || runCatching { c.startActivity(i) }.isSuccess
                if (!ok) return null; c.settledScreen(); say("${j.who} lives at $a. There it is, on the map.") }
            Do.When -> event(c, j.about, j.day)?.let { e -> say("${e.title}: ${at(e)}" + (if (e.allDay || e.end <= e.begin) "" else ", until ${hm(e.end)}") + (if (e.place.isEmpty()) "." else ", at ${e.place}.")) }
            Do.Long -> event(c, j.about, j.day)?.let { e -> say(if (e.allDay) "${e.title} is all day." else "${e.title} takes ${lasts(e.end - e.begin)}: from ${hm(e.begin)} to ${hm(e.end)}, ${onDay(e.begin)}.") }
            Do.Where -> event(c, j.about, j.day)?.let { e -> say(if (e.place.isEmpty()) "Your calendar doesn't say where ${e.title} is. It's ${at(e)}." else "${e.title} is at ${e.place}, ${at(e)}.") }
            Do.Between -> { val (a, b) = listOf(event(c, j.about, j.day) ?: return null, event(c, j.more, j.day) ?: return null).sortedBy { it.begin }; if (a.allDay || b.allDay || a.begin == b.begin && a.title == b.title) return null
                say(if (b.begin <= a.end) "None: ${a.title} ends at ${hm(a.end)}, and ${b.title} starts at ${hm(b.begin)}." else "${lasts(b.begin - a.end)}: ${a.title} ends at ${hm(a.end)}, and ${b.title} starts at ${hm(b.begin)}.") }
            Do.Free -> if (j.about.isNotEmpty()) event(c, j.about, j.day)?.let { e -> val next = events(c, "")?.firstOrNull { !it.allDay && it.begin >= e.end && it.begin - e.end < 6 * 3_600_000L }
                say("${e.title} is over at ${hm(e.end)} ${onDay(e.begin)}." + if (next == null) "" else " After that comes ${next.title}, at ${hm(next.begin)}.") } else { val l = events(c, j.day)?.filter { !it.allDay } ?: return null; val e = l.maxByOrNull { it.end }
                say(if (e == null) "There's nothing in your calendar ${day(j)}, so you're free all day." else if (e.end <= now) "You're free now: your last appointment, ${e.title}, was over at ${hm(e.end)}." else "From ${hm(e.end)} ${day(j)}, that's when ${e.title} is over.") }
            Do.Day -> { val l = events(c, j.day) ?: return null
                say(if (l.isEmpty()) "There's nothing in your calendar ${day(j)}." else "${day(j).removePrefix("on ").replaceFirstChar { it.uppercase() }} you have:\n" + l.joinToString("\n") { e -> "• " + (if (e.allDay) "all day" else hm(e.begin) + "–" + hm(e.end)) + "  ${e.title}" + if (e.place.isEmpty()) "" else " @ ${e.place}" }) }
            Do.Next -> { val e = events(c, "")?.firstOrNull { !it.allDay && it.begin > now } ?: return say("There's nothing in your calendar for the next two weeks."); say("${e.title}, ${at(e)}" + if (e.place.isEmpty()) "." else ", at ${e.place}.") }
            Do.Alarm -> { val e = event(c, j.about, j.day)?.takeIf { !it.allDay } ?: return null; val t = e.begin - j.mins * 60_000L
                if (t <= now) return say("${e.title} is ${at(e)}, so ${lasts(j.mins * 60_000L)} before that is already over. I didn't set an alarm.")
                val days = Math.round((midnight(0).let { m -> t - m }) / 86_400_000.0 - 0.5).toInt(); if (days > 6) return null
                val cal = Calendar.getInstance().apply { timeInMillis = t }; val on = when (days) { 0 -> "today"; 1 -> "tomorrow"; else -> AlarmDays.name(cal.get(Calendar.DAY_OF_WEEK)).lowercase() }
                val r = Skills.run(c, "set_alarm", JSONObject().put("hour", cal.get(Calendar.HOUR_OF_DAY)).put("minute", cal.get(Calendar.MINUTE)).put("day", on).put("label", e.title))
                if (!r.startsWith("Alarm set")) null else Did("$r ${e.title} is at ${hm(e.begin)}.", stays = listOf("the alarm")) }
            Do.Remind -> { val e = event(c, j.about, j.day)?.takeIf { !it.allDay } ?: return null; val t = e.begin - j.mins * 60_000L
                if (t <= now) return say("${e.title} is ${at(e)}, so ${lasts(j.mins * 60_000L)} before that is already over. I didn't set a reminder.")
                remind("${e.title} at ${hm(e.begin)}", t)?.let { (r, b) -> Did(r, listOf(b)) } }
            Do.RemindAll -> { val l = events(c, j.day)?.filter { !it.allDay && it.begin - j.mins * 60_000L > now } ?: return null
                if (l.isEmpty()) return say("There's nothing in your calendar ${day(j)} that I can still remind you of.")
                val did = l.map { e -> (e to remind("${e.title} at ${hm(e.begin)}", e.begin - j.mins * 60_000L)) }; if (did.any { it.second == null }) return null
                Did((if (l.size == 1) "1 reminder" else "${l.size} reminders") + " set for ${day(j).removePrefix("on ")}, ${lasts(j.mins * 60_000L)} before each: " + l.joinToString(", ") { "${it.title} (${hm(it.begin - j.mins * 60_000L)})" } + ".", did.mapNotNull { it.second?.second }) }
            Do.DropReminder -> { val r = notes(c, j.about).singleOrNull() ?: return null; Reminders.delete(c, r.id); Did("Deleted the reminder: ${r.text} (it was ${Reminders.words(r)}).", listOf("set the reminder again" to Smarts.Hand.Skill("set_reminder", Reminders.args(r)))) }
            Do.Caller -> { val r = PhoneData.rings(c) ?: return null; say(r.firstOrNull()?.let { x -> "${name(c, x)}, ${ago(x.at)}" + if (x.missed) ". You missed that one." else "." } ?: "Nobody called lately.") }
            Do.Missed -> { val r = PhoneData.rings(c)?.filter { it.missed && now - it.at < 3 * 86_400_000L } ?: return null
                say(if (r.isEmpty()) "No missed calls in the last few days." else if (r.size == 1) "${name(c, r[0])}, ${ago(r[0].at)}." else "You missed ${r.size} calls:\n" + r.take(6).joinToString("\n") { "• ${name(c, it)}, ${ago(it.at)}" }) }
            Do.People -> { val n = names(c, events(c, j.day) ?: return null).ifEmpty { return null }; Did(Lists.add(c, j.about, n.joinToString("\n")), stays = listOf("the list")) }
            Do.NewList -> Did(Lists.add(c, j.about, j.items.joinToString("\n")), stays = listOf("the list"))
            Do.NumberList -> Did(Lists.add(c, j.about, "${j.who}: ${numbers().singleOrNull() ?: return null}"), stays = listOf("what I put on the list"))
            Do.NumberNote -> { val w = Reminders.parse("remind me to call ${j.more.replace(Regex("(?i)^for "), "")}")?.takeIf { it.text.equals("Call", true) && it.days.isEmpty() } ?: return null
                remind("Call ${j.who}: ${numbers().singleOrNull() ?: return null}", w.at)?.let { (r, b) -> Did(r, listOf(b)) } }
            Do.Build -> say("Build number: ${Build.DISPLAY}" + if (Build.DISPLAY.contains(Build.ID)) "." else " (${Build.ID}).")
            Do.Model -> say("This is a ${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}.")
            Do.Android -> say("Android ${Build.VERSION.RELEASE}, with the security update of ${Build.VERSION.SECURITY_PATCH}.")
            else -> null
        }
    }
    private fun name(c: Context, r: PhoneData.Ring) = r.name.ifEmpty { r.number.ifEmpty { "A hidden number" } }
    private fun ago(t: Long): String { val m = (System.currentTimeMillis() - t) / 60_000; return if (m < 1) "just now" else if (m < 60) "$m minute${if (m == 1L) "" else "s"} ago" else (if (t >= midnight()) "today" else if (t >= midnight(-1)) "yesterday" else SimpleDateFormat("EEEE", Locale.getDefault()).format(Date(t))) + " at ${hm(t)}" }
}
