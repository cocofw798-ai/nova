package com.avenor.nova

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.os.storage.StorageManager
import java.util.Calendar

/**
 * How long you were in which app, and what takes up the space. Counted on the phone, answered without any AI.
 * Needs Android's "usage access" (⚙ → App use); without it she only knows how big the apps themselves are.
 */
object Usage {
    fun allowed(c: Context): Boolean = runCatching {
        val ops = c.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)
    const val NEEDS = "I can't see that yet. Open ⚙ → App use → Allow, then switch on Nova in the list. I only count minutes and sizes, never what you do in an app."

    // ---------- Screen time ----------

    /** [kind] 1: this app came to the front, 0: it left, 2: the screen went off. */
    data class E(val t: Long, val pkg: String, val kind: Int, val page: String = "")

    /** Milliseconds in front of you per app, between [from] and [to]. */
    internal fun sum(events: List<E>, from: Long, to: Long): Map<String, Long> {
        val out = HashMap<String, Long>(); var cur: String? = null; var page = ""; var since = from; var any = false
        fun close(t: Long) { cur?.let { out[it] = (out[it] ?: 0L) + (t - since).coerceAtLeast(0) }; cur = null }
        for (e in events) {
            when (e.kind) {
                1 -> { if (cur != e.pkg) { close(e.t); cur = e.pkg; since = e.t }; page = e.page }
                0 -> if (cur == e.pkg) { if (page == e.page) close(e.t) /* else: another page of the same app is already in front */ } else if (!any) { cur = e.pkg; since = from; close(e.t) } // was already open when the day began
                else -> close(e.t)
            }
            any = true
        }
        close(to)
        return out.filterValues { it > 0 }
    }

