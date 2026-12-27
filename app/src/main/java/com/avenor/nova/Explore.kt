package com.avenor.nova

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * You put the phone down and lend it to her for a while: she opens apps, looks which pages they have, and puts them on
 * her map. She only looks. She never types, never opens a chat, never presses anything that does something, and leaves
 * bank, payment, password and health apps alone. Touch the screen and she stops at once.
 */
object Explore {
    data class Want(val minutes: Int, val app: String)
    private val START = Regex("(?i)^(?:hey )?(?:nova,? )?(?:you (?:can|may) |please |go |feel free to )*(?:explore|exploring|use my phone|look around)\\b(.*)$")
    private val FILL = Regex("(?i)\\b(my|the|phone|apps?|some|all|in|on|around|a bit|a while|now|please|for|about|yourself|if you want|by|freely|while i'?m (?:gone|away|busy))\\b")

    /** "Explore for 10 minutes", "explore YouTube". Null when it's about something else ("explore the history of Rome"). */
    fun parse(said: String, apps: Collection<String>): Want? {
        val rest = START.find(said.trim().trimEnd('.', '!'))?.groupValues?.get(1) ?: return null
        val time = Regex("(?i)\\b(?:(\\d{1,3})\\s*(?:m|min|mins|minutes?)|(half an hour)|(an hour|1 hour|one hour))\\b").find(rest)
        val min = when { time == null -> 10; time.groupValues[2].isNotEmpty() -> 30; time.groupValues[3].isNotEmpty() -> 60; else -> time.groupValues[1].toInt() }
        val name = (if (time == null) rest else rest.replace(time.value, " ")).replace(FILL, " ").replace(Regex("[^\\p{L}\\p{N}+ ]"), " ").trim().replace(Regex("\\s+"), " ")
        if (name.isEmpty()) return Want(min.coerceIn(1, 60), "")
        return apps.firstOrNull { it.equals(name, true) }?.let { Want(min.coerceIn(1, 60), it) }
    }

    /** "Never explore Snapchat" / "you can explore Snapchat again". */
    private val NEVER = Regex("(?i)^(?:hey )?(?:nova,? )?(?:never|don'?t|do not|stay out of|leave) (?:explore |open |go into )?(.+?)(?: alone)?(?: (?:when|while) (?:you(?:'re)? )?explor\\w+)?[.! ]*$")
    fun rule(c: Context, said: String, apps: Collection<String>): String? {
        if (!Regex("(?i)\\bexplor").containsMatchIn(said)) return null
        val name = NEVER.find(said)?.groupValues?.get(1)?.trim() ?: return null
        val app = apps.firstOrNull { it.equals(name, true) } ?: return null
        prefs(c).edit().putStringSet("never", never(c) + app).apply()
        return "Okay, I'll never explore $app. (I can still open it when you ask me to.)"
    }
    private fun never(c: Context): Set<String> = prefs(c).getStringSet("never", emptySet()).orEmpty()
    private fun prefs(c: Context) = c.getSharedPreferences("nova_explore", Context.MODE_PRIVATE)

    /** Apps she never looks around in: money, passwords, health, dating, and what starts calling or filming. */
    private val OFF = Regex("(?i)(bank|bunq|revolut|\\bn26\\b|\\bing\\b|rabo|abn ?amro|\\bsns\\b|\\basn\\b|knab|triodos|paypal|\\bpay\\b|payment|tikkie|klarna|\\bwise\\b|wallet|crypto|coinbase|binance|bitvavo|broker|degiro|trading|etoro|invest|insur|verzeker|belasting|\\btax\\b|" +
        "password|bitwarden|lastpass|dashlane|keepass|\\bpass\\b|authenticat|authy|digid|\\bitsme\\b|secure folder|knox|health|gezond|zorg|medic|doctor|clinic|pharma|apotheek|period|\\bflo\\b|\\bclue\\b|therap|dating|tinder|bumble|hinge|grindr|badoo|" +
        "^phone$|dialer|^telefoon$|camera|emergency|recorder|play store|galaxy store|app ?store|installer|vending|casino|poker|\\bbet)")
    fun off(label: String, pkg: String) = OFF.containsMatchIn(label) || Regex("(?i)(bank|wallet|paypal|walletnfc|authenticator|password|health|dialer|camera|vending|packageinstaller|knox|securefolder)").containsMatchIn(pkg)

