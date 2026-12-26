package com.avenor.nova

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.CalendarContract
import android.util.Base64
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.avenor.nova.ui.Nova
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Calendar

/** New skills: media keys, lists, places (location reminders). Camera eyes are run by the agent loop. */
object Extras {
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
        fn("media", "Control whatever music/video is playing (Spotify, YouTube…) without opening it.", mapOf(
            "action" to prop("STRING", "play, pause, toggle, next, previous or now_playing"),
        ), listOf("action")),
        fn("list_add", "Add items to one of the user's lists (shopping, todo, ideas… any name).", mapOf(
            "list" to prop("STRING", "List name, e.g. shopping"),
            "items" to prop("STRING", "Items, separated by commas"),
        ), listOf("list", "items")),
        fn("list_show", "Show a list, or all lists when no name is given.", mapOf("list" to prop("STRING", "List name (optional)"))),
        fn("list_done", "Tick off (or untick) an item on a list.", mapOf(
            "list" to prop("STRING", "List name"), "item" to prop("STRING", "Item words"),
        ), listOf("list", "item")),
        fn("list_remove", "Remove an item from a list, or the whole list when no item is given.", mapOf(
            "list" to prop("STRING", "List name"), "item" to prop("STRING", "Item words (optional)"),
        ), listOf("list")),
        fn("use_camera", "Open the camera so the user can take a photo, then look at it and answer a question about it " +
            "(what is this, read this, translate this, how many calories…).", mapOf(
            "question" to prop("STRING", "What to find out from the photo"),
        ), listOf("question")),
        fn("remember_place", "Save where the user is right now under a name (home, work, gym…).", mapOf(
            "name" to prop("STRING", "Place name"),
        ), listOf("name")),
        fn("place_reminder", "Remind the user of something when they arrive at or leave a place.", mapOf(
            "place" to prop("STRING", "A saved place name (home, work…) or an address"),
            "text" to prop("STRING", "What to remind them"),
            "when" to prop("STRING", "arrive or leave"),
        ), listOf("place", "text")),
        fn("keep_watch", "Look out for something and, when it happens, tell the user or do something for them. For every \"tell me when…\", \"when X happens, do Y\", \"keep an eye on…\" that isn't a time of day. Not for \"if …, otherwise …\": that's about right now, so check it now and do the half that fits.", mapOf(
            "event" to prop("STRING", "message (someone writes), notification (from an app or with certain words), package, arrive, leave, battery_below, battery_above, plugged_in, unplugged, headphones or open_app"),
            "who" to prop("STRING", "For message: the person's name (empty: anyone)"),
            "app" to prop("STRING", "Only from this app, or the app that's opened (optional)"),
            "words" to prop("STRING", "For notification: words it must contain. For package: out, delivered or sent (optional)"),
            "place" to prop("STRING", "For arrive/leave: home, work, or another saved place"),
            "percent" to prop("NUMBER", "For battery"),
            "then" to prop("STRING", "What you do then, as the user would ask it (e.g. 'turn the volume up'). Leave out to just tell them"),
            "remind" to prop("STRING", "What to remind them of then (optional)"),
            "every_time" to prop("BOOLEAN", "true for whenever / every time, false for once"),
        ), listOf("event")),
        fn("list_watches", "What you're keeping an eye out for."),
        fn("stop_watch", "Stop looking out for something.", mapOf("about" to prop("STRING", "Words from it, or 'everything'")), listOf("about")),
        fn("list_place_reminders", "List saved places and place reminders."),
        fn("start_focus", "Start focus mode: blocks distracting apps (TikTok, Instagram, YouTube…) and quiets notifications for a while.", mapOf(
            "minutes" to prop("NUMBER", "How long, in minutes (default 60)"),
            "block" to prop("STRING", "Extra apps to block, comma separated (optional)"),
            "goal" to prop("STRING", "What they're focusing on (optional), e.g. studying maths"),
        )),
        fn("stop_focus", "End focus mode early."),
        fn("look_at_photo", "Look at the user's newest photo or screenshot and answer a question about it.", mapOf(
            "kind" to prop("STRING", "screenshot, photo or any"),
            "question" to prop("STRING", "What to find out"),
        )),
        fn("share_photo", "Open the share sheet with the user's newest photo or screenshot (to send it to someone).", mapOf(
            "kind" to prop("STRING", "screenshot, photo or any"),
            "text" to prop("STRING", "Optional message to go with it"),
        )),
        fn("focus_status", "How much focus time is left."),
        fn("delete_place_reminder", "Delete place reminders containing some words.", mapOf("about" to prop("STRING", "Words to match")), listOf("about")),
    )
    val names = declarations.map { it.getString("name") }.toSet()
    fun kindOf(k: String): Boolean? = when (k.lowercase()) { "screenshot", "screenshots" -> true; "photo", "photos", "picture" -> false; else -> null }

    fun run(ctx: Context, name: String, a: JSONObject): String = runCatching {
        when (name) {
            "media" -> Media.act(ctx, a.optString("action"))
            "list_add" -> Lists.add(ctx, a.optString("list"), a.optString("items"))
            "list_show" -> Lists.show(ctx, a.optString("list"))
            "list_done" -> Lists.toggle(ctx, a.optString("list"), a.optString("item"))
            "list_remove" -> Lists.remove(ctx, a.optString("list"), a.optString("item"))
            "remember_place" -> Places.rememberHere(ctx, a.optString("name"))
            "place_reminder" -> Places.addReminder(ctx, a.optString("place"), a.optString("text"), a.optString("when", "arrive"))
            "list_place_reminders" -> Places.describe(ctx)
            "keep_watch" -> Watch.fromTool(ctx, a)
            "list_watches" -> Watch.describe(ctx)
            "stop_watch" -> Watch.stop(ctx, a.optString("about"))
            "start_focus" -> Focus.start(ctx, a.optInt("minutes", 60).takeIf { it > 0 } ?: 60, a.optString("block"), a.optString("goal"))
            "stop_focus" -> Focus.stop(ctx, early = true)
            "focus_status" -> Focus.status(ctx)
            "share_photo" -> Photos.share(ctx, kindOf(a.optString("kind")), a.optString("text"))
            "delete_place_reminder" -> Places.delete(ctx, a.optString("about"))
            else -> "Unknown skill."
        }
    }.getOrElse { "That didn't work: ${it.message}" }
}

