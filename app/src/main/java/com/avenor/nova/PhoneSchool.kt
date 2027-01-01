package com.avenor.nova

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * "Learn my phone": Nova walks through this phone's own settings pages, only looks (never changes anything),
 * and remembers what each page is called and what's on it. Her test phone is plain Android; a Samsung names and
 * places things differently, so this is how she gets to know the real one. Ends with a short report.
 */
object PhoneSchool {
    val ASK = Regex("(?i)^\\s*(?:hey )?(?:nova,? )?(?:please )?(?:(?:learn|study|get to know|train on|practi[cs]e on|explore) (?:my|this|your) (?:phone|samsung|galaxy)|(?:do |run |start )?(?:the )?(?:samsung|phone) (?:training|school|test|tour))[.!?]*\\s*$")

    /** Pages she visits. Not Wi-Fi, accounts or About: those show network names, email addresses and serial numbers. */
    internal val TOUR = listOf("display", "text_size", "dark_mode", "sound", "do_not_disturb", "battery", "battery_saver", "notifications", "accessibility")

    data class Page(val page: String, val rows: List<String>, val ms: Long)

    private fun file(c: Context) = File(c.filesDir, "nova_phone_map.json")
    @Volatile private var cache: List<Page>? = null

    fun pages(c: Context): List<Page> = cache ?: runCatching {
        val a = JSONArray(file(c).readText())
        (0 until a.length()).map { i -> a.getJSONObject(i).let { o -> Page(o.getString("p"), o.getJSONArray("r").let { r -> (0 until r.length()).map { r.getString(it) } }, o.optLong("ms")) } }
    }.getOrDefault(emptyList()).also { cache = it }

    private fun save(c: Context, l: List<Page>) {
        cache = l
        runCatching { file(c).keep(JSONArray().apply { l.forEach { put(JSONObject().put("p", it.page).put("r", JSONArray(it.rows)).put("ms", it.ms)) } }.toString()) }
    }

    /** Names of rows, switches and sliders on a screen. Nothing that looks personal (addresses, numbers), no long texts. */
    internal fun rows(screen: String): List<String> = screen.lines().filter { it.startsWith("[") }.mapNotNull { l ->
        if (!Regex("^\\[\\d+] (Text|Box|Toggle|Slider|Button|Row|Item)").containsMatchIn(l)) return@mapNotNull null
        val name = (Regex("\"([^\"]+)\"").find(l) ?: Regex("\\(([^)]+)\\)").find(l))?.groupValues?.get(1)?.trim() ?: return@mapNotNull null
        name.takeIf { it.length in 3..40 && it.any(Char::isLetter) && '@' !in it && it.count(Char::isDigit) < 5 && !it.endsWith(".") && !it.equals("Navigate up", true) }
    }.distinctBy { it.lowercase() }

    /** What she learned that fits [task], for her AIs: "Screen timeout" is on the display page. */
    fun hint(c: Context, task: String): String = hint(pages(c), task)
    internal fun hint(pages: List<Page>, task: String): String {
        val words = task.lowercase().split(Regex("[^\\p{L}]+")).filter { it.length > 3 && it !in COMMON }.toSet()
        if (words.isEmpty()) return ""
        val found = pages.flatMap { p -> p.rows.map { p.page to it } }.map { (p, r) -> Triple(p, r, r.lowercase().split(Regex("[^\\p{L}]+")).count { it in words }) }
            .filter { it.third > 0 }.sortedByDescending { it.third }.take(4)
        if (found.isEmpty()) return ""
        return "What you learned about THIS phone's settings: " + found.joinToString("; ") { (p, r, _) -> "\"$r\" is on open_settings page \"$p\"" } + ".\n\n"
    }
    private val COMMON = setOf("turn", "make", "open", "settings", "setting", "find", "tell", "what", "this", "that", "phone", "with", "then", "from", "please", "change", "show", "nova", "have", "much", "many", "your")

    /** The jobs she does by hand, and what they need to find on the way. */
    private val NEEDS = listOf(
        "Brightness" to Regex("(?i)brightness"), "Dark mode" to Regex("(?i)^(use )?dark( mode| theme)?\\b"), "Screen timeout" to Regex("(?i)screen time-?out"),
        "Text size" to Regex("(?i)(font|text) size|size and (style|text)"), "Do not disturb" to Regex("(?i)do not disturb"), "Battery" to Regex("(?i)batter|power saving"),
    )

    suspend fun learn(svc: AgentService, say: (String) -> Unit): String {
        val done = ArrayList<Page>()
        val lines = ArrayList<String>()
        for ((i, page) in TOUR.withIndex()) {
            say("learning your phone ${i + 1}/${TOUR.size}")
            val t0 = System.currentTimeMillis()
            val said = svc.arrive { Skills.run(svc, "open_settings", JSONObject().put("page", page)) }
            var screen = svc.read()
            val ms = System.currentTimeMillis() - t0
            // Only settings screens: if something else came up (a lock, a pop-up), don't read it.
            val page1 = Regex("(?i)^Current app: .*(settings|devicecare|lool|dnd|battery|accessibility)")
            // (On a busy phone the first page can be seconds late: that once cost her the whole Display page.)
            if (!page1.containsMatchIn(screen) && said.startsWith("Opened")) svc.waitFor(5000) { page1.containsMatchIn(it) }?.let { screen = svc.read() }
            val isSettings = page1.containsMatchIn(screen)
            // Samsung keeps the text size one page further, behind Display: that page has its own turn.
            if (page == "text_size" && said.contains("display")) { lines += "– text size: inside the display page here"; continue }
            if (!isSettings || !said.startsWith("Opened")) { lines += "✗ ${page.replace('_', ' ')}: this phone has no shortcut to it"; continue }
            val rows = LinkedHashSet(rows(screen))
            for (n in 0 until 3) { // the rest of the page
                val moved = svc.scroll(null, "down", again = false)
                if (!moved.startsWith("S") || moved.contains("looks the same")) break
                kotlinx.coroutines.delay(350)
                screen = svc.read()
                if (!rows.addAll(rows(screen))) break
            }
            done += Page(page, rows.take(40), ms)
            lines += "✓ ${page.replace('_', ' ')}: ${rows.size} settings, ${"%.1f".format(java.util.Locale.US, ms / 1000.0)}s"
            ActivityLog.log("info", "Learned page $page: " + rows.joinToString(" · ").take(520))
        }
        svc.press("home")
        if (done.isEmpty()) return "I couldn't open any settings page, so I learned nothing. Is the phone unlocked?"
        save(svc, done)
        val all = done.flatMap { it.rows }
        val missing = NEEDS.filter { (_, r) -> all.none { r.containsMatchIn(it) } }.map { it.first }
        return "🎓 I looked around your ${device()}. I changed nothing.\n" + lines.joinToString("\n") +
            "\n\nI now know where ${all.distinct().size} settings live." +
            (if (missing.isEmpty()) "\nEverything I do by hand has its place here ✓" else "\nCouldn't find: ${missing.joinToString(", ")}. A screenshot of this shows what to teach me next.")
    }

    private fun device(): String {
        val one = runCatching { android.os.Build.VERSION::class.java.getField("SEM_PLATFORM_INT").getInt(null) - 90000 }.getOrNull()?.takeIf { it > 0 }
        return "${android.os.Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${android.os.Build.MODEL} (Android ${android.os.Build.VERSION.RELEASE}" +
            (one?.let { ", One UI ${it / 10000}.${it / 100 % 100}" } ?: "") + ")"
    }
}
