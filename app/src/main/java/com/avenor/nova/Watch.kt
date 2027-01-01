package com.avenor.nova

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.media.AudioDeviceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableIntStateOf
import com.avenor.nova.WatchWords.On
import com.avenor.nova.WatchWords.Plan
import com.avenor.nova.ui.Signs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * "Keep an eye on it for me." You say what to look out for (somebody texting back, a package, getting home, the battery),
 * and when it happens she comes over and tells you, or does what you asked. All of it is noticed on the phone: no AI reads
 * along, and what a message says is never repeated by her.
 */
object Watch {
    /** [armed]: it can happen now. Somebody who is already home has to leave before "when I get home" counts. */
    data class W(val id: Int, val plan: Plan, val made: Long, val lat: Double = 0.0, val lon: Double = 0.0, val armed: Boolean = true, val last: Long = 0L)

    val version = mutableIntStateOf(0)
    private var list: List<W>? = null
    private fun file(c: Context) = File(c.filesDir, "nova_watch.json")
    private const val MONTH = 31 * 86_400_000L

    @Synchronized fun all(c: Context): List<W> = list ?: runCatching {
        JSONArray(file(c).readText()).let { a -> (0 until a.length()).mapNotNull { i -> runCatching { a.getJSONObject(i).let { o ->
            W(o.getInt("id"), Plan(On.valueOf(o.getString("on")), o.optString("who"), o.optString("app"), o.optString("words"), o.optString("place"), o.optInt("percent"), o.optString("task"), o.optString("text"), o.optBoolean("every")),
                o.getLong("made"), o.optDouble("la", 0.0), o.optDouble("lo", 0.0), o.optBoolean("armed", true), o.optLong("last")) } }.getOrNull() } }
    }.getOrDefault(emptyList()).also { list = it }
    @Synchronized private fun save(c: Context, l: List<W>) {
        list = l
        runCatching { file(c).keep(JSONArray().apply { l.forEach { w -> val p = w.plan
            put(JSONObject().put("id", w.id).put("on", p.on.name).put("who", p.who).put("app", p.app).put("words", p.words).put("place", p.place).put("percent", p.percent).put("task", p.task).put("text", p.text).put("every", p.every)
                .put("made", w.made).put("la", w.lat).put("lo", w.lon).put("armed", w.armed).put("last", w.last)) } }.toString()) }
        Handler(Looper.getMainLooper()).post { version.intValue++ }
    }
    @Synchronized private fun change(c: Context, id: Int, f: (W) -> W?) = save(c, all(c).mapNotNull { if (it.id == id) f(it) else it })
    private fun some(c: Context, vararg on: On) = all(c).filter { it.plan.on in on && it.armed }

    // ---------- Asking for it ----------

    /** Said in plain words, saved at once; null when it isn't this. */
    fun byHand(c: Context, said: String): String? {
        val t = said.trim().replace(Regex("(?i)^(?:hey |hi |ok )?nova[,!]? "), "").trimEnd('.', '!', '?', ' ')
        if (WatchWords.LIST.matches(t)) return describe(c)
        if (WatchWords.AGAIN.matches(t)) return all(c).maxByOrNull { it.made }?.takeIf { !it.plan.every && System.currentTimeMillis() - it.made < 10 * 60_000L }?.let { w -> change(c, w.id) { it.copy(plan = it.plan.copy(every = true)) }; "Every time then: when ${WatchWords.event(w.plan)}." }
        WatchWords.STOP.find(t)?.let { m -> return stop(c, m.groupValues[1]) }
        val apps = AgentService.instance?.launchableApps()?.values ?: emptyList<String>()
        return WatchWords.parse(said, apps)?.let { add(c, it) }
    }