// ---------------------------------------------------------------- Media

object Media {
    private val PLAYERS = Regex("(?i)spotify|youtube|music|soundcloud|deezer|tidal|podcast|audible|netflix|player")

    fun act(ctx: Context, action: String): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val key = when (action.lowercase().trim()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause", "stop" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle", "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return nowPlaying(am)
        }
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        return "Sent $action."
    }

    private fun nowPlaying(am: AudioManager): String {
        val last = Notifications.items().firstOrNull { PLAYERS.containsMatchIn(it.app) }
        val playing = am.isMusicActive
        return when {
            last != null -> (if (playing) "Playing" else "Last played") + " (${last.app}): ${last.title} ${last.text}".trim()
            playing -> "Something is playing, but I can't see what."
            else -> "Nothing is playing."
        }
    }
}

// ---------------------------------------------------------------- Lists

object Lists {
    data class Item(val text: String, val done: Boolean)
    val version = mutableIntStateOf(0)

    private fun file(c: Context) = File(c.filesDir, "nova_lists.json")
    fun all(c: Context): LinkedHashMap<String, MutableList<Item>> {
        val out = LinkedHashMap<String, MutableList<Item>>()
        runCatching {
            val j = JSONObject(file(c).readText())
            j.keys().forEach { k ->
                val arr = j.getJSONArray(k)
                out[k] = (0 until arr.length()).map { arr.getJSONObject(it).let { o -> Item(o.getString("t"), o.optBoolean("d")) } }.toMutableList()
            }
        }
        return out
    }
    private fun save(c: Context, m: Map<String, List<Item>>) {
        val j = JSONObject()
        m.forEach { (k, v) -> j.put(k, JSONArray().apply { v.forEach { put(JSONObject().put("t", it.text).put("d", it.done)) } }) }
        file(c).writeText(j.toString())
        Agent.onMain { version.intValue++ }
    }
    /** Exactly as it was before (after a test). */
    internal fun restore(c: Context, m: Map<String, List<Item>>) = save(c, m)
    private fun key(name: String) = name.trim().lowercase().removeSuffix(" list").ifBlank { "todo" }
    private fun find(m: Map<String, List<Item>>, name: String) = key(name).let { k -> m.keys.firstOrNull { it == k } ?: m.keys.firstOrNull { it.contains(k) || k.contains(it) } }

    fun add(c: Context, list: String, items: String): String {
        val m = all(c)
        val k = find(m, list) ?: key(list)
        val l = m.getOrPut(k) { mutableListOf() }
        val new = items.split(Regex("(?<!\\d),|,(?!\\d{2}(?!\\d))|\n")).map { it.trim() }.filter { it.isNotEmpty() && l.none { x -> x.text.equals(it, true) } }
        l.addAll(new.map { Item(it, false) })
        save(c, m)
        val open = l.count { !it.done }
        val what = when (new.size) { 0 -> return "Those are already on your $k list."; 1 -> new[0]; else -> new.dropLast(1).joinToString(", ") + " and " + new.last() }
        return "Added $what to your $k list ($open item${if (open == 1) "" else "s"} on it now)."
    }

    fun show(c: Context, list: String): String {
        val m = all(c)
        if (m.isEmpty()) return "No lists yet."
        val keys = if (list.isBlank()) m.keys.toList() else listOfNotNull(find(m, list)).ifEmpty { return "No list called $list. Lists: ${m.keys.joinToString()}" }
        return keys.joinToString("\n\n") { k -> "$k:\n" + m[k]!!.joinToString("\n") { (if (it.done) "✓ " else "• ") + it.text }.ifEmpty { "(empty)" } }
    }

