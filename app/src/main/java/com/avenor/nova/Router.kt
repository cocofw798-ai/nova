package com.avenor.nova

import android.content.Context
import org.json.JSONObject

/**
 * Nova's sense of which AI to use. For every AI she keeps a small scorecard: how much of today's
 * free use is left, how fast it has answered lately and how often it failed. She always picks the
 * best one, saves the scarce ones for when the others are out, and learns the real daily limits
 * (a "limit reached" means: used up until tomorrow).
 */
object Router {

    /** What we know up front: a rough free daily budget (requests) and a typical answer time (ms). Learned from real use after that. */
    data class Known(val budget: Int, val ms: Long)
    val KNOWN = mapOf(
        "nvidia" to Known(1500, 2500),
        "groq" to Known(100, 900),
        "gemini" to Known(400, 2000),
        "sambanova" to Known(60, 1800),   // 20 a day per model, several models
        "openrouter" to Known(50, 3500),
    )

    class Card(var day: Int, var used: Int, var budget: Int, var ms: Double, var fail: Double, var outToday: Boolean = false)

    private val cards = java.util.concurrent.ConcurrentHashMap<String, Card>()
    @Volatile private var ctx: Context? = null
    @Volatile private var loaded = false

    /** Days count from midnight Pacific time, when most free limits reset. */
    internal var today: () -> Int = {
        val c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("America/Los_Angeles"))
        c.get(java.util.Calendar.YEAR) * 1000 + c.get(java.util.Calendar.DAY_OF_YEAR)
    }

    fun init(c: Context) {
        ctx = c.applicationContext
        if (loaded) return
        loaded = true
        runCatching {
            val j = JSONObject(c.getSharedPreferences("nova", Context.MODE_PRIVATE).getString("router", "{}") ?: "{}")
            j.keys().forEach { id ->
                val o = j.getJSONObject(id)
                cards[id] = Card(o.optInt("day"), o.optInt("used"), o.optInt("budget"), o.optDouble("ms"), o.optDouble("fail"), o.optBoolean("out"))
            }
        }
    }

    private fun save() {
        val c = ctx ?: return
        val j = JSONObject()
        cards.forEach { (id, k) ->
            j.put(id, JSONObject().put("day", k.day).put("used", k.used).put("budget", k.budget).put("ms", k.ms).put("fail", k.fail).put("out", k.outToday))
        }
        c.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putString("router", j.toString()).apply()
    }

    private fun card(id: String): Card {
        val k = cards.getOrPut(id) { val kn = KNOWN[id] ?: Known(200, 2500); Card(today(), 0, kn.budget, kn.ms.toDouble(), 0.0) }
        if (k.day != today()) { k.day = today(); k.used = 0; k.outToday = false; k.fail *= 0.5 } // a new day: fresh free use
        return k
    }

    /** The AI that answered last (lit up on the home screen). */
    val active = androidx.compose.runtime.mutableStateOf("")

    /** For the home screen: share of today's free use left, typical answer time, and how often it fails lately. */
    data class Health(val left: Double, val ms: Double, val fail: Double, val used: Int, val out: Boolean)
    fun health(id: String): Health { val k = card(id); return Health(left(id), k.ms, k.fail, k.used, k.outToday) }

    /** After every call to an AI: did it work, and how long did it take. */
    /** When an AI last answered: a job without one since it began was all hers. */
    @Volatile internal var lastCall = 0L
    fun record(id: String, ok: Boolean, ms: Long, why: String? = null) {
        lastCall = System.currentTimeMillis()
        if (ok) active.value = id
        val k = card(id)
        k.used++
        if (ok) task.merge(id, 1, Int::plus)
        k.ms = k.ms * 0.7 + ms.coerceIn(100, 60_000) * 0.3
        k.fail = k.fail * 0.7 + (if (ok) 0.0 else 1.0) * 0.3
        if (ok && k.used > k.budget) k.budget = k.used * 2 // it lets us do more than we thought: the guess was too low
        // "Limit reached" for the day: don't keep knocking until tomorrow.
        if (!ok && why != null && Regex("(?i)limit|quota|exhaust|used up|429|per day|daily").containsMatchIn(why) && k.used >= k.budget / 3) k.outToday = true
        save()
    }

    /** 0..1: how much of today's free use is left. */
    fun left(id: String): Double { val k = card(id); return if (k.outToday) 0.0 else (1.0 - k.used.toDouble() / k.budget).coerceIn(0.0, 1.0) }

    /**
     * Higher is better. What counts most is how many requests are really left today (a service with 1,000
     * left beats one with 40 left, even if both are "half full"), then health, then speed. Gemini gets a
     * small handicap for doing the step-by-step work: it's the only one with eyes, so its free use is kept
     * for looking at the screen and planning.
     */
    fun score(id: String): Double {
        val k = card(id)
        val left = left(id)
        val requestsLeft = if (k.outToday) 0.0 else (k.budget - k.used).coerceAtLeast(0).toDouble()
        val plenty = (requestsLeft / 300.0).coerceIn(0.0, 1.0)
        val speed = (1.0 - (k.ms / 8000.0)).coerceIn(0.0, 1.0)
        val scarce = if (left < 0.15) -1.0 else 0.0 // nearly empty: last resort
        // Gemini's few daily uses are kept for what only it can do (looking at screenshots). Found on the test
        // phone: it drove most tasks while NVIDIA (no daily limit) sat idle after a couple of hiccups.
        val eyes = if (id == "gemini") -0.6 else 0.0
        return plenty * 2.0 + speed * 1.0 - k.fail * 1.2 + scarce + eyes
    }

    // ---------- What she used for the current task (shown in Activity) ----------

    private val task = java.util.concurrent.ConcurrentHashMap<String, Int>()
    fun taskStart() = task.clear()
    /** e.g. "NVIDIA ×5, Gemini ×1". */
    fun taskSummary(label: (String) -> String): String =
        task.entries.sortedByDescending { it.value }.joinToString(", ") { "${label(it.key)} ×${it.value}" }

    /** Requests per AI today, e.g. for Settings: id → count. */
    fun usedToday(ids: List<String>): Map<String, Int> = ids.associateWith { card(it).used }

    /** The AIs that are up, best first; the rest after them, the ones back soonest first. */
    fun rank(drivers: List<String>, up: (String) -> Boolean, backAt: (String) -> Long = { 0L }): List<String> {
        val (ok, down) = drivers.partition { up(it) && !card(it).outToday }
        return ok.sortedByDescending { score(it) } + down.sortedBy { if (card(it).outToday) Long.MAX_VALUE else backAt(it) }
    }

    /** One line about an AI for the check-up. */
    fun describe(id: String): String {
        val k = card(id)
        return if (k.outToday) "used up today" else "${k.used} used today, ~${(left(id) * 100).toInt()}% left, ~${String.format(java.util.Locale.US, "%.1f", k.ms / 1000)}s"
    }

    /** Test hook. */
    internal fun reset() { cards.clear() }
}