    /** From her AI ("keep_watch"): the same, in pieces. */
    fun fromTool(c: Context, a: JSONObject): String {
        fun s(k: String) = a.optString(k).trim().let { if (it == "null") "" else it }
        val on = when (s("event").lowercase().replace(' ', '_')) {
            "message", "text", "reply" -> On.Message; "notification", "words", "notice" -> On.Notice; "package", "parcel", "delivery" -> On.Parcel
            "arrive", "arriving", "arrive_at" -> On.Arrive; "leave", "leaving" -> On.Leave; "battery_below", "battery_low" -> On.Low; "battery_above", "charged", "battery_full" -> On.Full
            "plugged_in", "charging" -> On.Plugged; "unplugged" -> On.Unplugged; "headphones" -> On.Headphones; "open_app", "app_opened" -> On.App
            else -> return "I can watch for: message, notification, package, arrive, leave, battery_below, battery_above, plugged_in, unplugged, headphones, open_app. For a time of day use set_reminder or create_routine."
        }
        val pct = a.optInt("percent", if (on == On.Low) 20 else 100).coerceIn(1, 100)
        if (on in setOf(On.Arrive, On.Leave) && s("place").isEmpty()) return "Which place? Give \"place\"."
        if (on == On.Notice && s("app").isEmpty() && s("words").isEmpty()) return "Give the app or the words to look for."
        var app = s("app")
        if (on == On.App) { val l = AgentService.instance?.launchableApps()?.values?.toList().orEmpty(); app = AppMatch.find(app, l).takeIf { it >= 0 }?.let { l[it] } ?: return "No app called \"$app\" is installed." }
        val words = s("words").let { w -> if (on != On.Parcel) w else if (Regex("(?i)out|way").containsMatchIn(w)) "out" else if (Regex("(?i)deliv|arriv|here").containsMatchIn(w)) "here" else if (Regex("(?i)ship|sent").containsMatchIn(w)) "sent" else "" }
        return add(c, Plan(on, s("who").replace(Regex("(?i)^my "), ""), app, words, s("place").lowercase().replace(Regex("^my "), ""), if (on == On.Low || on == On.Full) pct else 0, s("then"), s("remind"), a.optBoolean("every_time")))
    }

    fun add(c: Context, asked: Plan, now: Long = System.currentTimeMillis()): String {
        if (Vault.secret(asked.task) || Vault.secret(asked.text) || Vault.secret(asked.words)) return Vault.NO_SECRETS
        val bat = Stats.battery(c); val charging = c.getSystemService(BatteryManager::class.java).isCharging
        // "At 80%": up when it's lower now and charging, down otherwise.
        var p = if (asked.either) asked.copy(on = if (bat.percent < asked.percent) On.Full else On.Low, either = false) else asked
        if (p.on == On.Low && bat.percent in 1..p.percent && !p.every && p.task.isEmpty()) return "It's at ${bat.percent}% already!"
        if (p.on == On.Full && bat.percent >= p.percent && charging && !p.every) return "It's at ${bat.percent}% already!"
        val taken = all(c).map { it.id }
        var w = W(generateSequence((now % 1_000_000_000).toInt()) { it + 1 }.first { it !in taken }, p, now) // two in one breath are still two
        var note = ""
        if (p.on == On.Arrive || p.on == On.Leave) {
            val saved = Places.saved(c, p.place)
            if (saved != null) { p = p.copy(place = if (p.place.removePrefix("the ") == saved.name.removePrefix("the ")) p.place else saved.name); w = w.copy(plan = p, lat = saved.lat, lon = saved.lon) }
            else note = " But I don't know where ${p.place} is yet. When you're there, tell me \"remember this place as ${p.place.removePrefix("the ")}\", and it starts to count."
            if (!Places.hasPermission(c)) note += " I also need your location for that: ⚙ Settings → Location reminders → Allow (\"all the time\")."
            else if (!Places.hasBackground(c)) note += " Set location to \"all the time\" in ⚙ Settings, or I only notice while I'm open."
            // Saying "when I get home" while you're home means the next time.
            if (p.on == On.Arrive && saved != null && Places.near(c, saved, 300f)) w = w.copy(armed = false)
        }
        if (p.on == On.Low && bat.percent in 1..p.percent) w = w.copy(armed = false)
        synchronized(this) {
            val same = all(c).filter { it.plan.copy(every = false) == p.copy(every = false) }
            same.forEach { unplace(c, it) }
            val l = (all(c) - same.toSet()).filter { it.plan.every || now - it.made < MONTH }
            if (l.size >= 30) return "I'm already watching 30 things! Take one off first: ask me \"what are you watching for\"."
            save(c, l + w)
        }
        place(c, w)
        ActivityLog.log("info", "Keeping an eye: ${p.on}")
        val ears = if (p.on in setOf(On.Message, On.Notice, On.Parcel) && !Ears.on.value && tip(c)) " Tip: switch on **Better ears** in ⚙ Settings, then I don't miss any." else ""
        val e = WatchWords.event(p)
        return when {
            p.task.isNotEmpty() -> "Saved! When $e, I'll do this: ${p.task.trimEnd('.')}." + if (p.every) " Every time." else " Just once. Say \"every time\" if you always want it."
            p.text.isNotEmpty() -> "Saved! When $e, I'll remind you: ${p.text.trimEnd('.')}."
            else -> "Saved! I'll keep an eye on it and come over when $e 👀"
        } + note + ears
    }
    private fun tip(c: Context): Boolean = c.getSharedPreferences("nova", Context.MODE_PRIVATE).let { p -> val n = p.getInt("ears_tip", 0); if (n < 2) p.edit().putInt("ears_tip", n + 1).apply(); n < 2 }