    fun toggle(c: Context, list: String, item: String): String {
        val m = all(c)
        val k = find(m, list) ?: return "No list called $list."
        val l = m[k]!!
        val i = l.indexOfFirst { it.text.contains(item.trim(), true) }.takeIf { it >= 0 } ?: return "No \"$item\" on $k."
        l[i] = l[i].copy(done = !l[i].done)
        save(c, m)
        return (if (l[i].done) "Ticked off " else "Unticked ") + l[i].text + "."
    }

    private const val HI = "(?:(?:hey|ok|okay|and|now|so|oh|wait|sorry|actually|nova|please|can you|could you),? +)*"
    private val OFF = Regex("(?i)^\\s*$HI(?:take|cross|scratch|remove|delete|drop|leave)(?: out| off)? (?:the )?(.{2,40}?)(?: off| out)?(?: (?:of|from) (?:it|that|the list|that list))?(?: again)?(?:(?:,| and| then|, and)+ (?:add|put)(?: on)? (.{2,80}?)(?: on)?(?: (?:to|on) (?:it|that|the list|that list))?(?: instead)?)?[.!? ]*$")
    private val SWAP = Regex("(?i)^\\s*$HI(?:swap|change|replace) (?:the )?(.{2,40}?) (?:for|to|with|by) (.{2,40}?)[.!? ]*$")
    private val MORE = Regex("(?i)^\\s*$HI(?:add|put) (.{2,80}?)(?: (?:to|on) (?:it|that|the list|that list)(?: too)?| too| as well)[.!? ]*$")
    /** "Take jam off again and add cheese", right after a list: [last] is what she said then, with the list's name in it. Null when it isn't about that list. */
    fun change(c: Context, said: String, last: String): String? {
        val m = all(c); val k = m.keys.filter { Regex("(?i)(?<![\\p{L}])${Regex.escape(it)}(?: list|[.:]|$)").containsMatchIn(last) }.maxByOrNull { it.length } ?: return null
        val l = m[k]!!; val g = (SWAP.find(said) ?: OFF.find(said))?.groupValues
        val out = g?.get(1)?.trim()?.let { x -> x.split(Regex(",| and ")).map { it.trim().removePrefix("the ") }.filter { it.isNotEmpty() } }.orEmpty()
        val new = (g?.get(2) ?: MORE.find(said)?.groupValues?.get(1) ?: return null).split(Regex(",| and ")).map { it.trim() }.filter { it.isNotEmpty() }
        if (new.any { Regex("(?i)\\b(?:remind\\w*|alarm|timer|event|contact|volume|brightness|send|text|call|open|then|but|if|to my)\\b").containsMatchIn(it) }) return null
        // Everything that has to go is really on it, under exactly that name. Otherwise it was about something else.
        val gone = out.map { x -> l.singleOrNull { it.text.equals(x, true) } ?: return null }
        if (gone.isEmpty() && new.isEmpty()) return null
        l.removeAll(gone); val add = new.filter { n -> l.none { it.text.equals(n, true) } }; l.addAll(add.map { Item(it, false) }); save(c, m)
        fun names(x: List<String>) = if (x.size < 2) x.firstOrNull().orEmpty() else x.dropLast(1).joinToString(", ") + " and " + x.last()
        return listOfNotNull(names(gone.map { it.text }).takeIf { it.isNotEmpty() }?.let { "took $it off" }, names(add).takeIf { it.isNotEmpty() }?.let { "added $it" }).joinToString(" and ").replaceFirstChar { it.uppercase() }.ifEmpty { "That was on it already" } +
            ". On your $k list now: ${names(l.filter { !it.done }.map { it.text }).ifEmpty { "nothing" }}."
    }

    fun remove(c: Context, list: String, item: String): String {
        val m = all(c)
        val k = find(m, list) ?: return "No list called $list."
        if (item.isBlank()) { m.remove(k); save(c, m); return "Deleted the $k list." }
        val n = m[k]!!.removeAll { it.text.contains(item.trim(), true) }
        save(c, m)
        return if (n) "Removed it from $k." else "No \"$item\" on $k."
    }
}