    /** Buttons that aren't pages, on top of what [Ways.acts] already keeps her away from. */
    private val NOT = Regex("(?i)\\b(story|stories|live|camera|mic(rophone)?|voice|scan|qr|edit|translate|cast|switch account|accounts?|premium|upgrade|trial|shop|shopping|store|cart|sponsored|learn more|open in|visit|ads?|emergency|sos|developer|help|feedback|friend request|requests?|video call|dial ?pad|keypad|enter|sign|unlock|vpn|ringtone|profile picture|search settings|google|samsung account|reset|erase|restart|power off|log ?out|trash|bin|free up( space)?|clean( up)?|clear|empty|optimi[sz]e|boost|back ?up)\\b")
    /** Words that nearly always lead to a page. */
    private val PAGE = Regex("(?i)^(home|settings?|profile|you|me|library|search|explore|discover|browse|notifications?|activity|downloads?|history|subscriptions?|following|for you|reels|shorts|videos?|music|podcasts?|playlists?|albums?|artists?|songs|favou?rites?|saved|bookmarks|watch later|trending|popular|categories|calendar|alarms?|clock|world clock|timer|stopwatch|bedtime|photos|pictures|gallery|collections|library|files|images|documents|audio|recent|today|week|month|weather|news|maps?|routes?|lists?|notes?|tasks?|reminders?|messages?|chats?|updates|communities|groups?|marketplace|menu|tabs|general|display|battery|storage|sound( and vibration)?|sounds? & vibration|privacy|security|about( phone)?|language|themes?|appearance|data usage|statistics|stats)$")
    fun page(label: String) = PAGE.matches(label.trim())
    fun allowed(label: String) = Ways.keep(label) && !Ways.acts(label) && !NOT.containsMatchIn(label)
    /** Pages in Android's settings that switch something on just by being opened: "See all" devices and "Pair new device" turn Bluetooth on.
     *  (Found on the test phone: she only looked, and Bluetooth was on.) */
    private val FLIPS = Regex("(?i)^(see all|pair (a )?new device|previously connected.*|saved devices|hotspot.*|tethering.*)$")
    internal var careful = true // the tests open such a page on purpose
    private fun door(c: Context, name: String) = !careful || !FLIPS.matches(name.trim()) && name !in prefs(c).getStringSet("flips", emptySet()).orEmpty()
    /** The big switches. Looking around may never change one, whatever a page does by itself. */
    internal fun big(c: Context): Map<String, Boolean> = runCatching { fun g(k: String) = android.provider.Settings.Global.getInt(c.contentResolver, k, 0) != 0
        linkedMapOf("Bluetooth" to g("bluetooth_on"), "Wi-Fi" to g("wifi_on"), "Airplane mode" to g("airplane_mode_on"), "Battery Saver" to g("low_power")) }.getOrDefault(emptyMap())
    private var flipped = ""
    /** Something Android switched while she looked is put back, and she says so. */
    private suspend fun putBack(svc: AgentService, was: Map<String, Boolean>): String {
        val now = big(svc); val out = StringBuilder()
        for ((k, v) in was) if (now[k] != null && now[k] != v) {
            // The page that does it is still open: away from it first, or it turns it on again.
            svc.press("home"); delay(800)
            val said = svc.quickSwitch(Smarts.switchNames(k.lowercase()) ?: listOf(k.lowercase()), v)
            ActivityLog.log("info", "Putting $k back: $said")
            for (t in 0 until 12) { if (big(svc)[k] == v) break; delay(400) }
            val ok = big(svc)[k] == v; ActivityLog.log("warn", "$k went ${if (v) "off" else "on"} while I looked around ($flipped); ${if (ok) "put back" else "couldn't put it back"}")
            out.append("\n" + if (ok) "A page I opened turned $k ${if (v) "off" else "on"} by itself. I put it back, and I won't open that page again."
                else "A page I opened turned $k ${if (v) "off" else "on"} by itself, and I couldn't put it back. Could you do that? Sorry 💜")
        }
        return out.toString()
    }
    /** Something on this screen she has no business with. */
    private val PRIVATE = Regex("(?i)\\b(account balance|iban|card number|cvv|pin code|saldo|rekeningnummer|one-time code|verification code|passcode)\\b")

    /** Set by [WorkOverlay] when somebody touches the screen while she's at it. */
    @Volatile var touched = false
    /** Tests: don't lock the phone afterwards. */
    @Volatile internal var lockAfter = true
    @Volatile internal var onlyPkgs: Set<String>? = null

    class Found(val app: String, val places: List<String>)

    fun todo(c: Context, svc: AgentService): List<Pair<String, String>> {
        val now = System.currentTimeMillis(); val no = never(c); val seen = prefs(c)
        val used = Vault.all(c).filter { it.type == Vault.Type.App }.associate { it.name.lowercase() to it.sent + 1 }
        return svc.launchableApps().entries.map { it.key to it.value }
            .filter { (pkg, label) -> pkg != c.packageName && !off(label, pkg) && label !in no && onlyPkgs?.contains(pkg) != false && now - seen.getLong("at_$pkg", 0L) > 14 * 86_400_000L }
            // What you use her for comes first.
            .sortedByDescending { used[it.second.lowercase()] ?: 0 }
    }

    /** Looks around for [w].minutes. What she says afterwards. */
    suspend fun run(svc: AgentService, w: Want): String {
        val km = svc.getSystemService(KeyguardManager::class.java)
        // "10 minutes" tapped on the lock screen: the lock needs a moment to go away.
        for (t in 0 until 10) { if (!km.isKeyguardLocked) break; delay(400) }
        if (km.isKeyguardLocked) return "Your phone is locked. Unlock it, tell me to explore, and put it down 💜"
        val bat = Stats.battery(svc)
        if (bat.percent in 1..15 && !bat.charging) return "Your battery is at ${bat.percent}%. Plug me in first, then I'll explore."
        val all = svc.launchableApps()
        val apps = if (w.app.isEmpty()) todo(svc, svc) else all.entries.filter { it.value == w.app }.map { it.key to it.value }
        apps.singleOrNull()?.takeIf { w.app.isNotEmpty() && (off(it.second, it.first) || it.second in never(svc)) }?.let { return "I stay out of ${it.second}: money, passwords and health are none of my business." }
        if (apps.isEmpty()) return "I've looked at all your apps in the last two weeks. Name one if you want me to look again."
        val end = SystemClock.elapsedRealtime() + w.minutes * 60_000L
        val found = ArrayList<Found>(); var seen = 0; var over = false
        touched = false; flipped = ""
        val switches = big(svc); var back = ""
        quiet(svc)
        Agent.setStatus(svc, "exploring")
        WorkOverlay.lend(svc, true)
        try {
            for ((pkg, label) in apps) {
                if (SystemClock.elapsedRealtime() > end - 8_000 || touched || flipped.isNotEmpty()) break
                if (km.isKeyguardLocked) { over = true; break }
                val left = minOf(end, SystemClock.elapsedRealtime() + (if (w.app.isEmpty()) 75_000L else w.minutes * 60_000L))
                val l = runCatching { app(svc, pkg, label, left, switches) }.getOrElse { e -> if (e is CancellationException) throw e; ActivityLog.log("warn", "Exploring $label: ${e.message}"); emptyList() }
                prefs(svc).edit().putLong("at_$pkg", System.currentTimeMillis()).apply()
                seen++
                if (l.isNotEmpty()) { found.add(Found(label, l)); ActivityLog.log("ai", "Explored $label: ${l.joinToString(", ")}") }
            }
            // (Did you take the phone back yourself? Then it can be your own switch, and she leaves it.)
            if (!touched) back = putBack(svc, switches)
            // Those last taps were hers, not yours. (And no locking after it: she can't tell who's holding the phone now.)
            if (back.isNotEmpty()) { touched = false; over = true }
        } finally {
            WorkOverlay.lend(svc, false)
            loud(svc)
        }
        val n = found.sumOf { it.places.size }
        // Learning counts: that's how she grows up. (Not endlessly: at most 25 points a time.)
        if (n > 0) Agent.onMain { Diary.learned(minOf(25, n)) }
        val told = (if (touched) "You're back, so I stopped 💜 " else "") + if (n == 0) "I looked into $seen ${if (seen == 1) "app" else "apps"} and found nothing new this time."
            else "I explored $seen ${if (seen == 1) "app" else "apps"} and found $n new ${if (n == 1) "place" else "places"} ✨\n" + found.take(8).joinToString("\n") { "• **${it.app}**: ${it.places.take(6).joinToString(", ")}${if (it.places.size > 6) "…" else ""}" } + back
        if (!touched) {
            svc.press("home")
            // You lent her an unlocked phone: she doesn't leave it lying around open.
            if (lockAfter && !over && w.app.isEmpty() && Build.VERSION.SDK_INT >= 28) { delay(600); svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) }
        }
        return told
    }