    fun line(w: W): String = "When ${WatchWords.event(w.plan)}: " + w.plan.task.ifEmpty { w.plan.text.ifEmpty { "I'll come and tell you" } }.replaceFirstChar { it.lowercase() }
    fun describe(c: Context): String = all(c).let { l -> if (l.isEmpty()) "Nothing right now. Ask me something like \"tell me when Sam texts back\" or \"when I get home, turn my sound on\"." else "I'm keeping an eye out:\n" + l.joinToString("\n") { "• ${line(it)}${if (it.plan.every) " (every time)" else ""}" } }
    fun delete(c: Context, id: Int) { all(c).firstOrNull { it.id == id }?.let { unplace(c, it) }; change(c, id) { null } }
    fun stop(c: Context, about: String): String {
        val a = about.trim().lowercase().replace(Regex("^(?:the|my|a|an) "), "").replace(Regex(" (?:to )?(?:texts?|messages?|repl\\w+|text back)$"), "")
        val l = all(c)
        if (l.isEmpty()) return "I'm not watching anything right now."
        val gone = if (a.isEmpty() || a in setOf("it", "that", "this")) listOfNotNull(l.maxByOrNull { it.made }) else if (a in setOf("everything", "all", "anything", "all of them")) l else l.filter { Regex("\\b" + Regex.escape(a)).containsMatchIn(line(it).lowercase()) }
        if (gone.isEmpty()) return "I'm not watching for \"$a\". ${describe(c)}"
        gone.forEach { delete(c, it.id) }
        return if (gone.size == 1) "Okay, I stopped watching: ${WatchWords.event(gone[0].plan)}." else "Okay, I stopped watching ${gone.size} things."
    }

    // ---------- It happened ----------

    /** Everybody's name for the one you mean: "mum" is also Mary, if that's what the vault says. */
    private fun names(c: Context, who: String): List<String> = listOfNotNull(who, Vault.person(c, who)?.name, Vault.person(c, who)?.name?.substringBefore(' ')?.takeIf { it.length > 2 }).distinct() +
        when (Vault.relation(who)) { "mum" -> listOf("mum", "mom", "mam", "mama", "mamma", "moeder"); "dad" -> listOf("dad", "papa", "pap", "daddy", "vader"); else -> emptyList() }