@Composable
fun ListsPage(onSuggest: (String) -> Unit) {
    val ctx = LocalContext.current
    val v by Lists.version
    val lists = remember(v) { Lists.all(ctx) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text("Lists", fontFamily = Nova.Serif, fontSize = 42.sp, color = Nova.Text, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
        Text(
            "Shopping, to-dos, ideas: just tell Nova \"add milk to shopping\". Tap an item to tick it off.",
            color = Nova.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 6.dp, bottom = 12.dp),
        )
        lists.forEach { (name, items) ->
            GlassCard(Modifier.fillMaxWidth().padding(bottom = 10.dp), padding = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name.replaceFirstChar { it.uppercase() }, fontFamily = Nova.Serif, fontSize = 24.sp, color = Nova.Text, modifier = Modifier.weight(1f))
                    Text("${items.count { !it.done }} left", color = Nova.Pink, fontSize = 12.sp)
                }
                Spacer(Modifier.height(6.dp))
                items.forEach { it ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { Lists.toggle(ctx, name, it.text) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(if (it.done) "✓" else "○", color = if (it.done) Nova.Pink else Nova.Muted, fontSize = 14.sp, modifier = Modifier.width(24.dp))
                        Text(
                            it.text, color = if (it.done) Nova.Faint else Nova.Text, fontSize = 14.sp,
                            textDecoration = if (it.done) TextDecoration.LineThrough else null,
                        )
                    }
                }
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (items.any { it.done }) Box(
                        Modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
                            .clickable { items.filter { it.done }.forEach { d -> Lists.remove(ctx, name, d.text) } }.padding(horizontal = 14.dp, vertical = 7.dp),
                    ) { Text("Clear ticked", color = Nova.Muted, fontSize = 12.sp) }
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
                            .clickable { Lists.remove(ctx, name, "") }.padding(horizontal = 14.dp, vertical = 7.dp),
                    ) { Text("Delete list", color = Nova.Danger, fontSize = 12.sp) }
                }
            }
        }
        if (lists.isEmpty()) {
            Spacer(Modifier.height(8.dp))
            listOf("Add milk, eggs and bread to my shopping list", "Make a todo list: call the bank, book the dentist").forEach { s ->
                GlassCard(Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable { onSuggest(s) }, padding = 14.dp) {
                    Text(s, color = Nova.Muted, fontSize = 13.sp)
                }
            }
        }
        Spacer(Modifier.height(100.dp))
    }
}

// ---------------------------------------------------------------- Camera eyes

/** Opens the phone's own camera app (no camera permission needed), waits for the photo, then Gemini looks at it. */
object Camera {
    @Volatile var pending: CompletableDeferred<Boolean>? = null

    suspend fun look(ctx: Context, cfg: AiConfig, task: String, question: String): String {
        if (cfg.geminiKey.isBlank()) return "Seeing through the camera needs a Gemini key (Settings)."
        val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
        val photo = File(dir, "photo.jpg").apply { delete() }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", photo)
        val done = CompletableDeferred<Boolean>()
        pending = done
        ctx.startActivity(Intent(ctx, CaptureActivity::class.java).putExtra("uri", uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val ok = withTimeoutOrNull(120_000) { done.await() } ?: false
        pending = null
        if (!ok || !photo.exists() || photo.length() == 0L) return "The user didn't take a photo."
        val b64 = withContext(Dispatchers.IO) { small(photo) } ?: return "Couldn't read the photo."
        return withContext(Dispatchers.IO) {
            runCatching {
                Gemini.ask(cfg.geminiKey, GEMINI_SMART,
                    "The user took this photo for their assistant. Task: \"$task\". Question: $question\nAnswer clearly and briefly.", b64)
            }.getOrElse { "Couldn't look at the photo: ${it.message}" }
        }.also { photo.delete() }
    }

    private fun small(f: File): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1280) sample *= 2
        val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
        bmp.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}

class CaptureActivity : ComponentActivity() {
    private val take = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        Camera.pending?.complete(ok)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        @Suppress("DEPRECATION")
        val uri = intent.getParcelableExtra<Uri>("uri")
        if (uri == null) { Camera.pending?.complete(false); finish(); return }
        runCatching { take.launch(uri) }.onFailure { Camera.pending?.complete(false); finish() }
    }
}

// ---------------------------------------------------------------- Places & location reminders

object Places {
    data class Place(val name: String, val lat: Double, val lon: Double)
    data class Reminder(val id: Int, val place: String, val lat: Double, val lon: Double, val text: String, val leaving: Boolean)

    private fun prefs(c: Context) = c.getSharedPreferences("nova_places", Context.MODE_PRIVATE)

