package com.avenor.nova

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.os.Build
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shortcuts that do common jobs directly (much faster and more reliable
 * than tapping through screens). Each skill = one tool Gemini can call.
 */
object Skills {

    private fun prop(type: String, desc: String) = JSONObject().put("type", type).put("description", desc)

    private fun fn(name: String, desc: String, props: Map<String, JSONObject> = emptyMap(), required: List<String> = emptyList()): JSONObject {
        val f = JSONObject().put("name", name).put("description", desc)
        if (props.isNotEmpty()) {
            val p = JSONObject(); props.forEach { (k, v) -> p.put(k, v) }
            f.put("parameters", JSONObject().put("type", "OBJECT").put("properties", p).put("required", JSONArray(required)))
        }
        return f
    }

    val declarations: List<JSONObject> = listOf(
        fn("phone_info", "The date and time, battery level and charging, the phone's model, its Android version and the date of its last security update."),
        fn("open_link", "Open a website or link in the browser.", mapOf("url" to prop("STRING", "Full URL")), listOf("url")),
        fn("web_search", "Search Google in the browser, in one step: use it for \"open Chrome and search for X\" too.", mapOf(
            "query" to prop("STRING", "Search terms"),
            "browser" to prop("STRING", "Optional: chrome, samsung or firefox (default: the phone's browser)"),
        ), listOf("query")),
        fn("call_number", "Open the dialer with a number ready; the user taps call.", mapOf("number" to prop("STRING", "Phone number")), listOf("number")),
        fn("draft_sms", "Open an SMS to a number with the text filled in (user or you then tap send).", mapOf(
            "number" to prop("STRING", "Phone number"), "text" to prop("STRING", "Message"),
        ), listOf("number", "text")),
        fn("whatsapp_message", "Open a WhatsApp chat with a phone number (international format, digits only) with the text filled in.", mapOf(
            "number" to prop("STRING", "e.g. 31612345678"), "text" to prop("STRING", "Message"),
        ), listOf("number", "text")),
        fn("email", "Open an email draft.", mapOf(
            "to" to prop("STRING", "Address"), "subject" to prop("STRING", "Subject"), "body" to prop("STRING", "Body"),
        ), listOf("to")),
        fn("set_reminder", "Remind the user of something: you send them a notification at that time. Use this for every \"remind me…\" with a time (not the calendar, not an alarm).", mapOf(
            "text" to prop("STRING", "What to remind them of, short, e.g. \"Charge my phone\""),
            "at" to prop("STRING", "When, format yyyy-MM-dd HH:mm (24 hours)"),
            "in_minutes" to prop("INTEGER", "Instead of at: this many minutes from now"),
            "repeat" to prop("STRING", "Only if they want it again and again: daily, weekdays, weekends, or days like \"monday,friday\""),
        ), listOf("text")),
        fn("list_reminders", "The reminders that are set, with their times."),
        fn("delete_reminder", "Delete a reminder.", mapOf("about" to prop("STRING", "A word from it, \"last\", or \"all\"")), listOf("about")),
        fn("screen_time", "How long the user was in each app.", mapOf("days" to prop("INTEGER", "1 = today, 7 = the last week")), emptyList()),
        fn("set_alarm", "Set an alarm. It rings once at the next time the clock shows that time, or every week on the days in repeat.", mapOf(
            "hour" to prop("INTEGER", "0-23"), "minute" to prop("INTEGER", "0-59"), "label" to prop("STRING", "Optional label"),
            "day" to prop("STRING", "today, tomorrow or a weekday like friday, if the user said so (for a date use add_calendar_event)"),
            "repeat" to prop("STRING", "Only if the user wants it every week: daily, weekdays, weekends, or days like \"monday,friday\""),
        ), listOf("hour", "minute")),
        fn("set_timer", "Start a countdown timer.", mapOf(
            "seconds" to prop("INTEGER", "Length in seconds"), "label" to prop("STRING", "Optional label"),
        ), listOf("seconds")),
        fn("add_calendar_event", "Put an event in the calendar (fills it in and saves it). For \"remind me\" use set_reminder.", mapOf(
            "title" to prop("STRING", "Title"),
            "start" to prop("STRING", "Start, format yyyy-MM-dd HH:mm"),
            "minutes" to prop("INTEGER", "Length in minutes, default 60"),
            "location" to prop("STRING", "Optional location"),
        ), listOf("title", "start")),
        fn("search_in_app", "Jump straight to search results inside an app, in one step (no tapping the search box). " +
            "Apps: settings, youtube, spotify, play_store, maps, tiktok, google, youtube_music.", mapOf(
            "app" to prop("STRING", "settings | youtube | spotify | play_store | maps | tiktok | google | youtube_music"),
            "query" to prop("STRING", "What to search for"),
        ), listOf("app", "query")),
                fn("navigate", "Start Google Maps directions to a place.", mapOf("destination" to prop("STRING", "Address or place")), listOf("destination")),
        fn("flashlight", "Turn the flashlight on or off.", mapOf("on" to prop("BOOLEAN", "true = on")), listOf("on")),
        fn("volume", "Change a volume. The phone has four that don't touch each other: call it once for each one the user names.", mapOf("percent" to prop("INTEGER", "0-100"), "which" to prop("STRING", "media (music, videos; the default), alarm, ring or notification")), listOf("percent")),
        fn("ringer_mode", "Set sound mode.", mapOf("mode" to prop("STRING", "normal, vibrate or silent")), listOf("mode")),
        fn("open_settings", "Jump straight to a settings page (much faster than tapping through Settings). Use it first for anything in Settings. Facts about the phone (IP address, Wi-Fi MAC address, IMEI, serial, build number) are on page about: scroll down there.", mapOf(
            "page" to prop("STRING", "One of: " + SettingsPages.NAMES + ", app_notifications or app_info (with app), or main"),
            "app" to prop("STRING", "For app_notifications / app_info: the app's name, e.g. Chrome"),
        ), listOf("page")),
        fn("copy_text", "Copy text to the clipboard.", mapOf("text" to prop("STRING", "Text")), listOf("text")),
        fn("share_text", "Open the share sheet with some text.", mapOf("text" to prop("STRING", "Text")), listOf("text")),
        fn("remember", "Save something about the user for the future: who they are, people in their life (names, relations, numbers), likes, habits, places.", mapOf(
            "fact" to prop("STRING", "The fact, written about the user, e.g. 'Mum is called Sarah, number +31…'"),
            "kind" to prop("STRING", "me, people, likes, habits, places or other"),
        ), listOf("fact")),
        fn("go_to", "Go to a place inside an app you've been to before, in one step (it opens the app and taps the way there).", mapOf(
            "app" to prop("STRING", "The app's name"), "place" to prop("STRING", "The place, exactly as listed, e.g. 'Messages'"),
        ), listOf("app", "place")),
        fn("send_message", "Send someone a message in one step, in the app where the user knows them (Instagram, WhatsApp, SMS, Telegram). It looks the person up in your vault, opens the right chat, types, asks the user when needed, and sends. Always use this first for messaging a person.", mapOf(
            "to" to prop("STRING", "The person's name, or e.g. 'my girlfriend'"), "text" to prop("STRING", "The message itself, written as the user (first person)"),
            "app" to prop("STRING", "Only if the user named an app"),
        ), listOf("to", "text")),
        fn("forget", "Delete saved facts containing some words.", mapOf("about" to prop("STRING", "Words to match")), listOf("about")),
        fn("recent_notifications", "Read the latest notifications and incoming messages (WhatsApp, SMS, Instagram…)."),
        fn("reply_to_message", "Reply to a recent message notification directly, without opening the app.", mapOf(
            "to" to prop("STRING", "Who or which app to reply to, as shown in the notification (e.g. Mum)"),
            "text" to prop("STRING", "Your reply"),
        ), listOf("to", "text")),
        fn("create_routine", "Save a routine: a task Nova runs when the user says a phrase and/or at a time.", mapOf(
            "name" to prop("STRING", "Short name, e.g. Morning"),
            "task" to prop("STRING", "What to do, as an instruction, e.g. Tell me the weather and my calendar for today"),
            "phrase" to prop("STRING", "Optional phrase that starts it, e.g. goodnight"),
            "time" to prop("STRING", "Optional time HH:mm (24h), e.g. 08:00"),
            "days" to prop("STRING", "daily, weekdays, weekends or days like mon,wed,fri"),
        ), listOf("name", "task")),
        fn("list_routines", "List the user's routines."),
        fn("delete_routine", "Delete a routine by name.", mapOf("name" to prop("STRING", "Routine name")), listOf("name")),
    ) + PhoneData.declarations + Extras.declarations