    private fun times(c: Context, from: Long, to: Long): Map<String, Long> {
        val q = c.getSystemService(UsageStatsManager::class.java).queryEvents(from, to) ?: return emptyMap()
        val l = ArrayList<E>(); val e = UsageEvents.Event()
        while (q.hasNextEvent()) {
            q.getNextEvent(e)
            val k = when (e.eventType) { UsageEvents.Event.MOVE_TO_FOREGROUND -> 1; UsageEvents.Event.MOVE_TO_BACKGROUND -> 0; 16, 17, 26 -> 2 /* screen off, locked, phone off */; else -> continue }
            l.add(E(e.timeStamp, e.packageName.orEmpty(), k, e.className.orEmpty()))
        }
        // A home screen isn't an app, Samsung's nor hers. (Android's Settings calls itself one too, but that one counts.)
        val home = c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).map { it.activityInfo.packageName }.filter { it != "com.android.settings" }.toSet() + "com.android.systemui"
        return sum(l, from, to).filterKeys { it !in home }
    }

    /** When you opened which app, in the last [days] days. Only for the three windows on her home screen; it stays on the phone. */
    internal fun opens(c: Context, days: Int, now: Long = System.currentTimeMillis()): List<Pair<String, Long>> = if (!allowed(c)) emptyList() else runCatching {
        val q = c.getSystemService(UsageStatsManager::class.java).queryEvents(now - days * 86_400_000L, now) ?: return emptyList()
        val l = ArrayList<Pair<String, Long>>(); val e = UsageEvents.Event(); var last = ""
        while (q.hasNextEvent()) { q.getNextEvent(e); if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) { if (e.packageName != last) l.add(e.packageName to e.timeStamp); last = e.packageName } }
        l
    }.getOrDefault(emptyList())

    /** The app you used most today, and for how many minutes. Null when she can't see that. Apps that are nobody's business don't count. */
    fun top(c: Context): Pair<String, Int>? = runCatching {
        if (!allowed(c)) return null
        val now = System.currentTimeMillis(); val day = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0) }.timeInMillis
        times(c, day, now).entries.sortedByDescending { it.value }.map { Triple(label(c, it.key), it.key, (it.value / 60_000).toInt()) }.firstOrNull { it.second != c.packageName }?.takeIf { !Explore.off(it.first, it.second) }?.let { it.first to it.third }
    }.getOrNull()

    fun length(ms: Long): String { val m = (ms + 30_000) / 60_000; return when { m < 1 -> "less than a minute"; m < 60 -> "$m min"; m % 60 == 0L -> "${m / 60} h"; else -> "${m / 60} h ${m % 60} min" } }
    private fun label(c: Context, pkg: String) = runCatching { c.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg.substringAfterLast('.'))
    private fun apps(c: Context) = c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }

    private const val WHEN = "(?: (today|yesterday|this week|in the last week|so far today))?"
    private val APP = Regex("^how (?:long|much time) (?:was|have|did|do|am) i (?:already )?(?:been |spend |spent |use |used |be )?(?:on |in |using |with )?(?:the |my )?([\\p{L}\\p{N}&+. ]{2,30}?)$WHEN$")
    private val ALL = Regex("^(?:what'?s|what is|what was|show(?: me)?|tell me|how much is|how is|how'?s) (?:my )?screen ?time$WHEN$|^(?:my )?screen ?time$WHEN$|^which apps? (?:do|did|have) i use(?:d)? (?:the )?most$WHEN$")
    private val SIZE = Regex("^(?:which|what) apps? (?:takes?|uses?|is taking|are taking|is using|are using)(?: up)? (?:the )?most (?:space|storage|room)(?: on (?:my|this) phone)?$|^(?:what'?s|what is|what are|show(?: me)?) (?:my |the )?(?:biggest|largest) apps?(?: on (?:my|this) phone)?$|" +
        "^what'?s (?:taking up|using|eating)(?: all| up)?(?: all)?(?: of)? my (?:space|storage)$")

    /** Something she can count herself? ([t] in small letters.) */
    fun isAsk(t: String) = SIZE.matches(t) || ALL.matches(t) || APP.matches(t)

    /** The answer, or null when it's about something else after all ("how long did I sleep"). */
    fun answer(c: Context, t: String): String? {
        if (SIZE.matches(t)) return "Your biggest apps:\n" + biggest(c, 6).joinToString("\n") { "• ${it.name}: ${mb(it.bytes)}" } +
            if (allowed(c)) "" else "\nThat's only the apps themselves. Their photos, videos and downloads come on top: allow ⚙ → App use and I'll count those too."
        val app = APP.find(t); val g = app?.groupValues ?: (ALL.find(t) ?: return null).groupValues
        val name = app?.let { g[1].trim() }?.takeIf { it !in setOf("phone", "it", "screen") }
        val pkgs = if (name == null) null else apps(c).let { l -> AppMatch.find(name, l.map { c.packageManager.getApplicationLabel(it).toString() }).takeIf { it >= 0 }?.let { l[it].packageName } } ?: return null
        if (!allowed(c)) return NEEDS
        val w = g.drop(if (app != null) 2 else 1).firstOrNull { it.isNotEmpty() }.orEmpty()
        val day = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val now = System.currentTimeMillis()
        val (from, to, said) = when { w == "yesterday" -> Triple(day.timeInMillis - 86_400_000L, day.timeInMillis, "yesterday"); "week" in w -> Triple(day.timeInMillis - 6 * 86_400_000L, now, "in the last 7 days"); else -> Triple(day.timeInMillis, now, "today") }
        val all = times(c, from, to); val total = all.values.sum()
        if (pkgs != null) return (all[pkgs] ?: 0L).let { ms -> if (ms < 30_000) "You weren't on ${label(c, pkgs)} $said." else "${label(c, pkgs)} $said: ${length(ms)}. Your whole phone: ${length(total)}." }
        if (total < 60_000) return "Hardly anything $said."
        return "Your screen time $said: ${length(total)}\n" + all.entries.sortedByDescending { it.value }.filter { it.value >= 60_000 }.take(5).joinToString("\n") { "• ${label(c, it.key)}: ${length(it.value)}" }
    }

    /** For her AI, when the question is bigger than one she counts by hand. */
    fun tool(c: Context, days: Int): String {
        if (!allowed(c)) return "Not allowed yet. Tell the user: $NEEDS"
        val now = System.currentTimeMillis(); val d = days.coerceIn(1, 7)
        val from = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }.timeInMillis - (d - 1) * 86_400_000L
        val all = times(c, from, now)
        return "Screen time ${if (d == 1) "today" else "in the last $d days"}: ${length(all.values.sum())}\n" + all.entries.sortedByDescending { it.value }.take(12).joinToString("\n") { "- ${label(c, it.key)}: ${length(it.value)}" }
    }

    // ---------- Space ----------

    data class Size(val pkg: String, val name: String, val bytes: Long, val own: Boolean)
    fun mb(b: Long): String = when { b >= 1_000_000_000L -> "%.1f GB".format(java.util.Locale.US, b / 1e9); b >= 1_000_000L -> "${b / 1_000_000} MB"; else -> "less than 1 MB" }

    /** Biggest first: with everything in them when she may see that, else only the app itself. [Size.own]: the user installed it. */
    fun biggest(c: Context, n: Int): List<Size> {
        val real = allowed(c); val st = c.getSystemService(StorageStatsManager::class.java)
        return apps(c).map { ai ->
            val full = if (real) runCatching { st.queryStatsForPackage(StorageManager.UUID_DEFAULT, ai.packageName, Process.myUserHandle()).let { it.appBytes + it.dataBytes } }.getOrNull() else null
            Size(ai.packageName, c.packageManager.getApplicationLabel(ai).toString(), full ?: (listOfNotNull(ai.sourceDir) + (ai.splitSourceDirs?.toList() ?: emptyList())).sumOf { runCatching { java.io.File(it).length() }.getOrDefault(0L) },
                ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0)
        }.sortedByDescending { it.bytes }.take(n)
    }
}