    fun hasPermission(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasBackground(c: Context) = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun places(c: Context): List<Place> = runCatching {
        val a = JSONArray(prefs(c).getString("places", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Place(o.getString("n"), o.getDouble("la"), o.getDouble("lo")) } }
    }.getOrDefault(emptyList())

    fun reminders(c: Context): List<Reminder> = runCatching {
        val a = JSONArray(prefs(c).getString("reminders", "[]"))
        (0 until a.length()).map {
            a.getJSONObject(it).let { o -> Reminder(o.getInt("i"), o.getString("p"), o.getDouble("la"), o.getDouble("lo"), o.getString("t"), o.optBoolean("l")) }
        }
    }.getOrDefault(emptyList())

    private fun savePlaces(c: Context, l: List<Place>) = prefs(c).edit().putString("places",
        JSONArray().apply { l.forEach { put(JSONObject().put("n", it.name).put("la", it.lat).put("lo", it.lon)) } }.toString()).apply()

    private fun saveReminders(c: Context, l: List<Reminder>) = prefs(c).edit().putString("reminders",
        JSONArray().apply { l.forEach { put(JSONObject().put("i", it.id).put("p", it.place).put("la", it.lat).put("lo", it.lon).put("t", it.text).put("l", it.leaving)) } }.toString()).apply()

    /** A place you gave a name; "the gym" and "gym" are the same one. */
    fun saved(c: Context, name: String): Place? { val n = name.trim().lowercase().removePrefix("the ").removePrefix("my "); return places(c).firstOrNull { it.name.removePrefix("the ").removePrefix("my ") == n } }
    /** Are you there, as far as the phone knew in the last ten minutes? (It isn't asked to look for you.) */
    @Suppress("MissingPermission")
    fun near(c: Context, p: Place, metres: Float): Boolean {
        if (!hasPermission(c)) return false
        val lm = c.getSystemService(LocationManager::class.java)
        val l = lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.filter { System.currentTimeMillis() - it.time < 10 * 60_000 }.minByOrNull { it.accuracy } ?: return false
        return FloatArray(1).also { Location.distanceBetween(l.latitude, l.longitude, p.lat, p.lon, it) }[0] < metres + l.accuracy
    }

    private const val NEEDS = "Location is off for Nova. Tell the user to open Nova ⚙ Settings → Location reminders → Allow (and choose \"Allow all the time\")."

    @Suppress("MissingPermission")
    private fun here(c: Context): Location? {
        if (!hasPermission(c)) return null
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 10 * 60_000 }
            .minByOrNull { it.accuracy }
            ?: run {
                // Ask for a fresh fix (up to ~15 s).
                val latch = java.util.concurrent.CountDownLatch(1)
                var got: Location? = null
                val provider = if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
                val listener = android.location.LocationListener { got = it; latch.countDown() }
                runCatching { lm.requestLocationUpdates(provider, 0L, 0f, listener, android.os.Looper.getMainLooper()) }
                latch.await(15, java.util.concurrent.TimeUnit.SECONDS)
                lm.removeUpdates(listener)
                got ?: runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
            }
    }

    fun rememberHere(c: Context, name: String): String {
        if (!hasPermission(c)) return NEEDS
        val loc = here(c) ?: return "I couldn't get your location right now (is location turned on?)."
        val n = name.trim().lowercase().ifBlank { "here" }
        savePlaces(c, places(c).filter { it.name != n } + Place(n, loc.latitude, loc.longitude))
        Watch.places(c) // "when I get home" was waiting for this
        return "Saved this spot as \"$n\"."
    }

    fun addReminder(c: Context, place: String, text: String, whenWord: String): String {
        if (!hasPermission(c)) return NEEDS
        val p = place.trim().lowercase()
        val saved = places(c).firstOrNull { it.name == p } ?: places(c).firstOrNull { it.name.contains(p) || p.contains(it.name) }
        val (lat, lon, label) = if (saved != null) Triple(saved.lat, saved.lon, saved.name) else {
            @Suppress("DEPRECATION")
            val a = runCatching { Geocoder(c).getFromLocationName(place, 1)?.firstOrNull() }.getOrNull()
                ?: return "I don't know where \"$place\" is. Save it first (\"remember this place as $place\" while you're there) or give an address."
            Triple(a.latitude, a.longitude, place.trim())
        }
        val r = Reminder((System.currentTimeMillis() % 1_000_000_000).toInt(), label, lat, lon, text.trim(), whenWord.lowercase().startsWith("leav"))
        saveReminders(c, reminders(c) + r)
        register(c, r)
        return "I'll remind you \"${r.text}\" when you ${if (r.leaving) "leave" else "get to"} $label." +
            if (!hasBackground(c)) " (Tip: allow location \"all the time\" in Settings so this works when Nova is closed.)" else ""
    }

    fun describe(c: Context): String {
        val p = places(c); val r = reminders(c)
        if (p.isEmpty() && r.isEmpty()) return "No saved places or place reminders."
        return "Places: " + p.joinToString { it.name }.ifEmpty { "none" } + "\nReminders:\n" +
            r.joinToString("\n") { "• ${if (it.leaving) "Leaving" else "At"} ${it.place}: ${it.text}" }.ifEmpty { "none" }
    }

    fun delete(c: Context, about: String): String {
        val gone = reminders(c).filter { it.text.contains(about, true) || it.place.contains(about, true) }
        gone.forEach { unregister(c, it) }
        saveReminders(c, reminders(c) - gone.toSet())
        return "Deleted ${gone.size} place reminder(s)."
    }

    private fun pi(c: Context, r: Reminder) = PendingIntent.getBroadcast(
        c, r.id, Intent(c, PlaceReceiver::class.java).putExtra("id", r.id),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
    )