    /** One app. The new places she found in it. */
    private suspend fun app(svc: AgentService, pkg: String, label: String, end: Long, switches: Map<String, Boolean>): List<String> {
        fun stop() = touched || flipped.isNotEmpty() || SystemClock.elapsedRealtime() > end
        fun here() = svc.currentPackage() == pkg
        fun mine(s: String) = here() && !Smarts.signInWall(s) && !PRIVATE.containsMatchIn(s)
        Agent.setStatus(svc, "exploring $label")
        // Found on the test phone: the storage page was still open, and she took it for the front page of the settings.
        if (!svc.openApp(label, front = true).startsWith("Opened")) return emptyList()
        svc.lastOpenedPkg = null
        var home = svc.settledScreen(pkg)
        // A slow phone: the app isn't on screen yet. She waits for it (and opens it once more) instead of giving up.
        for (t in 0 until 12) { if (here() || stop()) break; if (t == 6) svc.openApp(label, front = true); delay(500); home = svc.settledScreen(pkg) }
        svc.lastOpenedPkg = null
        if (!mine(home)) { ActivityLog.log("warn", "Exploring: $label didn't open, or isn't a place to look around in"); svc.press("home"); return emptyList() }
        val before = Vault.all(svc).filter { it.type == Vault.Type.Spot }.map { it.id }.toSet()
        val walk = Ways.Walk(); walk.open(label, home)
        val rows = pkg.contains("settings") // there every row is a page
        val chats = Ways.chatApp(label)
        // Settings lists your apps by name; which ones you have (a bank, say) is not a place to look around in.
        val yours = if (rows) svc.launchableApps().values.map { it.lowercase() }.toSet() else emptySet()
        suspend fun places(r: Boolean, ch: Boolean) = svc.places(r, ch).filter { !rows || door(svc, it) }
        var spots = places(rows, chats).take(if (rows) 14 else 9)
        /** The screen after a tap. Apps take a moment to show a page, so when nothing seems to have happened she looks again. */
        suspend fun after(what: String, was: String): String {
            var s = svc.settledScreen(null, before = was)
            var t = 0
            while (!Ways.moved(was, s) && t++ < 4 && !stop()) { delay(300); s = svc.settledScreen(null, 900) }
            ActivityLog.log("act", "looked at \"$what\" in $label → ${if (Ways.moved(was, s)) "a page" else "nothing new"}")
            if (!touched && big(svc) != switches) { flipped = what; prefs(svc).edit().putStringSet("flips", prefs(svc).getStringSet("flips", emptySet()).orEmpty() + what).apply() }
            return s
        }
        /** Back where the buttons are. */
        suspend fun home(): Boolean {
            for (t in 0..5) {
                if (stop()) return false
                // A page can open in another window (Android's own sound picker): out of there with back, and only then open the app again.
                if (!here() && t < 2) { val was = svc.read(); svc.press("back"); svc.settledScreen(null, before = was) }
                else if (here()) { val l = places(rows, chats); if (spots.count { it in l } * 2 >= spots.size) return true; val was = svc.read(); svc.press("back"); svc.settledScreen(null, before = was) } else { svc.openApp(label, front = true); svc.lastOpenedPkg = null; svc.settledScreen(pkg) }
            }
            return false
        }
        val tried = HashSet<String>()
        // Settings is one long list: a few screens of it.
        for (screen in 0..(if (rows) 3 else 0)) {
        if (screen > 0) {
            if (stop() || !svc.scroll(null, "down", again = false).startsWith("Swiped down.")) break
            spots = places(rows, chats).filter { it !in tried }
            if (spots.isEmpty()) continue
            walk.open(label, svc.read())
        }
        val start = svc.read()
        for (s in spots) {
            if (stop()) break
            tried.add(s)
            val a = svc.read()
            if (svc.tapPlace(Regex(Regex.escape(s))) == null) continue
            val b = after(s, a)
            if (stop()) break
            if (!mine(b)) { if (here()) svc.press("back"); if (!home()) break; continue }
            if (Ways.moved(a, b)) {
                walk.tap(s, true, b)
                // One level deeper, only for buttons that are surely pages, and never inside your messages.
                if (!Ways.inboxName(s) && !chats) for (d in places(rows, false).filter { it !in spots && it.lowercase() !in yours && (rows || page(it) && it !in tried) }.take(if (rows) 4 else 2)) {
                    if (stop()) break
                    tried.add(d) // the tab the app opened on shows up beside every other tab: once is enough
                    val x = svc.read()
                    if (svc.tapPlace(Regex(Regex.escape(d))) == null) continue
                    val y = after(d, x)
                    if (stop()) break
                    if (mine(y) && Ways.moved(x, y)) { walk.tap(d, true, y); walk.back() }
                    if (Ways.moved(x, y) || !here()) { svc.press("back"); svc.settledScreen(null, before = y) }
                    if (Ways.moved(b, svc.read())) break // lost: back to the start
                }
            }
            if (!home()) break
            walk.open(label, start) // back at the start: the next button belongs to the app, not to the page she came from
        }
        }
        walk.keepIn(svc)
        if (!touched) svc.press("home")
        return Vault.all(svc).filter { it.type == Vault.Type.Spot && it.id !in before }.map { it.name }
    }