    private val names = declarations.map { it.getString("name") }.toSet()
    fun handles(name: String) = name in names

    /** Package Nova should wait for after a shortcut (so the next screen read is the right app). */
    @Volatile var lastShortcutPkg: String? = null

    private fun searchInApp(ctx: Context, app: String, query: String): String {
        val q = Uri.encode(query.trim())
        if (q.isEmpty()) return "Say what to search for."
        val t = target(app, q)
        // A shop or any other app: she can't jump into that. It used to open Google, and she went looking there.
        if (t.pkg == null && !Regex("(?i)|.*(google|chrome|browser|internet|web).*").matches(app.trim()))
            return "Couldn't jump into $app: this only works for youtube, youtube_music, spotify, tiktok, play_store, maps, google and settings. Use open_app \"$app\" and search in there yourself: a search box, a magnifier (it can be an icon without a name), or its departments or menu."
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(t.uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (t.pkg != null) intent.setPackage(t.pkg)
        try {
            ctx.startActivity(intent)
        } catch (e: android.content.ActivityNotFoundException) {
            intent.setPackage(null) // app not installed: fall back to the browser
            ctx.startActivity(intent)
            lastShortcutPkg = null
            return "${t.name} isn't installed, so I opened the search in the browser."
        }
        lastShortcutPkg = t.pkg
        return "Opened ${t.name} search results for \"$query\"."
    }
    private data class Target(val pkg: String?, val uri: String, val name: String)
    /** Straight to the search results in an app that can do that, for [Popup]; null for other apps. */
    fun searchIntent(app: String, query: String): Intent? = target(app, Uri.encode(query.trim())).takeIf { it.pkg != null && query.isNotBlank() }?.let { Intent(Intent.ACTION_VIEW, Uri.parse(it.uri)).setPackage(it.pkg) }
    private fun target(app: String, q: String): Target = when (app.lowercase().replace(" ", "_")) {
            "youtube" -> Target("com.google.android.youtube", "https://www.youtube.com/results?search_query=$q", "YouTube")
            "youtube_music" -> Target("com.google.android.apps.youtube.music", "https://music.youtube.com/search?q=$q", "YouTube Music")
            "spotify" -> Target("com.spotify.music", "spotify:search:$q", "Spotify")
            "play_store", "playstore" -> Target("com.android.vending", "market://search?q=$q", "Play Store")
            "maps", "google_maps" -> Target("com.google.android.apps.maps", "geo:0,0?q=$q", "Maps")
            "tiktok" -> Target("com.zhiliaoapp.musically", "https://www.tiktok.com/search?q=$q", "TikTok")
            else -> Target(null, "https://www.google.com/search?q=$q", "Google")
        }

    fun run(ctx: Context, name: String, a: JSONObject): String = runCatching {
        when (name) {
            in PhoneData.names -> PhoneData.run(ctx, name, a)
            in Extras.names -> Extras.run(ctx, name, a)
            "create_routine" -> Routines.add(ctx, a.optString("name"), a.optString("task"), a.optString("phrase"), a.optString("time"), a.optString("days"))
            "list_routines" -> Routines.describeAll(ctx)
            "delete_routine" -> Routines.deleteByName(ctx, a.optString("name"))
            "phone_info" -> {
                val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                val now = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.getDefault()).format(Date())
                "Now: $now. Battery: ${Stats.battery(ctx).percent}%" +
                    (if (bm.isCharging) " (charging)." else ".") +
                    " Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, last security update: ${patch()}."
            }
            "open_link" -> {
                var url = a.optString("url")
                if (!url.startsWith("http")) url = "https://$url"
                start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url))); "Opened $url."
            }
            "web_search" -> {
                val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(a.optString("query"))))
                val pkg = when (a.optString("browser").lowercase().trim()) {
                    "chrome", "google chrome" -> "com.android.chrome"
                    "samsung", "samsung internet", "internet" -> "com.sec.android.app.sbrowser"
                    "firefox" -> "org.mozilla.firefox"
                    else -> null
                }
                val inApp = pkg != null && runCatching { start(ctx, Intent(i).setPackage(pkg)) }.isSuccess
                if (!inApp) start(ctx, i)
                lastShortcutPkg = if (inApp) pkg else null
                "Opened Google results for \"${a.optString("query")}\"" + if (inApp) " in ${a.optString("browser")}." else "."
            }
            "call_number" -> { start(ctx, Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(a.optString("number"))))); "Dialer opened; the call button still needs a tap." }
            "draft_sms" -> {
                start(ctx, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(a.optString("number")))).putExtra("sms_body", a.optString("text")))
                "SMS draft opened. Tap the send button on screen to send."
            }
            "whatsapp_message" -> {
                val num = a.optString("number").filter { it.isDigit() }
                start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$num?text=" + Uri.encode(a.optString("text")))))
                "WhatsApp chat opened with the message typed. Tap send on screen to send."
            }
            "email" -> {
                val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + a.optString("to")))
                    .putExtra(Intent.EXTRA_SUBJECT, a.optString("subject"))
                    .putExtra(Intent.EXTRA_TEXT, a.optString("body"))
                start(ctx, i); "Email draft opened."
            }
            "set_alarm" -> {
                val h = a.optInt("hour"); val m = a.optInt("minute")
                val label = a.optString("label")
                val at = "%02d:%02d".format(h, m)
                val repeat = AlarmDays.repeat(a.optString("repeat"))
                val rings = AlarmDays.next(h, m)
                val day = a.optString("day").trim().lowercase().let { if (it == "tonight") "today" else it }
                // The clock app only knows "the next 07:30" or weekly days. For another day than the next one it becomes
                // that weekday, and she says so (found on the test phone: "7:30 tomorrow" was set for today).
                val onDay = if (repeat.isEmpty() && day.isNotEmpty() && day != rings) AlarmDays.dayNumber(day) else null
                if (repeat.isEmpty() && day == "today" && rings != "today") return "Not set: $at has already passed today. Tell the user, and ask if they mean tomorrow."
                if (repeat.isEmpty() && day.isNotEmpty() && day != rings && onDay == null) return "Not set: I can only set alarms for today, tomorrow or a day of the week. For a date, use add_calendar_event."
                val i = Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, h)
                    .putExtra(AlarmClock.EXTRA_MINUTES, m)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "Nova" })
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                (onDay?.let { listOf(it) } ?: repeat).takeIf { it.isNotEmpty() }?.let { i.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(it)) }
                start(ctx, i)
                Alarms.last = if (repeat.isEmpty() && onDay == null) Alarms.Last(h, m, label, System.currentTimeMillis()) else null
                "Alarm set for $at " + (when { onDay != null -> day; repeat.isEmpty() -> rings; else -> "every week (${a.optString("repeat")})" }) +
                    (if (label.isNotBlank()) " (\"$label\")." else ".") +
                    if (onDay != null) " Your clock app saves that as a weekly ${AlarmDays.name(onDay)} alarm, so switch it off after it rings." else ""
            }
            "set_timer" -> {
                start(ctx, Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, a.optInt("seconds"))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label", "Nova"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                val sec = a.optInt("seconds")
                val len = when { sec % 3600 == 0 -> "${sec / 3600} h"; sec % 60 == 0 -> "${sec / 60} min"; sec > 60 -> "${sec / 60} min ${sec % 60} s"; else -> "$sec s" }
                "Timer started: $len" + (a.optString("label").takeIf { it.isNotBlank() }?.let { ", \"$it\"." } ?: ".")
            }
            "add_calendar_event" -> {
                val start = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse(a.optString("start"))?.time
                    ?: return "Couldn't read the start time."
                val end = start + a.optInt("minutes", 60) * 60_000L
                start(ctx, Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, a.optString("title"))
                    .putExtra(CalendarContract.Events.EVENT_LOCATION, a.optString("location"))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end))
                "The event is filled in but NOT saved yet. Tap Save on screen."
            }
            "search_in_app" -> searchInApp(ctx, a.optString("app"), a.optString("query"))
            "navigate" -> {
                start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(a.optString("destination")))))
                "Directions started."
            }
            "flashlight" -> {
                val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
                    ?: return "This phone has no flashlight."
                cm.setTorchMode(id, a.optBoolean("on"))
                if (a.optBoolean("on")) "Flashlight on." else "Flashlight off."
            }
            "volume" -> {
                val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val which = a.optString("which").lowercase().trim()
                val other = if ("alarm" in which) AudioManager.STREAM_ALARM else if ("ring" in which) AudioManager.STREAM_RING else if ("notif" in which) AudioManager.STREAM_NOTIFICATION else null
                if (other != null) {
                    val top = am.getStreamMaxVolume(other); val want = a.optInt("percent").coerceIn(0, 100)
                    // An alarm can't be silent, and Do not disturb may hold the ringer: say what it really is afterwards.
                    runCatching { am.setStreamVolume(other, Math.round(want * top / 100f), AudioManager.FLAG_SHOW_UI) }
                    val now = am.getStreamVolume(other) * 100 / top
                    val name = if (other == AudioManager.STREAM_ALARM) "Alarm" else if (other == AudioManager.STREAM_RING) "Ring" else "Notification"
                    return@runCatching if (kotlin.math.abs(now - want) <= 100 / top) "$name volume set to $now%." else "Couldn't put the ${name.lowercase()} volume at $want%: it's at $now%. Silent mode or Do not disturb may be holding it."
                }
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                // "Too loud": this much more or less than now; softer never means silent.
                if (a.has("by")) {
                    val was = Undo.volumePercent(am.getStreamVolume(AudioManager.STREAM_MUSIC), max); val by = a.optInt("by")
                    a.put("percent", if (by < 0) minOf(was, maxOf(10, was + by)) else minOf(100, was + by))
                }
                am.setStreamVolume(AudioManager.STREAM_MUSIC, (a.optInt("percent").coerceIn(0, 100) * max) / 100, AudioManager.FLAG_SHOW_UI)
                "Volume set to ${a.optInt("percent")}%."
            }
            "ringer_mode" -> {
                val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.ringerMode = when (a.optString("mode").lowercase()) {
                    "silent" -> AudioManager.RINGER_MODE_SILENT
                    "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                    else -> AudioManager.RINGER_MODE_NORMAL
                }
                "Sound mode: ${a.optString("mode")}."
            }
            "open_settings" -> {
                val page = a.optString("page").lowercase().trim().replace(' ', '_')
                // An app's own pages: its notifications or its info screen.
                val appPkg = a.optString("app").takeIf { it.isNotBlank() }?.let { name ->
                    val apps = AgentService.instance?.launchableApps().orEmpty().entries.toList() // package → label
                    AppMatch.find(name, apps.map { it.value }).takeIf { it >= 0 }?.let { apps[it].key }
                }
                val intent = when {
                    page == "app_notifications" && appPkg != null -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, appPkg)
                    (page == "app_info" || page == "app") && appPkg != null -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$appPkg"))
                    else -> Intent(SettingsPages.action(page) ?: Settings.ACTION_SETTINGS)
                }
                // A fresh start: otherwise Android brings back the sub-page that was open and calls it done
                // (found on the test phone: "display" showed the Dark theme page again).
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
                val shown = if (SettingsPages.action(page) != null || appPkg != null) page.replace('_', ' ') else "main"
                if (runCatching { start(ctx, intent) }.isSuccess) "Opened the $shown settings page."
                else if (page.startsWith("notification") && runCatching { start(ctx, Intent("android.settings.ALL_APPS_NOTIFICATION_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)) }.isSuccess) "Opened the app notifications settings page."
                else if (page != "display" && SettingsPages.action(page) == SettingsPages.action("text_size")) { start(ctx, Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)); "Opened the display settings page." }
                else { start(ctx, Intent(Settings.ACTION_SETTINGS)); "That page doesn't exist on this phone; opened the main settings." }
            }
            "copy_text" -> {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("Nova", a.optString("text")))
                "Copied."
            }
            "share_text" -> {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.optString("text"))
                start(ctx, Intent.createChooser(send, "Share")); "Share sheet opened."
            }
            "remember" -> if (Vault.secret(a.optString("fact"))) Vault.NO_SECRETS else { Memory.add(ctx, a.optString("fact"), a.optString("kind", "other")); "Saved to memory." }
            "forget" -> {
                val page = Vault.find(ctx, a.optString("about"))?.takeIf { it.type != Vault.Type.App }?.also { Vault.delete(ctx, it.id) }
                "Removed ${Memory.remove(ctx, a.optString("about"))} fact(s)." + if (page != null) " ${page.name}'s page is out of the vault too." else ""
            }
            "set_reminder" -> Reminders.add(ctx, a)
            "list_reminders" -> Reminders.describe(ctx)
            "delete_reminder" -> Reminders.delete(ctx, a)
            "screen_time" -> Usage.tool(ctx, a.optInt("days", 1))
            "recent_notifications" -> Notifications.summary()
            "reply_to_message" -> Notifications.reply(ctx, a.optString("to"), a.optString("text"))
            else -> "Unknown skill."
        }
    }.getOrElse { "That didn't work: ${it.message}" }

    /** "2026-11-01" → "1 November 2026". */
    internal fun patch(p: String = Build.VERSION.SECURITY_PATCH): String =
        runCatching { SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(p)!!) }.getOrDefault(p)

    private fun start(ctx: Context, i: Intent) {
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

