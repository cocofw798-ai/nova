package com.avenor.nova

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Nova reads the phone's own data directly (much faster than tapping through apps):
 * contacts, the calendar and recent calls, and can call someone straight away.
 */
object PhoneData {
    val PERMISSIONS = arrayOf(
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.READ_CALENDAR,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.CALL_PHONE,
    )

    fun allGranted(ctx: Context) = PERMISSIONS.all { has(ctx, it) }
    private fun has(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    /**
     * Somebody you know has another number: she opens that contact, swaps the number, saves, and looks whether it's really there.
     * Their name and the old number; null when it isn't clear who or which number is meant (then her AI looks at it).
     */
    suspend fun newNumber(svc: AgentService, name: String, phone: String): Pair<String, String>? {
        if (!has(svc, Manifest.permission.READ_CONTACTS)) return null
        val p = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        class Row(val id: Long, val key: String, val name: String, val number: String)
        fun rows(where: String, arg: String): List<Row> = svc.contentResolver.query(p, arrayOf(ContactsContract.CommonDataKinds.Phone.CONTACT_ID, ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), where, arrayOf(arg), null)?.use { q ->
            buildList { while (q.moveToNext()) add(Row(q.getLong(0), q.getString(1).orEmpty(), q.getString(2).orEmpty(), q.getString(3).orEmpty())) } }.orEmpty()
        val mine = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { rows("${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} = ? COLLATE NOCASE", name) }.getOrDefault(emptyList()) }
        // Two people with this name, or somebody with two numbers: not for her to guess.
        if (mine.isEmpty() || mine.map { it.id }.distinct().size != 1 || mine.map { it.number.filter(Char::isDigit) }.distinct().size != 1) return null
        val r = mine.first(); val save = Regex("\"Save\"|\\(Save\\)")
        if (Vault.sameNumber(r.number, phone)) return null
        if (runCatching { svc.startActivity(Intent(Intent.ACTION_EDIT).setDataAndType(ContactsContract.Contacts.getLookupUri(r.id, r.key), ContactsContract.Contacts.CONTENT_ITEM_TYPE)
                .putExtra("finishActivityOnSaveCompleted", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) }.isFailure) return null
        if (svc.waitFor(9000) { save.containsMatchIn(it) } == null) return null
        var swapped = false
        for (t in 0 until 6) { swapped = svc.swapNumber(r.number, phone); if (swapped) break; kotlinx.coroutines.delay(400) }
        if (!swapped) return null
        kotlinx.coroutines.delay(250)
        svc.findAndClick("Save", searchList = false)
        // The phone book itself has the last word.
        for (t in 0 until 24) {
            kotlinx.coroutines.delay(300)
            val now = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { rows("${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} = ? COLLATE NOCASE", name) }.getOrDefault(emptyList()) }
            if (now.isNotEmpty() && now.all { Vault.sameNumber(it.number, phone) }) return r.name to r.number
        }
        return null
    }