    // ---------- Quiet, and awake ----------

    private fun audio(c: Context) = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    /** Videos start by themselves in some apps: sound off while she looks around, and back afterwards. */
    private fun quiet(c: Context) = runCatching { if (!prefs(c).contains("volume")) prefs(c).edit().putInt("volume", audio(c).getStreamVolume(AudioManager.STREAM_MUSIC)).commit(); audio(c).setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0) }
    /** Also called when she starts up, in case the phone stopped her halfway. */
    fun loud(c: Context) = runCatching { val v = prefs(c).getInt("volume", -1); if (v >= 0) { audio(c).setStreamVolume(AudioManager.STREAM_MUSIC, v, 0); prefs(c).edit().remove("volume").apply() } }

    // ---------- Asking when you plug in ----------

    const val ACTION = "com.avenor.nova.EXPLORE"
    fun on(c: Context) = c.getSharedPreferences("nova", Context.MODE_PRIVATE).getBoolean("explore_ask", true)
    internal fun mayAsk(now: Long, last: Long, busy: Boolean, left: Int) = !busy && left > 0 && now - last > 8 * 3_600_000L

    fun plugged(svc: AgentService) {
        if (!on(svc) || Focus.isOn(svc)) return
        val p = prefs(svc); val left = todo(svc, svc).size
        if (!mayAsk(System.currentTimeMillis(), p.getLong("asked", 0L), Agent.running.value, left)) return
        p.edit().putLong("asked", System.currentTimeMillis()).apply()
        ask(svc, "Not using your phone?", "Lend me your phone for a bit? $PROMISE")
    }
    private const val PROMISE = "I only look, and I lock the phone when I'm done. Touch the screen and I stop."

    // ---------- Asking by herself ----------

    /** When she may ask out of nowhere: by day, phone lying still, battery fine, a day after the last time. Every "no" makes her wait longer. */
    internal fun mayLong(now: Long, last: Long, noes: Int, hour: Int, inUse: Boolean, busy: Boolean, battery: Int, charging: Boolean, left: Int) =
        hour in 10..20 && !inUse && !busy && left > 0 && (charging || battery >= 40) && now - last > longWait(noes)
    internal fun longWait(noes: Int) = (when { noes <= 0 -> 1L; noes == 1 -> 2L; noes == 2 -> 4L; else -> 7L }) * 86_400_000L - 4 * 3_600_000L

    @Volatile internal var testLine: ((String) -> String?)? = null
    /** From time to time ([ring]): she wants to go exploring, and says so herself. True when she asked. */
    fun longing(c: Context, now: Long = System.currentTimeMillis(), hour: Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY), inUse: Boolean = c.getSystemService(android.os.PowerManager::class.java).isInteractive): Boolean {
        val svc = AgentService.instance ?: return false
        if (!on(c) || !Nudges.on(c) || Focus.isOn(c)) return false
        val p = prefs(c); val bat = Stats.battery(c); val left = todo(c, svc)
        // Freshly installed: she lets you get used to her first.
        if (longed(c, now) == now) return false
        // Asking at the charger has its own clock: it only keeps her quiet for a few hours, or you'd never hear from her.
        if (now - p.getLong("asked", 0L) < 3 * 3_600_000L) return false
        if (!mayLong(now, longed(c, now), p.getInt("noes", 0), hour, inUse, Agent.running.value, bat.percent, bat.charging, left.size)) return false
        question(c, svc, left, now)
        return true
    }
    /** When she last asked by herself. (Older versions had one clock for everything.) */
    private fun longed(c: Context, now: Long): Long = prefs(c).let { p -> if (!p.contains("longed")) p.edit().putLong("longed", p.getLong("asked", now)).commit(); p.getLong("longed", now) }
    private fun question(c: Context, svc: AgentService, left: List<Pair<String, String>>, now: Long = System.currentTimeMillis(), inChat: Boolean = false) {
        prefs(c).edit().putLong("asked", now).putLong("longed", now).putLong("waiting", now).putInt("blocked", 0).commit()
        Agent.init(c); Diary.init(c)
        val line = wish(c, left.first().second, left.size)
        ask(svc, "Can I go exploring?", "$line $PROMISE")
        val told = "🧭 $line Say **yes** and put the phone down, or **no** and I'll wait a few days."
        // You asked her in the chat: then she answers there. Otherwise she waits at the edge of your screen for when you pick the phone up.
        if (inChat) Agent.say(told) else Visits.come(c, Visits.explore(line).let { v -> Visits.Visit(v.key, v.kind, v.art, v.line, v.yes, v.no, told, now + 8 * 3_600_000L, onNo = v.onNo, onYes = v.onYes) })
        ActivityLog.log("ai", "Asked for time to explore")
    }

    // ---------- Her own alarm clock ----------
    // A phone lying still is asleep, and an ordinary timer sleeps along: it only went off once you picked the phone up, and
    // then she kept quiet because you were using it. So this one wakes the phone for a moment.

    const val TRY = "com.avenor.nova.EXPLORE_TRY"
    /** The next moment she may ask: once she has waited long enough, by day, and not every day at the same time. */
    internal fun nextTry(now: Long, last: Long, noes: Int): Long {
        val due = last + longWait(noes)
        val t = java.util.Calendar.getInstance().apply { timeInMillis = maxOf(now + 30 * 60_000L, due) }
        val h = t.get(java.util.Calendar.HOUR_OF_DAY)
        if (h in 10..20) return t.timeInMillis
        if (h > 20) t.add(java.util.Calendar.DAY_OF_YEAR, 1)
        val spread = t.get(java.util.Calendar.DAY_OF_YEAR) * 97 % 360 // somewhere between 10:00 and 16:00
        t.set(java.util.Calendar.HOUR_OF_DAY, 10 + spread / 60); t.set(java.util.Calendar.MINUTE, spread % 60); t.set(java.util.Calendar.SECOND, 0)
        return t.timeInMillis
    }
    /** Sets the clock. [again]: work out a new time; otherwise the time that was set stays. */
    fun plan(c: Context, again: Boolean = false, at: Long? = null) {
        val am = c.getSystemService(android.app.AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(c, 5200, Intent(c, ExploreReceiver::class.java).setAction(TRY), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (!on(c) || !Nudges.on(c)) { am.cancel(pi); return }
        val now = System.currentTimeMillis(); val p = prefs(c); val set = p.getLong("next", 0L)
        val t = at ?: if (!again && set > now) set else nextTry(now, longed(c, now), p.getInt("noes", 0))
        p.edit().putLong("next", t).apply()
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) runCatching { am.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, t, pi) }.onSuccess { return }
        am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, t, pi)
    }
    @Volatile internal var testHour: Int? = null
    /** Her clock went off. In use? She tries again in half an hour; after two hours of that she asks anyway, quietly in your notifications. */
    internal fun ring(c: Context) {
        val p = prefs(c); val used = c.getSystemService(android.os.PowerManager::class.java).isInteractive; val n = p.getInt("blocked", 0)
        val asked = longing(c, hour = testHour ?: java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY), inUse = used && n < 4)
        if (!asked && used) p.edit().putInt("blocked", n + 1).commit()
        plan(c, again = true)
    }

    /** "Do you want to explore?", or the button in the settings: she asks right now. What stops her, or null when she asked. */
    fun askNow(c: Context): String? {
        val svc = AgentService.instance ?: return "Let me use your phone first: Home → Turn on."
        val left = todo(c, svc).ifEmpty { return SEEN }
        if (Agent.running.value) return "I'm still busy with something. In a minute!"
        question(c, svc, left, inChat = true); plan(c, again = true)
        return hidden(c)
    }
    val WANT = Regex("(?i)^(?:hey )?(?:nova,? )?(?:(?:do|would) you (?:want|like|wanna)(?: to)?|(?:you )?wanna|(?:you )?want to|ask me (?:if you (?:can|may)|to)) (?:go )?explor(?:e|ing)(?: now| my phone| my apps| a bit)?[?.! ]*$")
    private const val SEEN = "I've looked at all your apps in the last two weeks. I'll ask again when there's something new to see."
    /** Android keeps her messages from you, or keeps her asleep. */
    private fun hidden(c: Context): String? {
        val nm = c.getSystemService(NotificationManager::class.java)
        return if (!nm.areNotificationsEnabled() || nm.getNotificationChannel("nova_explore")?.importance == NotificationManager.IMPORTANCE_NONE) "Your phone hides my notifications, so you only see me ask in the chat."
        else if (Build.VERSION.SDK_INT >= 28 && c.getSystemService(android.app.ActivityManager::class.java).isBackgroundRestricted) "Your phone puts me to sleep. Tap Fix it → Battery → Unrestricted." else null
    }
    /** For the settings: when she'll ask, or what's in the way. The second one is true when a phone setting is the problem. */
    fun outlook(c: Context): Pair<String, Boolean> {
        val svc = AgentService.instance ?: return "She can't ask yet: let her use your phone first (Home → Turn on)." to false
        if (!on(c)) return "Off: she won't ask." to false
        hidden(c)?.let { return it to true }
        if (!Nudges.on(c)) return "\"Nova messages you first\" is off, so she only asks at the charger." to false
        if (todo(c, svc).isEmpty()) return SEEN to false
        val t = prefs(c).getLong("next", 0L); val now = System.currentTimeMillis()
        if (t <= now) return "She'll ask soon." to false
        val day = if (android.text.format.DateUtils.isToday(t)) "today" else if (android.text.format.DateUtils.isToday(t - 86_400_000L)) "tomorrow" else java.text.SimpleDateFormat("EEEE", java.util.Locale.ENGLISH).format(t)
        return "Next time: $day around ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.ENGLISH).format(t)}." to false
    }
    /** Android gives her only a moment while the phone sleeps: no answer in 12 seconds, then one of her usual lines. */
    private fun inTime(f: () -> String?): String? {
        val a = java.util.concurrent.atomic.AtomicReference<String?>()
        Thread { a.set(runCatching(f).getOrNull()) }.apply { isDaemon = true; start(); join(12_000) }
        return a.get()
    }
    /** In her own words; without an AI one of her usual lines. */
    private fun wish(c: Context, app: String, many: Int): String {
        val q = """You are Nova, a small, curious pixel creature living in the user's phone. You feel ${Diary.feeling().word}. You'd love some time to look around in their apps, so you know the way when they need you. You've never really looked inside $app${if (many > 1) " and ${many - 1} other apps" else ""}.
            Write the one or two short sentences (max 160 characters in total) you send them to ask for it: playful, sweet, a little cheeky, never guilt-tripping, no names of people, no promises. Answer with JSON only: {"say":"..."}""".trimIndent()
        val raw = testLine.let { t -> if (t != null) t(q) else inTime { Agent.askText(Agent.configFrom(c), q) } }
        return runCatching { JSONObject(raw!!.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)).getString("say").replace(Regex("\\s+"), " ").trim().takeIf { it.length in 12..220 }!! }.getOrNull() ?: listOf(
            "I've never really looked inside $app and it's bothering me. Can I have ten minutes?", "It's quiet and I'm curious. May I look around in $app?",
            "I keep walking past $app. Can I peek inside for a bit?", "I'm a bit bored in my room. Lend me the phone for ten minutes? I want to see $app.").random()
    }

    private val YES = Regex("(?i)^(?:yes|yeah|yep|sure|ok(?:ay)?|go ahead|go|fine|alright|of course|you can|you may|go explore)(?: nova| you can| go ahead| please)?[.! ]*$")
    private val NO = Regex("(?i)^(?:no|nope|nah|not now|not today|later|maybe later|no thanks?(?: you)?)(?: nova)?[.! ]*$")
    /** Your answer in the chat to her last question. Null when it isn't one. */
    fun answered(c: Context, said: String, now: Long = System.currentTimeMillis()): Boolean? {
        if (now - prefs(c).getLong("waiting", 0L) !in 0..8 * 3_600_000L) return null
        // Only when her question is the last thing she said: "yes" to something else isn't a yes to this.
        if (Agent.messages.lastOrNull { !it.fromUser }?.text?.startsWith("🧭") != true) return null
        val r = if (YES.matches(said.trim())) true else if (NO.matches(said.trim())) false else return null
        if (r) accepted(c)
        return r
    }
    fun accepted(c: Context) { prefs(c).edit().remove("waiting").putInt("noes", 0).apply(); c.getSystemService(NotificationManager::class.java).cancel(5000) }
    fun refused(c: Context): String {
        val p = prefs(c); val n = p.getInt("noes", 0) + 1
        p.edit().remove("waiting").putInt("noes", n).putLong("asked", System.currentTimeMillis()).putLong("longed", System.currentTimeMillis()).commit(); plan(c, again = true)
        c.getSystemService(NotificationManager::class.java).cancel(5000)
        Soul.lived(c, "You asked if you could go exploring, and heard no.")
        return if (n >= 3) "Okay, okay. I'll ask again in a week 💜" else "Okay! I'll wait. I've got a room to tidy anyway 💜"
    }

    private fun ask(c: Context, title: String, text: String) {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel("nova_explore") == null) nm.createNotificationChannel(android.app.NotificationChannel("nova_explore", "Nova wants to explore", NotificationManager.IMPORTANCE_DEFAULT))
        fun button(label: String, min: Int): Notification.Action {
            val pi = PendingIntent.getBroadcast(c, 5000 + min, Intent(c, ExploreReceiver::class.java).setAction(ACTION).putExtra("min", min), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            // From the lock screen, Android asks you to unlock first.
            return Notification.Action.Builder(null, label, pi).apply { if (Build.VERSION.SDK_INT >= 31 && min > 0) setAuthenticationRequired(true) }.build()
        }
        val open = PendingIntent.getActivity(c, 5100, Intent(c, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, Tab.Chat.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching { nm.notify(5000, Notification.Builder(c, "nova_explore").setSmallIcon(R.drawable.ic_tile).setContentTitle(title).setContentText(text).setContentIntent(open)
            .setStyle(Notification.BigTextStyle().bigText(text)).addAction(button("10 minutes", 10)).addAction(button("20 minutes", 20)).addAction(button("Not now", 0)).setAutoCancel(true).setTimeoutAfter(8 * 3_600_000L).build()) }
    }
}

/** "10 minutes", tapped on the notification. */
class ExploreReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Explore.TRY) {
            val r = goAsync()
            Thread {
                // Just restarted by the phone? Then she needs a moment to be there.
                for (t in 0 until 20) { if (AgentService.instance != null) break; Thread.sleep(500) }
                runCatching { Explore.ring(c.applicationContext) }.onFailure { ActivityLog.log("warn", "Asking to explore: ${it.message}") }
                r.finish()
            }.start()
            return
        }
        if (i.action != Explore.ACTION) return
        if (i.getIntExtra("min", 10) == 0) { Explore.refused(c); return }
        Explore.accepted(c)
        Agent.init(c)
        if (!Agent.running.value) Agent.run("explore for ${i.getIntExtra("min", 10)} minutes", Agent.configFrom(c))
    }
}