    @Suppress("MissingPermission")
    private fun register(c: Context, r: Reminder) {
        if (!hasPermission(c)) return
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        runCatching { lm.addProximityAlert(r.lat, r.lon, 150f, -1, pi(c, r)) }
            .onFailure { ActivityLog.log("warn", "Place reminder not set: ${it.message}") }
    }

    private fun unregister(c: Context, r: Reminder) {
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        runCatching { lm.removeProximityAlert(pi(c, r)) }
    }

    fun registerAll(c: Context) { reminders(c).forEach { register(c, it) }; Watch.places(c) }

    fun fired(c: Context, id: Int, entering: Boolean) {
        val r = reminders(c).firstOrNull { it.id == id } ?: return
        if (entering == r.leaving) return // wrong direction: keep waiting
        Nudges.notify(c, "📍 ${r.place}", r.text, id)
        Agent.init(c)
        Agent.say("📍 Reminder (${if (r.leaving) "leaving" else "at"} ${r.place}): ${r.text}")
        unregister(c, r)
        saveReminders(c, reminders(c).filter { it.id != id })
    }
}

class PlaceReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            Places.registerAll(ctx); Nudges.schedule(ctx); return
        }
        val entering = intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, true)
        intent.getIntExtra("watch", -1).let { if (it >= 0) { Watch.moved(ctx, it, entering); return } }
        Places.fired(ctx, intent.getIntExtra("id", -1), intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, true))
    }
}

/** Settings row: lets the user grant location for place reminders. */
@Composable
fun LocationAllow() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val fine = remember(tick) { Places.hasPermission(ctx) }
    val bg = remember(tick) { Places.hasBackground(ctx) }
    val bgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++; Places.registerAll(ctx) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        tick++
        if (Places.hasPermission(ctx)) { Places.registerAll(ctx); if (Build.VERSION.SDK_INT >= 29 && !Places.hasBackground(ctx)) bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Location reminders", color = Nova.Text, fontSize = 14.sp)
            Text(
                when { !fine -> "Off: lets Nova remind you when you arrive somewhere"; !bg -> "On while Nova is open. Choose \"Allow all the time\" for always"; else -> "On, all the time" },
                color = Nova.Muted, fontSize = 12.sp,
            )
        }
        if (!fine || !bg) Box(
            Modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
                .clickable {
                    if (!fine) launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    else if (Build.VERSION.SDK_INT >= 29) bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                }.padding(horizontal = 14.dp, vertical = 7.dp),
        ) { Text("Allow", color = Nova.PinkLight, fontSize = 12.sp) }
    }
}

// ---------------------------------------------------------------- Proactive nudges

/** Nova messages you first: a morning hello, low battery, a meeting coming up. Checked about every 30 minutes. */
object Nudges {
    private const val CHANNEL = "nova_nudges"

    fun on(c: Context) = c.getSharedPreferences("nova", Context.MODE_PRIVATE).getBoolean("proactive", true)

    fun schedule(c: Context) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(c, 4242, Intent(c, NudgeReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        am.cancel(pi)
        if (on(c)) am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 15 * 60_000,
            AlarmManager.INTERVAL_HALF_HOUR, pi)
    }