    private const val NO_PERMISSION = "Nova isn't allowed to read this yet. Tell the user: open Settings → Phone data → Allow."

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
        fn("find_contact", "Look up a contact's phone numbers, email and home address by name (also nicknames like mum, if saved that way).",
            mapOf("name" to prop("STRING", "Name to search for")), listOf("name")),
        fn("new_contact", "Open the phone's 'new contact' form with the name, number and email already filled in. Then tap Save on screen. Much faster than tapping through the Contacts app.",
            mapOf("name" to prop("STRING", "Full name"), "phone" to prop("STRING", "Phone number"), "email" to prop("STRING", "Email (optional)")), listOf("name")),
        fn("calendar_events", "Read the user's calendar: events from today for a number of days, with when they start and end, where, and the notes in them.",
            mapOf("days" to prop("INTEGER", "1 = today, 2 = today and tomorrow, 7 = this week")), emptyList()),
        fn("recent_calls", "Read recent phone calls (who, when, missed or not).",
            mapOf("count" to prop("INTEGER", "How many, default 10")), emptyList()),
        fn("apps_by_size", "The apps on this phone, biggest first, with size and when each was installed. Use it for 'which app is biggest', 'which apps could I delete', 'what takes space'.",
            mapOf("count" to prop("INTEGER", "How many, default 15")), emptyList()),
        fn("call_now", "Call a phone number straight away (use when the user asked to call someone).",
            mapOf("number" to prop("STRING", "Phone number")), listOf("number")),
    )
    val names = declarations.map { it.getString("name") }.toSet()

    fun run(ctx: Context, name: String, a: JSONObject): String = runCatching {
        when (name) {
            "find_contact" -> findContact(ctx, a.optString("name"))
            "new_contact" -> {
                // Found on the test phone: in the Contacts app she kept tapping "Add" on the favourites tab (134s).
                val i = android.content.Intent(android.provider.ContactsContract.Intents.Insert.ACTION)
                    .setType(android.provider.ContactsContract.RawContacts.CONTENT_TYPE)
                    .putExtra(android.provider.ContactsContract.Intents.Insert.NAME, a.optString("name"))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
                a.optString("phone").takeIf { it.isNotBlank() }?.let { i.putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, it) }
                a.optString("email").takeIf { it.isNotBlank() }?.let { i.putExtra(android.provider.ContactsContract.Intents.Insert.EMAIL, it) }
                runCatching { ctx.startActivity(i) }.fold({ "Opened the new contact form, filled in. Check it on screen, then tap Save." }, { "Couldn't open the contact form: ${it.message}" })
            }
            "calendar_events" -> events(ctx, a.optInt("days", 1).coerceIn(1, 31))
            "apps_by_size" -> appsBySize(ctx, a.optInt("count", 15).coerceIn(1, 40))
            "recent_calls" -> calls(ctx, a.optInt("count", 10).coerceIn(1, 30))
            "call_now" -> {
                if (!has(ctx, Manifest.permission.CALL_PHONE)) {
                    ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(a.optString("number")))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    "Dialer opened (no permission to call directly); the user taps call."
                } else {
                    ctx.startActivity(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(a.optString("number")))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    "Calling."
                }
            }
            else -> "Unknown."
        }
    }.getOrElse { "Couldn't: ${it.message}" }

    /** Everybody in the contacts whose name has all the words of [who] in it; null without permission. */
    fun called(ctx: Context, who: String): List<String>? = if (!has(ctx, Manifest.permission.READ_CONTACTS)) null else runCatching {
        val w = who.lowercase().split(' ').filter { it.isNotEmpty() }
        everybody(ctx).filter { n -> n.lowercase().split(Regex("[^\\p{L}\\p{N}'.-]+")).toSet().containsAll(w) }
    }.getOrNull()
    private fun everybody(ctx: Context): List<String> { val out = LinkedHashSet<String>()
        ctx.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null)?.use { c -> while (c.moveToNext()) c.getString(0)?.let { out.add(it) } }
        return out.toList() }
    /** Is [phone] in the phone book? Null when she can't tell. */
    fun knows(ctx: Context, phone: String): Boolean? = if (!has(ctx, Manifest.permission.READ_CONTACTS)) null else runCatching {
        ctx.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { c -> var f = false; while (!f && c.moveToNext()) f = Vault.sameNumber(c.getString(0).orEmpty(), phone); f }
    }.getOrNull()
    /** The one contact that [said] is about. */
    fun mentioned(ctx: Context, said: String): String? = if (!has(ctx, Manifest.permission.READ_CONTACTS)) null else runCatching { everybody(ctx).filter { WatchWords.names(it, said) }.let { l -> l.filter { a -> l.none { b -> b != a && b.contains(a, true) } } }.singleOrNull() }.getOrNull()
    /** Somebody else's name for the user: out. Theirs is what they told her about themselves. */
    fun notYou(ctx: Context, text: String): String = Smarts.wrongName(text)?.takeIf { (n, _) -> Memory.facts(ctx).none { it.text.contains(n, true) } && !called(ctx, n).isNullOrEmpty() }?.second ?: text
    /** Somebody who shares a name with [who]: "Priya Ito" for "Priya Novak". */
    fun nearly(ctx: Context, who: String): List<String> = runCatching { val w = who.lowercase().split(' ').filter { it.length > 1 }.toSet(); everybody(ctx).filter { n -> n.lowercase().split(' ').any { it in w } }.take(3) }.getOrDefault(emptyList())
    /** The one contact called [who] and their number(s), or null when it's nobody or more than one. */
    fun numberOf(ctx: Context, who: String): Pair<String, List<String>>? { val n = called(ctx, who)?.distinct()?.singleOrNull() ?: return null; val out = LinkedHashMap<String, String>()
        runCatching { ctx.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER), "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} = ?", arrayOf(n), null)?.use { c -> while (c.moveToNext()) c.getString(0)?.let { x -> out.putIfAbsent(x.filter { it.isDigit() }, x) } } }
        return n to out.values.toList() }

    // ---------- For her desk: the same data, but as it is instead of as a story ----------

    class Event(val title: String, val begin: Long, val end: Long, val allDay: Boolean, val place: String, val note: String)
    /** What's in the calendar between [from] and [to], in order. Null when she may not look. */
    fun agenda(ctx: Context, from: Long, to: Long): List<Event>? = if (!has(ctx, Manifest.permission.READ_CALENDAR)) null else runCatching {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from); ContentUris.appendId(it, to) }.build()
        ctx.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.DESCRIPTION), null, null, "${CalendarContract.Instances.BEGIN} ASC")
            ?.use { c -> buildList { while (c.moveToNext() && size < 200) add(Event(c.getString(0).orEmpty().trim(), c.getLong(1), c.getLong(2), c.getInt(3) == 1, c.getString(4).orEmpty().trim(), c.getString(5).orEmpty())) } }.orEmpty().filter { it.title.isNotEmpty() }
    }.getOrNull()
    /** Everybody's name, for finding out who a sentence is about. */
    fun people(ctx: Context): List<String> = if (!has(ctx, Manifest.permission.READ_CONTACTS)) emptyList() else runCatching { everybody(ctx).filter { n -> n.any(Char::isLetter) } }.getOrDefault(emptyList())
    /** Where [name] (just as it's in the contacts) lives. */
    fun addresses(ctx: Context, name: String): List<String> = runCatching { ctx.contentResolver.query(ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.StructuredPostal.FORMATTED_ADDRESS), "${ContactsContract.CommonDataKinds.StructuredPostal.DISPLAY_NAME} = ?", arrayOf(name), null)
        ?.use { c -> buildList { while (c.moveToNext()) c.getString(0)?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it.replace(Regex("\\s*\\n\\s*"), ", ")) } } }.orEmpty().distinct() }.getOrDefault(emptyList())
    class Ring(val name: String, val number: String, val at: Long, val missed: Boolean)
    /** Who called you, the last one first. (Not the calls you made.) Null when she may not look. */
    fun rings(ctx: Context, most: Int = 20): List<Ring>? = if (!has(ctx, Manifest.permission.READ_CALL_LOG)) null else runCatching {
        ctx.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE), "${CallLog.Calls.TYPE} != ${CallLog.Calls.OUTGOING_TYPE}", null, "${CallLog.Calls.DATE} DESC")
            ?.use { c -> buildList { while (c.moveToNext() && size < most) add(Ring(c.getString(0).orEmpty().trim(), c.getString(1).orEmpty().trim(), c.getLong(3), c.getInt(2) == CallLog.Calls.MISSED_TYPE)) } }.orEmpty()
    }.getOrNull()

    /**
     * Takes one contact away, on that contact's own page, after you said yes. True only when the phone book says they're gone.
     * (Her AIs needed 40 to 100 seconds for it, looking through the list.)
     */
    suspend fun drop(svc: AgentService, name: String): Boolean {
        fun ids(): List<Pair<Long, String>> = svc.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.LOOKUP_KEY), "${ContactsContract.Contacts.DISPLAY_NAME} = ?", arrayOf(name), null)?.use { c -> buildList { while (c.moveToNext()) add(c.getLong(0) to c.getString(1).orEmpty()) } }.orEmpty()
        suspend fun there() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { ids() }.getOrNull() }
        val (id, key) = there()?.singleOrNull() ?: return false // two people with one name: not for her to pick
        if (runCatching { svc.startActivity(Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.getLookupUri(id, key)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) }.isFailure) return false
        if (svc.waitFor(9000) { it.contains(name, true) } == null) return false
        fun ok(r: String) = r.startsWith("Done")
        var asked = false; var menu = false
        for (t in 0 until 9) {
            if (there()?.isEmpty() == true) return true
            if (asked) { for (x in listOf("Move to trash", "Move to Recycle bin", "Move to bin", "Delete", "OK")) if (ok(svc.findAndClick(x, searchList = false))) break }
            else if (listOf("Delete contact", "Delete").any { ok(svc.findAndClick(it, searchList = false)) }) asked = true
            else if (!menu) { menu = true; if (listOf("More options", "More").none { ok(svc.findAndClick(it, searchList = false)) }) svc.scroll(null, "down") }
            else svc.scroll(null, "down")
            kotlinx.coroutines.delay(500)
        }
        return there()?.isEmpty() == true
    }

    private fun findContact(ctx: Context, query: String): String {
        if (!has(ctx, Manifest.permission.READ_CONTACTS)) return NO_PERMISSION
        val q = query.trim()
        if (q.isEmpty()) return "Say a name."
        val out = LinkedHashMap<String, MutableSet<String>>()
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$q%"), null,
        )?.use { c ->
            while (c.moveToNext() && out.size < 8) out.getOrPut(c.getString(0) ?: "?") { LinkedHashSet() }.add(c.getString(1) ?: "")
        }
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Email.DISPLAY_NAME, ContactsContract.CommonDataKinds.Email.ADDRESS),
            "${ContactsContract.CommonDataKinds.Email.DISPLAY_NAME} LIKE ?", arrayOf("%$q%"), null,
        )?.use { c ->
            while (c.moveToNext()) out[c.getString(0) ?: "?"]?.add(c.getString(1) ?: "")
        }
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.StructuredPostal.DISPLAY_NAME, ContactsContract.CommonDataKinds.StructuredPostal.FORMATTED_ADDRESS),
            "${ContactsContract.CommonDataKinds.StructuredPostal.DISPLAY_NAME} LIKE ?", arrayOf("%$q%"), null,
        )?.use { c ->
            while (c.moveToNext() && out.size < 8) c.getString(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { out.getOrPut(c.getString(0) ?: "?") { LinkedHashSet() }.add("lives at " + it.replace(Regex("\\s*\\n\\s*"), ", ")) }
        }
        if (out.isEmpty()) return "No contact matching \"$q\". If it's someone like mum, check memory or ask the user for the name."
        return out.entries.joinToString("\n") { (n, v) -> "$n: ${v.filter { it.isNotBlank() }.joinToString(", ")}" }
    }

    private fun events(ctx: Context, days: Int): String {
        if (!has(ctx, Manifest.permission.READ_CALENDAR)) return NO_PERMISSION
        val start = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }.timeInMillis
        val end = start + days * 86_400_000L
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, start); ContentUris.appendId(it, end)
        }.build()
        val fmt = SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault())
        val day = SimpleDateFormat("EEE d MMM", Locale.getDefault()); val hour = SimpleDateFormat("HH:mm", Locale.getDefault())
        val lines = ArrayList<String>()
        ctx.contentResolver.query(
            uri,
            arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.DESCRIPTION),
            null, null, "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { c ->
            while (c.moveToNext() && lines.size < 40) {
                val title = c.getString(0) ?: "(no title)"
                val begin = c.getLong(1)
                val allDay = c.getInt(3) == 1
                val loc = c.getString(4).orEmpty()
                val stop = c.getLong(2).takeIf { !allDay && it > begin }?.let { "–" + (if (it - begin < 72_000_000L) hour else fmt).format(Date(it)) }.orEmpty()
                lines.add((if (allDay) day.format(Date(begin)) + " all day" else fmt.format(Date(begin)) + stop) + ": " + title +
                    (if (loc.isNotBlank()) " @ $loc" else "") + notes(c.getString(5).orEmpty()))
            }
        }
        return if (lines.isEmpty()) "Nothing in the calendar for ${if (days == 1) "today" else "the next $days days"}." else lines.joinToString("\n") + if (lines.size > 2) "\n(${lines.size} in all: use every one that fits.)" else ""
    }

    /** What's written in an appointment, short. Links, codes and passwords (every video meeting has them) stay on the phone. */
    internal fun notes(s: String): String {
        val t = s.replace(Regex("<[^>]*>"), " ").lines().map { it.trim() }.filter { l -> l.isNotEmpty() && !Regex("(?i)https?://|www\\.|passcode|password|wachtwoord|\\bpin\\b|meeting id|\\bcode\\b").containsMatchIn(l) && !Vault.secret(l) }
            .joinToString(" ").replace(Regex("\\s+"), " ").take(140).trim()
        return if (t.isEmpty()) "" else " (note: $t)"
    }

    private fun calls(ctx: Context, count: Int): String {
        if (!has(ctx, Manifest.permission.READ_CALL_LOG)) return NO_PERMISSION
        val fmt = SimpleDateFormat("EEE HH:mm", Locale.getDefault())
        val lines = ArrayList<String>()
        ctx.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
            null, null, "${CallLog.Calls.DATE} DESC",
        )?.use { c ->
            while (c.moveToNext() && lines.size < count) {
                val who = c.getString(0)?.takeIf { it.isNotBlank() } ?: c.getString(1) ?: "unknown"
                val type = when (c.getInt(2)) {
                    CallLog.Calls.MISSED_TYPE -> "missed"
                    CallLog.Calls.INCOMING_TYPE -> "incoming"
                    CallLog.Calls.OUTGOING_TYPE -> "outgoing"
                    CallLog.Calls.REJECTED_TYPE -> "declined"
                    else -> "call"
                }
                lines.add("${fmt.format(Date(c.getLong(3)))} $type: $who (${c.getString(1)})" + if (c.getLong(4) > 0) ", ${c.getLong(4) / 60} min" else "")
            }
        }
        return if (lines.isEmpty()) "No recent calls." else lines.joinToString("\n")
    }

    /** Apps the user installed, biggest first. Sizes are the app's own files (data size needs a permission we don't ask for). */
    /** Is an event called [title] at [start] in the calendar? Null when she may not look. */
    fun hasEvent(ctx: Context, title: String, start: Long): Boolean? {
        if (!has(ctx, Manifest.permission.READ_CALENDAR) || start == 0L) return null
        val end = System.currentTimeMillis() + 4000
        while (true) {
            val n = runCatching {
                ctx.contentResolver.query(CalendarContract.Events.CONTENT_URI, arrayOf(CalendarContract.Events.TITLE),
                    "${CalendarContract.Events.DTSTART} BETWEEN ? AND ? AND ${CalendarContract.Events.DELETED} = 0", arrayOf("${start - 60_000}", "${start + 60_000}"), null)
                    ?.use { q -> var hit = false; while (q.moveToNext()) if (q.getString(0).orEmpty().trim().equals(title.trim(), true)) hit = true; hit }
            }.getOrNull() ?: return null
            if (n) return true
            if (System.currentTimeMillis() > end) return false
            Thread.sleep(400)
        }
    }

    private fun appsBySize(ctx: Context, count: Int): String {
        val pm = ctx.packageManager
        val fmt = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault())
        val all = Usage.biggest(ctx, 200); val real = Usage.allowed(ctx)
        // All apps, also the phone's own: "which app is biggest" got no answer when she only knew the ones you installed.
        return "Apps, biggest first. Size = " + (if (real) "everything: the app and what's in it" else "the app itself; its photos, videos and downloads come on top (she could count those too with ⚙ → App use → Allow)") + ":\n" +
            all.take(count).joinToString("\n") { s ->
                val t = if (s.own) runCatching { pm.getPackageInfo(s.pkg, 0).firstInstallTime }.getOrDefault(0L) else 0L
                "- ${s.name}: ${Usage.mb(s.bytes)}" + if (!s.own) " (came with the phone)" else if (t > 0) ", installed ${fmt.format(java.util.Date(t))}, can be uninstalled" else ", can be uninstalled"
            } + if (all.size > count) "\n(${all.size - count} more)" else ""
    }
}