    /** Does this notification belong to what you asked for? Worked out on the phone. [message]: a real message from somebody else. */
    internal fun fits(p: Plan, names: List<String>, app: String, title: String, sender: String, text: String, message: Boolean): Boolean {
        val inApp = p.app.isEmpty() || AppMatch.norm(app).contains(AppMatch.norm(p.app)) || (p.app == "messages" && Regex("(?i)messag|bericht|sms").containsMatchIn(app) && !app.contains("messenger", true))
        return when (p.on) {
            On.Message -> inApp && (sender.isNotEmpty() || !WatchWords.notWriting(text)) && if (p.who.isEmpty()) message else names.any { n -> WatchWords.names(n, sender) || (sender.isEmpty() && WatchWords.names(n, title)) || text.startsWith("$n:", true) }
            // From the app itself, or a shop that writes through your mail.
            On.Notice -> (inApp || (p.app.isNotEmpty() && WatchWords.names(p.app, title))) && (p.words.isEmpty() || "$title $text".contains(p.words, true))
            On.Parcel -> {
                val news = WatchWords.parcel("$app $title $text")
                news != null && !WatchWords.advert("$title $text") && (inApp || "$title $text".contains(p.app, true)) &&
                    // Out for delivery while you were waiting for "on its way" is news too; the other way round it isn't.
                    (p.words.isEmpty() || news == p.words || (p.words == "sent" && news.isNotEmpty()) || (p.words == "out" && news == "here"))
            }
            else -> false
        }
    }

