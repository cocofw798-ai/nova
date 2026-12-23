package com.avenor.nova

import android.Manifest
import android.app.AlarmManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.provider.CalendarContract
import android.provider.CallLog
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Her brief: weather, today's calendar, new messages, missed calls, to-dos and the next alarm in a few lines.
 * Put together on the phone without any AI, so it's quick and no message or calendar text leaves the phone.
 * Only the weather needs internet: Open-Meteo (free, no key) gets a rough spot (about 10 km), nothing else.
 */
object Brief {
    /** "brief me", "give me my morning brief", "how's my day looking", "good morning". */
    val ASK = Regex("^(?:(?:give|tell|read|show) me |do )?(?:the |my |a )?(?:(?:morning|daily|day|quick) )?(?:brief(?:ing)?|rundown)(?: me)?(?: (?:for|of) (?:today|my day|the day))?$|" +
        "^(?:what'?s|what is|how'?s|how is) my day(?: look(?:ing)?)?(?: like)?(?: today)?$|^good ?morning(?:,? nova)?$")

    private const val PREFS = "nova_brief"

    data class Parts(
        val hi: String, val weather: String? = null, val events: List<String>? = null, val messages: List<Pair<String, Int>> = emptyList(),
        val since: String = "", val missed: List<String> = emptyList(), val todo: List<String> = emptyList(), val alarm: String? = null,
        val battery: Int? = null, val tip: String? = null, val dream: String? = null, val reminders: List<String> = emptyList(),
    )

    /** Everything in words; leaves out what isn't there. */
    fun compose(p: Parts): String = buildList {
        add(p.hi)
        p.weather?.let { add(it) }
        p.events?.let { e ->
            add(if (e.isEmpty()) "📅 Nothing left on your calendar today" else "📅 " + e.take(4).joinToString(", ") + if (e.size > 4) " and ${e.size - 4} more" else "")
        }
        if (p.messages.isNotEmpty()) add("💬 New messages since ${p.since}: " + p.messages.take(5).joinToString(", ") { (who, n) -> if (n > 1) "$who ($n)" else who } +
            if (p.messages.size > 5) " and ${p.messages.size - 5} more" else "")
        if (p.missed.isNotEmpty()) add("📞 Missed call${if (p.missed.size == 1) "" else "s"}: " + p.missed.distinct().take(4).joinToString(", "))
        if (p.todo.isNotEmpty()) add("✅ To do: " + p.todo.take(3).joinToString(", ") + if (p.todo.size > 3) " and ${p.todo.size - 3} more" else "")
        if (p.reminders.isNotEmpty()) add("🔔 I'll remind you: " + p.reminders.take(4).joinToString(", ") + if (p.reminders.size > 4) " and ${p.reminders.size - 4} more" else "")
        p.alarm?.let { add("⏰ Next alarm: $it") }
        p.battery?.takeIf { it <= 30 }?.let { add("🔋 Battery is at $it%, charge me soon") }
        p.dream?.let { add(it) }
        p.tip?.let { add(it) }
    }.joinToString("\n")