    fun notify(c: Context, title: String, text: String, id: Int = (System.currentTimeMillis() % 100000).toInt(), tab: Tab? = null) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Nova messages", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(c, if (tab == null) 7 else 700 + tab.ordinal, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { tab?.let { putExtra(MainActivity.EXTRA_TAB, it.name) } },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = (if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(c, CHANNEL) else @Suppress("DEPRECATION") android.app.Notification.Builder(c))
            .setSmallIcon(R.drawable.ic_tile).setContentTitle(title).setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build()
        runCatching { nm.notify(id, n) }
    }

    /** Says something in chat and as a notification. */
    private fun message(c: Context, title: String, text: String) {
        notify(c, title, text)
        Agent.init(c)
        Agent.say(text)
    }

    fun check(c: Context) {
        runCatching { NovaWidget.update(c) }
        if (!on(c)) return
        val p = c.getSharedPreferences("nova_nudges", Context.MODE_PRIVATE)
        val now = Calendar.getInstance()
        val hour = now.get(Calendar.HOUR_OF_DAY)
        val today = now.get(Calendar.YEAR) * 1000 + now.get(Calendar.DAY_OF_YEAR)
        val name = Memory.facts(c).firstNotNullOfOrNull { Regex("(?i)\\bname is (\\p{L}+)").find(it.text)?.groupValues?.get(1) }
        val hi = if (name.isNullOrBlank()) "" else " $name"

        // Battery: once per discharge, below 15 %.
        val bm = c.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = Stats.battery(c).percent
        if (bm.isCharging || level > 25) p.edit().putBoolean("battery_warned", false).apply()
        else if (level in 1..15 && !p.getBoolean("battery_warned", false) && hour in 7..23) {
            p.edit().putBoolean("battery_warned", true).apply()
            message(c, "Battery at $level%", "Hey$hi, you're at $level% battery. Want me to turn on battery saver? Just say the word.")
        }

        // Upcoming event in the next 15–60 minutes.
        if (ContextCompat.checkSelfPermission(c, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) runCatching {
            val start = System.currentTimeMillis() + 10 * 60_000
            val end = System.currentTimeMillis() + 60 * 60_000
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
                android.content.ContentUris.appendId(it, start); android.content.ContentUris.appendId(it, end)
            }.build()
            c.contentResolver.query(uri, arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY), null, null, CalendarContract.Instances.BEGIN)?.use { cur ->
                while (cur.moveToNext()) {
                    if (cur.getInt(3) == 1) continue
                    val key = "ev_${cur.getLong(0)}_${cur.getLong(2)}"
                    if (p.getBoolean(key, false)) continue
                    p.edit().putBoolean(key, true).apply()
                    val mins = ((cur.getLong(2) - System.currentTimeMillis()) / 60_000).coerceAtLeast(1)
                    message(c, "Coming up in $mins min", "Heads up$hi: \"${cur.getString(1)}\" starts in $mins minutes.")
                    break
                }
            }
        }

        // In the middle of a job her good night can wait for the next time she looks. (It once landed right in an answer.)
        if (Agent.running.value) return
        // While you focus, she keeps the chit-chat for later (battery and meetings still get through).
        val focusing = Focus.isOn(c)

        // Night summary: what she did for you today.
        if (!focusing && hour in 21..22 && p.getInt("night_day", 0) != today) {
            Diary.init(c)
            val start = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }.timeInMillis
            val done = Diary.entries.filter { it.kind == "task" && it.time >= start }
            if (done.isNotEmpty()) {
                p.edit().putInt("night_day", today).apply()
                val secs = done.sumOf { it.seconds.toDouble() }.toInt()
                val xp = done.sumOf { it.points }
                val good = done.count { it.rating > 0 }; val bad = done.count { it.rating < 0 }
                val time = if (secs >= 60) "${secs / 60}m ${secs % 60}s" else "${secs}s"
                val verdict = when {
                    bad > good -> "Not my best day. Tomorrow I'll be better, promise."
                    good > 0 -> "You said I did well $good time${if (good == 1) "" else "s"} 🥹"
                    else -> "Rate me tomorrow so I know how I'm doing!"
                }
                message(c, "Today with Nova", "Today I did ${done.size} thing${if (done.size == 1) "" else "s"} for you in $time total " +
                    "(${if (xp >= 0) "+" else ""}$xp XP, now level ${Diary.level}). $verdict Goodnight$hi 🌙")
            }
        }

        // Morning hello, once a day between 7 and 11.
        if (!focusing && hour in 7..10 && p.getInt("morning_day", 0) != today) {
            p.edit().putInt("morning_day", today).apply()
            val greet = when (Diary.feeling()) {
                Diary.Feeling.Proud, Diary.Feeling.Happy -> "Good morning$hi ☀️ I'm in a great mood today."
                Diary.Feeling.Down, Diary.Feeling.Unsure -> "Morning$hi. I messed up a bit lately, but today I'll do better. Promise."
                else -> "Good morning$hi ☀️"
            }
            // The real thing: weather, calendar, messages. Not when a routine already gave it this morning.
            if (Brief.givenThisMorning(c)) return
            message(c, "Good morning", Brief.text(c, greet))
        }
    }
}

class NudgeReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val r = goAsync()
        Thread {
            runCatching { if (intent.action != null) Dreams.schedule(ctx); Dreams.maybe(ctx) }.onFailure { ActivityLog.log("warn", "Dream: ${it.message}") }
            runCatching { Exams.check(ctx) }.onFailure { ActivityLog.log("warn", "Exam: ${it.message}") }
            runCatching { Agent.init(ctx); Soul.grow(ctx) }.onFailure { ActivityLog.log("warn", "Who she is: ${it.message}") }
            runCatching { Explore.plan(ctx) }.onFailure { ActivityLog.log("warn", "Asking to explore: ${it.message}") }
            runCatching { Hobby.maybe(ctx) }.onFailure { ActivityLog.log("warn", "Her hobby: ${it.message}") }
            runCatching { Agent.init(ctx); Scrapbook.maybe(ctx) }.onFailure { ActivityLog.log("warn", "Her scrapbook: ${it.message}") }
            runCatching { Nudges.check(ctx) }.onFailure { ActivityLog.log("warn", "Nudge: ${it.message}") }
            r.finish()
        }.start()
    }
}


// ---------------------------------------------------------------- Smart replies