    fun heard(c: Context, app: String, pkg: String, n: Notification, text: String) {
        val l = some(c, On.Message, On.Notice, On.Parcel)
        if (l.isEmpty() || n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY) != 0) return
        val x = n.extras
        @Suppress("DEPRECATION") val last = x.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? android.os.Bundle
        // What you wrote yourself isn't an answer.
        val sender = last?.let { b -> (b.getCharSequence("sender") ?: if (Build.VERSION.SDK_INT >= 28) @Suppress("DEPRECATION") (b.get("sender_person") as? android.app.Person)?.name else null)?.toString() ?: return }.orEmpty()
        val title = (x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: x.getCharSequence(Notification.EXTRA_TITLE))?.toString().orEmpty()
        val whole = text + "\n" + (x.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: "")
        val message = Opinions.isMessage(n)
        for (w in l) if (fits(w.plan, if (w.plan.who.isEmpty()) emptyList() else names(c, w.plan.who), app, title, sender, whole, message)) {
            // From a bank, or a person you locked: she says that it came, not from whom.
            val from = if (Missed.secret(app, "")) "" else if (w.plan.on == On.Message) sender.ifEmpty { title } else app
            val news = if (w.plan.on == On.Parcel) w.plan.copy(words = WatchWords.parcel("$app $title $whole").orEmpty()) else if (w.plan.on == On.Message) w.plan.copy(app = app) else w.plan
            fire(c, w, WatchWords.happened(news, from), n.contentIntent, pkg)
        }
    }

    @Volatile private var plugged: Boolean? = null
    /** Android says something about the battery (each percent, and when the cable goes in or out). */
    fun battery(c: Context, i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / maxOf(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
        battery(c, level, i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
        Moods.battery(c, level, i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }
    internal fun battery(c: Context, level: Int, plug: Boolean) {
        val was = plugged; plugged = plug
        if (was != null && was != plug) some(c, if (plug) On.Plugged else On.Unplugged).forEach { fire(c, it) }
        if (level < 0) return
        all(c).filter { it.plan.on == On.Low || it.plan.on == On.Full }.forEach { w ->
            val now = if (w.plan.on == On.Low) level <= w.plan.percent && !plug else level >= w.plan.percent && plug
            if (now && w.armed) fire(c, w) else if (!now && !w.armed && (if (w.plan.on == On.Low) level > w.plan.percent + 2 else !plug)) change(c, w.id) { it.copy(armed = true) }
        }
    }

    private val BUDS = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, 26 /* BLE headset */)
    /** Android tells what's there already as soon as you start listening: that isn't putting them on. */
    @Volatile var soundSince = Long.MAX_VALUE
    val sound: android.media.AudioDeviceCallback = object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesAdded(l: Array<out AudioDeviceInfo>) {
            if (System.currentTimeMillis() - soundSince < 2000) return
            val c = AgentService.instance ?: return
            if (l.any { it.isSink && it.type in BUDS }) some(c, On.Headphones).forEach { fire(c, it) }
        }
    }

    @Volatile private var front = ""
    /** You're on her home screen: the next app you open counts again, also when it's the same one. */
    fun left() { front = "" }
    /** You opened an app yourself (hers to open don't count). */
    fun app(svc: AgentService, pkg: String) {
        if (pkg == front || pkg == svc.packageName) return
        val label = svc.launchableApps()[pkg]
        if (label == null) { if (pkg == Moments.home(svc)) front = ""; return }
        front = pkg
        if (Agent.running.value) return
        // An app that's closing sometimes speaks up once more, when you're home already: look whether it's really there (a slow phone gets a second look).
        Agent.background {
            val there = listOf(1200L, 1500L).any { Thread.sleep(it); front != pkg || svc.currentPackage() == pkg }
            Agent.onMain {
                if (front != pkg) return@onMain
                if (!there) { front = ""; return@onMain }
                if (!Agent.running.value) some(svc, On.App).filter { it.plan.app.equals(label, true) }.forEach { w -> fire(svc, w) }
            }
        }
    }

    // ---------- Places ----------

    private fun pi(c: Context, w: W) = PendingIntent.getBroadcast(c, w.id, Intent(c, PlaceReceiver::class.java).setAction("com.avenor.nova.watch").putExtra("watch", w.id),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
    @Suppress("MissingPermission")
    private fun place(c: Context, w: W) {
        if ((w.plan.on != On.Arrive && w.plan.on != On.Leave) || (w.lat == 0.0 && w.lon == 0.0) || !Places.hasPermission(c)) return
        runCatching { c.getSystemService(LocationManager::class.java).addProximityAlert(w.lat, w.lon, 150f, -1, pi(c, w)) }.onFailure { ActivityLog.log("warn", "Watching a place: ${it.message}") }
    }
    private fun unplace(c: Context, w: W) { if (w.plan.on == On.Arrive || w.plan.on == On.Leave) runCatching { c.getSystemService(LocationManager::class.java).removeProximityAlert(pi(c, w)) } }
    /** After a restart, when location was allowed, or when a new place got its name. */
    fun places(c: Context) = all(c).filter { it.plan.on == On.Arrive || it.plan.on == On.Leave }.forEach { w ->
        val s = Places.saved(c, w.plan.place)
        val now = if (s != null && (s.lat != w.lat || s.lon != w.lon)) w.copy(lat = s.lat, lon = s.lon, armed = w.plan.on == On.Leave || !Places.near(c, s, 300f)).also { n -> change(c, w.id) { n } } else w
        place(c, now)
    }
    fun moved(c: Context, id: Int, entering: Boolean) {
        val w = all(c).firstOrNull { it.id == id } ?: return
        if (w.plan.on == On.Leave) { if (!entering) fire(c, w); return }
        if (!entering) { if (!w.armed) change(c, id) { it.copy(armed = true) }; return }
        // Android says "you're there" right away when you already are: that's no coming home.
        if (System.currentTimeMillis() - w.made < 2 * 60_000L) { change(c, id) { it.copy(armed = false) }; return }
        if (w.armed) fire(c, w)
    }

    // ---------- Telling you, or doing it ----------

    internal fun fire(c: Context, w: W, line: String = WatchWords.happened(w.plan), open: PendingIntent? = null, pkg: String = "") {
        val now = System.currentTimeMillis(); val p = w.plan
        if (all(c).none { it.id == w.id }) return
        if (p.every) {
            // Three texts in a row are one visit.
            if (now - w.last < (if (p.on == On.Message || p.on == On.Notice || p.on == On.Parcel) 3 * 60_000L else 20_000L)) return
            change(c, w.id) { it.copy(last = now, armed = p.on !in setOf(On.Low, On.Full, On.Arrive)) }
        } else delete(c, w.id)
        ActivityLog.log("ai", "It happened: ${p.on}")
        if (p.task.isNotEmpty()) {
            Routines.due(c, Routines.Routine(w.id.toLong(), line.trimEnd('.', '!'), p.task, "", "", "daily", true), own = true)
            // Coming home once is often coming home always: she asks, afterwards.
            if (!p.every && p.on in setOf(On.Arrive, On.Leave, On.Low, On.Message)) Visits.come(c, Visits.Visit("again${w.id}", Visits.Kind.Watch, Signs.of("heart"),
                "You asked for that because ${WatchWords.event(p).replace("texts you", "texted you")}. Shall I do it every time?", "Every time", "Just once", until = now + 3 * 3_600_000L) { x -> add(x, p.copy(every = true)); "Every time, promise!" })
            return
        }
        tell(c, w, if (p.text.isEmpty()) line else "$line Don't forget: ${p.text}", open, pkg)
    }

    private fun tell(c: Context, w: W, line: String, open: PendingIntent?, pkg: String) {
        val svc = AgentService.instance
        val go: (Context) -> Unit = { x -> show(x, open, pkg) }
        val v = Visits.Visit("watch${w.id}", Visits.Kind.Watch, Signs.of(sign(w.plan)), line, if (open != null || pkg.isNotEmpty()) "Show me" else "Thanks!", "Okay", "👀 $line", until = System.currentTimeMillis() + 2 * 3_600_000L) { x -> go(x); "" }
        Handler(Looper.getMainLooper()).post {
            // You're looking at your phone and it's a good moment: she comes over. Otherwise a notification, or you'd know it too late.
            if (svc != null && Visits.on(c) && runCatching { Visits.blocked(svc) }.getOrDefault("") == null) Visits.come(c, v)
            else { note(c, w, line, open); Agent.init(c); Agent.say("👀 $line") }
        }
    }
    private fun sign(p: Plan) = when (p.on) { On.Message -> "letter"; On.Notice -> "bell"; On.Parcel -> "gift"; On.Arrive, On.Leave -> "door"; On.Low, On.Full, On.Plugged, On.Unplugged -> "battery"; On.Headphones -> "sound"; On.App -> "star" }.let { if (p.text.isNotEmpty()) "bell" else it }

    private fun show(c: Context, open: PendingIntent?, pkg: String) {
        val ok = open != null && runCatching {
            if (Build.VERSION.SDK_INT >= 34) open.send(c, 0, null, null, null, null, android.app.ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()) else open.send()
        }.isSuccess
        if (!ok && pkg.isNotEmpty()) runCatching { c.packageManager.getLaunchIntentForPackage(pkg)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    internal const val CHANNEL = "nova_watch"
    private fun note(c: Context, w: W, line: String, open: PendingIntent?) {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Nova kept an eye on it", NotificationManager.IMPORTANCE_HIGH))
        val tap = open ?: PendingIntent.getActivity(c, 7320, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching { nm.notify(CHANNEL, w.id, Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_tile).setContentTitle("👀 I kept an eye on it").setContentText(line).setStyle(Notification.BigTextStyle().bigText(line)).setContentIntent(tap).setAutoCancel(true).build()) }
    }
    internal fun reset(c: Context) { all(c).forEach { unplace(c, it) }; save(c, emptyList()); plugged = null; front = "" }
}