    /** Gathers and writes the brief. Uses the internet for the weather, so never on the main thread. */
    fun text(c: Context, hi: String = hello(c)): String {
        val prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        // Since her last brief, but at most 12 hours back.
        val since = maxOf(prefs.getLong("last", 0L), now - 12 * 3_600_000L)
        val place = runCatching { spot(c) }.getOrNull()
        val weather = place?.let { (lat, lon) -> runCatching { weatherAt(lat, lon) }.getOrNull() }
        val out = compose(Parts(
            hi = hi,
            weather = weather,
            events = runCatching { eventsLeft(c) }.getOrNull(),
            messages = messagesFrom(Notifications.items(), since),
            since = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(since)),
            missed = runCatching { missed(c, since) }.getOrDefault(emptyList()),
            todo = runCatching { Lists.all(c).entries.firstOrNull { it.key in setOf("todo", "to do", "to-do") }?.value?.filter { !it.done }?.map { it.text } }.getOrNull().orEmpty(),
            reminders = runCatching { Reminders.today(c) }.getOrDefault(emptyList()),
            alarm = nextAlarm(c),
            battery = runCatching { Stats.battery(c).percent }.getOrNull(),
            dream = if (Dreams.lastNight(c) && Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 4..11)
                "💤 I dreamed last night (ask me about it)" + (Goals.current(c)?.let { ". My goal: ${it.words()}" } ?: "") else null,
            tip = when {
                place == null -> "🌦 Tell me \"I live in\" and your city, and I'll add the weather."
                weather == null -> "🌦 No weather this time, the weather service didn't answer."
                else -> null
            },
        ))
        prefs.edit().putLong("last", now).apply()
        return out
    }

    /** Already had one since 4 this morning. */
    fun givenThisMorning(c: Context): Boolean = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("last", 0L) >=
        Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 4); set(Calendar.MINUTE, 0) }.timeInMillis

    private fun name(c: Context) = Memory.facts(c).firstNotNullOfOrNull { Regex("(?i)\\bname is (\\p{L}+)").find(it.text)?.groupValues?.get(1) }

    fun hello(c: Context): String {
        val part = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) { in 4..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" }
        return part + (name(c)?.let { " $it" } ?: "") + "! Here's your brief:"
    }

    // ---------- What's in it ----------

    /** People (or chats) with new messages, newest first, and how many each. Only apps you can answer from: real messages. */
    internal fun messagesFrom(items: List<Notifications.Item>, since: Long): List<Pair<String, Int>> =
        items.filter { it.canReply && it.time >= since }
            .groupBy { it.title.ifBlank { it.app }.trim().take(30) }.map { (who, l) -> who to l.distinctBy { it.text }.size }

    private fun has(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    /** Today's events that aren't over yet; null when she may not read the calendar. */
    private fun eventsLeft(c: Context): List<String>? {
        if (!has(c, Manifest.permission.READ_CALENDAR)) return null
        val end = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59) }.timeInMillis
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, System.currentTimeMillis()); ContentUris.appendId(it, end) }.build()
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        val out = ArrayList<String>()
        c.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY),
            null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { q ->
            while (q.moveToNext() && out.size < 20) out.add((if (q.getInt(2) == 1) "all day" else fmt.format(Date(q.getLong(1)))) + " " + (q.getString(0) ?: "(no title)").take(40))
        }
        return out
    }

    private fun missed(c: Context, since: Long): List<String> {
        if (!has(c, Manifest.permission.READ_CALL_LOG)) return emptyList()
        val out = ArrayList<String>()
        c.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER),
            "${CallLog.Calls.TYPE} = ? AND ${CallLog.Calls.DATE} >= ?", arrayOf("${CallLog.Calls.MISSED_TYPE}", "$since"), "${CallLog.Calls.DATE} DESC")?.use { q ->
            while (q.moveToNext() && out.size < 10) out.add(q.getString(0)?.takeIf { it.isNotBlank() } ?: q.getString(1).orEmpty().ifBlank { "unknown number" })
        }
        return out
    }

    /** The next alarm if it rings within a day. */
    private fun nextAlarm(c: Context): String? {
        val at = runCatching { (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).nextAlarmClock?.triggerTime }.getOrNull() ?: return null
        if (at - System.currentTimeMillis() !in 0..86_400_000L) return null
        return SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(at))
    }

    // ---------- Weather ----------

    /** The city in what she knows about the user ("Lives in Amsterdam"). */
    internal fun cityIn(facts: List<String>): String? = facts.asReversed().firstNotNullOfOrNull { f ->
        Regex("(?i)\\b(?:lives?|living|based|home ?town is|(?:home )?city is|lives? now)\\s+(?:in |near )?((?-i:\\p{Lu})[\\p{L}'’-]+(?:[ -](?-i:\\p{Lu})[\\p{L}'’-]+){0,2})").find(f)?.groupValues?.get(1)
    }

    private fun round(d: Double) = Math.round(d * 10) / 10.0 // about 10 km: enough for weather, not for finding a house

    /** Where to look up the weather: the phone's last known spot, else the user's city. Rough on purpose. */
    @Suppress("MissingPermission")
    private fun spot(c: Context): Pair<Double, Double>? {
        val prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun keep(lat: Double, lon: Double, of: String) = (round(lat) to round(lon)).also { (a, b) -> prefs.edit().putString("spot", "$a,$b").putString("spot_of", of).apply() }
        if (has(c, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            val lm = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            lm.allProviders.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
                ?.let { return keep(it.latitude, it.longitude, "phone") }
        }
        val city = cityIn(Memory.facts(c).map { it.text })
        val saved = prefs.getString("spot", null)?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 }
        // From the last brief: the phone's spot is hidden while she runs in the background.
        if (saved != null && (city == null || prefs.getString("spot_of", "") in setOf("phone", city))) return saved[0] to saved[1]
        if (city == null) return null
        val r = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=1&format=json&name=" + URLEncoder.encode(city, "UTF-8")))
            .optJSONArray("results")?.optJSONObject(0) ?: return null
        return keep(r.getDouble("latitude"), r.getDouble("longitude"), city)
    }

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 4000; conn.readTimeout = 5000
        try {
            if (conn.responseCode != 200) throw java.io.IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().readText()
        } finally { conn.disconnect() }
    }

    internal fun weatherAt(lat: Double, lon: Double): String? = weatherLine(JSONObject(get(
        "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=1")))

    /** "🌧 8° now, rain, 6° to 11° today, 80% chance of rain". */
    internal fun weatherLine(j: JSONObject): String? {
        val now = j.optJSONObject("current") ?: return null
        val day = j.optJSONObject("daily")
        fun first(k: String) = day?.optJSONArray(k)?.let { if (it.length() == 0 || it.isNull(0)) null else it.getDouble(0) }
        fun deg(d: Double) = "${Math.round(d)}°"
        val (icon, sky) = sky(now.optInt("weather_code", -1))
        val lo = first("temperature_2m_min"); val hi = first("temperature_2m_max")
        val wet = first("precipitation_probability_max")?.toInt()
        return "$icon ${deg(now.getDouble("temperature_2m"))} now, $sky" + (if (lo != null && hi != null) ", ${deg(lo)} to ${deg(hi)} today" else "") +
            (if (wet != null && wet >= 30) ", $wet% chance of rain" + (if (wet >= 60) " ☂" else "") else "")
    }

    /** The World Meteorological Organization's weather numbers in words. */
    private fun sky(code: Int): Pair<String, String> = when (code) {
        0 -> "☀️" to "clear"; 1, 2 -> "🌤" to "partly cloudy"; 3 -> "☁️" to "cloudy"; 45, 48 -> "🌫" to "foggy"
        in 51..57 -> "🌦" to "drizzle"; in 61..67, in 80..82 -> "🌧" to "rain"; in 71..77, 85, 86 -> "🌨" to "snow"; in 95..99 -> "⛈" to "thunderstorm"
        else -> "🌡" to "weather unclear"
    }
}