/** Drafts a reply to a message in the user's own style (they always see it before it's sent). */
object SmartReply {
    fun suggest(c: Context, who: String, message: String): String {
        val cfg = Agent.configFrom(c)
        val prompt = """
            Write a short reply the user could send to this message. Write it as the user, in their style, same language as the message.
            How the user writes (learned): ${Memory.style(c).ifBlank { "casual, short" }}
            What you know about the user: ${Memory.asPrompt(c).take(800)}
            From: $who
            Message: "$message"
            Reply with only the message text, no quotes, max 2 sentences.
        """.trimIndent()
        val out = runCatching { Agent.askText(cfg, prompt, json = false) }.getOrNull()
            ?: return "Couldn't think of a reply right now (check your keys in Settings)."
        return out.trim().removeSurrounding("\"").take(400)
    }
}

// ---------------------------------------------------------------- Photos

/** Her access to your newest photos and screenshots: look at one, or share it. */
object Photos {
    private val PERM = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    fun permission() = PERM
    fun allowed(c: Context) = ContextCompat.checkSelfPermission(c, PERM) == PackageManager.PERMISSION_GRANTED
    const val NEEDS = "Nova can't see photos yet. Tell the user to open ⚙ Settings → Photos → Allow."

    data class Pic(val uri: Uri, val name: String, val taken: Long)

    /** Newest pictures; [screenshots] true = only screenshots, false = only camera photos, null = any. */
    fun latest(c: Context, screenshots: Boolean?, count: Int = 1): List<Pic> {
        if (!allowed(c)) return emptyList()
        val col = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val proj = arrayOf(android.provider.MediaStore.Images.Media._ID, android.provider.MediaStore.Images.Media.DISPLAY_NAME,
            android.provider.MediaStore.Images.Media.DATE_ADDED, android.provider.MediaStore.Images.Media.RELATIVE_PATH)
        val out = ArrayList<Pic>()
        c.contentResolver.query(col, proj, null, null, android.provider.MediaStore.Images.Media.DATE_ADDED + " DESC")?.use { cur ->
            while (cur.moveToNext() && out.size < count) {
                val path = (cur.getString(3) ?: "") + (cur.getString(1) ?: "")
                val isShot = path.contains("screenshot", ignoreCase = true)
                if (screenshots == true && !isShot) continue
                if (screenshots == false && isShot) continue
                out.add(Pic(android.content.ContentUris.withAppendedId(col, cur.getLong(0)), cur.getString(1) ?: "photo", cur.getLong(2) * 1000))
            }
        }
        return out
    }

    fun share(c: Context, screenshots: Boolean?, text: String): String {
        if (!allowed(c)) return NEEDS
        val p = latest(c, screenshots).firstOrNull() ?: return "I couldn't find a ${if (screenshots == true) "screenshot" else "photo"}."
        val send = Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, p.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (text.isNotBlank()) send.putExtra(Intent.EXTRA_TEXT, text)
        c.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        return "Opened the share sheet with ${p.name}. Pick the app/person on screen (or tap it for the user if they named someone)."
    }

    /** Small JPEG (base64) of the newest picture, for Gemini to look at. */
    fun jpeg(c: Context, screenshots: Boolean?): String? {
        val p = latest(c, screenshots).firstOrNull() ?: return null
        val bmp = c.contentResolver.openInputStream(p.uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 4 }) } ?: return null
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    suspend fun look(c: Context, cfg: AiConfig, task: String, screenshots: Boolean?, question: String): String {
        if (!allowed(c)) return NEEDS
        if (cfg.geminiKey.isBlank()) return "Looking at photos needs a Gemini key (Settings)."
        val img = withContext(Dispatchers.IO) { jpeg(c, screenshots) } ?: return "I couldn't find a ${if (screenshots == true) "screenshot" else "photo"}."
        return withContext(Dispatchers.IO) {
            runCatching {
                Gemini.ask(cfg.geminiKey, GEMINI_SMART, "This is the user's latest ${if (screenshots == true) "screenshot" else "photo"}. Task: \"$task\". " +
                    "Question: ${question.ifBlank { "What's in it?" }}\nAnswer clearly and briefly.", img)
            }.getOrElse { "Couldn't look at it: ${it.message}" }
        }
    }
}

/** Settings row: lets Nova see your photos. */
@Composable
fun PhotosAllow() {
    val ctx = LocalContext.current
    var ok by remember { mutableStateOf(Photos.allowed(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok = Photos.allowed(ctx) }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Photos", color = Nova.Text, fontSize = 14.sp)
            Text(if (ok) "On: she can look at and share your newest photos" else "Off: \"what's in my last screenshot?\", \"send my last photo to Mum\"",
                color = Nova.Muted, fontSize = 12.sp)
        }
        if (!ok) Box(
            Modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
                .clickable { launcher.launch(Photos.permission()) }.padding(horizontal = 14.dp, vertical = 7.dp),
        ) { Text("Allow", color = Nova.PinkLight, fontSize = 12.sp) }
    }
}
