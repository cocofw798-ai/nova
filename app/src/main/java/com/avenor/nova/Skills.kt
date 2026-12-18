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
        fn("phone_info", "Get the date, time, battery level and charging state."),
        fn("open_link", "Open a website or link in the browser.", mapOf("url" to prop("STRING", "Full URL")), listOf("url")),
        fn("web_search", "Search Google in the browser.", mapOf("query" to prop("STRING", "Search terms")), listOf("query")),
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
        fn("set_alarm", "Set an alarm.", mapOf(
            "hour" to prop("INTEGER", "0-23"), "minute" to prop("INTEGER", "0-59"), "label" to prop("STRING", "Optional label"),
        ), listOf("hour", "minute")),
        fn("set_timer", "Start a countdown timer.", mapOf(
            "seconds" to prop("INTEGER", "Length in seconds"), "label" to prop("STRING", "Optional label"),
        ), listOf("seconds")),
        fn("add_calendar_event", "Open a new calendar event, filled in.", mapOf(
            "title" to prop("STRING", "Title"),
            "start" to prop("STRING", "Start, format yyyy-MM-dd HH:mm"),
            "minutes" to prop("INTEGER", "Length in minutes, default 60"),
            "location" to prop("STRING", "Optional location"),
        ), listOf("title", "start")),
        fn("navigate", "Start Google Maps directions to a place.", mapOf("destination" to prop("STRING", "Address or place")), listOf("destination")),
        fn("flashlight", "Turn the flashlight on or off.", mapOf("on" to prop("BOOLEAN", "true = on")), listOf("on")),
        fn("volume", "Change the media volume.", mapOf("percent" to prop("INTEGER", "0-100")), listOf("percent")),
        fn("ringer_mode", "Set sound mode.", mapOf("mode" to prop("STRING", "normal, vibrate or silent")), listOf("mode")),
        fn("open_settings", "Open a settings page.", mapOf(
            "page" to prop("STRING", "wifi, bluetooth, display, sound, battery, apps, location, notifications, storage, mobile_data, airplane, or main"),
        ), listOf("page")),
        fn("copy_text", "Copy text to the clipboard.", mapOf("text" to prop("STRING", "Text")), listOf("text")),
        fn("share_text", "Open the share sheet with some text.", mapOf("text" to prop("STRING", "Text")), listOf("text")),
        fn("remember", "Save a fact about the user for the future (names, numbers, preferences).", mapOf("fact" to prop("STRING", "The fact")), listOf("fact")),
        fn("forget", "Delete saved facts containing some words.", mapOf("about" to prop("STRING", "Words to match")), listOf("about")),
        fn("recent_notifications", "Show the latest notifications the phone received."),
    )

    private val names = declarations.map { it.getString("name") }.toSet()
    fun handles(name: String) = name in names

    fun run(ctx: Context, name: String, a: JSONObject): String = runCatching {
        when (name) {
            "phone_info" -> {
                val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                val now = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.getDefault()).format(Date())
                "Now: $now. Battery: ${bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%" +
                    if (bm.isCharging) " (charging)." else "."
            }
            "open_link" -> {
                var url = a.optString("url")
                if (!url.startsWith("http")) url = "https://$url"
                start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url))); "Opened $url."
            }
            "web_search" -> {
                start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(a.optString("query")))))
                "Searching Google."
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
                start(ctx, Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, a.optInt("hour"))
                    .putExtra(AlarmClock.EXTRA_MINUTES, a.optInt("minute"))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label", "Nova"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                "Alarm set for %02d:%02d.".format(a.optInt("hour"), a.optInt("minute"))
            }
            "set_timer" -> {
                start(ctx, Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, a.optInt("seconds"))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label", "Nova"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                "Timer started."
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
                "Calendar event opened. Tap Save on screen to save it."
            }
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
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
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
                val action = when (a.optString("page").lowercase()) {
                    "wifi" -> Settings.ACTION_WIFI_SETTINGS
                    "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                    "display" -> Settings.ACTION_DISPLAY_SETTINGS
                    "sound" -> Settings.ACTION_SOUND_SETTINGS
                    "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
                    "apps" -> Settings.ACTION_APPLICATION_SETTINGS
                    "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                    "notifications" -> "android.settings.ALL_APPS_NOTIFICATION_SETTINGS"
                    "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
                    "mobile_data" -> Settings.ACTION_DATA_ROAMING_SETTINGS
                    "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
                    else -> Settings.ACTION_SETTINGS
                }
                start(ctx, Intent(action)); "Opened settings."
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
            "remember" -> { Memory.add(ctx, a.optString("fact")); "Saved." }
            "forget" -> "Removed ${Memory.remove(ctx, a.optString("about"))} fact(s)."
            "recent_notifications" -> Notifications.summary()
            else -> "Unknown skill."
        }
    }.getOrElse { "That didn't work: ${it.message}" }

    private fun start(ctx: Context, i: Intent) {
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Facts Nova remembers about the user, kept on the phone. */
object Memory {
    private fun p(ctx: Context) = ctx.getSharedPreferences("nova_memory", Context.MODE_PRIVATE)

    fun all(ctx: Context): List<String> =
        p(ctx).getString("facts", "")!!.split('\n').filter { it.isNotBlank() }

    fun add(ctx: Context, fact: String) {
        val list = (all(ctx) + fact.replace('\n', ' ').trim()).takeLast(100)
        p(ctx).edit().putString("facts", list.joinToString("\n")).apply()
    }

    fun remove(ctx: Context, about: String): Int {
        val before = all(ctx)
        val after = before.filterNot { it.contains(about, ignoreCase = true) }
        p(ctx).edit().putString("facts", after.joinToString("\n")).apply()
        return before.size - after.size
    }
}

/** Last notifications, captured by the accessibility service. */
object Notifications {
    private data class N(val time: Long, val app: String, val text: String)
    private val list = ArrayDeque<N>()

    @Synchronized
    fun add(app: String, text: String) {
        if (text.isBlank()) return
        list.addLast(N(System.currentTimeMillis(), app, text.take(300)))
        while (list.size > 30) list.removeFirst()
    }

    @Synchronized
    fun summary(): String {
        if (list.isEmpty()) return "No notifications seen since Nova was switched on."
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        return list.reversed().take(20).joinToString("\n") { "${fmt.format(Date(it.time))} ${it.app}: ${it.text}" }
    }
}
