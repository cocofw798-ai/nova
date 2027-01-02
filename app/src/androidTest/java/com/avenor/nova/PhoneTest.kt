package com.avenor.nova

import android.app.UiAutomation
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

/**
 * Nova's hands on a real Android (an emulator on GitHub): opening apps, reading the screen,
 * tapping by name, scrolling, typing, and whole tasks through her real step-by-step loop.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PhoneTest {
    private val ctx: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun shell(cmd: String): String {
        // Keep accessibility services running while we use the shell.
        val ua = InstrumentationRegistry.getInstrumentation().getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val pfd = ua.executeShellCommand(cmd)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().readText()
    }

    private fun svc(): AgentService = runBlocking {
        repeat(60) {
            AgentService.instance?.let { return@runBlocking it }
            if (it == 2 || it == 20 || it == 40) {
                // Switch it off and on again, so Android binds it into this (test) process.
                shell("settings put secure enabled_accessibility_services null")
                shell("settings put secure accessibility_enabled 0")
                Thread.sleep(800)
                shell("settings put secure enabled_accessibility_services com.avenor.nova/com.avenor.nova.AgentService")
                shell("settings put secure accessibility_enabled 1")
            }
            delay(500)
        }
        val dir = File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }
        File(dir, "dumpsys_accessibility.txt").writeText(shell("dumpsys accessibility"))
        fail("Nova's phone control never connected")
        throw IllegalStateException()
    }

    /** What she sees, saved for the report (taken with her own screenshot function). */
    private fun look(s: AgentService, name: String) = runBlocking {
        val dir = File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }
        File(dir, "$name.txt").writeText(s.readScreen())
        s.screenshotJpeg()?.let { File(dir, "$name.jpg").writeBytes(android.util.Base64.decode(it, 0)) }
    }

    /** Close keyboards and sub-screens, then go home, so each test starts clean. */
    private fun home(s: AgentService) = runBlocking { repeat(3) { s.press("back"); delay(300) }; s.press("home"); delay(1200) }

    /** Settings from its main page (a fresh start), so a test never begins where the last one left it. */
    private suspend fun freshSettings(s: AgentService) {
        shell("am force-stop com.android.settings")
        shell("am force-stop com.google.android.settings.intelligence")
        delay(400)
        // A slow test phone sometimes isn't there yet: setting up the test may try again.
        for (t in 0 until 3) { s.openApp("Settings"); s.settledScreen(s.lastOpenedPkg); if (s.waitFor(5000) { it.contains("com.android.settings") } != null) return }
    }

    /** Nova is the home screen in this round, so "home" is her own moving wall. */
    private val asHome get() = InstrumentationRegistry.getArguments().getString("asHome") == "1"

    @Before fun setup() {
        Agent.offline = true
        // The whole lot once more with Nova as the home screen (phone.yml, "home").
        if (InstrumentationRegistry.getArguments().getString("own") == "1") OwnWindow.set(ctx, true) // everything once more, in her own window
        if (asHome && !NovaHome.isHome(ctx)) { NovaHome.offer(ctx, true); Thread.sleep(1000); shell("cmd package set-home-activity com.avenor.nova/.HomeActivity"); shell("input keyevent HOME"); Thread.sleep(2500) }
        // "Remove animations", switched off again by a check, left them all on: every check after it took two to three times as long.
        for (k in listOf("animator_duration_scale", "transition_animation_scale", "window_animation_scale")) shell("settings put global $k 0")
        // Her real grades stay out of it: one came in right after "undo" and was taken for the answer.
        Exams.testFetch = { "[]" }
        shell("settings put global hide_error_dialogs 1") // "Pixel Launcher isn't responding": the slow test phone, not her
        ctx.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putBoolean("check_steps", false).putBoolean("visits", false).putBoolean(WhatsNew.KEY, true).apply()
    }

    @Test fun a_connects() {
        val s = svc()
        home(s)
        val screen = runBlocking { s.settledScreen() }
        assertTrue(screen, screen.startsWith("Current app:"))
    }

    @Test fun b_opensAppsByLooseNames() = runBlocking {
        val s = svc()
        home(s)
        for (name in listOf("settings", "the settings app", "Setings")) {
            assertTrue(name, s.openApp(name).startsWith("Opened"))
            val screen = s.settledScreen(s.lastOpenedPkg)
            assertEquals(name, "com.android.settings", s.currentPackage())
            assertTrue(screen.contains("Settings"))
            home(s)
        }
        assertTrue(s.openApp("Nonexistent App Xyz").startsWith("No app called"))
    }

    @Test fun c_tapsByNameAndScrolls() = runBlocking {
        val s = svc()
        freshSettings(s)
        look(s, "c1_settings")
        val before = s.readScreen()
        // Rows named after their own text, never all after the first row in the list.
        val names = Regex("for \"([^\"]+)\"").findAll(before).map { it.groupValues[1] }.toList()
        assertEquals(before, names.size, names.toSet().size)
        val r = s.scroll(null, "down")
        look(s, "c2_scrolled")
        assertTrue(r, r.startsWith("Scrolled") || r.startsWith("Swiped"))
        assertNotEquals("scrolling changed nothing", before, s.readScreen())
        // "About emulated device" / "About phone" is at the very bottom: find_and_click has to scroll to it.
        val t = s.findAndClick("About")
        s.settledScreen()
        look(s, "c3_about")
        assertTrue(t, t.startsWith("Done"))
        assertTrue(s.readScreen().contains("Android version") || s.readScreen().contains("Model"))
        // That page has a clock that ticks ("Up time"): at the end she must notice there's no more, not scroll on forever.
        var turns = 0; var last = ""
        while (turns++ < 12) { last = s.scroll(null, "down"); if ("no more" in last) break }
        File(File(ctx.getExternalFilesDir(null), "emu"), "c4_end.txt").writeText("$turns scrolls: $last\n" + s.readScreen())
        assertTrue("$turns: $last", "no more" in last)
        s.press("back"); delay(800)
        home(s)
    }

    @Test fun d_typesIntoSearch() = runBlocking {
        val s = svc()
        freshSettings(s)
        // Tap the search bar by name, then type with no id: she must find the field herself.
        s.findAndClick("Search settings").let { assertTrue(it, it.startsWith("Done")) }
        s.settledScreen()
        val typed = s.type(null, "wifi", false)
        s.settledScreen()
        look(s, "d1_typed")
        assertTrue(typed, typed.startsWith("Typed"))
        // The results reload while she looks: give the screen a moment.
        assertNotNull(s.readScreen(), s.waitFor(15_000) { Regex("(?i)wi[-‑]?fi").containsMatchIn(it) })
        home(s)
    }

    @Test fun e_typesWhenPointedAtTheWrongThing() = runBlocking {
        val s = svc()
        freshSettings(s)
        // Point type_text at the (not editable) search bar: she should open it and type anyway.
        val screen = s.readScreen()
        val id = Regex("\\[(\\d+)][^\\n]*Search settings").find(screen)?.groupValues?.get(1)?.toInt()
        assertNotNull(screen, id)
        val typed = s.type(id, "battery", false)
        s.settledScreen()
        look(s, "e1_typed_wrong_target")
        assertTrue(typed, typed.startsWith("Typed"))
        home(s)
    }

    @Test fun e2_scrollingNeverTypesOnTheKeyboard() = runBlocking {
        val s = svc()
        // Google's search app sometimes crashes on the slow test phone. Only then (its process is gone) is this tried again.
        fun pid() = shell("pidof com.google.android.settings.intelligence").trim()
        var tries = 0
        while (true) {
            tries++
            freshSettings(s)
            repeat(2) { s.scroll(null, "down") } // the search bar is now above: she has to look up for it
            s.findAndClick("Search settings").let { assertTrue(it, it.startsWith("Done")) }; s.settledScreen()
            s.type(null, "battery", false).let { assertTrue(it, it.startsWith("Typed")) }; s.settledScreen()
            look(s, "e2_before_scrolls")
            val searchPid = pid()
            repeat(3) { s.scroll(null, "down").also { r -> File(File(ctx.getExternalFilesDir(null), "emu"), "e2_scroll_$it.txt").writeText(r + "\n" + s.readScreen()) } }
            look(s, "e2_after_scrolls")
            // The page closed under her? Keep the phone's own log, to see who closed it.
            if (!s.readScreen().contains("battery")) File(File(ctx.getExternalFilesDir(null), "emu"), "e2_log.txt")
                .writeText(shell("logcat -d -t 3000").lines().filter { Regex("settings.intelligence|ActivityTaskManager|ActivityManager|WindowManager|FATAL|AndroidRuntime|BackPress|KEYCODE").containsMatchIn(it) }.takeLast(120).joinToString("\n"))
            val field = Regex("Field \"([^\"]*)\"").find(s.readScreen())?.groupValues?.get(1).orEmpty()
            if (field.isEmpty() && searchPid != pid() && tries < 4) continue
            assertEquals("the keyboard got typed on", "battery", field.trim())
            break
        }
        home(s)
    }

    /** A brain that follows a script instead of asking an AI, so her whole loop can be tested. */
    class Script(private val turns: List<Turn>, private val before: (Int) -> Unit = {}) : Brain {
        override val name = "Script"
        private var i = 0
        val seen = ArrayList<String>()
        override fun next(): Turn = turns.getOrElse(i++.also(before)) { Turn(listOf(Call("f", "finish", JSONObject().put("message", "script ended"))), "") }
        override fun addResults(results: List<Pair<Call, String>>, screen: String, image: String?) { seen.add(results.joinToString { it.second } + "\n" + screen) }
        override fun nudge(text: String) { seen.add("NUDGE: $text") }
    }

    private fun call(name: String, vararg args: Pair<String, Any>) =
        Call(name + System.nanoTime(), name, JSONObject().apply { args.forEach { (k, v) -> put(k, v) } })

    private fun runTask(task: String, script: Script, maxMs: Int = 60_000): String = runBlocking {
        Agent.testBrain = { script }
        val before = Agent.messages.size
        InstrumentationRegistry.getInstrumentation().runOnMainSync { Agent.run(task, AiConfig("test", Groq.AUTO, "", "")) }
        repeat(maxMs / 500) { if (!Agent.running.value && Agent.messages.size > before + 1) return@repeat; delay(500) }
        delay(500)
        Agent.testBrain = null
        Agent.messages.last().text
    }

    @Test fun f_wholeTaskThroughHerLoop() {
        val s = svc()
        home(s)
        val script = Script(listOf(
            Turn(emptyList(), "Let me open Settings first."), // talks instead of acting: must be nudged, not end here
            Turn(listOf(call("open_app", "name" to "Settings")), ""),
            Turn(listOf(call("find_and_click", "text" to "Display")), ""),
            Turn(listOf(call("finish", "message" to "Display settings are open.")), ""),
        ))
        val answer = runTask("open settings and go to display", script)
        look(s, "f1_display")
        assertEquals("Display settings are open.", answer)
        assertTrue(script.seen.any { it.startsWith("NUDGE") })
        assertTrue(s.readScreen().contains("Dark theme") || s.readScreen().contains("Brightness"))
        // She noticed what each action changed.
        assertTrue(script.seen.joinToString("\n"), script.seen.any { it.contains("Change:") })
        home(s)
    }

    @Test fun g_cantClaimDoneWithoutOpening() {
        val s = svc()
        home(s)
        val script = Script(listOf(
            Turn(listOf(call("finish", "message" to "All checked!")), ""), // lying: never opened anything
            Turn(listOf(call("open_app", "name" to "Settings")), ""),
            Turn(listOf(call("finish", "message" to "Opened Settings for real.")), ""),
        ))
        val answer = runTask("open settings and check the battery", script)
        assertEquals("Opened Settings for real.", answer)
        assertTrue(script.seen.first().contains("haven't opened"))
        home(s)
    }

    @Test fun h_staleIdsAreRefused() {
        val s = svc()
        home(s)
        val script = Script(listOf(
            Turn(listOf(call("open_app", "name" to "Settings")), ""),
            // Scroll, then tap an id from BEFORE the scroll in the same turn: must be refused, not tap something random.
            Turn(listOf(call("scroll", "direction" to "down"), call("click", "id" to 3)), ""),
            Turn(listOf(call("finish", "message" to "ok")), ""),
        ))
        runTask("open settings and scroll", script)
        assertTrue(script.seen.joinToString("\n"), script.seen.any { it.contains("Skipped: the screen changed") })
        home(s)
    }

    private fun toggleLine(screen: String, label: String) = screen.lines().firstOrNull { it.contains(label) && Regex("[{,](un)?checked").containsMatchIn(it) }

    @Test fun i_flipsASwitchAndKnowsWhichOne() = runBlocking {
        val s = svc()
        freshSettings(s)
        s.findAndClick("Display"); s.settledScreen()
        val screen = s.readScreen()
        look(s, "i1_display")
        // The bare switch must carry its row's name, or she can't tell switches apart.
        val line = toggleLine(screen, "Dark theme")
        assertNotNull(screen, line)
        val wasOn = line!!.contains(",checked") || line.contains("{checked")
        val id = Regex("^\\[(\\d+)]").find(line)!!.groupValues[1].toInt()
        assertTrue(s.click(id).startsWith("Done"))
        delay(1500); s.settledScreen()
        val after = toggleLine(s.readScreen(), "Dark theme")
        look(s, "i2_flipped")
        assertNotNull(after)
        val isOn = after!!.contains(",checked") || after.contains("{checked")
        assertNotEquals("the switch didn't flip: $after", wasOn, isOn)
        // Put it back.
        Regex("^\\[(\\d+)]").find(after)?.groupValues?.get(1)?.toInt()?.let { s.click(it) }
        delay(1500)
        home(s)
    }

    @Test fun j_quickSettingsAndBack() = runBlocking {
        val s = svc()
        home(s)
        assertTrue(s.press("quick_settings").startsWith("Opened"))
        val tiles = Regex("Internet|Wi.?Fi|Bluetooth|Flashlight|Airplane", RegexOption.IGNORE_CASE)
        // Android reopens the panel on the page used last: back to the first one.
        if (s.waitFor(4000) { tiles.containsMatchIn(it) } == null && s.currentPackage() != "com.android.systemui") s.press("quick_settings") // a busy phone sometimes says yes and nothing comes down
        if (s.waitFor(4000) { tiles.containsMatchIn(it) } == null) repeat(3) { s.swipe(200f, 900f, 900f, 900f); delay(900) }
        s.waitFor(4000) { tiles.containsMatchIn(it) }; val screen = s.readScreen()
        look(s, "j1_quick_settings")
        assertTrue(screen, tiles.containsMatchIn(screen))
        s.press("back"); delay(800); s.press("back"); delay(800)
        // Back again inside an app returns to where she came from.
        freshSettings(s)
        val top = s.readScreen()
        s.findAndClick("Display"); s.settledScreen()
        s.press("back"); delay(1000)
        val back = s.settledScreen()
        assertTrue(back, back.contains("\"Display\"") && !back.contains("Brightness level"))
        assertEquals("com.android.settings", s.currentPackage())
        home(s)
    }

    @Test fun k_typesInADialogAndCancels() = runBlocking {
        val s = svc()
        freshSettings(s)
        assertTrue(s.findAndClick("About").startsWith("Done")); s.settledScreen()
        assertTrue(s.findAndClick("Device name").startsWith("Done")); s.settledScreen()
        val dialog = s.readScreen()
        look(s, "k1_dialog")
        val field = Regex("^\\[(\\d+)] Field", RegexOption.MULTILINE).find(dialog)?.groupValues?.get(1)?.toInt()
        assertNotNull(dialog, field)
        val typed = s.type(field, "Nova Test", false)
        s.settledScreen()
        look(s, "k2_typed")
        assertTrue(typed, typed.startsWith("Typed"))
        assertTrue(s.readScreen(), s.readScreen().contains("Nova Test"))
        // Cancel, so nothing really changes.
        val c = s.findAndClick("Cancel")
        s.settledScreen()
        assertTrue(c, c.startsWith("Done"))
        assertFalse(s.readScreen().contains("\"Nova Test\""))
        home(s)
    }

    /** "Remind me in 1 minute": it really rings, "In 10 min" sets it again, and undo takes it away. No AI. */
    @Test fun k_reminderRings() {
        val s = svc(); home(s)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val script = Script(emptyList())
        InstrumentationRegistry.getInstrumentation().runOnMainSync { Reminders.reset(ctx) }
        val said = runTask("Remind me in 1 minute to drink water", script)
        assertTrue(said, said.startsWith("⚡ Reminder set: Drink water, in 1 minute")); val t0 = System.currentTimeMillis()
        shell("dumpsys deviceidle force-idle") // a phone that has been lying still
        fun note() = nm.activeNotifications.firstOrNull { it.notification.extras.getString("android.title") == "⏰ Drink water" }
        var late = 0L
        runBlocking { for (t in 0 until 180) { if (note() != null) break; delay(500) } }; late = System.currentTimeMillis() - t0
        shell("dumpsys deviceidle unforce")
        File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "k_reminder_log.txt").writeText("$said\nrang after $late ms\n" + shell("dumpsys alarm").lines().filter { "avenor" in it }.take(12).joinToString("\n"))
        assertNotNull("it never rang", note()); assertTrue("$late ms", late in 50_000..75_000)
        look(s, "k_reminder")
        note()!!.notification.actions[1].actionIntent.send()
        runBlocking { for (t in 0 until 20) { if (note() == null && Reminders.all(ctx).isNotEmpty()) break; delay(300) } }
        assertNull(note()); assertEquals(listOf("Drink water"), Reminders.all(ctx).map { it.text }); assertTrue(Reminders.words(Reminders.all(ctx)[0]).startsWith("in 10 minutes"))
        runTask("delete all my reminders", script).let { assertTrue(it, "Deleted" in it) }
        runTask("remind me tomorrow at 9 to buy milk", script); assertEquals(1, Reminders.all(ctx).size)
        runTask("undo", script).let { assertTrue(it, "Put back" in it) }; assertTrue(Reminders.all(ctx).isEmpty()); assertTrue(script.seen.isEmpty())
    }

    /** "Too bright and too loud" by hand; screen time counted on the phone; an event is only "added" when it's in the calendar. */
    @Test fun k_stepsCountsAndEvents() {
        val s = svc(); home(s); val script = Script(emptyList()); val log = StringBuilder()
        runTask("set the brightness to 80% and set the volume to 80%", script).let { assertTrue(it, it.startsWith("⚡")) }; home(s)
        val t0 = System.currentTimeMillis()
        val r = runTask("it's way too bright and too loud in here", script); log.append("$r (${System.currentTimeMillis() - t0} ms)\n")
        assertTrue(r, Regex("Brightness is at (4\\d|5\\d)% now").containsMatchIn(r) && "Volume set to" in r); assertTrue(script.seen.isEmpty()); home(s)
        shell("appops set com.avenor.nova GET_USAGE_STATS allow")
        runBlocking { freshSettings(s); delay(80_000) } // she counts whole minutes
        for (q in listOf("What's my screen time?", "how long was I on Settings today", "which app takes up the most space on my phone")) { val a = runTask(q, script); log.append("$q → $a\n"); File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "k_steps.txt").writeText(log.toString()); val ok = Regex("\\d+ (min|h|MB|GB)|\\d GB").containsMatchIn(a)
            assertTrue("$q → $a" + (if (ok) "" else "\n" + shell("date") + shell("dumpsys usagestats").lines().filter { l -> Regex("type=(?:ACTIVITY_|SCREEN_|KEYGUARD|DEVICE)").containsMatchIn(l) }.takeLast(14).joinToString("\n") { it.trim().take(170) }), ok) }
        assertTrue(script.seen.isEmpty())
        // A calendar on the phone itself (the test phone has no account).
        shell("content insert --uri content://com.android.calendar/calendars?caller_is_syncadapter=true&account_name=nova&account_type=LOCAL --bind account_name:s:nova --bind account_type:s:LOCAL --bind name:s:nova --bind calendar_displayName:s:nova --bind calendar_access_level:i:700 --bind ownerAccount:s:nova --bind visible:i:1 --bind sync_events:i:1")
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(System.currentTimeMillis() + 2 * 86_400_000L))
        val ev = Script(listOf(Turn(listOf(call("add_calendar_event", "title" to "Dentist", "start" to "$day 15:00")), ""), Turn(listOf(call("finish", "message" to "Added the dentist to your calendar!")), ""), Turn(listOf(call("finish", "message" to "Added the dentist to your calendar!")), "")))
        val a = runTask("put the dentist in my calendar in two days at 3pm", ev, 90_000); look(s, "k_event")
        val start = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).parse("$day 15:00")!!.time; val there = PhoneData.hasEvent(ctx, "Dentist", start)
        log.append("event: $a | in the calendar: $there\n" + ev.seen.joinToString("\n---\n")); File(File(ctx.getExternalFilesDir(null), "emu"), "k_steps.txt").writeText(log.toString())
        assertTrue("said \"$a\", in the calendar: $there", if (there == true) a.startsWith("Added") else "isn't saved" in a)
        home(s)
    }

    @Test fun l_followsAPlanAcrossAppsAndKeepsNotes() {
        val s = svc()
        shell("am force-stop com.android.settings"); shell("am force-stop com.google.android.settings.intelligence") // the test before this one may have left its search open
        home(s)
        Agent.testPlanner = { listOf("Open Settings", "Open Display and note if dark theme is on", "Open Clock", "Tell the user what you found") }
        val script = Script(listOf(
            Turn(listOf(call("open_app", "name" to "Settings")), "Step 1: opening Settings"),
            Turn(listOf(call("find_and_click", "text" to "Display")), "Step 2: Display"),
            Turn(listOf(call("note", "text" to "Dark theme: off")), ""),
            Turn(listOf(call("open_app", "name" to "Clock")), "Step 3: Clock"),
            Turn(listOf(call("finish", "message" to "Dark theme is off, and Clock is open.")), "Step 4"),
        ))
        try {
            val answer = runTask("check settings, see if dark theme is on, then open the clock app", script)
            val all = script.seen.joinToString("\n=====\n")
            File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "l_seen.txt").writeText(all)
            assertEquals(all, "Dark theme is off, and Clock is open.", answer)
            // After opening Settings her plan shows step 1 ticked off.
            assertTrue(all, script.seen[0].contains("✓ 1. Open Settings"))
            // The note is carried along after she leaves Settings for Clock.
            assertTrue(all, script.seen[3].contains("Your notes so far") && script.seen[3].contains("Dark theme: off"))
            assertTrue(all, script.seen[3].contains("✓ 3. Open Clock"))
        } finally {
            Agent.testPlanner = null
        }
        home(s)
    }

    /** Two settings in one sentence, done by hand: no AI turn at all, and checked on screen. */
    @Test fun m_twoSettingsByHand() {
        val s = svc()
        home(s)
        for ((task, pct) in listOf("Turn on dark mode and set the brightness to 30%" to 30, "Turn off dark mode and set the brightness to 70%" to 70)) {
            val script = Script(emptyList())
            val answer = runTask(task, script)
            look(s, "m_$pct")
            assertTrue(answer + "\n" + ActivityLog.entries.takeLast(12).joinToString("\n") { it.text }, answer.startsWith("⚡"))
            assertTrue("an AI was asked: ${script.seen}", script.seen.isEmpty())
            val at = Regex("at (\\d+)%").find(answer)?.groupValues?.get(1)?.toInt()
            assertNotNull(answer, at)
            assertTrue(answer, Math.abs(at!! - pct) <= 5)
            home(s)
        }
    }

    /** More jobs by hand: text size, an app's notifications and a contact, all without an AI. */
    @Test fun o_moreJobsByHand() {
        val s = svc()
        val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "o_times.txt")
        for (task in listOf("Make the text bigger", "Make the text smaller", "Open settings, find the screen timeout and set it to 2 minutes", "Open settings and turn off notifications for Chrome", "turn on notifications for Chrome",
            "add a contact called Exam Test with number 0612345678")) {
            home(s)
            val script = Script(emptyList())
            val t0 = System.currentTimeMillis()
            val answer = runTask(task, script)
            log.appendText("$task: ${System.currentTimeMillis() - t0} ms → $answer\n")
            look(s, "o_" + task.take(24).replace(' ', '_'))
            assertTrue(task + ": " + answer + "\n" + ActivityLog.entries.takeLast(8).joinToString("\n") { it.text } + "\n" + s.readScreen(), answer.startsWith("⚡"))
        }
        home(s)
    }

    /** "Casper has a new number": it took her two minutes in an exam, and it has to end up as the only number. */
    @Test fun o_newNumber() {
        val s = svc(); val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "o_number.txt"); log.writeText("")
        val cr = ctx.contentResolver; val phone = android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        fun numbers() = cr.query(phone, arrayOf("data1"), "display_name = ?", arrayOf("Nina Testman"), null)!!.use { q -> buildList { while (q.moveToNext()) add(q.getString(0).filter(Char::isDigit)) } }
        runTask("add a contact called Nina Testman with number 0612340001", Script(emptyList())); Thread.sleep(1500); home(s)
        assertEquals(listOf("0612340001"), numbers().distinct())
        val t0 = System.currentTimeMillis()
        val a = runTask("Nina Testman has a new number, it's 0612340002 now. Update the contact", Script(emptyList()), 60_000)
        log.appendText("${System.currentTimeMillis() - t0} ms: $a\n${ActivityLog.entries.takeLast(8).joinToString("\n") { it.text }}\n${s.readScreen()}\n")
        look(s, "o_number"); assertTrue(a, a.startsWith("⚡")); assertEquals(listOf("0612340002"), numbers().distinct())
        home(s); val u = runTask("undo that", Script(emptyList()), 60_000); log.appendText("$u\n"); assertEquals(u, listOf("0612340001"), numbers().distinct()); home(s)
    }

    /** She says "done" while the option isn't selected: she must be sent back, and be honest if it never works. */
    @Test fun p_neverSaysDoneWhenTheOptionIsntSelected() {
        val s = svc()
        runBlocking { freshSettings(s); s.arrive { Skills.run(s, "open_settings", JSONObject().put("page", "display")) }; s.findAndClick("Screen timeout"); s.settledScreen(); s.setSwitchNamed(listOf("1 minute"), true); s.press("back"); delay(600) }
        val task = "go to the screen timeout page please and there choose the option 5 minutes"
        val script = Script(listOf(
            Turn(listOf(call("find_and_click", "text" to "Screen timeout")), ""),
            Turn(emptyList(), "Done! It's set to 5 minutes."),
            Turn(listOf(call("find_and_click", "text" to "5 minutes")), ""),
            Turn(emptyList(), "Done! It's set to 5 minutes now."),
        ))
        assertEquals("Done! It's set to 5 minutes now.", runTask(task, script))
        assertTrue(script.seen.joinToString("\n"), script.seen.any { it.startsWith("NUDGE") && it.contains("5 minutes") })
        Procedures.forget(ctx, task)
        home(s)
    }

    /** A routine said in plain words: saved at once, and every step done by hand. Then the brief. */
    @Test fun q_routineAndBrief() {
        val s = svc()
        val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "q_times.txt")
        fun go(said: String): String {
            home(s)
            val t0 = System.currentTimeMillis()
            return runTask(said, Script(emptyList())).also { log.appendText("$said: ${System.currentTimeMillis() - t0} ms → $it\n\n") }
        }
        assertTrue(go(Routines.IDEAS[0]).startsWith("⚡ Saved!"))
        val night = go("good night")
        assertTrue(night, night.startsWith("⚡") && night.contains("isturb", true) && night.contains("Brightness is at") && night.contains("Alarm set for 07:00"))
        look(s, "q_goodnight")
        // The same with "Do not disturb" access: no screen needed for that part.
        shell("cmd notification allow_dnd com.avenor.nova")
        val off = go("turn off do not disturb and set the brightness to 60%")
        assertTrue(off, off.startsWith("⚡"))
        Memory.add(ctx, "Lives in Amsterdam", "places")
        val brief = go("brief me")
        assertTrue(brief, brief.startsWith("⚡ Good") && brief.contains("📅"))
        Routines.deleteByName(ctx, "Goodnight"); Memory.remove(ctx, "Amsterdam")
        home(s)
    }

    /** A timed routine that needs the screen waits while the phone is locked, and runs once it's unlocked. */
    @Test fun r_routineWaitsForUnlock() {
        val s = svc()
        home(s)
        Routines.add(ctx, "Night look", "Turn on dark mode", "", "23:59", "daily")
        val r = Routines.all(ctx).first { it.name == "Night look" }
        shell("input keyevent KEYCODE_SLEEP"); Thread.sleep(2500)
        val before = Agent.messages.size
        InstrumentationRegistry.getInstrumentation().runOnMainSync { Routines.due(ctx, r) }
        Thread.sleep(2500)
        assertEquals("ran while locked", before, Agent.messages.size)
        shell("input keyevent KEYCODE_WAKEUP"); Thread.sleep(1000); shell("wm dismiss-keyguard")
        for (i in 0 until 50) { if (Agent.messages.size > before + 1 && !Agent.running.value) break; Thread.sleep(500) }
        val said = Agent.messages.last().text
        Routines.deleteByName(ctx, "Night look")
        assertTrue(said + "\n" + ActivityLog.entries.takeLast(6).joinToString("\n") { it.text }, said.startsWith("⚡") && said.contains("Dark", true))
        runBlocking { s.quickSwitch(listOf("dark theme"), false) }
        home(s)
    }

    /** "Learn my phone" looks around and changes nothing. */
    @Test fun s_learnsThePhone() {
        val s = svc()
        home(s)
        fun state() = listOf("system screen_brightness", "system screen_off_timeout", "system font_scale", "global low_power", "global zen_mode", "secure ui_night_mode").map { shell("settings get $it").trim() }
        val before = state()
        val t0 = System.currentTimeMillis()
        val said = runTask("learn my phone", Script(emptyList()), 240_000) // (a slow practice phone once took 123 seconds)
        File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "s_school.txt").writeText("${System.currentTimeMillis() - t0} ms\n$said\n\n" + PhoneSchool.pages(ctx).joinToString("\n") { "${it.page}: ${it.rows}" })
        assertEquals("it changed something", before, state())
        assertTrue(said, said.startsWith("🎓") && PhoneSchool.pages(ctx).size >= 5)
        assertTrue(PhoneSchool.hint(ctx, "change the screen timeout"), PhoneSchool.hint(ctx, "change the screen timeout").contains("display"))
        home(s)
    }

    /** A remembered switch is set, not tapped: doing the task twice never turns it back off. */
    @Test fun n_memoryNeverFlipsASwitchBack() {
        val s = svc()
        home(s)
        val task = "make my display look dark tonight"
        Procedures.addTaught(ctx, task, listOf("open settings page \"display\"", "switch \"Dark theme\" on"))
        repeat(2) {
            assertEquals("Done ✓", runTask(task, Script(emptyList())))
            assertEquals(true, s.switchCalled("Dark theme"))
            home(s)
        }
        // An old skill that only says "tap" leaves the switch to her AI.
        Procedures.addTaught(ctx, task, listOf("open settings page \"display\"", "tap \"Dark theme\""))
        runTask(task, Script(listOf(Turn(listOf(call("finish", "message" to "AI took over.")), ""))))
            .let { assertEquals("AI took over.", it) }
        // (After a job in her own window that page is gone again: then ask the phone.)
        assertEquals(true, if (OwnWindow.on(ctx)) s.isDark() else s.switchCalled("Dark theme"))
        Procedures.forget(ctx, task)
        runBlocking { s.quickSwitch(listOf("dark theme"), false) }
        home(s)
    }

    /** "Undo" really puts settings back, on the phone itself. */
    @Test fun t_undo() {
        val s = svc()
        val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "t_undo.txt")
        fun go(said: String): String { home(s); val t0 = System.currentTimeMillis(); return runTask(said, Script(emptyList())).also { log.appendText("$said: ${System.currentTimeMillis() - t0} ms → $it\n") } }
        fun night() = shell("settings get secure ui_night_mode").trim().let { if (it == "null") "1" else it } // never touched is off
        fun bright() = shell("settings get system screen_brightness").trim().toInt()
        fun timeout() = shell("settings get system screen_off_timeout").trim()
        shell("settings put system screen_off_timeout 60000") // a new practice phone says "never", which nobody can pick by hand
        go("turn off dark mode"); go("set the brightness to 60%")
        val n0 = night(); val b0 = bright(); val t0 = timeout()
        assertTrue(go("turn on dark mode and set the brightness to 20%").startsWith("⚡"))
        assertNotEquals(n0, night()); assertTrue("${bright()} vs $b0", bright() < b0 / 2)
        val u = go("undo")
        assertTrue(u, u.startsWith("⚡ Put back."))
        assertEquals(n0, night()); assertTrue("${bright()} vs $b0", kotlin.math.abs(bright() - b0) <= maxOf(6, b0 / 8))
        val to = go("set the screen timeout to 10 minutes"); assertTrue(to, to.contains("10 minutes"))
        assertEquals("600000", timeout())
        go("put it back"); assertEquals(t0, timeout())
        // Only looking at something in between (an AI task that changes nothing) doesn't lose the last change.
        go("turn on dark mode"); assertNotEquals(n0, night())
        home(s)
        runTask("Look at the clock app for me", Script(listOf(Turn(listOf(call("open_app", "name" to "Clock")), ""), Turn(listOf(call("finish", "message" to "Clock is open.")), ""))))
        go("undo"); assertEquals(n0, night())
        home(s)
    }

    /** Third evening in a row: she offers, a yes makes the routine. */
    @Test fun u_habit() {
        val s = svc()
        home(s)
        Habits.forgetAll(ctx)
        val now = System.currentTimeMillis()
        Habits.note(ctx, "turn on dark mode", now - 86_400_000L); Habits.note(ctx, "turn on dark mode", now - 2 * 86_400_000L)
        runTask("turn on dark mode", Script(emptyList()))
        for (i in 0 until 20) { if (Habits.offer.value != null) break; Thread.sleep(250) }
        val asked = Agent.messages.last().text
        assertTrue(asked, asked.startsWith("💡") && Habits.offer.value != null)
        look(s, "u_habit")
        val r = runTask("yes please", Script(emptyList()))
        assertTrue(r, r.startsWith("Deal"))
        val made = Routines.all(ctx).filter { it.task.equals("turn on dark mode", true) }
        made.forEach { Routines.delete(ctx, it.id) }; Habits.forgetAll(ctx)
        assertEquals(1, made.size)
        runBlocking { s.quickSwitch(listOf("dark theme"), false) }
        home(s)
    }

    /** She dreams without internet help too, writes it down, and can tell you about it. */
    @Test fun v_nap() {
        val s = svc()
        home(s)
        val t0 = System.currentTimeMillis()
        val said = runTask("take a nap", Script(emptyList()))
        assertTrue(said, said.startsWith("💤"))
        assertEquals("dream", Diary.entries.last().kind)
        assertFalse(Dreams.asleep.value)
        assertEquals(said, runTask("what did you dream?", Script(emptyList())))
        File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "v_nap.txt").writeText("${System.currentTimeMillis() - t0} ms\n$said")
        home(s)
    }

    /** "Text my girlfriend that I'll be late": told once, asked once, then straight through the vault, no AI. */
    @Test fun w_vaultMessage() {
        val s = svc()
        val none = Script(emptyList())
        val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "w_vault.txt"); log.writeText("")
        fun say(t: String): String { val t0 = System.currentTimeMillis(); return runTask(t, none).also { log.appendText("$t: ${System.currentTimeMillis() - t0} ms: $it\n") } }
        /** Says it, answers her question on screen with [yes], and waits for the end. */
        fun asked(t: String, yes: String): Pair<String, String> {
            val ui = InstrumentationRegistry.getInstrumentation()
            ui.runOnMainSync { Agent.run(t, AiConfig("test", Groq.AUTO, "", "")) }
            var q = ""
            for (i in 0 until 60) { Agent.pending.value?.let { q = it.question }; if (q.isNotEmpty() || !Agent.running.value) break; Thread.sleep(250) }
            if (q.isNotEmpty()) ui.runOnMainSync { Agent.run(yes, AiConfig("test", Groq.AUTO, "", "")) }
            for (i in 0 until 120) { if (!Agent.running.value) break; Thread.sleep(250) }
            Thread.sleep(400)
            return (q to Agent.messages.last().text).also { log.appendText("$t: asked '$q', said $yes: ${it.second}\n") }
        }
        Messenger.testPkg = "com.avenor.nova.test"
        try {
            Vault.reset(ctx)
            home(s)
            // She doesn't know her yet: asks, keeps the answer.
            assertTrue(say("Text my girlfriend that I'll be late").contains("don't know your girlfriend"))
            assertTrue(say("Aliza").contains("How do I reach Aliza"))
            val (q, a) = asked("aliza.x", "no")
            assertTrue(q, q.contains("@aliza.x") && q.contains("I'll be late")); assertTrue(a, a.contains("didn't send"))
            // Yes: opened, checked, typed, sent.
            val (_, sent) = asked("Text my girlfriend that I'll be late", "yes")
            look(s, "w1_sent")
            assertEquals("⚡ Sent to Aliza on Instagram: “I'll be late”", sent)
            assertTrue(s.readScreen(), s.readScreen().contains("I'll be late")); assertEquals("", s.composer())
            // From now on it goes by itself.
            home(s)
            val again = say("let Aliza know I'm on my way")
            assertEquals("⚡ Sent to Aliza on Instagram: “I'm on my way”", again)
            // She found the Messages button herself, and walked: Instagram → Messages → Aliza.
            fun way() = Vault.all(ctx).filter { it.type == Vault.Type.Spot }.joinToString { "${it.name}${if (it.way) "✓" else "?"} in ${Vault.get(ctx, it.parent)?.name}" }
            log.appendText("map: ${way()}\n")
            assertEquals("Messages✓ in Instagram, Aliza✓ in Messages", way())
            assertTrue(s.topText(), s.topText().contains("aliza.x"))
            home(s)
            assertEquals("⚡ Sent to Aliza on Instagram: “I'm nearly there”", say("text Aliza that I'm nearly there"))
            assertTrue(s.topText(), s.topText().contains("aliza.x"))
            // A place on the map opens without any AI.
            home(s)
            assertEquals("⚡ Instagram → Messages", say("open my messages on Instagram"))
            assertTrue(s.readScreen().contains("Requests"))
            home(s)
            assertEquals("⚡ Instagram → Messages → Aliza", say("open Aliza's chat on Instagram"))
            assertNotNull(s.composer())
            // Every page takes 2 seconds to open: she waits for it instead of losing her way.
            shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeChat --ei lag 1600"); Thread.sleep(1500); home(s)
            val slow = say("open Aliza's chat on Instagram"); val there = s.composer()
            shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeChat --ei lag 0"); Thread.sleep(1500)
            assertEquals("⚡ Instagram → Messages → Aliza", slow); assertNotNull(there)
            // Something new in the app: a new node. Somebody new in Messages: a new node there.
            home(s)
            val first = Script(listOf(Turn(listOf(call("open_app", "name" to "Instagram")), ""), Turn(listOf(call("find_and_click", "text" to "Explore")), ""), Turn(listOf(call("finish", "message" to "Explore is open.")), "")))
            runTask("open instagram and look around in explore", first)
            home(s)
            val bob = Script(listOf(Turn(listOf(call("go_to", "app" to "Instagram", "place" to "Messages")), ""), Turn(listOf(call("find_and_click", "text" to "Bob Other")), ""), Turn(listOf(call("finish", "message" to "Bob's chat is open.")), "")))
            runTask("open instagram and find what Bob wrote", bob)
            log.appendText("map: ${way()}\n")
            assertEquals("Messages✓ in Instagram, Aliza✓ in Messages, Explore✓ in Instagram, Bob Other✓ in Messages", way())
            home(s)
            assertEquals("⚡ Instagram → Explore", say("go to explore on instagram"))
            // A stranger with the same name on top of the list: nothing goes to them, she takes the way over the profile.
            shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeChat --ez twin true"); Thread.sleep(1500)
            home(s)
            val twin = say("text Aliza that the door is open")
            assertEquals("⚡ Sent to Aliza on Instagram: “The door is open”", twin)
            assertTrue(s.topText(), !s.topText().contains("ali.fake") && s.readScreen().contains("The door is open"))
            log.appendText("map: ${way()}\n")
            shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeChat --ez twin false"); Thread.sleep(800)
            // Her AI words it: you get to see it first.
            home(s)
            val script = Script(listOf(Turn(listOf(call("send_message", "to" to "my girlfriend", "text" to "I love you so much")), ""), Turn(listOf(call("finish", "message" to "Sent.")), "")))
            Agent.testBrain = { script }
            val (q2, _) = asked("Tell my girlfriend that I love her a lot", "yes")
            Agent.testBrain = null
            assertTrue(q2, q2.contains("I love you so much")); assertTrue(s.readScreen().contains("I love you so much"))
            // In her evening test she writes it again, all by herself, and doesn't send it.
            until(8000) { Apprentice.all(ctx).any { it.kind == Apprentice.Kind.Text } }; val job = Apprentice.all(ctx).firstOrNull { it.kind == Apprentice.Kind.Text }; assertNotNull("she kept how: ${Apprentice.all(ctx)}", job)
            fun sent() = Regex("SENT I love you so much").findAll(shell("logcat -d -s FakeChat")).count()
            val had = sent(); assertTrue("the fake chat counts what goes out", had > 0)
            val m = runBlocking { Evening.one(s, job!!, "2026-01-01") }; log.appendText("evening: $m\n"); assertTrue("$m", m.ok)
            assertEquals("nothing went out", had, sent()); Apprentice.reset(ctx) // (That the box is empty again is part of her own check.)
            // The wrong chat opens: nothing is typed.
            home(s)
            say("Swappy's Instagram is swap.x")
            val (_, wrong) = asked("text Swappy that hi there friend", "yes")
            look(s, "w2_wrong_chat")
            assertTrue(wrong, wrong.contains("didn't type anything")); assertEquals("", s.composer())
            // A username that doesn't exist: said, and asked again.
            home(s)
            say("Goney's Instagram is gone.x")
            assertTrue(asked("text Goney that hello you", "yes").second.contains("doesn't know @gone.x"))
        } finally { Messenger.testPkg = null; Messenger.need = null; Agent.testBrain = null; Vault.reset(ctx); home(s) }
    }

    /** You lend her the phone: she looks around, presses nothing that does something, and stops when you touch the screen. */
    @Test fun y_explores() {
        val s = svc(); val none = Script(emptyList())
        val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y_explore.txt"); log.writeText("")
        ctx.getSharedPreferences("nova_explore", Context.MODE_PRIVATE).edit().clear().commit()
        Explore.lockAfter = false
        val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager; val loud = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        fun map() = Vault.all(ctx).filter { it.type == Vault.Type.Spot }.map { "${Vault.root(ctx, it).name}/${Vault.get(ctx, it.parent)?.name}/${it.name}${if (it.way) "" else "?"}" }
        try {
            Vault.reset(ctx); home(s)
            shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeChat --ez twin false"); Thread.sleep(1200); home(s)
            val t0 = System.currentTimeMillis()
            val r = runTask("explore Instagram for 1 minute", none, 100_000)
            log.appendText(ActivityLog.entries.takeLast(30).joinToString("\n") { "[${it.kind}] ${it.text}" } + "\n")
            log.appendText("Instagram: ${System.currentTimeMillis() - t0} ms: $r\n${map()}\n")
            assertEquals(setOf("Instagram/Instagram/Messages", "Instagram/Instagram/Explore"), map().toSet())
            shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeChat"); Thread.sleep(1200)
            assertFalse(s.readScreen(), s.readScreen().contains("PRESSED"))
            home(s)
            assertEquals("⚡ Instagram → Messages", runTask("open my messages on Instagram", none))
            // Real apps of this phone, two minutes.
            home(s)
            val was = state()
            Explore.onlyPkgs = s.launchableApps().filter { it.value in setOf("Settings", "Clock", "Calendar", "Files", "Photos") }.keys
            val r2 = runTask("explore for 2 minutes", none, 200_000)
            log.appendText("Apps: $r2\n${map().joinToString("\n")}\n")
            assertTrue(r2, r2.contains("new places")); assertTrue(map().toString(), map().count { !it.startsWith("Instagram") } >= 5)
            assertEquals(was, state()) // nothing changed: Wi-Fi, Bluetooth, dark theme, airplane mode, location…
            assertEquals(loud, audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC))
            // You touch the screen: she stops at once.
            ctx.getSharedPreferences("nova_explore", Context.MODE_PRIVATE).edit().clear().commit()
            home(s)
            val ui = InstrumentationRegistry.getInstrumentation(); val t1 = System.currentTimeMillis()
            ui.runOnMainSync { Agent.run("explore for 5 minutes", AiConfig("test", Groq.AUTO, "", "")) }
            Thread.sleep(7000)
            var taps = 0
            while (Agent.running.value && taps < 4) { shell("input tap 540 1500"); taps++; Thread.sleep(5000) }
            val stopped = Agent.messages.last().text
            log.appendText("Touch: $taps taps, ${System.currentTimeMillis() - t1} ms: $stopped\n")
            assertTrue(stopped, stopped.startsWith("You're back"))
        } finally { Explore.lockAfter = true; Explore.onlyPkgs = null; Agent.stop(); Vault.reset(ctx); home(s) }
    }

    /** Switches deep in Settings, by hand: the phone itself says whether they flipped. And Settings' own search. */
    @Test fun k_settingsByName() {
        val s = svc(); val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "k_settings.txt"); log.writeText("")
        fun read(cmd: String): String = android.os.ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).executeShellCommand(cmd)).bufferedReader().readText().trim()
        val bad = ArrayList<String>()
        for ((name, key, on, off) in listOf(listOf("the battery percentage", "system status_bar_show_battery_percent", "1", "0"), listOf("tap and click sounds", "system sound_effects_enabled", "1", "0"), listOf("dial pad tones", "system dtmf_tone", "1", "0"),
            listOf("color inversion", "secure accessibility_display_inversion_enabled", "1", "0"), listOf("color correction", "secure accessibility_display_daltonizer_enabled", "1", "0"), listOf("bold text", "secure font_weight_adjustment", "300", "0"),
            listOf("notification dots", "secure notification_badging", "1", "0"), listOf("adaptive battery", "global adaptive_battery_management_enabled", "1", "0"), listOf("the 24-hour clock", "system time_12_24", "24", "12"), listOf("extra dim", "secure reduce_bright_colors_activated", "1", "0"), listOf("high contrast text", "secure high_text_contrast_enabled", "1", "0"), listOf("captions", "secure accessibility_captioning_enabled", "1", "0"))) {
            for (want in listOf(true, false)) {
                read("settings put $key ${if (want) off else on}"); home(s)
                val t0 = System.currentTimeMillis(); val r = runTask("make sure $name ${if (name.endsWith("s")) "are" else "is"} ${if (want) "on" else "off"}", Script(emptyList()), 40_000)
                val now = read("settings get $key"); val ok = now == (if (want) on else off)
                if (!r.startsWith("⚡")) log.appendText("  not by hand: " + ActivityLog.entries.takeLast(8).joinToString(" / ") { it.text.take(120) } + "\n")
                log.appendText("$name ${if (want) "on" else "off"}: ${if (ok) "ok" else "WRONG ($now)"} ${System.currentTimeMillis() - t0} ms: $r\n")
                if (!ok) { bad.add("$name=$now: $r"); log.appendText(s.readScreen() + "\n")
                    Thread.sleep(2500); runBlocking { s.screenshotJpeg() }?.let { File(log.parentFile, "k_settings_${name.takeLast(4)}_$want.jpg").writeBytes(android.util.Base64.decode(it, 0)) } }
            }
        }
        read("settings put system time_12_24 12"); home(s)
        val hidden = runTask("make sure the automatic time zone is off", Script(emptyList()), 40_000); log.appendText("$hidden\n"); home(s)
        val f = runBlocking { s.searchSettings("extra dim") }; Thread.sleep(1500); log.appendText("$f\n${s.readScreen()}\n")
        // (This practice phone has an empty search index: she has to say nothing came up, then.)
        val found = Regex("(?i)\\[\\d+] \\w+(?: for)? \"extra dim\" (?!hint)").containsMatchIn(s.readScreen()); val then = s.readScreen()
        home(s)
        assertTrue("$bad", bad.isEmpty()); assertTrue(hidden, hidden.contains("this one is yours")); assertEquals("1", read("settings get global auto_time_zone")); assertTrue("$f\n$then", f.startsWith("Searched") && found == !f.contains("nothing came up"))
    }

    /** Settings with choices, and people who aren't in the contacts: both without an AI. */
    @Test fun k_choicesBySearching() {
        val s = svc()
        fun read(cmd: String): String = android.os.ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).executeShellCommand(cmd)).bufferedReader().readText().trim()
        val ready = (0 until 24).any { val r = runBlocking { s.searchSettings("mono audio") }; if ("nothing came up" in r) Thread.sleep(5000); "nothing came up" !in r }
        val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "k_choices.txt"); log.writeText("search knows something: $ready\n"); val wrong = ArrayList<String>(); var right = 0
        read("settings put secure long_press_timeout 400")
        for ((word, ms) in listOf("long" to "1500", "medium" to "1000", "short" to "400")) { home(s)
            val t0 = System.currentTimeMillis(); val r = runTask("set the touch and hold delay to $word", Script(emptyList()), 75_000); val now = read("settings get secure long_press_timeout")
            if (now == ms) right++ else if (r.startsWith("⚡")) wrong.add("$word: $now, she said $r")
            log.appendText("$word: $now ${System.currentTimeMillis() - t0} ms: $r\n" + (if (now == ms) "" else "  ${s.lastFind}\n${s.readScreen().take(2500)}\n")) }
        read("settings put secure long_press_timeout 400"); home(s)
        val t0 = System.currentTimeMillis(); val gone = runTask("delete Zebedee Quist from my contacts", Script(emptyList()), 30_000); log.appendText("delete nobody: ${System.currentTimeMillis() - t0} ms: $gone\n")
        assertTrue("$wrong", wrong.isEmpty()); assertTrue(gone, "didn't delete anyone" in gone); if (ready) assertTrue("only $right of 3", right >= 2)
    }

    /** Switches she never heard of: she searches the settings, goes there and flips them, without an AI. */
    @Test fun k_settingsBySearching() {
        val s = svc(); val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "k_search.txt"); log.writeText("")
        fun read(cmd: String): String = android.os.ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).executeShellCommand(cmd)).bufferedReader().readText().trim()
        // The search box of a phone that has only just started knows nothing yet: give it a moment to read its own settings.
        val ready = (0 until 24).any { val r = runBlocking { s.searchSettings("mono audio") }; if ("nothing came up" in r) Thread.sleep(5000); "nothing came up" !in r }
        log.appendText("search knows something: $ready\n"); var right = 0; val wrong = ArrayList<String>()
        for ((name, key, on, off) in listOf(listOf("mono audio", "system master_mono", "1", "0"), listOf("charging sounds", "secure charging_sounds_enabled", "1", "0"), listOf("the option that the power button ends a call", "secure incall_power_button_behavior", "2", "1"), listOf("the large mouse pointer", "secure accessibility_large_pointer_icon", "1", "0"),
            listOf("remove animations", "global animator_duration_scale", "0", "1"), listOf("screen locking sounds effect", "system lockscreen_sounds_enabled", "1", "0"), listOf("audio descriptions", "secure enabled_accessibility_audio_description_by_default", "1", "0"), listOf("media recommendations", "secure qs_media_recommend", "1", "0"))) for (want in listOf(true, false)) {
            read("settings put $key ${if (want) off else on}"); home(s)
            val t0 = System.currentTimeMillis(); val r = runTask("turn ${if (want) "on" else "off"} $name", Script(emptyList()), 75_000); val now = read("settings get $key").removeSuffix(".0"); val ok = now == (if (want) on else off)
            if (!want) for (k in listOf("animator_duration_scale", "transition_animation_scale", "window_animation_scale")) shell("settings put global $k 0")
            if (ok) right++ else if (r.startsWith("⚡") && "yours" !in r) wrong.add("$name $want: $now, she said $r")
            log.appendText("$name ${if (want) "on" else "off"}: ${if (ok) "ok" else "no ($now)"} ${System.currentTimeMillis() - t0} ms: $r\n" + (if (ok) "" else "  ${s.lastFind}\n${s.readScreen().take(2500)}\n"))
        }
        home(s)
        // Not finding one is allowed, saying it's done when it isn't never is.
        assertTrue("$wrong", wrong.isEmpty()); if (ready) assertTrue("only $right of 16", right >= 10)
    }

    /** The real thing: phone unplugged, screen off, in Android's deepest sleep. Her own clock has to get through that. */
    @Test fun y2_asksWhileThePhoneSleeps() {
        val s = svc(); val p = ctx.getSharedPreferences("nova_explore", Context.MODE_PRIVATE); p.edit().clear().putLong("asked", 1L).commit()
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        fun note() = nm.activeNotifications.firstOrNull { it.id == 5000 }?.notification
        val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y2_sleep.txt")
        Explore.testLine = { null }; Explore.testHour = 14
        try {
            home(s); nm.cancel(5000)
            Explore.onlyPkgs = s.launchableApps().filter { it.value == "Clock" }.keys
            shell("dumpsys battery unplug"); shell("input keyevent KEYCODE_SLEEP"); Thread.sleep(3000)
            val idle = shell("dumpsys deviceidle force-idle").trim()
            Explore.plan(ctx, at = System.currentTimeMillis() + 15_000)
            val t0 = System.currentTimeMillis(); while (note() == null && System.currentTimeMillis() - t0 < 90_000) Thread.sleep(500)
            val state = shell("dumpsys deviceidle get deep").trim(); val awake = ctx.getSystemService(android.os.PowerManager::class.java).isInteractive
            log.writeText("$idle\nstate afterwards: $state, screen on: $awake\nafter ${(System.currentTimeMillis() - t0) / 1000}s: ${note()?.extras?.getCharSequence("android.text")}\nnext: ${java.util.Date(p.getLong("next", 0L))}\n")
            assertEquals("really asleep", "IDLE", state); assertFalse(awake)
            assertNotNull("she never asked", note()); assertTrue("and set her clock for tomorrow", p.getLong("next", 0L) > t0 + 12 * 3_600_000L)
        } finally {
            shell("dumpsys deviceidle unforce"); shell("dumpsys battery reset"); shell("input keyevent KEYCODE_WAKEUP"); shell("wm dismiss-keyguard"); Thread.sleep(1500)
            Explore.testLine = null; Explore.testHour = null; Explore.onlyPkgs = null; nm.cancel(5000); p.edit().clear().commit(); home(s)
        }
    }

    /** Android's own notification access: every message once, updates too, and "tell me when Sam texts back" brings her over. */
    @Test fun y4_keepsAnEye() {
        val s = svc(); val nm = ctx.getSystemService(android.app.NotificationManager::class.java); val ears = "com.avenor.nova/com.avenor.nova.NovaEars"; val pr = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE)
        fun until(ms: Long, what: () -> Boolean): Boolean { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { if (what()) return true; Thread.sleep(150) }; return what() }
        fun post(from: String?, msg: String) { for (go in 0..1) { shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeChat " + (if (from == null) "" else "--es from $from ") + "--es msg ${msg.replace(' ', '_')}"); if (until(6000) { Notifications.items().any { msg in it.text.replace('_', ' ') } }) return } }
        try {
            shell("pm grant com.avenor.nova.test android.permission.POST_NOTIFICATIONS"); home(s); Watch.reset(ctx); Visits.reset(ctx)
            shell("cmd notification allow_listener $ears"); assertTrue("her ears are on; allowed ${Ears.allowed(ctx)}", until(15_000) { Ears.on.value })
            pr.edit().putBoolean("visits", true).putBoolean("moments", false).commit(); Visits.testBlocked = { null }
            assertTrue(QuickCommands.tryHandle(s, "tell me when Sam texts back")!!.startsWith("Saved!"))
            post("Bob", "did Sam text you"); post(null, "I wrote this myself"); Thread.sleep(1500); assertFalse("not Bob, and not you", VisitOverlay.isOpen); assertEquals(1, Watch.all(ctx).size)
            post("Sam", "see you at eight"); assertTrue("she comes over: ${Visits.waiting()}, heard ${Notifications.items().take(4).map { it.text }}", until(12_000) { VisitOverlay.isOpen }); assertEquals("asked for once", 0, Watch.all(ctx).size)
            Thread.sleep(1200); VisitOverlay.step.value = VisitOverlay.Step.In; Thread.sleep(1200); look(s, "y4_watch"); assertTrue(until(4000) { over(s, "Nova is here. Sam texted you") != null })
            assertEquals("heard once", 1, Notifications.items().count { "eight" in it.text })
            Visits.leave(); assertTrue(until(5000) { !VisitOverlay.isOpen }); Visits.reset(ctx)
            // She can't come (you're typing, or the screen is off): then a notification, right away.
            Visits.testBlocked = { "typing" }; QuickCommands.tryHandle(s, "tell me when Sam texts back"); post("Sam", "make it nine")
            assertTrue("a notification", until(8000) { nm.activeNotifications.any { it.notification.channelId == Watch.CHANNEL } })
            // And doing something when the battery gets there.
            shell("dumpsys battery set level 60"); shell("dumpsys battery set ac 0"); shell("dumpsys battery set usb 0"); Thread.sleep(1500); val am = ctx.getSystemService(android.media.AudioManager::class.java); val was = am.getStreamVolume(3); val max = am.getStreamMaxVolume(3)
            assertTrue(QuickCommands.tryHandle(s, "when my battery drops below 30%, set the volume to 40%")!!.startsWith("Saved!")); shell("dumpsys battery set level 29")
            assertTrue("she did it: ${ActivityLog.entries.takeLast(5).map { it.text }}", until(20_000) { am.getStreamVolume(3) == Math.round(max * 0.4f) }); am.setStreamVolume(3, was, 0)
        } finally { shell("dumpsys battery reset"); shell("cmd notification disallow_listener $ears"); Visits.testBlocked = null; Visits.leave(); Visits.reset(ctx); Watch.reset(ctx); pr.edit().putBoolean("visits", false).remove("moments").commit(); nm.cancelAll(); home(s) }
    }

    /** A message comes in: a moment later there's a notification with what she thinks, and your tap on it counts. */
    @Test fun y4_opinionOnAMessage() {
        val s = svc(); val nm = ctx.getSystemService(android.app.NotificationManager::class.java); val p = ctx.getSharedPreferences("nova_opinions", Context.MODE_PRIVATE)
        fun mine() = nm.activeNotifications.firstOrNull { it.notification.channelId == "nova_opinions" }
        fun wait(secs: Int, what: () -> Boolean): Boolean { repeat(secs * 4) { if (what()) return true; Thread.sleep(250) }; return what() }
        fun post(from: String?, msg: String) { for (go in 0..1) { shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeChat " + (if (from == null) "" else "--es from $from ") + "--es msg ${msg.replace(' ', '_')}"); /* a slow phone: only go home once it was really sent */ if (until(8000) { msg.replace(' ', '_') in shell("dumpsys notification --noredact") }) break; runBlocking { s.press("home") }; Thread.sleep(1000) }; Thread.sleep(1000); runBlocking { s.press("home") } }
        val before = Missed.allowed(ctx)
        try {
            shell("pm grant com.avenor.nova.test android.permission.POST_NOTIFICATIONS"); home(s)
            before.forEach { Missed.allow(ctx, it, false) }
            p.edit().clear().commit(); Opinions.wait = 4000 /* she keeps quiet while you're in that chat: first be home again */; Opinions.testHour = 12; var asked = 0
            Opinions.testAnswer = { asked++; """{"say":"At eight again. I bet it's going to be nine.","tone":"cheeky"}""" }
            // Nothing chosen yet: she asks once if she may, and reads nothing.
            post("Sam", "hello there"); assertTrue("she asks for the apps", wait(10) { mine() != null }); assertEquals(0, asked)
            assertTrue(mine()!!.notification.extras.getString("android.text")!!.contains("May I read along")); nm.cancelAll()
            val app = Notifications.items().first { "hello" in it.text }.app; Missed.allow(ctx, app, true)
            post(null, "I wrote this myself"); Thread.sleep(6000); assertEquals("not about your own message", 0, asked)
            val from = ActivityLog.entries.size; post("Sam", "see you at eight"); assertTrue("she thinks something of it; asked $asked, in front ${s.rootInActiveWindow?.packageName}, allowed ${Missed.allowed(ctx)} for $app, up ${nm.activeNotifications.map { it.notification.channelId }}, busy ${Agent.running.value}, focus ${Focus.isOn(ctx)}, log ${ActivityLog.entries.drop(from).map { it.text.take(80) }}, posted ${shell("dumpsys notification --noredact").lines().filter { "see_you" in it || "mInterruptive" in it && "true" in it }.take(3).map { it.trim().take(120) }}, last ${Notifications.items().take(3).map { it.app + ": " + it.text }}", wait(18) { mine() != null })
            assertEquals(1, asked); assertEquals("💭 Sam", mine()!!.notification.extras.getString("android.title"))
            runBlocking { s.press("notifications"); delay(1800) }; look(s, "y4_opinion")
            post("Sam", "your code is 482913"); Thread.sleep(6000); assertEquals("never about a code", 1, asked)
            mine()!!.notification.actions.first { it.title == "Haha, true" }.actionIntent.send()
            assertTrue("your tap counts", wait(20) { p.getString("tones", "").orEmpty().contains("cheeky") && mine() == null })
        } finally { Opinions.testAnswer = null; Opinions.testHour = null; Opinions.wait = 20_000L; Missed.allowed(ctx).forEach { Missed.allow(ctx, it, false) }; before.forEach { Missed.allow(ctx, it, true) }; p.edit().clear().commit(); nm.cancelAll(); home(s) }
    }

    /** Samsung's Display page has no dark mode switch but a choice between two pictures. */
    @Test fun y4_samsungDarkMode() {
        val s = svc(); home(s); val page = android.content.Intent().setClassName("com.avenor.nova.test", "com.avenor.nova.FakeChat").putExtra("display", true)
        var last = true; fun dark(): Boolean { val t = s.readScreen(); if (t.contains("NOW DARK")) last = true else if (t.contains("NOW LIGHT")) last = false; return last }
        try {
            assertEquals("Turned dark mode off.", runBlocking { s.lightOrDark(false, android.content.Intent(page), ::dark) }); look(s, "y4_samsung")
            assertEquals("Turned dark mode on.", runBlocking { s.lightOrDark(true, android.content.Intent(page), ::dark) })
            assertEquals("Dark mode was already on.", runBlocking { s.lightOrDark(true, android.content.Intent(page), ::dark) })
        } finally { shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeChat"); Thread.sleep(1000); home(s) }
    }

    /** Power saving is in the way: she asks, a no leaves it alone, and "Light" may be tapped to turn dark mode off. */
    @Test fun y4_asksBeforeOtherSettings() {
        val s = svc(); home(s); val inst = InstrumentationRegistry.getInstrumentation(); val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y4_side.txt").apply { writeText("") }
        fun run(say: String, answer: String): Pair<String, String> {
            val before = Agent.messages.size; var asked = ""
            inst.runOnMainSync { Agent.run(say, AiConfig("test", Groq.AUTO, "", "")) }
            for (t in 0 until 240) { Agent.pending.value?.let { p -> asked = p.question; inst.runOnMainSync { Agent.run(answer, AiConfig("test", Groq.AUTO, "", "")) }; Thread.sleep(500) }; if (!Agent.running.value && Agent.messages.size > before + 1) break; Thread.sleep(250) }
            return (asked to Agent.messages.last { !it.fromUser }.text).also { log.appendText("$say / $answer: $it\n") }
        }
        // Taps the first thing called [what] on [open]'s page, then stops with what it was told.
        class Taps(val open: () -> Unit, val what: Regex) : Brain {
            override val name = "Taps"; private var i = 0; var told = ""; var seen = ""
            override fun next(): Turn { i++; if (i == 1) { open(); Thread.sleep(2500); return Turn(listOf(call("wait", "seconds" to 1)), "") }
                if (i == 2) { val id = s.readScreen().lines().firstOrNull { what.containsMatchIn(it) }?.let { Regex("\\[(\\d+)]").find(it)?.groupValues?.get(1)?.toInt() } ?: -1; seen = "[$id] label=${s.label(id)} state=${s.switchState(id)} tap=${s.tapSwitch(id)} choice=${s.isChoice(id)}\n${s.readScreen()}"; return Turn(listOf(call("click", "id" to id)), "") }
                return Turn(emptyList(), "I looked at it and stopped there.") }
            override fun addResults(results: List<Pair<Call, String>>, screen: String, image: String?) { if (i == 2) told = results.joinToString { it.second } }
            override fun nudge(text: String) {}
        }
        try {
            shell("dumpsys battery unplug"); shell("cmd uimode night yes"); Thread.sleep(1500); for (t in 0 until 10) { shell("dumpsys battery unplug"); shell("cmd power set-mode 1"); Thread.sleep(1500); if (s.powerSaving() && s.isDark()) break }
            assertTrue("this phone can save power", s.powerSaving()); assertTrue(s.isDark())
            val no = run("turn off dark mode", "no"); assertTrue("$no", no.first.contains("Power saving")); assertTrue("$no", no.second.contains("Power saving")); assertTrue(s.powerSaving() && s.isDark())
            // One of her AIs tries the same: also not without a yes.
            val saver = Taps({ s.startActivity(android.content.Intent(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)) }, Regex("(?i)use battery saver"))
            Agent.testBrain = { saver }; val ai = run("make the settings look like a zebra", "no"); log.appendText("${saver.told}\n${s.readScreen()}\n"); assertTrue("$ai ${saver.told}\n${saver.seen}", ai.first.contains("Power saving") && saver.told.contains("Not tapped")); assertTrue(s.powerSaving()); Agent.testBrain = null
            val yes = run("turn off dark mode", "yes"); assertTrue("$yes", yes.first.contains("Power saving")); Thread.sleep(1000); assertFalse("$yes", s.powerSaving()); assertFalse("$yes", s.isDark())
            // Samsung's two pictures: "Light" isn't "already off".
            val page = android.content.Intent().setClassName("com.avenor.nova.test", "com.avenor.nova.FakeChat").putExtra("display", true).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            runBlocking { s.lightOrDark(true, android.content.Intent(page)) { s.readScreen().contains("NOW DARK") } }
            val light = Taps({ s.startActivity(page) }, Regex("\"Light\"")); Agent.testBrain = { light }
            run("on this page with two pictures, turn off dark mode and tell me what it says", "no"); log.appendText("${light.told}\n${s.readScreen()}\n"); assertFalse(light.told, light.told.contains("Not tapped")); assertTrue(light.told, s.readScreen().contains("NOW LIGHT"))
        } finally { Agent.testBrain = null; inst.runOnMainSync { if (Agent.running.value) Agent.stop() }; shell("cmd power set-mode 0"); shell("dumpsys battery reset"); shell("cmd uimode night no"); Mishaps.reset(ctx); home(s) }
    }

    /** Getting nowhere for a minute: she stops and asks you to show her, and one tap starts her watching. */
    @Test fun y5_asksForHelp() {
        val s = svc(); home(s)
        val lost = object : Brain {
            override val name = "Lost"; private var i = 0
            override fun next(): Turn { if (i++ == 0) return Turn(listOf(call("open_app", "name" to "Settings")), ""); Thread.sleep(7000); return Turn(listOf(call("find_and_click", "text" to "Zebra ${listOf("stripes", "lines", "look")[i % 3]}")), "") }
            override fun addResults(results: List<Pair<Call, String>>, screen: String, image: String?) {}
            override fun nudge(text: String) {}
        }
        val before = Agent.messages.size; val t0 = System.currentTimeMillis()
        try {
            Agent.testBrain = { lost }
            InstrumentationRegistry.getInstrumentation().runOnMainSync { Agent.run("make the settings look like a zebra", AiConfig("test", Groq.AUTO, "", "")) }
            repeat(400) { if (Agent.running.value || Agent.messages.size <= before + 1) Thread.sleep(500) }
            val secs = (System.currentTimeMillis() - t0) / 1000; val said = Agent.messages.last { !it.fromUser }.text
            File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y5.txt").writeText("$secs s\n$said")
            assertTrue("$secs s: $said", said.contains("Show her how") && secs in 55..130)
            Thread.sleep(500); assertTrue(Agent.canShow()); assertNotNull(Mishaps.lastMsg.value)
            InstrumentationRegistry.getInstrumentation().runOnMainSync { Agent.showHer() }; Thread.sleep(1500)
            assertTrue(Teach.active.value); assertEquals("make the settings look like a zebra", Teach.task)
        } finally { Agent.testBrain = null; InstrumentationRegistry.getInstrumentation().runOnMainSync { if (Agent.running.value) Agent.stop(); Teach.finish(cancelled = true) }; Mishaps.reset(ctx); home(s) }
    }

    /** Something in one of Nova's own windows over the app: where it is on the screen. */
    private fun over(s: AgentService, text: String): android.graphics.Rect? {
        fun find(n: android.view.accessibility.AccessibilityNodeInfo?, d: Int): android.view.accessibility.AccessibilityNodeInfo? = if (n == null || d > 30) null else if (listOf(n.text, n.contentDescription).any { it?.toString()?.startsWith(text) == true }) n else (0 until n.childCount).firstNotNullOfOrNull { find(n.getChild(it), d + 1) }
        return s.windows.filter { it.title?.toString() == "Nova visiting" }.firstNotNullOfOrNull { find(it.root, 0) }?.let { n -> android.graphics.Rect().also { n.getBoundsInScreen(it) } }
    }
    private fun until(ms: Long, ok: () -> Boolean): Boolean { val t = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < t) { if (ok()) return true; Thread.sleep(100) }; return ok() }

    /** What changes when her own home is the phone's home: after going home the same app counts again (watching, teaching), she still comes over there, and "open Nova" is quick. */
    @Test fun y4_goingHomeCounts() {
        val s = svc(); val p = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE); val bad = ArrayList<String>()
        fun check(what: String, ok: Boolean) { android.util.Log.i("NovaTest", "goingHome ${if (ok) "ok" else "NOT"} $what"); if (!ok) bad.add(what) }
        try {
            home(s); Visits.reset(ctx); Watch.reset(ctx); p.edit().putBoolean("visits", false).commit()
            Watch.add(ctx, WatchWords.Plan(WatchWords.On.App, app = "Clock", text = "drink water", every = true))
            fun seen() = Watch.all(ctx).firstOrNull()?.last ?: 0L
            shell("am start -n com.google.android.deskclock/com.android.deskclock.DeskClock"); check("she saw Clock open (${Watch.all(ctx).size} watched, in ${s.currentPackage()})", until(12_000) { seen() > 0 }); val first = seen()
            runBlocking { s.press("home") }; Thread.sleep(21_000) // three in a row are one: twenty seconds in between
            shell("am start -n com.google.android.deskclock/com.android.deskclock.DeskClock"); check("and again after going home", until(12_000) { seen() > first }); Watch.reset(ctx)
            // Teaching: the same app twice, with home in between, is two steps.
            runBlocking { s.press("home") }; Thread.sleep(2000); InstrumentationRegistry.getInstrumentation().runOnMainSync { Teach.start(s, "two looks at the clock") }; Thread.sleep(3500)
            fun steps(): Int { var n = 0; InstrumentationRegistry.getInstrumentation().runOnMainSync { n = Teach.snapshot().count { it == "open Clock" } }; return n }
            shell("am start -n com.google.android.deskclock/com.android.deskclock.DeskClock"); check("step one", until(8000) { steps() == 1 }); Thread.sleep(1500)
            runBlocking { s.press("home") }; Thread.sleep(3000); shell("am start -n com.google.android.deskclock/com.android.deskclock.DeskClock"); check("the same app again is step two (${steps()})", until(8000) { steps() == 2 })
            InstrumentationRegistry.getInstrumentation().runOnMainSync { Teach.active.value = false; s.hideOverlay() }; home(s); Thread.sleep(2000)
            // She comes over on the home screen too.
            p.edit().putBoolean("visits", true).commit(); Visits.leftAt = -Visits.GAP
            Visits.come(ctx, Visits.Visit("hi", Visits.Kind.News, com.avenor.nova.ui.Signs.of("star"), "Look what I've got!", "Show me", "Later") { "" }); check("she comes over at home (${Visits.blocked(s)})", until(12_000) { VisitOverlay.isOpen }); Thread.sleep(1800); look(s, "y4_visit_home"); Visits.leave(); Thread.sleep(800)
            // Her app from her home.
            val t = System.currentTimeMillis(); val said = runBlocking { s.openApp("Nova") }; val there = until(9000) { MainActivity.inFront }; check("open Nova: $said, there after ${System.currentTimeMillis() - t} ms", there)
            if (asHome) { runBlocking { s.press("home") }; check("and back home", until(6000) { HomeActivity.inFront }) }
        } finally { InstrumentationRegistry.getInstrumentation().runOnMainSync { Teach.active.value = false }; p.edit().putBoolean("visits", false).commit(); Visits.leave(); Visits.reset(ctx); Watch.reset(ctx); home(s) }
        assertEquals(emptyList<String>(), bad)
    }

    /** She comes over herself: peeks in, a tap brings her in, you answer; a swipe sends her away; ten seconds in between; gone when a job starts. */
    @Test fun y8_comesOver() {
        val s = svc(); val p = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE); val ends = ArrayList<String>(); val dens = ctx.resources.displayMetrics.density
        fun visit(key: String) = Visits.Visit(key, Visits.Kind.News, com.avenor.nova.ui.Signs.of("star"), "Look what I've got!", "Show me", "Later", onNo = { ends.add("no $key"); "Okay, later." }) { ends.add("yes $key"); "Hehe." }
        fun edge() = over(s, "Nova is here")!!
        try {
            runBlocking { freshSettings(s) }; Visits.reset(ctx); p.edit().putBoolean("visits", true).putBoolean("moments", false).commit()
            Visits.come(ctx, visit("one")); assertTrue("she's there (${Visits.blocked(s)})", until(8000) { VisitOverlay.isOpen }); Thread.sleep(1500); look(s, "y8_1_peek")
            val log = ActivityLog.entries.takeLast(4).joinToString { it.text }; assertTrue(log, VisitOverlay.isOpen)
            assertEquals("the app stays in front, $log", "com.android.settings", s.currentPackage())
            edge().let { shell("input tap ${it.left + (60 * dens).toInt()} ${it.centerY()}") }; assertTrue(until(4000) { VisitOverlay.step.value == VisitOverlay.Step.In }); Thread.sleep(900); look(s, "y8_2_in")
            over(s, "Show me")!!.let { shell("input tap ${it.centerX()} ${it.centerY()}") }; assertTrue(until(4000) { "yes one" in ends }); Thread.sleep(500); look(s, "y8_3_answered")
            assertTrue("she leaves by herself", until(6000) { !VisitOverlay.isOpen }); val left = System.currentTimeMillis()
            Visits.come(ctx, visit("two")); assertTrue(until(20_000) { VisitOverlay.isOpen }); assertTrue("ten seconds first", System.currentTimeMillis() - left > 8500); Thread.sleep(1500)
            edge().let { shell("input swipe ${it.left + (90 * dens).toInt()} ${it.centerY()} ${it.left + 2} ${it.centerY()} 200") }; assertTrue("swiped away", until(5000) { !VisitOverlay.isOpen }); assertEquals(listOf("yes one"), ends); assertEquals(emptyList<String>(), Visits.waiting())
            Visits.leftAt = -Visits.GAP; Visits.come(ctx, visit("three")); assertTrue(until(20_000) { VisitOverlay.isOpen })
            runTask("open settings and look at the display page", Script(listOf(Turn(listOf(call("open_app", "name" to "Settings")), ""), Turn(listOf(call("find_and_click", "text" to "Display")), "")))); assertTrue("a job sends her off", until(3000) { !VisitOverlay.isOpen }); assertEquals(listOf("three"), Visits.waiting())
        } finally { p.edit().putBoolean("visits", false).putBoolean("moments", true).commit(); Visits.leave(); Visits.reset(ctx); home(s) }
    }

    /** Help in the moment: what you did on three days she offers on the fourth, does it, and you're still where you were. */
    @Test fun y8_helpsInTheMoment() {
        val s = svc(); val p = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE); val now = System.currentTimeMillis(); val key = android.provider.Settings.System.ACCELEROMETER_ROTATION
        fun rot() = android.provider.Settings.System.getInt(ctx.contentResolver, key, 0)
        val was = rot(); val to = 1 - was
        try {
            home(s); Visits.reset(ctx); Moments.forgetAll(ctx); p.edit().putBoolean("visits", true).putBoolean("moments", true).commit()
            // The battery of a practice phone may be "low": that offer has had its turn today.
            ctx.getSharedPreferences("nova_moments", Context.MODE_PRIVATE).edit().putInt("no battery", 2).putInt("no night", 2).commit()
            for (d in 1..3) Moments.note(ctx, Moments.Ev("com.android.settings", "rotate", to, "", now - d * 86_400_000L))
            runBlocking { freshSettings(s) }; assertTrue("she offers it (${Visits.blocked(s)}, ${Visits.waiting()}, in ${Moments.where()}, ${Moments.events(ctx).size} seen, ${rot()} to $to)", until(20_000) { VisitOverlay.isOpen }); Thread.sleep(1500)
            val dens = ctx.resources.displayMetrics.density; val seen = until(5000) { over(s, "Nova is here") != null }; look(s, "y8_4a_peek"); assertTrue("there (${VisitOverlay.step.value}, open ${VisitOverlay.isOpen}, ${s.windows.map { it.title }}): " + ActivityLog.entries.takeLast(5).joinToString { it.text }, seen); over(s, "Nova is here")!!.let { shell("input tap ${it.left + (60 * dens).toInt()} ${it.centerY()}") }; assertTrue(until(4000) { VisitOverlay.step.value == VisitOverlay.Step.In }); Thread.sleep(900); look(s, "y8_4_help")
            assertTrue("her card", until(5000) { over(s, "Yes") != null }); over(s, "Yes")!!.let { shell("input tap ${it.centerX()} ${it.centerY()}") }
            val asked = System.currentTimeMillis(); val turned = until(30_000) { rot() == to } || until(60_000) { rot() == to }
            val how = "after ${System.currentTimeMillis() - asked} ms, running ${Agent.running.value}, in ${s.currentPackage()}: " + ActivityLog.entries.takeLast(14).joinToString(" | ") { it.text.take(120) }
            android.util.Log.i("NovaTest", "y8 help $how"); look(s, "y8_4c_done"); assertTrue("done $how", turned); assertTrue(until(15_000) { !Agent.running.value }); Thread.sleep(2500); look(s, "y8_5_after")
            assertEquals("back where you were", "com.android.settings", s.currentPackage()); assertEquals("she doesn't count as you", 3, Moments.events(ctx).size)
        } finally { p.edit().putBoolean("visits", false).commit(); Visits.leave(); Visits.reset(ctx); Moments.forgetAll(ctx); if (rot() != was) runTask("turn ${if (was == 1) "on" else "off"} auto-rotate", Script(emptyList())); home(s) }
    }

    /** Two made-up knocks from behind, handed over like the sensor does. */
    private fun knocks() {
        BackTap.fake = true; val from = android.os.SystemClock.elapsedRealtime(); Thread.sleep(300)
        for (t in 0L..2200L step 3) {
            while (from + t > android.os.SystemClock.elapsedRealtime()) Thread.sleep(3)
            var z = 7.7 + .05 * Math.sin(t * 1.7); for (a in listOf(1000L, 1260L)) { val d = t - a; if (d in 0..12) z += 5 * Math.sin(Math.PI * d / 6.0) }
            BackTap.reading(from + t, 0.2f, 6f, z.toFloat())
        }
        BackTap.fake = false
    }

    /** Her music box really makes a sound: it plays to the end, stops when you tap again, and gives way to other music. */
    @Test fun n_musicBox() {
        val c = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext; val am = c.getSystemService(android.media.AudioManager::class.java)
        val was = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC); if (was == 0) am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 3, 0)
        fun wait(ms: Long, ok: () -> Boolean): Boolean { val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < ms) { if (ok()) return true; Thread.sleep(50) }; return ok() }
        try {
            MusicBox.stop(); assertTrue("something else plays", wait(8000) { !am.isMusicActive })
            var t0 = System.currentTimeMillis(); MusicBox.sound(MusicBox.today(23)); android.util.Log.i("NovaTest", "music box: made in ${System.currentTimeMillis() - t0} ms")
            if (MusicBox.tap(c, 12) == MusicBox.Did.Quiet) assertEquals(MusicBox.Did.Plays, MusicBox.tap(c, 12))
            t0 = System.currentTimeMillis(); assertTrue("no sound", wait(6000) { am.isMusicActive }); assertTrue("never ends", wait(40_000) { !MusicBox.plays.value })
            val took = System.currentTimeMillis() - t0; assertTrue("too short or too long: $took", took in 13_000..30_000)
            assertTrue("sound stays on", wait(8000) { !am.isMusicActive })
            if (MusicBox.tap(c, 23) == MusicBox.Did.Quiet) MusicBox.tap(c, 23)
            assertTrue("no sound the second time", wait(6000) { am.isMusicActive }); assertEquals(MusicBox.Did.Stopped, MusicBox.tap(c, 23)); assertTrue("doesn't stop", wait(8000) { !am.isMusicActive })
        } finally { MusicBox.stop(); am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, was, 0) }
    }

    /** Side by side: she does a job in a small window of her own, and the app you're using isn't read, touched or taken away. */
    @Test fun y9_ownWindow() {
        val s = svc(); val dir = File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }; val log = StringBuilder(); val clock = "com.google.android.deskclock"
        fun all() = s.windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }.map { w -> (w.root?.packageName?.toString().orEmpty()) to android.graphics.Rect().also { w.getBoundsInScreen(it) } }
        val (sw, sh) = s.realSize(); fun big(p: String) = all().any { it.first == p && it.second.width() > sw * 0.95 && it.second.height() > sh * 0.8 }
        fun mine() = all().firstOrNull { it.first == "com.android.settings" && it.second.height() < sh * 0.7 }
        fun put(l: String) { log.append(l).append("\n"); File(dir, "y9.txt").writeText(log.toString()) }
        fun pic(n: String) { shell("screencap -p ${File(dir, "$n.png").path}") } // the whole screen, also what she doesn't get to see
        fun timeout() = shell("settings get system screen_off_timeout").trim()
        fun yours() { shell("am start -W -n $clock/com.android.deskclock.DeskClock"); assertTrue("the clock is big", until(8000) { big(clock) }); Thread.sleep(1200) }
        fun tab(name: String): android.view.accessibility.AccessibilityNodeInfo? { fun f(n: android.view.accessibility.AccessibilityNodeInfo?, d: Int): android.view.accessibility.AccessibilityNodeInfo? = if (n == null || d > 25) null else if (n.contentDescription?.toString() == name || n.text?.toString() == name && n.isClickable) n else (0 until n.childCount).firstNotNullOfOrNull { f(n.getChild(it), d + 1) }
            return s.windows.filter { it.root?.packageName == clock }.firstNotNullOfOrNull { f(it.root, 0) } }
        fun go(what: String, during: () -> Unit = {}): String { val n = Agent.messages.size; InstrumentationRegistry.getInstrumentation().runOnMainSync { Agent.run(what, AiConfig("", "", "", "")) }; val t = System.currentTimeMillis(); during()
            assertTrue("$what: an answer", until(90_000) { Agent.messages.size >= n + 2 && !Agent.running.value }); return Agent.messages.last().text.also { put("$what → $it (${System.currentTimeMillis() - t} ms)") } }
        val t0 = timeout(); val log0 = ActivityLog.entries.size
        try {
            Popup.reset(ctx); OwnWindow.reset(ctx); shell("am force-stop com.android.settings"); yours()
            if (!Popup.can(ctx)) { val r = go("try your own window"); assertTrue(r, "no floating windows" in r); assertFalse(OwnWindow.on(ctx)); assertTrue(big(clock)); return }
            // Does it work here? She tries everything a job needs, and says so.
            val r = go("try your own window") { Thread.sleep(4000); pic("y9_a_trying") }; put(all().toString()); pic("y9_b_after")
            put(ActivityLog.entries.filter { "own window" in it.text }.joinToString("\n") { it.text })
            assertTrue(r, "It works on your phone" in r); assertTrue(OwnWindow.on(ctx)); assertTrue("your app stays", big(clock)); assertTrue("her window is gone", mine() == null)
            // A job by hand, while you use the clock: two touches of yours count as yours.
            shell("settings put system screen_off_timeout 60000"); yours(); var seen = 0; var wrong = ""; var clocks = 0; var looks = 0; var dark = ""; var taps = 0
            val a = go("set the screen timeout to 10 minutes") {
                var tapped = 0; val end = System.currentTimeMillis() + 60_000
                while (Agent.running.value && System.currentTimeMillis() < end) {
                    looks++; if (big(clock)) clocks++ else if (looks - clocks < 4) { put("no clock: ${all()}\n" + shell("dumpsys activity activities").lines().filter { "* Task{" in it || "mode=" in it && "Task" in it }.take(8).joinToString("\n") { it.trim().take(220) }); pic("y9_x_${looks - clocks}") }
                    val m = mine(); if (m != null) { seen++; if (seen == 2) pic("y9_c_job")
                        if (dark.isEmpty()) runBlocking { s.screenshotJpeg() }?.let { b -> val o = android.util.Base64.decode(b, android.util.Base64.DEFAULT); File(dir, "y9_her_eyes.jpg").writeBytes(o); val p = android.graphics.BitmapFactory.decodeByteArray(o, 0, o.size); val k = p.width.toFloat() / sw; val c = p.getPixel(p.width / 2, (p.height * 0.9f).toInt()); val i = p.getPixel((m.second.centerX() * k).toInt(), (m.second.centerY() * k).toInt()); dark = "outside ${Integer.toHexString(c)} inside ${Integer.toHexString(i)}" } }
                    val w0 = OwnWindow.want && OwnWindow.whole.isEmpty(); val t = s.currentPackage(); if (w0 && t == clock && OwnWindow.want && OwnWindow.whole.isEmpty()) wrong = "she saw $t"
                    if (seen > 1 && tapped < 2) { val n = tab(listOf("Timer", "Stopwatch")[tapped]); if (n != null) { val q = android.graphics.Rect().also { n.getBoundsInScreen(it) }; val name = listOf("Timer", "Stopwatch")[tapped]; shell("input tap ${q.centerX()} ${q.centerY()}"); var ok = until(2500) { tab(name)?.isSelected == true }; put("your tap on $name: $ok"); if (!ok) { pic("y9_missed_$tapped"); shell("input tap ${q.centerX()} ${q.centerY()}"); ok = until(3000) { tab(name)?.isSelected == true }; put("and again: $ok") }; tapped++ } }
                    Thread.sleep(250)
                }
                put("looked $looks times, clock there $clocks, her window $seen, your taps $tapped, $dark"); assertTrue("you tapped", tapped >= 1); taps = tapped // (on a quick phone she can be done before the second one)
            }
            pic("y9_d_done"); assertTrue("$a (${timeout()})", a.startsWith("⚡") && "10 minutes" in a); assertEquals(a, "600000", timeout()); assertEquals("she never saw your app", "", wrong); assertTrue("her window was there", seen >= 2); assertEquals("your app never went away", looks, clocks); assertTrue(dark, Regex("outside ff0[0-4]0[0-4]0[0-4] inside ff[^0].*").matches(dark))
            assertTrue("her window goes when she's done", until(12_000) { mine() == null && !OwnWindow.want }); assertTrue(big(clock)); assertTrue("your last tap did what you wanted", until(3000) { tab(if (taps == 2) "Stopwatch" else "Timer")?.isSelected == true })
            // A switch that lives in Android's own panel: that one comes over everything for a moment, and then your app is back.
            val q = go("turn on dark theme"); assertTrue(q, until(12_000) { mine() == null && !OwnWindow.want }); assertTrue(q, q.startsWith("⚡") && "ark" in q); assertTrue("night", "yes" in shell("cmd uimode night")); pic("y9_e_dark"); if (!big(clock)) put("after dark: ${all()}"); assertTrue("your app after the panel", until(5000) { big(clock) })
            go("turn off dark theme"); until(12_000) { mine() == null && !OwnWindow.want }
            // You're in the settings yourself: she doesn't pull those into a window, she takes the whole screen, and says why in her log.
            runBlocking { freshSettings(s) }; val w = go("set the screen timeout to 2 minutes"); assertTrue(w, "2 minutes" in w); assertEquals("120000", timeout()); assertTrue(ActivityLog.entries.toList().any { "you're using that app yourself" in it.text }); assertTrue("still big", until(5000) { big("com.android.settings") })
            // And off is off.
            shell("am force-stop com.android.settings"); yours(); assertTrue(go("use the whole screen").contains("whole screen")); val x = go("set the screen timeout to 5 minutes"); assertTrue(x, "5 minutes" in x); pic("y9_f_big"); put("whole: ${all()}"); assertTrue("big again", until(5000) { big("com.android.settings") })
        } finally { put(ActivityLog.entries.toList().takeLast(60).joinToString("\n") { it.text }); shell("settings put system screen_off_timeout $t0"); shell("cmd uimode night no"); OwnWindow.reset(ctx); shell("am force-stop com.android.settings"); shell("am force-stop $clock"); home(s) }
    }

    /** Two taps on the back: she peeks in and asks, a tap on her opens the little chat over the app, and what you type there gets done. The app stays. */
    @Test fun y7_calledFromTheBack() {
        val s = svc(); val dens = ctx.resources.displayMetrics.density; val dir = File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }
        fun inChat(text: String): android.graphics.Rect? { fun find(n: android.view.accessibility.AccessibilityNodeInfo?, d: Int): android.view.accessibility.AccessibilityNodeInfo? = if (n == null || d > 30) null else if (listOf(n.text, n.contentDescription).any { it?.toString()?.startsWith(text) == true }) n else (0 until n.childCount).firstNotNullOfOrNull { find(n.getChild(it), d + 1) }
            return s.windows.filter { it.title?.toString() == "Nova chat" }.firstNotNullOfOrNull { find(it.root, 0) }?.let { n -> android.graphics.Rect().also { n.getBoundsInScreen(it) } } }
        fun tap(r: android.graphics.Rect) = shell("input tap ${r.centerX()} ${r.centerY()}")
        try {
            Popup.reset(ctx); Visits.reset(ctx); runBlocking { freshSettings(s) }; assertTrue("she feels for taps", BackTap.feeling || !BackTap.has(ctx))
            // In another app the readings really come in, and she notices that the screen is touched (not where).
            assertTrue("readings in another app: ${BackTap.rateAway}", !BackTap.has(ctx) || until(8000) { BackTap.rateAway > 20 }); val rate = BackTap.rateAway; val seen = BackTap.touches; shell("input tap 540 20"); assertTrue("a touch, seen", until(5000) { BackTap.touches > seen }); Thread.sleep(500)
            knocks(); assertTrue("she comes", until(12_000) { VisitOverlay.isOpen && over(s, "Nova is here") != null }); Thread.sleep(1000); look(s, "y7_a_called"); assertEquals("com.android.settings", s.currentPackage())
            // "That wasn't me": she says sorry, goes, and remembers how it felt. The next time it is you.
            fun others() = TapSchool.read(ctx.getSharedPreferences("nova", Context.MODE_PRIVATE).getString("tap_others", "").orEmpty()).size
            tap(over(s, "That wasn't me")!!); assertTrue("noted", until(5000) { others() == 1 }); assertTrue("and gone", until(9000) { !VisitOverlay.isOpen }); assertFalse(MiniPanel.isOpen); BackTap.forget(ctx); assertEquals(0, others()); Thread.sleep(1500)
            knocks(); assertTrue("she comes again", until(12_000) { VisitOverlay.isOpen && over(s, "Nova is here") != null }); Thread.sleep(1000)
            over(s, "Nova is here")!!.let { shell("input tap ${it.left + (60 * dens).toInt()} ${it.top + (50 * dens).toInt()}") }
            assertTrue("the little chat", until(6000) { MiniPanel.isOpen && inChat("Type to Nova") != null }); Thread.sleep(700); look(s, "y7_b_chat"); assertEquals("your app is still there", "com.android.settings", s.currentPackage())
            tap(inChat("Type to Nova")!!); assertTrue("the keyboard", until(6000) { s.windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD } }); Thread.sleep(1200)
            for (w in listOf("open%sa%s", "window%s", "for%s", "Clock")) shell("input text $w") /* a piece at a time: all of it gets one time stamp, and Android drops keys older than ten seconds */; val typed = until(25_000) { MiniPanel.typed.value.equals("open a window for Clock", true) }; look(s, "y7_c_typed"); assertTrue("typed: “${MiniPanel.typed.value}”, keys go to ${s.windows.firstOrNull { it.isFocused }?.title}", typed)
            val key = android.graphics.Rect().also { r -> s.windows.first { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }.getBoundsInScreen(r) }; val send = inChat("Send")!!; assertTrue("above the keyboard: $send, $key", send.bottom <= key.top + 4 || key.top <= 0)
            val before = Agent.messages.size; tap(send); assertTrue("an answer", until(40_000) { Agent.messages.size >= before + 2 && !Agent.running.value }); val said = Agent.messages.last().text; Thread.sleep(1500); look(s, "y7_d_window")
            File(dir, "y7.txt").writeText("$rate readings a second\n$said\ncan ${Popup.can(ctx)}\n" + s.windows.joinToString("\n") { w -> "${w.type} ${w.title} ${android.graphics.Rect().also { w.getBoundsInScreen(it) }.toShortString()} ${w.root?.packageName}" } + "\n" + ActivityLog.entries.takeLast(8).joinToString("\n") { it.text })
            if (Popup.can(ctx)) assertTrue(said, "own window now" in said) else assertTrue(said, "doesn't do floating windows" in said)
            assertTrue("the answer is there to read", until(4000) { inChat("⚡ ") != null || inChat("This phone") != null })
            tap(inChat("✕")!!); assertTrue(until(4000) { !MiniPanel.isOpen })
            // The sure way: her own icon, for the side button.
            shell("am force-stop com.google.android.deskclock"); BackTap.icon(ctx, true); runBlocking { freshSettings(s) }; Visits.reset(ctx); Thread.sleep(1500)
            val told = shell("am start -n com.avenor.nova/.CallNova"); assertTrue("her icon: $told", until(12_000) { VisitOverlay.isOpen && over(s, "Nova is here") != null }); assertEquals("and the app stays", "com.android.settings", s.currentPackage())
        } finally { BackTap.fake = false; BackTap.icon(ctx, false); InstrumentationRegistry.getInstrumentation().runOnMainSync { MiniPanel.close() }; Visits.leave(); Visits.reset(ctx); shell("am force-stop com.google.android.deskclock"); home(s) }
    }

    /** Only by name: which way does this Android let her split the screen? */
    @Test fun x_waysToSplit() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("class").orEmpty().contains("x_waysToSplit"))
        val s = svc(); val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "x_ways.txt"); log.writeText("")
        val clock = "com.google.android.deskclock"; val people = "com.google.android.contacts"; val adj = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
        fun go(p: String) = s.packageManager.getLaunchIntentForPackage(p)!!
        fun dump(what: String) { log.appendText("== $what\n" + s.windows.joinToString("\n") { w -> "  ${w.type} ${w.title} ${android.graphics.Rect().also { w.getBoundsInScreen(it) }.toShortString()} ${w.root?.packageName} active=${w.isActive}" } + "\n  halves ${Split.halves(s).map { it.pkg }}\n"); look(s, "x_" + what.take(18).replace(Regex("\\W+"), "_")) }
        fun fresh() { shell("am force-stop $clock"); shell("am force-stop $people"); home(s); s.startActivity(go(clock).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); Thread.sleep(4000) }
        fun way(name: String, f: () -> Unit) { fresh(); runCatching(f).onFailure { log.appendText("$name: $it\n") }; Thread.sleep(4500); dump(name) }
        log.appendText("supports " + shell("cmd package has-feature android.software.multi_window") + "low_ram=" + shell("getprop ro.config.low_ram").trim() + " " + shell("cat /proc/meminfo").lines().first() + " lowRamDevice=" + ctx.getSystemService(android.app.ActivityManager::class.java).isLowRamDevice + "\n" + shell("dumpsys activity activities").lines().filter { l -> Regex("(?i)supports|resizable|freeform").containsMatchIn(l) }.take(20).joinToString("\n") + "\n" +
            listOf("config_supportsMultiWindow", "config_supportsSplitScreenMultiWindow").joinToString { n -> n + "=" + runCatching { ctx.resources.getBoolean(ctx.resources.getIdentifier(n, "bool", "android")) }.getOrElse { e -> "$e" } } + "\n")
        // Which timing always works? A few times each, from cold.
        val sum = StringBuilder()
        for (round in 1..8) for ((settle, stay) in listOf(400L to 1500L)) {
            shell("am force-stop $clock"); shell("am force-stop $people"); home(s); Thread.sleep(700); shell("logcat -c")
            BesideActivity.settle = settle; BesideActivity.stay = stay; val t0 = System.currentTimeMillis(); BesideActivity.ask(s, clock, people)
            val ok = until(14_000) { Split.known(Split.halves(s), clock, people) != null }; val t = System.currentTimeMillis() - t0; val asked = BesideActivity.asked - t0; Thread.sleep(1500); val stays = Split.halves(s).size == 2
            sum.append("$settle/$stay round $round: ${if (ok) "split" else "NO"} after $t ms (asked at $asked) stays=$stays\n")
            if (!ok || !stays) { sum.append(s.windows.joinToString("\n") { w -> "    ${w.type} ${w.title} ${android.graphics.Rect().also { w.getBoundsInScreen(it) }.toShortString()} ${w.root?.packageName}" } + "\n" +
                shell("logcat -d").lines().filter { l -> Regex("START u0|StageCoord|SplitScreen|Adjacent|Displayed|finishing|ANR").containsMatchIn(l) }.takeLast(24).joinToString("\n") { "    " + it.drop(6).take(230) } + "\n"); look(s, "x_no_${settle}_${stay}_$round") }
            log.writeText(sum.toString())
        }
        BesideActivity.settle = 400; BesideActivity.stay = 1500
        home(s)
    }

    /** A big job: more than 30 steps, a call halfway, her notebook after a restart, and never "done" without proof. Her own brain does what it's sure of. */
    @Test fun y7_bigJob() {
        val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y7_big.txt"); log.writeText("")
        val s = svc(); ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage("com.android.settings")!!.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)); Thread.sleep(2500)
        try {
            // 36 looks around with a finding now and then: that used to stop at 30.
            val turns = (1..36).map { i -> if (i % 6 == 0) Turn(listOf(call("note", "text" to "finding $i")), "") else if (i in 8..11) Turn(listOf(call("scroll", "direction" to "down")), "") else Turn(listOf(call("phone_info")), "") } + Turn(listOf(call("calc", "sum" to "12,50 + 3.95")), "") + Turn(listOf(call("finish", "message" to "I looked at 6 things.")), "")
            var calls = 0; val began = System.currentTimeMillis()
            val script = Script(turns) { i -> if (i == 8) { val until = System.currentTimeMillis() + 3000; Between.pretend = { if (System.currentTimeMillis() < until) "call".also { calls++ } else null } } }
            val a = runTask("look at the pages of the settings and compare them, then tell me", script, 240_000); log.appendText("big job: $a ${System.currentTimeMillis() - began} ms\n")
            assertTrue(a, "6 things" in a); assertTrue("waited for the call", calls > 1 && script.seen.any { "a phone call, it's over now" in it }); assertTrue(script.seen.any { "= 16.45" in it }); assertTrue("her notes stay with her", script.seen.takeLast(3).any { "finding 30" in it })
            assertNull("the notebook is closed when it's done", Notebook.read(ctx))
            // Android stopped her halfway: "keep going" knows the plan and the notes again.
            Notebook.write(ctx, Notebook.Page("compare the lamps in my shops", listOf("Look in Kiosko", "Look in Fjord"), 1, "", listOf("Kiosko: lamp 12.95"), listOf("open_app → Opened Kiosko", "click → Done"), System.currentTimeMillis(), true))
            assertTrue(Notebook.interrupted(ctx)!!.contains("compare the lamps"))
        } finally { Between.pretend = null; Notebook.close(ctx); Agent.testBrain = null; Mishaps.reset(ctx); home(s) }
    }

    /** Nothing that costs money is pressed without a yes, whatever her AI wants. */
    @Test fun y7_wallet() {
        val s = svc(); val inst = InstrumentationRegistry.getInstrumentation()
        fun ask(answer: Boolean?): Pair<String?, String> { var q = ""; var r: String? = null
            val t = Thread { r = runBlocking { Wallet.check(s, listOf("Order now")) } }.apply { start() }
            for (i in 0 until 40) { Agent.pending.value?.let { q = it.question }; if (q.isNotEmpty() || !t.isAlive) break; Thread.sleep(100) }
            if (answer != null && q.isNotEmpty()) inst.runOnMainSync { Agent.answer(answer) }; t.join(8000); return r to q }
        val was = Agent.taskNow.value
        try {
            Wallet.reset(); Wallet.task = "order the lamp"; inst.runOnMainSync { Agent.taskNow.value = "order the lamp" }
            ask(false).let { (r, q) -> assertTrue(q, "Order now" in q); assertTrue("$r", r!!.startsWith("Not tapped")) }
            ask(true).let { (r, q) -> assertTrue(q, "Order now" in q); assertNull(r) }
            ask(false).let { (r, _) -> assertNotNull("one yes is for one press", r) }
            Wallet.task = "put it in my bag, don't order it"
            ask(null).let { (r, q) -> assertEquals("not even a question", "", q); assertTrue("$r", "NOT to" in r!!) }
            assertNull(runBlocking { Wallet.check(s, listOf("Add to bag")) })
        } finally { Wallet.task = ""; Wallet.reset(); inst.runOnMainSync { Agent.taskNow.value = was }; home(s) }
    }

    /** An AI that suddenly says nothing: that's never "Done.". */
    @Test fun y7_silence() {
        val s = svc(); val quiet = Turn(emptyList(), "")
        try {
            val r = runTask("open the settings app and find out something about the battery for me", Script(listOf(Turn(listOf(call("open_app", "name" to "Settings")), ""), quiet, quiet, quiet, quiet, quiet, quiet, quiet, quiet)))
            assertFalse(r, r.trim().startsWith("Done")); assertFalse(r, "script ended" in r); assertTrue(r, r.isNotBlank())
        } finally { Agent.testBrain = null; home(s) }
    }

    /** Auto-rotate lives in the quick panel, on whatever page was open last: eight times in a row, also right after dark mode redrew everything. */
    @Test fun q_quickPanel() {
        val s = svc(); val out = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "q_quickPanel.txt").apply { writeText("") }
        fun turns() = android.provider.Settings.System.getInt(ctx.contentResolver, "accelerometer_rotation", -1)
        val was = turns(); val dark = s.isDark(); val dm = ctx.resources.displayMetrics
        val t00 = System.currentTimeMillis(); val stop = java.util.concurrent.atomic.AtomicBoolean(false); fun note(x: String) = synchronized(out) { out.appendText("   +${System.currentTimeMillis() - t00} $x\n") }
        val watch = Thread { var last = turns(); var seen = ActivityLog.entries.size; note("starts at $last"); while (!stop.get()) { val now = turns(); if (now != last) note("PHONE: auto-rotate $last -> $now, in front ${s.currentPackage()}"); last = now; val e = ActivityLog.entries.toList(); if (e.size > seen) { e.drop(seen).forEach { note("log ${it.kind} ${it.text.take(160)}") }; seen = e.size }; Thread.sleep(40) } }.apply { start() }
        // The first time Settings opens, the practice phone itself puts auto-rotate back on. Without Nova's hands, so nobody takes it for her doing.
        home(s); shell("settings put system accelerometer_rotation 0"); Thread.sleep(500); note("without Nova: ${turns()} before"); shell("am start -a android.settings.DARK_THEME_SETTINGS"); Thread.sleep(3000); note("without Nova: ${turns()} after Settings opened")
        try {
            for (k in 0 until 8) runBlocking {
                note("round $k: ${turns()}")
                home(s); if (k % 4 == 1) { note("dark"); note(s.quickSwitch(listOf("dark theme", "dark mode"), !s.isDark())) }
                // Leave the panel on another page each time.
                if (k % 2 == 0) { s.press("quick_settings"); Thread.sleep(1500); repeat(k / 2) { s.gesture(dm.widthPixels * .85f, dm.heightPixels * .35f, dm.widthPixels * .15f, dm.heightPixels * .35f, 250); Thread.sleep(900) }; home(s) }
                val want = turns() != 1; val t = System.currentTimeMillis(); val r = s.quickSwitch(listOf("rotate", "rotation"), want)
                out.appendText("$k $want: $r in ${System.currentTimeMillis() - t} ms; phone says ${turns()}\n")
                assertEquals("$k $r", if (want) 1 else 0, turns()); assertTrue(r, r.startsWith("Turned"))
                assertTrue(s.quickSwitch(listOf("rotate", "rotation"), want).contains(" already "))
            }
        } finally { stop.set(true); watch.join(); runBlocking { if (was >= 0 && turns() != was) s.quickSwitch(listOf("rotate", "rotation"), was == 1); if (s.isDark() != dark) s.quickSwitch(listOf("dark theme", "dark mode"), dark) }; home(s) }
    }

    /** On a phone: how long does remembering take, and is it all still there after a restart? */
    @Test fun y9_remembers() {
        val s = svc(); val out = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y9_remembers.txt").apply { writeText("") }; fun log(x: String) = out.appendText(x + "\n")
        home(s)
        val had = Memory.facts(ctx); val lessons = OwnBrain.lessons(ctx)
        try {
            Memory.clear(ctx); assertTrue(OwnBrain.wake(ctx) != null)
            val things = listOf("sofa", "lamp", "drill", "museum", "penguin", "postcard", "padel", "keyboard", "fox", "tomato", "stamp", "horse"); val did = listOf("asked about a", "looked for a", "saw a", "once borrowed a", "wrote about a", "was reading about a", "dreamed of a", "lost a", "drew a", "sold a")
            Memory.add(ctx, "The user is allergic to peanuts", "me"); Memory.add(ctx, "The user drives a blue Volkswagen Polo", "me"); Memory.add(ctx, "The user's sister Emma lives in Utrecht", "people"); for (d in did) for (t in things) Memory.add(ctx, "The user $d $t", "other")
            var t0 = System.currentTimeMillis(); Recall.warm(ctx); log("reading ${Memory.facts(ctx).size} facts the first time: ${System.currentTimeMillis() - t0} ms")
            Recall.asleep(); t0 = System.currentTimeMillis(); Recall.warm(ctx); log("after a restart: ${System.currentTimeMillis() - t0} ms")
            for ((q, a) in listOf("what should I cook tonight?" to "peanuts", "which tyres do I need?" to "Volkswagen", "where does my sister live?" to "Emma")) { t0 = System.currentTimeMillis(); val p = Memory.asPrompt(ctx, q); val ms = System.currentTimeMillis() - t0; log("$q: ${a in p}, ${p.lines().size} lines, $ms ms"); if (a != "Volkswagen") assertTrue(q, a in p); assertTrue("$ms ms", ms < 2500) }
            val mine = listOf("lumos" to "torch_on", "nox" to "torch_off", "vampire hours" to "bright_down", "batman look" to "dark_on", "daylight look please" to "dark_off", "screen may spin" to "rotate_on")
            for ((w, n) in mine) { t0 = System.currentTimeMillis(); assertTrue(w, OwnBrain.teach(ctx, w, n, "you")); log("learned \"$w\" in ${System.currentTimeMillis() - t0} ms") }
            for (updated in listOf(false, true)) { OwnBrain.asleep(ctx, updated); t0 = System.currentTimeMillis(); OwnBrain.wake(ctx); log("awake after ${if (updated) "an update" else "a restart"}: ${System.currentTimeMillis() - t0} ms"); for ((w, n) in mine) assertEquals(w, n, OwnBrain.reads(ctx, w)?.name) }
            val from = ActivityLog.entries.size
            // (No flashlight on a practice phone, so not "lumos".)
            for (w in listOf("batman look", "daylight look please")) { t0 = System.currentTimeMillis(); val said = runTask(w, Script(emptyList())); log("$w: $said, ${System.currentTimeMillis() - t0} ms"); if (!said.startsWith("🧠") && !said.startsWith("⚡")) { ActivityLog.entries.drop(from).forEach { log("  ${it.kind} ${it.text.take(200)}") }; fail(said) } }
        } finally { Memory.clear(ctx); had.forEach { Memory.add(ctx, it.text, it.kind) }; OwnBrain.lessons(ctx).filter { it !in lessons }.forEach { OwnBrain.forget(ctx, it) }; home(s) }
    }

    @Test fun y7_ownBrain() {
        val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y7_brain.txt"); log.writeText("")
        val s = svc(); assertNotNull(OwnBrain.wake(ctx)); val none = Script(listOf(Turn(listOf(call("finish", "message" to "an AI did it")), "")))
        try {
            val t = System.nanoTime(); repeat(50) { OwnBrain.think("my eyes hurt from this screen") }; log.appendText("own brain: ${(System.nanoTime() - t) / 50_000} us a thought\n")
            // Her exam and a lesson, on a real phone: how long, and what the mark does.
            var t1 = System.nanoTime(); val m = OwnBrain.exam(ctx)!!; log.appendText("exam: ${m.mark} (${m.right} of ${m.asked}, alone ${m.alone}, wrong ${m.oops}) in ${(System.nanoTime() - t1) / 1_000_000} ms\n"); assertTrue("${m.mark}", m.mark > 8f)
            for ((x, n) in listOf("gimme juice stats" to "battery", "screen's frying me" to "bright_down", "what's this banger" to "song")) { t1 = System.nanoTime(); val ok = OwnBrain.teach(ctx, x, n, "you"); log.appendText("lesson $x: $ok in ${(System.nanoTime() - t1) / 1_000_000} ms, mark ${Marks.since(ctx).last().mark}\n"); assertTrue(x, ok) }
            assertEquals("battery", OwnBrain.think("gimme juice stats")!!.name); for (l in OwnBrain.lessons(ctx)) OwnBrain.forget(ctx, l)
            // Everything it knows can really be done by hand, without an AI. (Not the ones that cut the test phone off.)
            val bad = ArrayList<String>()
            for (m in OwnBrain.all().filter { it.name !in setOf("wifi_off", "data_off", "plane_on", "focus_on", "back", "home", "recents", "lock", "hot_on", "hot_off") && !Judge.desk(it.name) }) { // (her desk needs people and appointments that are there: y9_desk)
                // Scrolling is for the app you're in.
                if (m.name.startsWith("scroll")) { ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage("com.android.settings")!!.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); Thread.sleep(2000) }
                val a = runTask(m.canon.replace("#", if ("timer" in m.canon) "10 minutes" else "40").replace("@", "clock").replace("~", "6:40"), none, 30_000); log.appendText("${m.name}: $a\n"); if ("an AI did it" in a) { log.appendText(ActivityLog.entries.takeLast(14).joinToString("") { "   ${it.text.take(200)}\n" } + "   on screen: ${s.currentPackage()} | ${s.readScreen().take(700).replace("\n", " / ")}\n"); look(s, "own_${m.name}") }; if ("an AI did it" in a || "script ended" in a) bad += m.name }
            assertTrue("$bad", bad.isEmpty())
            // The hotspot isn't on every phone: only written down. And the lock: really dark, and awake again after.
            for (x in listOf("turn on hotspot", "turn off hotspot")) { log.appendText("$x: ${runTask(x, none, 30_000)}\n" + ActivityLog.entries.takeLast(8).joinToString("") { "   ${it.text.take(160)}\n" } + "   on screen: ${s.readScreen().take(500).replace("\n", " / ")}\n"); look(s, "own_hotspot") }
            home(s); val a = runTask("time to lock this thing", none, 30_000); val pm = ctx.getSystemService(android.os.PowerManager::class.java); val dark = until(6000) { !pm.isInteractive }; log.appendText("lock: $a, dark $dark\n"); shell("input keyevent KEYCODE_WAKEUP"); shell("wm dismiss-keyguard"); Thread.sleep(1500)
            assertTrue(a, "Locking" in a && dark)
        } finally { Agent.testBrain = null; shell("input keyevent KEYCODE_WAKEUP"); shell("wm dismiss-keyguard"); shell("pm clear com.google.android.deskclock"); shell("cmd uimode night no"); shell("settings put system font_scale 1.0"); shell("settings put system screen_brightness 120"); shell("cmd notification set_dnd off"); shell("settings put system accelerometer_rotation 0"); shell("svc wifi enable"); home(s) }
    }

    /** Two apps at once: who is on top, what she sees in each, swapping them, one of them closed again, and from the app you're in. */
    @Test fun y7_twoApps() {
        val s = svc(); val dir = File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }; val log = File(dir, "y7_two.txt"); log.writeText(""); val none = Script(emptyList())
        fun halves() = Split.halves(s).map { it.pkg.substringAfterLast('.') + it.at.toShortString() }
        fun go(x: String): String { val t0 = System.currentTimeMillis(); val r = runTask(x, none); log.appendText("$x: ${System.currentTimeMillis() - t0} ms → $r\n   ${halves()}\n   ${ActivityLog.entries.takeLast(6).filter { it.text.startsWith("Two apps") || it.text.startsWith("Next to") }.joinToString { it.text }}\n"); return r }
        fun top() = Split.halves(s).let { Split.known(it, "com.google.android.deskclock", "com.google.android.contacts") ?: it }.firstOrNull()?.pkg?.substringAfterLast('.')
        try {
            Popup.reset(ctx); home(s)
            var r = go("put the clock on top and contacts below"); look(s, "y7_two_a"); assertTrue(r, r.startsWith("⚡ Clock is on top and Contacts is below")); assertEquals(2, Split.halves(s).size); assertEquals("deskclock", top())
            var seen = ""; until(10_000) { seen = s.readScreen(); "Two apps share the screen" in seen } /* a question sliding in: not readable for a moment */; log.appendText(seen.take(500) + "\n"); assertTrue(seen, "Two apps share the screen" in seen)
            assertTrue(go("open clock and contacts side by side").contains("both there already"))
            r = go("swap them"); look(s, "y7_two_b"); log.appendText("swapped? ${top()}\n"); assertEquals(r, "contacts", top())
            r = go("close the bottom one"); look(s, "y7_two_c"); assertTrue(r, r.startsWith("⚡ Just ")); assertTrue(Split.halves(s).isEmpty())
            // From the app you're in.
            runBlocking { freshSettings(s) }; r = go("open the clock below this"); look(s, "y7_two_d"); assertTrue(r, r.startsWith("⚡ Settings is on top and Clock is below"))
            r = go("close split screen"); assertTrue(r, r.startsWith("⚡ Just ")); assertTrue(Split.halves(s).isEmpty())
            home(s); r = go("close split screen"); assertTrue(r, r.contains("just one app"))
        } finally { listOf("com.google.android.deskclock", "com.google.android.contacts", "com.android.settings").forEach { shell("am force-stop $it") }; Popup.reset(ctx); home(s) }
    }

    /** "Make it 60 instead", "turn it back off", and what she may not do in the test in your apps. */
    @Test fun y8_followsYou() {
        val s = svc(); val am = ctx.getSystemService(android.media.AudioManager::class.java); val m = android.media.AudioManager.STREAM_MUSIC; val loud = am.getStreamVolume(m)
        fun pc() = am.getStreamVolume(m) * 100 / am.getStreamMaxVolume(m)
        try {
            home(s); runTask("volume 20%", Script(emptyList())); assertTrue("${pc()}", pc() in 10..30)
            val a = runTask("make it 60 instead", Script(emptyList())); assertTrue("$a ${pc()}", pc() in 50..70)
            val sc = Script(listOf(Turn(listOf(call("finish", "message" to "Here's the other one.")), ""), Turn(listOf(call("finish", "message" to "Here's the other one.")), ""), Turn(listOf(call("finish", "message" to "Here's the other one.")), "")))
            runTask("no, the other one", sc); assertTrue(ActivityLog.entries.any { it.text.contains("volume 60% (then the user said: “no, the other one”)") })
            AppsTest.lookOnly = true
            runBlocking { freshSettings(s); assertTrue(s.type(null, "hello", false).startsWith("Not typed")); val r = s.findAndClick("Display"); assertTrue(r, r.startsWith("Done")) }
        } finally { AppsTest.lookOnly = false; am.setStreamVolume(m, loud, 0); home(s) }
    }

    /** From a real phone: TikTok's search button sits right under her own bar, and her taps never got there. */
    @Test fun y9_tapsUnderHerOwnBar() {
        val s = svc()
        fun id(l: String) = Regex("\\[(\\d+)][^\\n]*\"$l\"").findAll(s.readScreen()).lastOrNull()?.groupValues?.get(1)?.toInt() ?: throw AssertionError("no $l on: " + s.readScreen())
        try {
            val on = InstrumentationRegistry.getInstrumentation(); val told = StringBuilder(); val hits = HashMap<String, Int>()
            fun word(x: String) = Regex("RESULTS FOR red panda after \\d+ taps").find(x)?.value ?: "still typing"
            for ((how, times) in listOf("no bar" to 1, "bar, no wait" to 1, "bar" to 3)) for (i in 1..times) {
                WorkOverlay.settleMs = if (how == "bar, no wait") 0L else 140L
                home(s); shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeVideos --ez ime false"); assertNotNull(runBlocking { s.waitFor(8000) { "For You" in it } })
                if (how.startsWith("bar")) { on.runOnMainSync { s.showOverlay("searching") }; Thread.sleep(700) }
                var r = ""
                runBlocking(kotlinx.coroutines.Dispatchers.Main) { s.read(); s.click(id("Search")); delay(900); assertTrue(s.type(null, "red panda", false).startsWith("Typed")); s.read()
                    if (how.startsWith("bar") && i == 1) { val pic = "/sdcard/Android/data/com.avenor.nova/files/emu/y9_under_${times}_${WorkOverlay.settleMs}.png"; kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { shell("screencap -p $pic") } }
                    told.append("$how $i: window ${WorkOverlay.where()} covers=${WorkOverlay.covers(980f, 274f)} ")
                    if (how.startsWith("finger")) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { shell("input tap 980 274") } else r = s.click(id("Search")); delay(1000) }
                val w = word(s.readScreen()); if ("after 1 taps" in w) hits[how] = (hits[how] ?: 0) + 1
                told.append("-> $r | $w\n"); on.runOnMainSync { s.hideOverlay() }
            }
            File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y9_told.txt").writeText("$hits\n$told")
            assertEquals("$hits\n$told", 3, hits["bar"] ?: 0)
            WorkOverlay.settleMs = 140L
            // A button that ignores her: once more, then the keyboard's search key, and the truth when nothing helps.
            for ((extra, says, there) in listOf(Triple("--ei deaf 1 --ez ime false", "second time", true), Triple("--ei deaf 9 --ez ime true", "search key.*", true), Triple("--ei deaf 9 --ez ime false", "didn't start", false))) {
                home(s); shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeVideos $extra"); assertNotNull(runBlocking { s.waitFor(8000) { "For You" in it } })
                val r = runBlocking(kotlinx.coroutines.Dispatchers.Main) { s.read(); s.click(id("Search")); delay(900); s.type(null, "red panda", false); s.read(); s.click(id("Search")) }
                assertTrue("$extra: $r", Regex(says).containsMatchIn(r)); if (there) until(4000) { "RESULTS FOR red panda" in s.readScreen() }; assertEquals("$extra: $r", there, "RESULTS FOR red panda" in s.readScreen())
            }
            // The next video in a feed that fills the screen, and she says that's what it is.
            home(s); shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeVideos --ez ime true"); assertNotNull(runBlocking { s.waitFor(8000) { "Video 1 by" in it } })
            val next = runBlocking { s.scroll(null, "down") }; assertTrue(next, next.contains("The next one fills the screen")); assertTrue(s.readScreen().contains("Video 2 by"))
            runBlocking { s.arrive { Skills.run(s, "open_settings", org.json.JSONObject().put("page", "display")) } }
            val list = runBlocking { s.scroll(null, "down") }; assertTrue(list, !list.contains("The next one"))
        } finally { WorkOverlay.settleMs = 140L; InstrumentationRegistry.getInstrumentation().runOnMainSync { s.hideOverlay() }; home(s) }
    }

    /** She's stuck, and somebody reaches in and presses the right button: she goes on from there, and knows it next time. */
    @Test fun y9_learnsFromAHelpingHand() {
        val s = svc(); val p = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE); val on = InstrumentationRegistry.getInstrumentation()
        fun spot(l: String): Pair<Int, Int> {
            fun find(n: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? = if (n == null) null else (0 until n.childCount).firstNotNullOfOrNull { find(n.getChild(it)) } ?: n.takeIf { it.text?.toString() == l && it.className?.toString()?.contains("Edit") != true }
            val r = android.graphics.Rect(); (find(s.windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.root?.packageName == "com.avenor.nova.test" }?.root) ?: throw AssertionError("no $l")).getBoundsInScreen(r); return r.centerX() to r.centerY()
        }
        fun press(l: String) { until(5000) { runCatching { spot(l) }.isSuccess }; val (x, y) = spot(l); shell("input tap $x $y"); Thread.sleep(1200) }
        fun start() { home(s); shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeVideos --ez ime false"); assertNotNull(runBlocking { s.waitFor(8000) { "For You" in it } }) }
        val app = s.launchableApps()["com.avenor.nova.test"] ?: "?"
        try {
            on.runOnMainSync { Visits.reset(ctx) }; p.edit().putBoolean("visits", true).putBoolean("moments", false).commit(); start()
            val a = Script(listOf(Turn(listOf(call("find_and_click", "text" to "For You")), ""), Turn(listOf(call("find_and_click", "text" to "For You")), ""), Turn(listOf(call("find_and_click", "text" to "For You")), ""), Turn(listOf(call("wait", "seconds" to 1)), ""),
                Turn(listOf(call("finish", "message" to "The hidden page is open.")), "")), before = { if (it == 2) { Thread.sleep(600); val (x, y) = spot("Search"); assertFalse("her bar is in the way", WorkOverlay.covers(x.toFloat(), y.toFloat())); look(s, "y9_help_1_stuck"); press("Search") } })
            val said = runTask("show me the hidden page in this app", a)
            val told = a.seen.joinToString("\n--\n"); File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y9_help.txt").writeText("$app: $said\n$told\n" + ActivityLog.entries.takeLast(30).joinToString("\n") { it.kind + " " + it.text })
            assertTrue(told, "Your human just helped you: they tapped \"Search\"" in told); assertTrue(told, "Skipped: your human just pressed something" in told)
            assertTrue("remembered for $app: ${Procedures.allTips(ctx)}", Procedures.allTips(ctx).values.flatten().any { "Search" in it && "For You" in it })
            assertTrue("thanks (${Visits.waiting()})", until(15_000) { VisitOverlay.isOpen || "helped" in Visits.waiting() }); Thread.sleep(1500); look(s, "y9_help_2_thanks")
            // A button that doesn't say its name: she still feels that somebody helped.
            on.runOnMainSync { Visits.leave(); Visits.reset(ctx) }; start(); press("Search"); shell("input text panda"); Thread.sleep(800)
            val b = Script(listOf(Turn(listOf(call("find_and_click", "text" to "You may like")), ""), Turn(listOf(call("find_and_click", "text" to "You may like")), ""), Turn(listOf(call("wait", "seconds" to 1)), ""),
                Turn(listOf(call("finish", "message" to "There it is.")), "")), before = { if (it == 2) press("Search") })
            runTask("show me the other hidden page in this app", b); val t2 = b.seen.joinToString("\n--\n")
            assertTrue(t2, "touched the screen themselves to help you" in t2)
            // Her own taps are never taken for yours.
            on.runOnMainSync { Visits.leave(); Visits.reset(ctx) }; start()
            val d = Script(listOf(Turn(listOf(call("find_and_click", "text" to "Search")), ""), Turn(listOf(call("press", "key" to "back")), ""), Turn(listOf(call("wait", "seconds" to 2)), ""), Turn(listOf(call("finish", "message" to "Done looking.")), "")))
            runTask("show me the third hidden page in this app", d); val t3 = d.seen.joinToString("\n--\n"); assertFalse(t3, "Your human just" in t3)
        } finally { p.edit().putBoolean("visits", false).putBoolean("moments", true).commit(); Visits.leave(); on.runOnMainSync { Visits.reset(ctx) }; Procedures.allTips(ctx).forEach { (k, l) -> l.filter { "For You" in it || "You may like" in it }.forEach { Procedures.deleteTip(ctx, k, it) } }; home(s) }
    }

    /** She watches an AI do three new jobs, asks for her test in the evening, does them alone, and after a second evening they're hers: no AI, no key. */
    @Test fun y9_apprentice() {
        val s = svc(); val out = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y9_apprentice.txt"); out.writeText(""); val ui = InstrumentationRegistry.getInstrumentation(); val nobody = AiConfig("", Groq.AUTO, "", "")
        fun log(x: String) = out.appendText(x + "\n")
        fun clicks() = shell("settings get system sound_effects_enabled").trim()
        val was = clicks()
        fun alone(t: String): String { val n = Agent.messages.size; ui.runOnMainSync { Agent.run(t, nobody) }; Thread.sleep(300); until(420_000) { !Agent.running.value && Agent.messages.size > n + 1 }; Thread.sleep(500); return Agent.messages.last { !it.fromUser }.text }
        try {
            ctx.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putBoolean("visits", false).commit(); Apprentice.reset(ctx); Evening.reset(ctx); OwnEyes.reset(ctx); OwnBrain.wake(ctx); shell("settings put system sound_effects_enabled 0"); shell("am force-stop com.android.settings"); home(s)
            // Her AI wanders a bit: the wrong app first.
            val page = Script(listOf(Turn(listOf(call("open_app", "name" to "Clock")), ""), Turn(listOf(call("open_app", "name" to "Settings")), ""), Turn(listOf(call("find_and_click", "text" to "About emulated device")), ""), Turn(listOf(call("find_and_click", "text" to "Android version")), ""), Turn(listOf(call("finish", "message" to "Here it is.")), "")), before = { Thread.sleep(1500) })
            log("page: " + runTask("bring me to the robot page with the version thing", page)); until(6000) { Apprentice.all(ctx).size == 1 }
            home(s); shell("am force-stop com.android.settings")
            val sound = Script(listOf(Turn(listOf(call("change_setting", "name" to "Touch sounds", "on" to true)), ""), Turn(listOf(call("finish", "message" to "Your taps click now.")), "")), before = { Thread.sleep(1500) })
            log("switch: " + runTask("give my taps a little click noise on", sound)); until(6000) { Apprentice.all(ctx).size == 2 }; ActivityLog.entries.takeLast(14).forEach { log("  ${it.kind} ${it.text.take(300)}") }; look(s, "y9_touch"); assertEquals("1", clicks())
            home(s); shell("am force-stop com.android.settings"); // What stands there really: she looks it up first, so the script can say it. (The build number and the security update she finds by herself.)
            var there: String? = null
            for (go in 0..3) if (there == null) { shell("am force-stop com.android.settings"); Thread.sleep(500); shell("am start -W -a android.settings.DEVICE_INFO_SETTINGS"); Thread.sleep(2500); val how = runBlocking { s.findAndClick("Android version") }
                until(6000) { s.readScreen(); there = Apprentice.value(s.raws, "Baseband version"); there != null }; log("looked up: $how, $there" + if (there == null) "\n" + s.readScreen().take(900) else "") }
            val number = there!!; home(s); shell("am force-stop com.android.settings")
            val ask = Script(listOf(Turn(listOf(call("open_app", "name" to "Settings")), ""), Turn(listOf(call("find_and_click", "text" to "About emulated device")), ""), Turn(listOf(call("find_and_click", "text" to "Android version")), ""), Turn(listOf(call("finish", "message" to "The baseband version is $number.")), "")), before = { Thread.sleep(1500) })
            log("answer: " + runTask("what's the baseband version of this phone in settings", ask)); until(6000) { Apprentice.all(ctx).size == 3 }
            Apprentice.all(ctx).forEach { log("job: ${it.kind} ${it.why} ${it.state} ${it.row}=${it.seen} ${it.task}") }; OwnEyes.scores(ctx).forEach { log("eyes: $it") }
            assertEquals(listOf(Apprentice.Kind.Page, Apprentice.Kind.Switch, Apprentice.Kind.Answer), Apprentice.all(ctx).map { it.kind })
            // Not in the afternoon, once in the evening.
            fun at(h: Int) = java.util.Calendar.getInstance().apply { add(java.util.Calendar.HOUR_OF_DAY, -4) /* her day ends at four: at night "this evening" is yesterday's */; set(java.util.Calendar.HOUR_OF_DAY, h); set(java.util.Calendar.MINUTE, 5) }.timeInMillis
            Evening.reset(ctx) // (when this runs after nine, she has asked already)
            assertFalse(Evening.due(ctx, at(15))); assertTrue(Evening.due(ctx, at(21)))
            ctx.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putBoolean("visits", true).commit(); home(s)
            ui.runOnMainSync { Visits.reset(ctx); Evening.check(ctx, at(21)) }; assertTrue("she comes over", until(15_000) { VisitOverlay.isOpen }); Thread.sleep(2500); look(s, "y9_evening_ask"); ui.runOnMainSync { Visits.leave() }; assertFalse(Evening.due(ctx, at(22)))
            ctx.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putBoolean("visits", false).commit(); ui.runOnMainSync { Visits.reset(ctx) }
            // Alone: no AI, no key.
            val told = alone("take your evening test"); log("\n$told\n"); val r = Evening.reports(ctx).last(); r.marks.forEach { log("$it") }; ActivityLog.entries.takeLast(60).forEach { log("  ${it.kind} ${it.text.take(200)}") }
            assertEquals(told, 3, r.right); assertTrue("put back", r.marks.all { it.back }); assertEquals("1", clicks()); assertEquals("quicker, every one", 3, r.quicker)
            assertTrue("a shorter way: ${Apprentice.all(ctx).map { it.mine }}", Apprentice.all(ctx).first { it.kind == Apprentice.Kind.Page }.let { it.mine.size < it.way.size && it.mine.none { x -> "Clock" in x } })
            // Settings doesn't stand on that page by itself, so she can't have done without this step.
            assertTrue("really shorter: ${Apprentice.all(ctx).map { it.mine }}", Apprentice.all(ctx).filter { it.kind != Apprentice.Kind.Switch }.all { j -> j.mine.any { "About emulated device" in it } })
            Thread.sleep(2500); look(s, "y9_evening_report"); assertTrue("not hers yet", Apprentice.hers(ctx).isEmpty())
            // The next evening.
            Apprentice.all(ctx).forEach { Apprentice.put(ctx, it.copy(on = "2020-01-01", tested = "2020-01-01")) }; log(alone("take your evening test")); assertEquals(3, Apprentice.hers(ctx).size)
            // And from then on, whenever you ask. No AI on this phone.
            shell("settings put system sound_effects_enabled 0"); home(s)
            for ((t, w) in listOf("bring me to the robot page with the version thing" to "Here you go", "give my taps a little click noise on" to "Done", "give my taps a little click noise off" to "Done", "what's the baseband version of this phone in settings" to number)) {
                val t0 = System.currentTimeMillis(); val a = alone(t); log("$t: $a (${System.currentTimeMillis() - t0} ms)"); assertTrue("$t: $a", a.startsWith("🧠") && w in a); if (t.endsWith(" on")) assertEquals("1", clicks()); if (t.endsWith(" off")) assertEquals("0", clicks()); home(s) }
        } finally { shell("settings put system sound_effects_enabled $was"); Apprentice.reset(ctx); Evening.reset(ctx); Agent.testBrain = null; ui.runOnMainSync { Visits.reset(ctx) }; home(s) }
    }

    /** Another time for the alarm she just set: the old one off, the new one on, and the phone agrees. */
    /** Android's Privacy page: can she read it at all, or does Android keep it from her? Then she says whose it is and never taps it from a picture. */
    @Test fun y7_privacyPage() {
        val s = svc(); home(s); val log = StringBuilder(); s.startActivity(android.content.Intent(android.provider.Settings.ACTION_PRIVACY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
        for (i in 0 until 8) { Thread.sleep(1000)
            log.append("$i: " + s.windows.joinToString { "${it.type} '${it.title}' active=${it.isActive} root=${it.root?.let { r -> r.childCount }}" } + " | root ${s.rootInActiveWindow?.packageName} | shielded ${s.shielded()} | " + s.readScreen().take(160).replace('\n', ' ') + "\n") }
        val shut = s.shielded(); look(s, "y7_privacy"); val t = if (shut) runBlocking(kotlinx.coroutines.Dispatchers.Main) { s.tap(540f, 1200f) } else "readable"; log.append("tap: $t\n"); home(s)
        val t0 = System.currentTimeMillis(); val r = runTask("can you make sure showing passwords while typing is on?", Script(emptyList())); log.append("$r in ${System.currentTimeMillis() - t0} ms\n")
        File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y7_privacy.txt").writeText(log.toString()); home(s)
        assertTrue(r, r.startsWith("⚡")); if (shut) { assertEquals(AgentService.SHIELDED, t); assertTrue(r, "yours" in r) }
    }

    /** "Open the first video and scroll to the next one": a hundred seconds with her AIs on a real phone, by hand here. */
    @Test fun y8_videoLane() {
        val s = svc(); home(s); val dir = File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }; val out = StringBuilder(); val script = Script(emptyList())
        VideoLane.alsoIn = "com.avenor.nova.test"
        try {
            shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeVideos --ez ime true"); assertNotNull(runBlocking { s.waitFor(8000) { "Video 1 by" in it } })
            runBlocking(kotlinx.coroutines.Dispatchers.Main) { s.read(); s.findAndClick("Search", false); delay(900); s.type(null, "red panda", true) }; assertNotNull("results", runBlocking { s.waitFor(6000) { "RESULTS FOR red panda" in it } })
            for ((job, sees) in listOf("open the first video and scroll to the next one" to "Video 21 by", "skip two videos" to "Video 23 by")) {
                val t0 = System.currentTimeMillis(); val r = runTask(job, script); out.append("$job: $r, ${System.currentTimeMillis() - t0} ms\n"); File(dir, "y8_videos.txt").writeText("$out")
                assertTrue(r, r.startsWith("⚡")); assertTrue("$job: ${s.readScreen()}", sees in s.readScreen()); assertTrue("no AI", script.seen.isEmpty())
            }
            // And with the search in the same sentence, in the app that's open.
            home(s); shell("am force-stop com.avenor.nova.test"); shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeVideos --ez ime true"); assertNotNull(runBlocking { s.waitFor(8000) { "Video 1 by" in it } })
            val t0 = System.currentTimeMillis(); val r = runTask("search for tiny houses here, open the first video and skip to the next one", script); out.append("here: $r, ${System.currentTimeMillis() - t0} ms\n"); File(dir, "y8_videos.txt").writeText("$out")
            assertTrue(r, r.startsWith("⚡")); assertTrue(s.readScreen(), "Video 21 by" in s.readScreen()); assertTrue("no AI", script.seen.isEmpty())
        } finally { VideoLane.alsoIn = null; home(s) }
    }

    @Test fun y8_scrollsRightAway() {
        val s = svc(); runBlocking { freshSettings(s) }; val script = Script(emptyList()); val was = runBlocking { s.read() }; val t0 = System.currentTimeMillis()
        val r = runTask("scroll down", script); val ms = System.currentTimeMillis() - t0; val now = runBlocking { s.read() }
        File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y8_scroll.txt").writeText("$r in $ms ms\n")
        assertTrue(r, r.startsWith("⚡ Scrolled down")); assertTrue("nothing moved", was != now); assertTrue(script.seen.isEmpty())
        runTask("scroll up", script).let { assertTrue(it, it.startsWith("⚡")) }; home(s)
    }

    @Test fun y8_alarmMoves() {
        val s = svc(); home(s); val am = ctx.getSystemService(android.app.AlarmManager::class.java); for (x in listOf("com.google.android.deskclock", "com.android.deskclock")) shell("pm clear $x")
        val h = java.util.Calendar.getInstance().apply { add(java.util.Calendar.HOUR_OF_DAY, 3) }.get(java.util.Calendar.HOUR_OF_DAY); val h2 = h + 1; org.junit.Assume.assumeTrue("not around midnight", h in 4..21)
        fun next() = am.nextAlarmClock?.triggerTime?.let { java.util.Calendar.getInstance().apply { timeInMillis = it }.let { x -> x.get(java.util.Calendar.HOUR_OF_DAY) to x.get(java.util.Calendar.MINUTE) } }
        runBlocking(kotlinx.coroutines.Dispatchers.Main) { Skills.run(s, "set_alarm", JSONObject().put("hour", h).put("minute", 10).put("label", "Bus")) }
        assertTrue("set: ${next()}", until(12_000) { next() == h to 10 }); val t0 = System.currentTimeMillis()
        val r = runBlocking(kotlinx.coroutines.Dispatchers.Main) { Alarms.move(s, "make it %02d:20 instead".format(h2)) }
        File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y8_alarm.txt").writeText("$r in ${System.currentTimeMillis() - t0} ms, next ${next()}\n"); look(s, "y8_alarm")
        assertNotNull("couldn't move it, next ${next()}", r); assertEquals(h2 to 20, next())
        home(s)
    }

    /** Little games over an app, played with a real finger. */
    @Test fun y8_plays() {
        val s = svc(); val p = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE); val dens = ctx.resources.displayMetrics.density
        fun tap(what: String) { assertTrue("$what (${VisitOverlay.step.value}, ${Visits.blocked(s)})", until(9000) { over(s, what) != null }); Thread.sleep(300); over(s, what)!!.let { shell("input tap ${it.centerX()} ${it.centerY()}") } }
        fun come(v: Visits.Visit, pic: String) { Visits.leftAt = -Visits.GAP; Visits.come(ctx, v); assertTrue(until(20_000) { VisitOverlay.isOpen }); Thread.sleep(1500); look(s, "${pic}_peek"); over(s, "Nova is here")!!.let { shell("input tap ${it.left + (60 * dens).toInt()} ${it.centerY()}") } }
        try {
            runBlocking { freshSettings(s) }; Visits.reset(ctx); Play.reset(ctx); p.edit().putBoolean("visits", true).putBoolean("moments", false).commit()
            PlayCard.fixed = 2; come(Play.game(Play.Game.Hands, "Rock, paper, scissors?"), "y8_g1"); tap("Let's go!"); Thread.sleep(500); look(s, "y8_g1_hands"); tap("rock")
            assertTrue("you win: ${VisitOverlay.says.value}", until(5000) { "Rock beats scissors" in VisitOverlay.says.value }); assertEquals(1 to 0, Play.score(ctx)); assertTrue(until(8000) { !VisitOverlay.isOpen })
            PlayCard.fixed = 1; come(Play.game(Play.Game.Cups, "Bet you can't find my star!"), "y8_g2"); tap("Let's go!"); Thread.sleep(500); look(s, "y8_g2_cups"); assertTrue(until(8000) { over(s, "Where's my star") != null }); tap("Cup 2")
            assertTrue("answered", until(6000) { VisitOverlay.step.value == VisitOverlay.Step.Answered }); look(s, "y8_g2_done"); assertEquals(2, Play.score(ctx).let { it.first + it.second }); assertTrue(until(8000) { !VisitOverlay.isOpen })
            val q = Hobby.Find("Octopus", "Three hearts!", "", 1, Hobby.Quiz("How many hearts does an octopus have?", "Three", listOf("One", "Eight")))
            come(Play.game(Play.Game.Quiz, "Quiz time!", q), "y8_g3"); tap("Let's go!"); Thread.sleep(500); look(s, "y8_g3_quiz"); tap("Eight")
            assertTrue(VisitOverlay.says.value, until(5000) { "It's Three" in VisitOverlay.says.value }); assertEquals(2, Play.score(ctx).let { it.first + it.second })
        } finally { PlayCard.fixed = null; p.edit().putBoolean("visits", false).putBoolean("moments", true).commit(); Visits.leave(); Visits.reset(ctx); Play.reset(ctx); home(s) }
    }

    /** What she reads about her hobby really comes from Wikipedia. */
    /** Her desk: your people, appointments, reminders and calls, by hand. No AI may be asked for any of these. */
    @Test fun y9_desk() {
        val s = svc(); home(s); val inst = InstrumentationRegistry.getInstrumentation(); val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y9_desk.txt").apply { writeText("") }; val bad = ArrayList<String>()
        fun sh(script: String): String { val f = File(ctx.getExternalFilesDir(null), "desk.sh").apply { writeText(script) }; return shell("sh ${f.path}").also { f.delete() } }
        fun contact(name: String, number: String, street: String = "") = sh("""
            content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:
            id=${'$'}(content query --uri content://com.android.contacts/raw_contacts --projection _id --sort "_id DESC" | head -1 | sed 's/.*_id=//')
            content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:${'$'}id --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:"$name"
            content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:${'$'}id --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:$number --bind data2:i:2
            ${if (street.isEmpty()) "" else "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:${'$'}id --bind mimetype:s:vnd.android.cursor.item/postal-address_v2 --bind data1:s:\"$street\" --bind data2:i:1"}
        """.trimIndent())
        fun day(plus: Int, h: Int, m: Int) = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, plus); set(java.util.Calendar.HOUR_OF_DAY, h); set(java.util.Calendar.MINUTE, m); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
        sh("content insert --uri 'content://com.android.calendar/calendars?caller_is_syncadapter=true&account_name=desk&account_type=LOCAL' --bind account_name:s:desk --bind account_type:s:LOCAL --bind name:s:desk --bind calendar_displayName:s:desk --bind calendar_access_level:i:700 --bind ownerAccount:s:desk --bind visible:i:1 --bind sync_events:i:1")
        val cal = Regex("_id=(\\d+)").findAll(sh("content query --uri content://com.android.calendar/calendars --projection _id")).last().groupValues[1]
        fun event(title: String, at: Long, mins: Int, where: String = "", note: String = "") = sh("content insert --uri content://com.android.calendar/events --bind calendar_id:i:$cal --bind title:s:'$title' --bind dtstart:l:$at --bind dtend:l:${at + mins * 60_000L} --bind eventTimezone:s:${java.util.TimeZone.getDefault().id}" + (if (where.isEmpty()) "" else " --bind eventLocation:s:'$where'") + if (note.isEmpty()) "" else " --bind description:s:'$note'")
        val script = Script(listOf(Turn(listOf(call("finish", "message" to "An AI did this.")), "")))
        /** [answer] to her question, if she has one. */
        fun run(say: String, answer: String = ""): String { val before = Agent.messages.size; val t0 = System.currentTimeMillis(); Agent.testBrain = { script }; var asked = ""
            inst.runOnMainSync { Agent.run(say, AiConfig("test", Groq.AUTO, "", "")) }
            for (t in 0 until 400) { Agent.pending.value?.let { p -> asked = p.question; inst.runOnMainSync { Agent.run(answer, AiConfig("test", Groq.AUTO, "", "")) }; Thread.sleep(500) }; if (!Agent.running.value && Agent.messages.size > before + 1) break; Thread.sleep(50) }
            Agent.testBrain = null; val r = Agent.messages.last { !it.fromUser }.text; log.appendText("$say → ${if (asked.isEmpty()) "" else "[$asked $answer] "}$r (${System.currentTimeMillis() - t0} ms)\n"); return (if (asked.isEmpty()) "" else "[$asked] ") + r }
        fun want(say: String, vararg has: String, answer: String = "") { val r = run(say, answer); val no = has.filter { !r.contains(it, true) }; if (no.isNotEmpty() || "An AI did this" in r) bad.add("$say → $r (missing: ${no.joinToString()})") }
        val lists = Lists.all(ctx)
        try {
            Reminders.reset(ctx); contact("Bram Verhoek", "0611112222", "Coolsingel 40, Rotterdam"); contact("Yara Santos", "0633334444"); contact("Noor Bakker", "0655556666")
            event("Dentist", day(1, 9, 20), 50, "Kerkstraat 4"); event("Yoga", day(1, 11, 30), 75); event("Lunch with Tobias Okafor", day(1, 13, 0), 60); event("Plumber", day(1, 15, 0), 30, note = "Number 0677778888")
            sh("content insert --uri content://call_log/calls --bind number:s:0699990000 --bind date:l:${System.currentTimeMillis() - 600_000} --bind duration:i:0 --bind type:i:3 --bind new:i:1"); Thread.sleep(1500)
            want("what time is my dentist tomorrow?", "09:20", "Kerkstraat"); want("how long is my yoga tomorrow?", "75 minutes"); want("how much time do I have between my dentist and my yoga tomorrow?", "80 minutes"); want("when am I free again after my last appointment tomorrow?", "15:30"); want("what do I have tomorrow", "Dentist", "Yoga", "Plumber"); want("when am I free after my yoga tomorrow?", "12:45", "13:00")
            want("where does Bram Verhoek live?", "Coolsingel 40"); want("where does Yara live", "no address"); want("what's the exact build number of this phone?", android.os.Build.ID); want("who called me last", "0699990000"); want("whose call did I miss?", "0699990000")
            want("remind me an hour before my yoga tomorrow", "Reminder set", "10:30"); want("no wait, put that back", "Deleted the reminder"); if (Reminders.all(ctx).isNotEmpty()) bad.add("undo left ${Reminders.describe(ctx)}")
            want("remind me 20 minutes before everything in my calendar tomorrow", "4 reminders", "09:00", "14:40"); if (Reminders.all(ctx).size != 4) bad.add("not four: ${Reminders.describe(ctx)}")
            want("I don't need to yoga anymore, cancel that reminder", "Deleted the reminder", "Yoga"); if (Reminders.all(ctx).size != 3) bad.add("not three: ${Reminders.describe(ctx)}")
            want("put Yara Santos's phone number in a reminder for tomorrow at 15:10, so I can call then", "0633334444", "15:10")
            want("start a deskparty list with chips, cola and nuts. Actually, swap cola for wine", "wine"); if (Lists.all(ctx)["deskparty"]?.map { it.text } != listOf("chips", "wine", "nuts")) bad.add("party: ${Lists.all(ctx)["deskparty"]}")
            want("look in my calendar who I'm meeting tomorrow and make a deskpeople list with their names", "Tobias Okafor")
            shell("dumpsys battery unplug"); shell("dumpsys battery set level 43"); Thread.sleep(1500); want("if my battery is over 50%, set the volume to 60%, otherwise set it to 30%", "43%", "30%")
            want("is Noor Bakker in my contacts? If not, save them with the number 0600000000", "already"); want("the number of the plumber is in my calendar, with the appointment tomorrow. Save it in my contacts as Hugo Ito", "0677778888")
            want("delete Noor Bakker from my contacts", "Shall I delete Noor Bakker", "stays", answer = "no"); if (PhoneData.called(ctx, "Noor Bakker")?.size != 1) bad.add("Noor went after a no")
            want("delete Noor Bakker from my contacts", "is gone", answer = "yes"); if (PhoneData.called(ctx, "Noor Bakker")?.isNotEmpty() != false) bad.add("Noor is still there"); look(s, "y9_deleted"); if (PhoneData.called(ctx, "Yara Santos")?.size != 1) bad.add("Yara went too")
            want("where does Bram Verhoek live? Open it in Maps", "Coolsingel 40", "map"); look(s, "y9_map")
            // Every job of the desk that her own brain knows, with somebody and something that's really there.
            Reminders.add(ctx, JSONObject().put("text", "buy stamps").put("in_minutes", 600)); val known = OwnBrain.all().filter { Judge.desk(it.name) || it.name.startsWith("about_") }; if (known.size != 17) bad.add("knows ${known.size} desk jobs")
            for (m in known) want(m.canon.replace("&", "Bram Verhoek").replace("^", "yoga").replace("*", "buy stamps").replace("#", "30 minutes").replace("%", "tomorrow"), "⚡"); shell("pm clear com.google.android.deskclock")
            // Her own brain, with words her hands don't know, about people and appointments that are really there.
            var own = 0; val say = listOf("until when does my yoga last" to "12:45", "yara's cell number pls" to "0633334444", "in which street does bram verhoek live" to "Coolsingel", "drop the plumber reminder" to "Plumber", "get me up half an hour before the dentist tomorrow" to "08:50", "how late am i done tomorrow" to "15:30")
            for ((x, h) in say) if (run(x).let { h in it && "An AI" !in it }) own++; log.appendText("her own brain: $own of ${say.size}\n")
        } finally {
            Agent.testBrain = null; shell("dumpsys battery reset"); Reminders.reset(ctx); Lists.restore(ctx, lists)
            sh("content delete --uri content://com.android.contacts/raw_contacts --where '_id>0'\ncontent delete --uri content://call_log/calls --where '_id>0'\ncontent delete --uri 'content://com.android.calendar/calendars?caller_is_syncadapter=true&account_name=desk&account_type=LOCAL' --where \"account_name='desk'\""); home(s)
        }
        assertTrue(bad.joinToString("\n") + "\n\n" + log.readText(), bad.isEmpty())
    }

    @Test fun y8_reads() {
        val (title, text) = Hobby.read("Red panda") ?: throw AssertionError("nothing to read"); assertEquals("Red panda", title); assertTrue(text.take(300), "red panda" in text.lowercase() && text.length > 5000)
        assertNull(Hobby.read("xqzzv qqwxk"))
    }

    /** The test on your own phone, on this one: the jobs she does by hand work, and all of it is put back. */
    @Test fun y6_ownTest() {
        val s = svc(); home(s); val chat = Agent.messages.size; val lists = Lists.all(ctx); val xp = Diary.xp.intValue
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { OwnTest.start(ctx) }; Thread.sleep(1000); assertTrue(OwnTest.running.value)
            repeat(560) { if (OwnTest.running.value) Thread.sleep(500) }
            Thread.sleep(2500); look(s, "y6_own_test"); assertTrue("the report is on top, not behind the settings", s.readScreen().contains("Copy for Claude"))
            val r = OwnTest.report.value; File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y6.txt").writeText(r)
            assertFalse(r, OwnTest.running.value); assertTrue(r, OwnTest.marks.size >= 10)
            assertTrue("all put back\n$r", OwnTest.marks.all { it.putBack }); // (There are no AIs on this phone: a list and a question about the settings need one.)
            assertEquals(r, emptyList<String>(), OwnTest.marks.filter { it.ok != true && "picnic" !in it.say && "Android version" !in it.say }.map { it.say })
            // Her own news ("Nova 3.1", a letter) may come in when the app opens afterwards; nothing of the test itself may stay.
            val extra = Agent.messages.drop(chat).map { (if (it.fromUser) "YOU: " else "") + it.text.take(60) }; File(File(ctx.getExternalFilesDir(null), "emu"), "y6_chat.txt").writeText(extra.joinToString("\n"))
            assertTrue("your chat is as it was: $extra", extra.all { it.startsWith("I can come over") || it.startsWith("💌") || it.startsWith("🎓") || it.startsWith("📚") }); assertEquals(lists, Lists.all(ctx)); assertEquals(xp, Diary.xp.intValue)
        } finally { OwnTest.open.value = false; home(s) }
    }

    /** The hard exam on this phone: everything put back, your chat as it was, and a mark. (No AIs here, so what needs one counts as wrong; that's fine.) */
    @Test fun y6_hardTest() {
        val s = svc(); home(s); val chat = Agent.messages.size; val lists = Lists.all(ctx); val watch = Watch.all(ctx).size; val rem = Reminders.all(ctx).size
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { OwnTest.choose(false, true); OwnTest.start(ctx) }; Thread.sleep(1000); assertTrue(OwnTest.running.value)
            repeat(960) { if (OwnTest.running.value) Thread.sleep(500) }
            Thread.sleep(2500); look(s, "y6_hard"); val r = OwnTest.report.value; File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y6_hard.txt").writeText(r)
            assertFalse(r, OwnTest.running.value); assertTrue(r, OwnTest.marks.size >= 9 && "Mark: " in r); assertTrue("all put back\n$r", OwnTest.marks.all { it.putBack })
            val byHand = OwnTest.marks.filter { m -> listOf("no wait", "on top and", "drops below", "hour later").any { it in m.say } }; assertEquals(r, emptyList<String>(), byHand.filter { it.ok != true }.map { it.say })
            assertEquals(lists, Lists.all(ctx)); assertEquals(watch, Watch.all(ctx).size); assertEquals(rem, Reminders.all(ctx).size)
            val extra = Agent.messages.drop(chat).map { (if (it.fromUser) "YOU: " else "") + it.text.take(60) }; assertTrue("your chat is as it was: $extra", extra.none { it.startsWith("YOU:") })
        } finally { OwnTest.open.value = false; OwnTest.choose(false); home(s) }
    }

    /** The button in the settings: she asks right away, and says when the next time is. */
    @Test fun y3_askMeNow() {
        val s = svc(); val p = ctx.getSharedPreferences("nova_explore", Context.MODE_PRIVATE); p.edit().clear().commit()
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        Explore.testLine = { null }
        try {
            home(s); nm.cancel(5000); Explore.plan(ctx, again = true)
            // Arrow keys make Android hand out focus by itself, as after the other tests: the keyboard must not come up on the key.
            shell("input keyevent KEYCODE_DPAD_DOWN"); Thread.sleep(500)
            MainActivity.startSheet = "settings"
            ctx.startActivity(android.content.Intent(ctx, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)); Thread.sleep(4000)
            runBlocking {
                for (t in 0 until 30) { if (s.readScreen().contains("\"Ask me now\"")) break; val m = ctx.resources.displayMetrics; shell("input swipe ${m.widthPixels / 2} ${m.heightPixels * 8 / 10} ${m.widthPixels / 2} ${m.heightPixels * 45 / 100} 400"); Thread.sleep(900) }
                look(s, "y3_settings"); assertFalse("the keyboard is on the key", s.readScreen().contains("focused} @") && s.readScreen().contains("Groq API key"))
                val t = s.readScreen(); assertTrue(t, t.contains("Next time:"))
                val r = s.findAndClick("Ask me now", searchList = false); assertTrue(r, r.startsWith("Done"))
                for (i in 0 until 60) { if (nm.activeNotifications.any { it.id == 5000 }) break; Thread.sleep(250) }
                assertTrue("she asked", nm.activeNotifications.any { it.id == 5000 }); Thread.sleep(1000); look(s, "y3_asked")
            }
        } finally { MainActivity.startSheet = null; Explore.testLine = null; nm.cancel(5000); p.edit().clear().commit(); home(s) }
    }

    /** She asks for time to explore by herself: a notification with buttons. "Not now" makes her wait, "yes" in the chat sends her off. */
    @Test fun y_asksByHerself() {
        val s = svc(); val p = ctx.getSharedPreferences("nova_explore", Context.MODE_PRIVATE); p.edit().clear().putLong("asked", 1L).commit()
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java); val now = System.currentTimeMillis()
        fun note() = nm.activeNotifications.firstOrNull { it.id == 5000 }?.notification
        Explore.lockAfter = false; Explore.testLine = { "{\"say\":\"I keep walking past the clock. Can I peek inside?\"}" }
        try {
            home(s)
            Explore.onlyPkgs = s.launchableApps().filter { it.value == "Clock" }.keys
            assertFalse("while you use it", Explore.longing(ctx, now, 14, true)); assertFalse("at night", Explore.longing(ctx, now, 2, false))
            assertTrue(Explore.longing(ctx, now, 14, false)); Thread.sleep(1500)
            val n = note()!!; assertTrue(n.extras.getCharSequence("android.text").toString(), n.extras.getCharSequence("android.text")!!.startsWith("I keep walking past the clock."))
            assertEquals(listOf("10 minutes", "20 minutes", "Not now"), n.actions.map { it.title.toString() })
            assertFalse("not twice", Explore.longing(ctx, now + 3_600_000L, 14, false))
            n.actions[2].actionIntent.send(); for (t in 0 until 40) { if (note() == null) break; Thread.sleep(250) } // a slow phone takes a while
            assertNull(note()); assertEquals(1, p.getInt("noes", 0)); assertFalse("she waits", Explore.longing(ctx, now + 86_400_000L, 14, false))
            assertTrue(Explore.longing(ctx, now + 2 * 86_400_000L, 14, false)); Thread.sleep(800)
            // Your "yes" in the chat, as if you were there two days later.
            p.edit().putLong("waiting", System.currentTimeMillis()).commit()
            val r = runTask("yes", Script(emptyList()), 200_000)
            assertTrue(r, r.contains("explored") || r.contains("found nothing new")); assertEquals(0, p.getInt("noes", 0)); assertNull(note())
        } finally { Explore.testLine = null; Explore.lockAfter = true; Explore.onlyPkgs = null; InstrumentationRegistry.getInstrumentation().runOnMainSync { Agent.stop() }; Vault.reset(ctx); p.edit().clear().commit(); home(s) }
    }

    /** An app that hangs all the time: Nova waits for it in the background, so she still feels your touch at once. */
    @Test fun y_feelsYouInASlowApp() {
        val s = svc(); val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y_slow.txt"); log.writeText("")
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        /** The longest time her main thread didn't answer while [what] ran. */
        fun deaf(name: String, what: () -> Unit): Long {
            val on = java.util.concurrent.atomic.AtomicBoolean(true); val worst = java.util.concurrent.atomic.AtomicLong()
            val t = Thread { while (on.get()) { val a = android.os.SystemClock.uptimeMillis(); val l = java.util.concurrent.CountDownLatch(1); main.post { l.countDown() }; l.await(); worst.set(maxOf(worst.get(), android.os.SystemClock.uptimeMillis() - a)); Thread.sleep(40) } }
            t.start(); val t0 = System.currentTimeMillis(); what(); on.set(false); t.join()
            log.appendText("$name: ${System.currentTimeMillis() - t0} ms, main thread deaf for at most ${worst.get()} ms\n"); return worst.get()
        }
        fun onMain(f: suspend () -> Unit) = runBlocking { withContext(kotlinx.coroutines.Dispatchers.Main) { f() } }
        try {
            home(s); shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeChat --ei stall 1800"); Thread.sleep(3000)
            val old = deaf("The old way") { repeat(3) { InstrumentationRegistry.getInstrumentation().runOnMainSync { s.readScreen() }; Thread.sleep(300) } }
            val new = listOf(deaf("Reading") { onMain { repeat(3) { s.read(); delay(300) } } }, deaf("Waiting for the screen") { onMain { s.settledScreen() } }, deaf("Places") { onMain { repeat(2) { s.places(false, true); delay(300) } } }).max()
            InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("slow", "\n" + log.readText()) })
            assertTrue(log.readText(), old > 900 && new < 700)
        } finally { shell("am start -n com.avenor.nova.test/com.avenor.nova.FakeChat --ei stall 0"); Thread.sleep(2500); home(s) }
    }

    private fun state() = shell("settings get global wifi_on") + shell("settings get global bluetooth_on") + shell("cmd uimode night") + shell("settings get global airplane_mode_on") + shell("settings get secure location_mode") + shell("settings get global low_power") + shell("settings get system screen_off_timeout") + shell("settings get system font_scale") + shell("settings get global zen_mode")

    /** Some pages switch Bluetooth on just by being opened. She stays away from them; and should one do it anyway, she puts it back and says so. */
    @Test fun y_pagesThatFlip() {
        val s = svc(); val out = StringBuilder(); fun bt() = shell("settings get global bluetooth_on").trim()
        ctx.getSharedPreferences("nova_explore", Context.MODE_PRIVATE).edit().clear().commit(); Explore.lockAfter = false
        val start = bt()
        try {
            shell("cmd bluetooth_manager disable"); for (t in 0 until 20) { if (bt() == "0") break; Thread.sleep(500) }; out.append("off: ${bt()}\n"); org.junit.Assume.assumeTrue("Bluetooth doesn't go off here", bt() == "0")
            home(s); shell("am start --activity-clear-task -a android.settings.BLUETOOTH_SETTINGS"); Thread.sleep(3500); out.append("front page: ${bt()}\n${runBlocking { s.places(true, false) }}\n")
            val tap = runBlocking { s.findAndClick("See all") }; Thread.sleep(4000); out.append("$tap; after See all: ${bt()}\n")
            shell("cmd bluetooth_manager disable"); for (t in 0 until 20) { if (bt() == "0") break; Thread.sleep(500) }; home(s)
            Explore.careful = false; Vault.reset(ctx)
            val r = runTask("explore Settings for 3 minutes", Script(emptyList()), 240_000); out.append("bold: ${bt()}\n$r\n" + ActivityLog.entries.takeLast(60).joinToString("\n") { "[${it.kind}] ${it.text}" })
            assertEquals(out.toString(), "0", bt()); assertTrue(r, "put it back" in r && "You're back" !in r)
        } finally {
            Explore.careful = true; Explore.lockAfter = true; Agent.stop(); Vault.reset(ctx); ctx.getSharedPreferences("nova_explore", Context.MODE_PRIVATE).edit().clear().commit(); shell("cmd bluetooth_manager ${if (start == "1") "enable" else "disable"}"); home(s)
            File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y_flips.txt").writeText(out.toString())
        }
    }

    /** Settings is where a wrong tap would change your phone: a minute of looking around, and everything is as it was. */
    @Test fun y_exploresSettings() {
        val s = svc()
        val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "y_settings.txt")
        ctx.getSharedPreferences("nova_explore", Context.MODE_PRIVATE).edit().clear().commit()
        Explore.lockAfter = false
        try {
            Vault.reset(ctx); home(s); val was = state()
            shell("am start --activity-clear-task -a android.settings.SETTINGS"); Thread.sleep(4000)
            val first = runBlocking { s.places(true, false) }
            log.writeText("Rows: ${runBlocking { s.places(true, false) }}\n${s.readScreen()}\n\n"); home(s)
            // Somebody left another page open: she still starts at the front.
            shell("am start -a android.settings.INTERNAL_STORAGE_SETTINGS"); Thread.sleep(2500); home(s)
            val r = runTask("explore Settings for 1 minute", Script(emptyList()), 100_000)
            val looked = ActivityLog.entries.let { l -> l.drop(l.indexOfLast { it.text.startsWith("explore Settings") } + 1) }.firstOrNull { it.text.startsWith("looked at") }?.text.orEmpty()
            log.appendText(ActivityLog.entries.takeLast(40).joinToString("\n") { "[${it.kind}] ${it.text}" } + "\n$r\n")
            assertEquals(was, state())
            assertTrue("$looked, first page: $first", first.any { looked.startsWith("looked at \"$it\"") })
            assertTrue(r, Vault.all(ctx).count { it.type == Vault.Type.Spot && it.way } >= 5)
        } finally { Explore.lockAfter = true; Agent.stop(); Vault.reset(ctx); home(s) }
    }

    /** Her door on the phone: you open it with a real tap, she goes in, chooses something, and it's still there later. */
    @Test fun z_room() {
        val s = svc(); val none = Script(emptyList())
        fun wait(secs: Int, what: () -> Boolean): Boolean { repeat(secs * 2) { if (what()) return true; Thread.sleep(500) }; return what() }
        try {
            Room.reset(ctx); home(s); MainActivity.startSheet = "none"
            Room.testAnswer = { """{"door":"Is that MY name?","inside":"All mine!","pick":"rug","why":"So soft."}""" }
            assertEquals("Come in! 🏠", runTask("show me your room", none))
            assertTrue(s.readScreen(), wait(25) { s.readScreen().contains("Open the door") })
            look(s, "z1_door")
            runBlocking { s.findAndClick("Open the door for her") }
            Thread.sleep(1700); look(s, "z2_opening")
            assertTrue(wait(20) { Room.stage.intValue >= 1 }); Thread.sleep(2500); look(s, "z3_inside")
            assertTrue(wait(60) { Room.stage.intValue == 2 }); Thread.sleep(3500); look(s, "z4_first_thing")
            assertEquals(listOf("rug"), Room.things.map { it.id })
            // "What did I miss?" on a real phone, without any app chosen: counts only.
            home(s); shell("cmd notification post -S bigtext -t Sam tag1 'are you coming at eight'"); Thread.sleep(2500)
            val m = runTask("what did I miss?", none); assertFalse(m, m.contains("coming at eight"))
            File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "z_missed.txt").writeText(m + "\n" + Report.text(ctx, Report.jobs().firstOrNull()))
        } finally { Room.testAnswer = null; Missed.choosing.value = false; Room.reset(ctx); home(s) }
    }

    /** A job that went wrong is remembered: her AI is warned the next time, and once it works the warning is gone. */
    @Test fun z_learnsFromMistakes() {
        val s = svc(); val told = ArrayList<String>()
        fun go(vararg t: Turn): String { val script = Script(t.toList()); val before = Agent.messages.size
            Agent.testBrain = { first -> told.add(first); script }
            InstrumentationRegistry.getInstrumentation().runOnMainSync { Agent.run("find the zebra stripes option in settings", AiConfig("test", Groq.AUTO, "", "")) }
            repeat(120) { if (Agent.running.value || Agent.messages.size <= before + 1) Thread.sleep(500) }; Thread.sleep(800); Agent.testBrain = null
            return Agent.messages.last { !it.fromUser }.text }
        try {
            Mishaps.reset(ctx); home(s)
            val a = go(Turn(listOf(call("open_app", "name" to "Settings")), ""), Turn(listOf(call("find_and_click", "text" to "Zebra stripes")), ""), Turn(listOf(call("finish", "message" to "I couldn't find the zebra stripes option.")), ""))
            assertEquals(a, 1, Mishaps.count(ctx)); assertFalse(told[0].contains("went WRONG last time")); assertNotNull(Mishaps.lastMsg.value)
            home(s)
            val b = go(Turn(listOf(call("open_app", "name" to "Settings")), ""), Turn(listOf(call("find_and_click", "text" to "Display")), ""), Turn(listOf(call("finish", "message" to "Found it under Display.")), ""))
            assertTrue(told.last(), told.last().contains("went WRONG last time") && told.last().contains("Zebra stripes"))
            assertEquals(b, 0, Mishaps.count(ctx)); assertNull(Mishaps.lastMsg.value)
        } finally { Agent.testBrain = null; Mishaps.reset(ctx); home(s) }
    }

    /** Her full room with everything moving: it may not eat more and more memory, and it stops when you leave. */
    @Test fun z_roomStaysLight() {
        val s = svc(); val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "z_memory.txt"); log.writeText("")
        fun mem(what: String): Int { Runtime.getRuntime().gc(); Thread.sleep(300); val m = android.os.Debug.MemoryInfo(); android.os.Debug.getMemoryInfo(m)
            log.appendText("$what: total ${m.totalPss / 1024} MB, graphics ${m.getMemoryStat("summary.graphics").toInt() / 1024}, native ${m.getMemoryStat("summary.native-heap").toInt() / 1024}, java ${m.getMemoryStat("summary.java-heap").toInt() / 1024}\n"); return m.totalPss / 1024 }
        fun cpu(what: String): Int { val a = android.os.Process.getElapsedCpuTime(); Thread.sleep(6000); val c = ((android.os.Process.getElapsedCpuTime() - a) / 60).toInt(); log.appendText("$what: busy $c% of one core\n"); return c }
        val main = InstrumentationRegistry.getInstrumentation()
        try {
            shell("settings put global animator_duration_scale 1.0")
            Room.reset(ctx); home(s); MainActivity.startSheet = "none"; mem("Before")
            main.runOnMainSync { Room.stage.intValue = 2; Room.THINGS.forEach { Room.things.add(Room.Own(it.id, 1, "Mine.")) } }
            runTask("open the vault", Script(emptyList())); Thread.sleep(4000); mem("Vault open"); cpu("Vault")
            runTask("show me your room", Script(emptyList())); Thread.sleep(6000)
            val a = mem("Room, 6 s"); cpu("Room"); look(s, "z5_full_room"); Thread.sleep(12_000); mem("Room, 25 s"); Thread.sleep(15_000); val b = mem("Room, 40 s")
            home(s); Thread.sleep(3000); mem("Home"); val idle = cpu("After leaving")
            main.sendStatus(0, android.os.Bundle().apply { putString("memory", "\n" + log.readText()) })
            assertTrue(log.readText(), b - a < 40 && (asHome || idle < 25))
        } finally { shell("settings put global animator_duration_scale 0.0"); Room.reset(ctx); home(s) }
    }

    /** Her three worlds on a real screen: what they cost, how they look with real glass, and a job started from her home. */
    @Test fun z_worlds() {
        val s = svc(); val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "z_worlds.txt"); log.writeText("")
        /** How busy she keeps the phone, and how long a frame takes, for 6 seconds. */
        fun load(what: String): Int {
            shell("dumpsys gfxinfo com.avenor.nova reset"); val a = android.os.Process.getElapsedCpuTime(); Thread.sleep(6000); val c = ((android.os.Process.getElapsedCpuTime() - a) / 60).toInt()
            val g = shell("dumpsys gfxinfo com.avenor.nova").lines().map { it.trim() }.filter { it.startsWith("Total frames") || it.startsWith("50th") || it.startsWith("90th") || it.startsWith("50th gpu") }.joinToString(", ")
            Runtime.getRuntime().gc(); val m = android.os.Debug.MemoryInfo(); android.os.Debug.getMemoryInfo(m)
            log.appendText("$what: busy $c% of one core, memory ${m.totalPss / 1024} MB, $g\n"); return c
        }
        val main = InstrumentationRegistry.getInstrumentation(); val W = com.avenor.nova.ui.Worlds; val G = com.avenor.nova.ui.Glass
        try {
            shell("settings put global animator_duration_scale 1.0"); MainActivity.startSheet = "none"; home(s)
            Room.reset(ctx); main.runOnMainSync { Room.stage.intValue = 2; Room.THINGS.take(9).forEach { Room.things.add(Room.Own(it.id, 1, "Mine.")) } }
            Thread.sleep(2500); val day = System.currentTimeMillis(); main.runOnMainSync { Agent.messages.clear(); Today.test = Today(Today.Plan("Dentist", day + 70 * 60_000, day + 100 * 60_000, "Main Street 12"), null, true, "Mum texts", 2, listOf(Today.Job("Turn on dark mode", "4 times lately"), Today.Job("Play my music", "Your usual time")), 5, 3) }
            for (w in com.avenor.nova.ui.World.entries) for (simple in listOf(false, true)) {
                main.runOnMainSync { W.pick(ctx, w.name); G.simple.value = simple; MainActivity.openTab.value = Tab.Overview }
                shell("am start -n com.avenor.nova/.MainActivity"); Thread.sleep(3500)
                load("$w ${if (simple) "simple" else "bending"}"); main.runOnMainSync { Agent.messages.clear() }; Thread.sleep(1500); look(s, "z_world_${w.name.lowercase()}${if (simple) "_simple" else ""}")
                assertFalse("the lens works on this phone", G.broken)
                if (!simple) {
                    main.runOnMainSync { Agent.planSteps.value = listOf("Open YouTube", "Search for lo-fi", "Pick a video", "Play it"); Agent.planAt.intValue = 2; Agent.taskNow.value = "Play lo-fi on YouTube"; Agent.taskStarted.longValue = System.currentTimeMillis() - 6000; Agent.mood.value = Mood.Acting; Agent.running.value = true }
                    Thread.sleep(3500); look(s, "z_world_${w.name.lowercase()}_busy")
                    main.runOnMainSync { Agent.running.value = false; Agent.mood.value = Mood.Idle; Agent.planSteps.value = emptyList(); Agent.taskNow.value = "" }
                }
            }
            main.runOnMainSync { G.simple.value = false; W.pick(ctx, "Sky"); MainActivity.openTab.value = Tab.Chat }; Thread.sleep(2500); load("Chat page"); look(s, "z_world_page")
            // Type a job on her home and send it: you stay there and see the answer.
            main.runOnMainSync { MainActivity.openTab.value = Tab.Overview }; Thread.sleep(1200)
            val bar = s.readScreen(); assertTrue(bar, bar.contains("Type to her") && bar.contains("Talk to"))
            runBlocking { s.findAndClick("Type to her") }; Thread.sleep(1500); look(s, "z_world_typing")
            shell("input text how%smuch%sbattery%sis%sleft"); val whole = "how much battery is left"; typed(s, whole, 40_000); assertTrue("every letter arrived: " + s.readScreen(), s.readScreen().contains(whole)); runBlocking { s.findAndClick("Send") }
            until(15_000) { Agent.messages.lastOrNull()?.text?.contains("%") == true }; Thread.sleep(2500); look(s, "z_world_answer")
            assertTrue(Agent.messages.lastOrNull()?.text ?: "nothing", Agent.messages.last().text.contains("%")); assertTrue(s.readScreen(), s.readScreen().contains("Got it"))
            runBlocking { s.findAndClick("Everything") }; Thread.sleep(1500); look(s, "z_world_menu"); assertTrue(s.readScreen().contains("Behind the scenes"))
            shell("input keyevent 4"); Thread.sleep(800)
            home(s); Thread.sleep(3000); val idle = load("After leaving"); main.sendStatus(0, android.os.Bundle().apply { putString("worlds", "\n" + log.readText()) }); assertTrue(log.readText(), (asHome || idle < 25))
        } finally { shell("settings put global animator_duration_scale 0.0"); main.runOnMainSync { Today.test = null; Agent.running.value = false; W.pick(ctx, "Home"); G.init(ctx) }; Room.reset(ctx); home(s) }
    }

    /** The keyboard of a practice phone (no graphics chip, one tired processor) sometimes takes four seconds for a letter. Then the letters go in directly. */
    private fun typed(s: AgentService, whole: String, ms: Long) {
        if (until(ms) { Thread.sleep(1000); whole in s.readScreen() }) return
        // First let the slow keyboard finish, or it types on after this.
        until(120_000) { val a = s.readScreen(); Thread.sleep(9000); a == s.readScreen() }
        val root = s.rootInActiveWindow; android.util.Log.i("NovaTest", "typed: still \"${s.readScreen().take(300)}\", window ${root?.packageName}")
        root?.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply { putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, whole) })
        until(10_000) { whole in s.readScreen() }
    }

    /** Nova as the home screen: switched on, every scene, a real notification answered, apps opened, how heavy it is, and the way back. */
    @Test fun z_home() {
        org.junit.Assume.assumeFalse(asHome)
        val s = svc(); val main = InstrumentationRegistry.getInstrumentation(); val nm = ctx.getSystemService(android.app.NotificationManager::class.java); val bad = ArrayList<String>()
        val log = File(File(ctx.getExternalFilesDir(null), "emu").apply { mkdirs() }, "z_home.txt"); log.writeText("")
        fun check(what: String, ok: Boolean) { log.appendText((if (ok) "ok   " else "NOT  ") + what + "\n"); if (!ok) bad.add(what) }
        fun load(what: String): Int {
            HomeActivity.cost.fill(0); shell("dumpsys gfxinfo com.avenor.nova reset"); val a = android.os.Process.getElapsedCpuTime(); Thread.sleep(6000); val c = ((android.os.Process.getElapsedCpuTime() - a) / 60).toInt()
            val g = shell("dumpsys gfxinfo com.avenor.nova").lines().map { it.trim() }.filter { it.startsWith("Total frames") || it.startsWith("50th per") || it.startsWith("90th per") }.joinToString(", ")
            val k = HomeActivity.cost.copyOf(); HomeActivity.cost.fill(0); val n = k[1].coerceAtLeast(1)
            log.appendText("     $what: busy $c% of one core, $g; ${k[1]} times, each ${k[0] / n / 1000} us of working out the lights, ${k[2] / n / 1000} us glass, ${k[3] / n / 1000} us handing it over\n"); return c
        }
        fun tap(what: String) { val r = runBlocking { s.findAndClick(what) }; if (!r.startsWith("Done")) log.appendText("     tapping $what: ${r.take(120)}\n") }
        val old = NovaHome.other(ctx)
        try {
            shell("settings put global animator_duration_scale 1.0"); Notifications.cards().forEach { Notifications.forget(it.id) }; NovaHome.prefs(ctx).edit().clear().commit(); home(s)
            check("there's another home to go back to: ${old?.first?.packageName}", old != null)
            check("not her yet", !NovaHome.enabled(ctx) && !NovaHome.isHome(ctx))
            // The way you'd do it: the button in her settings, then Android's own question.
            MainActivity.startSheet = "none"; shell("am start -n com.avenor.nova/.MainActivity"); until(8000) { MainActivity.inFront }; Thread.sleep(2500); main.runOnMainSync { MainActivity.openSettings.intValue++ }; until(30_000) { "Make Nova my home screen" in s.readScreen() }; Thread.sleep(1500); tap("Make Nova my home screen"); Thread.sleep(12_000); look(s, "z_home0_question")
            // (Android keeps this window away from assistants, and that's fine: here the test taps, like you would.)
            val dw = ctx.resources.displayMetrics.widthPixels; val dh = 2400 * dw / 1080; shell("input tap ${dw / 2} ${dh * 515 / 1000}"); Thread.sleep(3000); look(s, "z_home0_picked"); for (y in listOf(655, 670, 690, 710)) if (!NovaHome.isHome(ctx)) { shell("input tap ${dw * 80 / 100} ${dh * y / 1000}"); Thread.sleep(2500) }; check("Android's question worked", until(8000) { NovaHome.isHome(ctx) }); Thread.sleep(2500); check("and there she is at once", until(5000) { HomeActivity.inFront })
            if (!NovaHome.isHome(ctx)) { main.runOnMainSync { NovaHome.offer(ctx, true) }; Thread.sleep(1200); shell("cmd package set-home-activity com.avenor.nova/.HomeActivity") }; check("she's the home screen", until(8000) { NovaHome.isHome(ctx) })
            val t0 = System.currentTimeMillis(); runBlocking { s.press("home") }; check("she comes up on Home", until(12_000) { HomeActivity.inFront }); log.appendText("     up after ${System.currentTimeMillis() - t0} ms\n"); Thread.sleep(6000)
            look(s, "z_home1_quiet"); check("the wall can be read: " + s.readScreen().lines().size, "Talk to Nova" in s.readScreen() && "All apps" in s.readScreen()); check("the lights' shader works", !com.avenor.nova.ui.Glass.broken)
            check("every app is there: ${Apps.list.value.size}, ${Apps.icons.value.size} pictures", Apps.list.value.size > 10 && Apps.icons.value.isNotEmpty()); load("looking at it")
            Thread.sleep(500)
            // A real notification, answered from her home.
            var got = ""
            val rc = object : android.content.BroadcastReceiver() { override fun onReceive(c: Context, i: android.content.Intent) { got = android.app.RemoteInput.getResultsFromIntent(i)?.getCharSequence("t")?.toString().orEmpty() } }
            if (android.os.Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(rc, android.content.IntentFilter("nova.test.reply"), Context.RECEIVER_NOT_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") ctx.registerReceiver(rc, android.content.IntentFilter("nova.test.reply"))
            val pi = android.app.PendingIntent.getBroadcast(ctx, 77, android.content.Intent("nova.test.reply").setPackage(ctx.packageName), android.app.PendingIntent.FLAG_MUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
            fun note(who: String, text: String, reply: Boolean) = android.app.Notification.Builder(ctx, "x").setContentTitle(who).setContentText(text).setContentIntent(android.app.PendingIntent.getActivity(ctx, 78, android.content.Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS), android.app.PendingIntent.FLAG_IMMUTABLE))
                .also { if (reply) it.addAction(android.app.Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Reply", pi).addRemoteInput(android.app.RemoteInput.Builder("t").build()).build()) }.build()
            main.runOnMainSync { Notifications.add("Settings", "Sam: see you tonight", note("Sam", "see you tonight", false), key = "k1", pkg = "com.android.settings"); Notifications.add("Messages", "Mum: Are you coming for dinner?", note("Mum", "Are you coming for dinner?", true), key = "k2", pkg = "com.google.android.apps.messaging") }
            check("both are in her window", until(8000) { s.readScreen().let { "Mum" in it && "Sam" in it } }); Thread.sleep(1200); look(s, "z_home2_news")
            tap("Mum: Messages"); check("the message opens", until(8000) { "Write back" in s.readScreen() }); Thread.sleep(2500); look(s, "z_home3_message")
            tap("Yes!"); check("the answer went out", until(20_000) { got == "Yes!" }); check("and it's gone from her window", until(9000) { s.readScreen().let { "Mum" !in it && "Sam" in it } })
            tap("Sam: Settings"); Thread.sleep(3000); tap("Open Settings"); check("open goes to the app", until(9000) { s.currentPackage() == "com.android.settings" && !HomeActivity.inFront })
            runBlocking { s.press("home") }; check("back home", until(9000) { HomeActivity.inFront }); check("opened means read", until(5000) { "Sam" !in s.readScreen() })
            // Apps.
            Thread.sleep(1500); tap("All apps"); check("the apps slide in", until(8000) { "Find an app" in s.readScreen() }); Thread.sleep(2500); look(s, "z_home4_apps"); load("apps open")
            tap("Find an app"); Thread.sleep(2500); shell("input text sett"); check("finding one", until(20_000) { "Settings" in s.readScreen() && "Calendar" !in s.readScreen() }); look(s, "z_home5_find"); shell("input keyevent 66"); check("Enter opens it", until(10_000) { s.currentPackage() == "com.android.settings" })
            Thread.sleep(3000); val gone = load("while you're in an app"); check("still while you're elsewhere: $gone%", gone <= 4)
            runBlocking { s.press("home") }; until(9000) { HomeActivity.inFront }; Thread.sleep(2500); check("the apps are closed again", "Find an app" !in s.readScreen())
            // Swiping: the apps along with your finger, and back.
            val w = ctx.resources.displayMetrics.widthPixels; val h = ctx.resources.displayMetrics.heightPixels
            HomeActivity.lastSwipe = "nothing"; shell("input swipe ${w * 7 / 10} ${h * 38 / 100} ${w / 8} ${h * 38 / 100} 500"); check("swiping brings the apps", until(8000) { "Find an app" in s.readScreen() }.also { if (!it) { log.appendText("     at ${HomeActivity.scene.value}, in front ${HomeActivity.inFront}, swipe: ${HomeActivity.lastSwipe}\n"); look(s, "z_home_swipe") } }); Thread.sleep(1500); runBlocking { s.press("back") }; check("Back closes them", until(20_000) { "Find an app" !in s.readScreen() }); check("and you're still home", HomeActivity.inFront)
            // Talking, with typos.
            Thread.sleep(1200); tap("Talk to Nova"); check("the typing bar", until(9000) { "Message to Nova" in s.readScreen() }); Thread.sleep(3500); look(s, "z_home6_talk")
            HomeActivity.cost.fill(0); val tt = System.currentTimeMillis(); shell("input text how%smcuh%sbatery%sis%sleft"); log.appendText("     typing took ${System.currentTimeMillis() - tt} ms\n"); typed(s, "how mcuh batery is left", 20_000); log.appendText("     every letter there after ${System.currentTimeMillis() - tt} ms, ${HomeActivity.cost[1]} pictures meanwhile (windows moving ${HomeActivity.cost[4]}, wall moving ${HomeActivity.cost[5]}, woken ${HomeActivity.cost[6]}, pauses ${HomeActivity.cost[7]}, busy ${HomeActivity.cost[8]} ms)\n"); look(s, "z_home7_typed"); val n = Agent.messages.size; shell("input keyevent 66"); if (!until(4000) { Agent.messages.size > n }) tap("Send")
            check("she reads through typos", until(6000) { Agent.messages.any { it.fromUser && it.text == "how much battery is left" } }); check("her answer shows at home", until(25_000) { "%" in (Agent.messages.lastOrNull()?.text ?: "") && "Open our chat" in s.readScreen() }); Thread.sleep(2000); look(s, "z_home8_answer")
            runBlocking { s.press("back") }; Thread.sleep(1500)
            // A longer job that stays home: the light rises. No little work window over it.
            main.runOnMainSync { Agent.planSteps.value = listOf("Set the alarm", "Open YouTube", "Pick a video", "Play it"); Agent.planAt.intValue = 2; Agent.taskNow.value = "Wake me at 7, play lo-fi"; Agent.taskStarted.longValue = System.currentTimeMillis() - 6000; Agent.running.value = true }
            Thread.sleep(5000); look(s, "z_home9_work"); check("what she's doing", "Pick a video" in s.readScreen() && "Stop" in s.readScreen()); load("working")
            main.runOnMainSync { Agent.running.value = false; Agent.planSteps.value = emptyList(); Agent.taskNow.value = "" }; check("and calm again", until(9000) { "Talk to Nova" in s.readScreen() })
            // Hold the wall: her switches. Then the way back.
            Thread.sleep(2500); shell("input swipe ${w / 3} ${h * 33 / 100} ${w / 3} ${h * 33 / 100} 1200"); check("holding the wall opens the switches", until(8000) { "My home screen" in s.readScreen() }); Thread.sleep(1200); look(s, "z_homeA_menu")
            tap("I move while you look"); runBlocking { s.press("back") }; Thread.sleep(9000); var calm = load("standing still"); for (k in 0..2) if (calm > 3) { Thread.sleep(3000); calm = load("standing still") }; check("standing still costs next to nothing: $calm%", calm <= 3); NovaHome.set(ctx, "moves", true)
            repeat(6) { runBlocking { s.press("home") }; Thread.sleep(150); tap("All apps"); Thread.sleep(200); runBlocking { s.press("back") } }; val settled = until(6000) { HomeActivity.inFront && "Talk to Nova" in s.readScreen() }
            log.appendText("     after quick tapping: settled $settled, at ${HomeActivity.scene.value}, in front ${HomeActivity.inFront}, ${s.currentPackage()}\n")
            // On a slow phone the last "back" can overtake the tap before it: then the apps are still open, and Home closes them.
            if (!settled) runBlocking { s.press("home") }; check("quick tapping back and forth", until(8000) { HomeActivity.inFront && HomeActivity.scene.value == Scene.Home && "Talk to Nova" in s.readScreen() })
            // Falling over: once is the simple way of drawing, twice and the old home is back.
            val now = System.currentTimeMillis(); check("fine", NovaHome.fallen(ctx) == 0); NovaHome.prefs(ctx).edit().putString("falls", "${now - 5000},$now").putString("why", "test").commit()
            main.runOnMainSync { NovaHome.leave(ctx) }; check("the way back", until(9000) { !NovaHome.isHome(ctx) && !HomeActivity.inFront }); Thread.sleep(2500); check("the old home: ${s.currentPackage()}", s.currentPackage() == old?.first?.packageName); look(s, "z_homeB_back")
            main.runOnMainSync { NovaHome.offer(ctx, true) }; Thread.sleep(1200); shell("cmd package set-home-activity com.avenor.nova/.HomeActivity"); shell("am start -n com.avenor.nova/.HomeActivity"); check("after two falls she steps aside by herself", until(12_000) { !NovaHome.enabled(ctx) }); Thread.sleep(3000)
            check("and the old home is there: ${s.currentPackage()}", s.currentPackage() == old?.first?.packageName); ctx.unregisterReceiver(rc)
        } catch (e: Throwable) { check("no crash: $e ${e.stackTrace.take(4)}", false) } finally {
            shell("settings put global animator_duration_scale 0.0"); main.runOnMainSync { NovaHome.offer(ctx, false); Agent.running.value = false; Agent.planSteps.value = emptyList() }; old?.let { shell("cmd package set-home-activity ${it.first.flattenToShortString()}") }; NovaHome.prefs(ctx).edit().clear().commit(); com.avenor.nova.ui.Glass.broken = false; nm.cancel(5400); home(s)
        }
        main.sendStatus(0, android.os.Bundle().apply { putString("home", "\n" + log.readText()) }); assertTrue(bad.joinToString("\n") + "\n\n" + log.readText(), bad.isEmpty())
    }

    /** The vault itself, on the phone: opened by voice, with real app icons. */
    @Test fun x_vaultPage() {
        val s = svc()
        Vault.reset(ctx)
        home(s)
        runTask("My girlfriend is called Aliza and her Instagram is aliza.x", Script(emptyList()))
        for (a in listOf("Settings", "Clock", "Contacts")) { runBlocking { s.openApp(a); delay(1500) } }
        home(s)
        MainActivity.startSheet = "none" // no keys on the test phone: don't open Settings over it
        assertEquals("Here it is ✦", runTask("open the vault", Script(emptyList())))
        val t0 = System.currentTimeMillis(); until(15_000) { s.currentPackage() == "com.avenor.nova" }; println("vault in front after ${System.currentTimeMillis() - t0} ms"); Thread.sleep(1500)
        look(s, "x_vault")
        assertEquals("com.avenor.nova", s.currentPackage())
        Vault.reset(ctx); home(s)
    }
}
