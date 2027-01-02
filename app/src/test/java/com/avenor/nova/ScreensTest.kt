package com.avenor.nova

import android.content.Context
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures of every screen (for the user's morning summary). Recorded on GitHub, not on the phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
class ScreensTest {
    // Before the app opens: no real exam results from the internet in the pictures.
    private val offline = Unit.also { Exams.testFetch = { throw java.io.IOException("no internet in here") } }
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun data() {
        val c: Context = ApplicationProvider.getApplicationContext()
        c.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putString("key", "demo").putString("groq_key", "demo").apply()
        MainActivity.startSheet = "none"
        MainActivity.startTab = Tab.Overview
        com.avenor.nova.ui.Worlds.pick(c, "Home"); HomeNote.gone.longValue = 0L
        c.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putBoolean(WhatsNew.KEY, true).apply(); Agent.messages.clear(); c.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putBoolean("moods", false).apply()
        Today.test = null
        Memory.add(c, "My name is Coco", "me")
        Memory.add(c, "Mum is called Sarah", "people")
        Memory.add(c, "Likes lo-fi music on Spotify", "likes")
        Lists.add(c, "shopping", "Milk, Eggs, Strawberries, Pasta")
        Lists.toggle(c, "shopping", "Eggs")
        Lists.add(c, "todo", "Call the bank, Book the dentist")
        c.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putString("key_nvidia", "demo").apply()
        Router.init(c)
        repeat(3) { Router.record("nvidia", true, 2100) }
        Router.record("groq", true, 800); Router.record("gemini", true, 2600)
        // A few finished missions for the log, record and missions grid
        val now = System.currentTimeMillis()
        ActivityLog.entries.clear()
        fun run(task: String, ago: Long, secs: Long, steps: Int, ok: Boolean) {
            val t = now - ago * 60_000
            ActivityLog.entries.add(ActivityLog.Entry(t, "task", task))
            repeat(steps) { ActivityLog.entries.add(ActivityLog.Entry(t + 1000, "act", "find_and_click {\"text\":\"x\"} → Done.")) }
            ActivityLog.entries.add(ActivityLog.Entry(t + secs * 1000, if (ok) "done" else "error", if (ok) "Done." else "Timed out"))
        }
        run("Turn on dark mode", 300, 11, 3, true); run("Set a timer for 10 minutes", 240, 2, 1, true)
        run("Add Sarah as a contact", 200, 46, 7, true); run("What's the weather today?", 150, 47, 4, false)
        run("Turn on dark mode", 90, 8, 3, true); run("How much storage is left?", 30, 13, 4, true)
    }

    private fun shot(name: String) {
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(2500)
        rule.onRoot().captureRoboImage("screens/$name.png", RoborazziOptions())
    }

    @Test fun a_overview() {
        rule.activityRule.scenario.recreate()
        shot("1_overview")
    }

    /** The whole home screen, top to bottom. */
    @Config(qualifiers = "w411dp-h2000dp-night-xxhdpi")
    @Test fun a2_overview_full() {
        rule.activityRule.scenario.recreate()
        shot("1b_overview_full")
    }

    /** Home while she works: her live plan. */
    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    @Test fun a3_overview_working() {
        Agent.planSteps.value = listOf("Open Display settings", "Find the Light / Dark choice", "Tap “Dark”", "Check it really changed")
        Agent.planAt.intValue = 2
        Agent.taskNow.value = "Turn on dark mode"
        Agent.taskStarted.longValue = System.currentTimeMillis() - 14_000
        Agent.status.value = "tapping “Dark”"
        Agent.mood.value = Mood.Acting
        Agent.running.value = true
        Router.active.value = "nvidia"
        rule.activityRule.scenario.recreate()
        shot("1c_overview_working")
        Agent.running.value = false; Agent.mood.value = Mood.Idle; Agent.status.value = ""
    }

    private fun day() { val n = System.currentTimeMillis(); val at = java.util.Calendar.getInstance().apply { timeInMillis = n + 70 * 60_000; set(java.util.Calendar.SECOND, 0) }.timeInMillis
        Today.test = Today(Today.Plan("Dentist", at, at + 1_800_000, "Main Street 12"), null, true, "Mum texts", 2, listOf(Today.Job("Turn on dark mode", "4 times lately"), Today.Job("Text Mum I'm on my way", "Your usual time")), 5, 3) }

    /** Her three worlds: quiet, busy, with an answer, the keyboard, the menu, and a few pages. */
    private fun world(w: com.avenor.nova.ui.World, hour: Int, only: Boolean = false, pre: String = "w") {
        val c: Context = ApplicationProvider.getApplicationContext()
        Room.testHour = hour; Room.stage.intValue = 2; Room.things.clear(); listOf("rug", "lamp", "lights", "plant").forEach { id -> Room.THINGS.firstOrNull { it.id == id }?.let { Room.things.add(Room.Own(it.id, 1, "Mine.")) } }; com.avenor.nova.ui.Worlds.pick(c, w.name); day()
        fun go(name: String, tab: Tab = Tab.Overview, sheet: String = "none") { MainActivity.startTab = tab; MainActivity.startSheet = sheet; rule.mainClock.autoAdvance = false; rule.activityRule.scenario.recreate(); if (name == "home") { rule.mainClock.advanceTimeBy(1500); Agent.messages.clear(); com.avenor.nova.Room.guide.value = "" }; shot("${pre}_${w.name.lowercase()}_${hour}_$name") }
        go("home"); if (only) { Room.testHour = null; return }
        Agent.planSteps.value = listOf("Open Display settings", "Find the Light / Dark choice", "Tap “Dark”", "Check it really changed"); Agent.planAt.intValue = 2
        Agent.taskNow.value = "Turn on dark mode"; Agent.taskStarted.longValue = System.currentTimeMillis() - 14_000; Agent.status.value = "tapping “Dark”"; Agent.mood.value = Mood.Acting; Agent.running.value = true
        go("working")
        Agent.running.value = false; Agent.mood.value = Mood.Idle; Agent.status.value = ""; Agent.planSteps.value = emptyList()
        Agent.messages.add(ChatMsg(true, "How much storage is left?")); Agent.messages.add(ChatMsg(false, "You've got **41 GB** left of 128 GB. Photos take the most, 38 GB."))
        go("answer"); go("chat", Tab.Chat); Agent.messages.clear()
        go("menu", sheet = "menu"); go("hood", Tab.Hood); go("brain", Tab.Brain); go("routines", Tab.Routines); go("settings", sheet = "settings")
        Room.testHour = null; MainActivity.startSheet = "none"
    }
    @Test fun w1_sky() = world(com.avenor.nova.ui.World.Sky, 14)
    @Test fun w2_home() = world(com.avenor.nova.ui.World.Home, 20)
    @Test fun w3_liquid() = world(com.avenor.nova.ui.World.Liquid, 20)
    @Test fun w4_skyNight() = world(com.avenor.nova.ui.World.Sky, 23, true)
    @Test fun w5_skyEvening() = world(com.avenor.nova.ui.World.Sky, 19, true)
    @Test fun w6_homeDay() = world(com.avenor.nova.ui.World.Home, 13, true)
    /** A small phone with big letters: everything still has to fit. */
    @Config(qualifiers = "w360dp-h640dp-night-xxhdpi")
    @Test fun w7_small() { org.robolectric.RuntimeEnvironment.setFontScale(1.15f); com.avenor.nova.ui.World.entries.forEach { world(it, 14 + it.ordinal, true, "small") } }

    @Test fun b_chat() {
        Agent.messages.add(ChatMsg(true, "How much storage is left?"))
        Agent.messages.add(ChatMsg(false, "Done."))
        Agent.say("Hey Coco! ✨ What can I do for you?")
        MainActivity.startTab = Tab.Chat
        rule.activityRule.scenario.recreate()
        shot("2_chat")
    }

    @Test fun c_lists() {
        MainActivity.startTab = Tab.Lists
        rule.activityRule.scenario.recreate()
        shot("3_lists")
    }

    /** A whole lesson, tapped through: five questions, each with an answer she says something about, and at the end what it did to her mark. */
    @Config(qualifiers = "w411dp-h2400dp-night-xxhdpi")
    @Test fun c4_lessonTime() {
        val c: Context = ApplicationProvider.getApplicationContext()
        java.io.File(c.filesDir, "own_lessons.json").delete(); java.io.File(c.filesDir, "own_marks.json").delete(); org.junit.Assert.assertNotNull(OwnBrain.wake(c)); OwnBrain.exam(c)
        MainActivity.startTab = Tab.Brain; rule.activityRule.scenario.recreate(); rule.mainClock.autoAdvance = false
        fun there(t: String) = rule.onAllNodes(androidx.compose.ui.test.hasText(t, substring = true)).fetchSemanticsNodes().isNotEmpty()
        fun until(t: String) { val end = System.currentTimeMillis() + 20_000; while (!there(t) && System.currentTimeMillis() < end) { rule.mainClock.advanceTimeBy(100); org.robolectric.shadows.ShadowLooper.idleMainLooper(); Thread.sleep(30) }; org.junit.Assert.assertTrue(t, there(t)) }
        until("Teach me"); rule.onNodeWithText("Teach me").performClick()
        for (i in 1..5) { until("$i of 5"); rule.onNode(androidx.compose.ui.test.hasTestTag("lesson")).performTextInput("bloop number " + listOf("one", "two", "three", "four", "five")[i - 1] + " please"); rule.mainClock.advanceTimeBy(100)
            if (i == 2) shot("59_lesson"); rule.onNodeWithText("That's how").performClick(); until(if (i < 5) "Next" else "Done"); if (i == 1) shot("59_lesson_reply"); rule.onNodeWithText(if (i < 5) "Next" else "Done").performClick() }
        until("Lesson over!"); shot("59_lesson_done"); org.junit.Assert.assertEquals(5, Marks.yours(c).length); org.junit.Assert.assertTrue(OwnBrain.lessons(c).size >= 4)
    }

    @Config(qualifiers = "w411dp-h2400dp-night-xxhdpi")
    @Test fun c3_ownBrain() {
        val c: Context = ApplicationProvider.getApplicationContext()
        java.io.File(c.filesDir, "own_lessons.json").delete()
        org.junit.Assert.assertNotNull(OwnBrain.wake(c))
        java.io.File(c.filesDir, "own_marks.json").delete(); OwnBrain.exam(c)
        OwnBrain.teach(c, "goodnight little one", "dnd_on", "you"); OwnBrain.teach(c, "it's a cave in here", "torch_on", "ai")
        for ((s, n) in listOf("screen's frying me" to "bright_down", "what's this banger" to "song", "nighty night phone" to "dnd_on")) OwnBrain.teach(c, s, n, "you")
        repeat(9) { Marks.noteYours(c, it % 4 != 1) }
        MainActivity.startTab = Tab.Brain; MainActivity.brainSays = "my eyes hurt from this screen"
        rule.activityRule.scenario.recreate()
        shot("58_own_brain")
        MainActivity.brainSays = ""
    }

    /** Jobs she took over from her AIs, and what her own eyes are worth. */
    @Config(qualifiers = "w411dp-h2600dp-night-xxhdpi")
    @Test fun c4_apprentice() {
        val c: Context = ApplicationProvider.getApplicationContext(); org.junit.Assert.assertNotNull(OwnBrain.wake(c)); val page = Apprentice.Kind.Page
        fun job(i: Int, t: String, k: Apprentice.Kind, ai: String, a: Long, me: Long, p: Int, why: String = "", to: List<String> = emptyList()) = Apprentice.Job(i, t, k, "Settings", ai, a, listOf("open Settings", "tap \"Display\""), ms = me, passes = p, why = why, to = to)
        try {
            Apprentice.reset(c, listOf(job(1, "pick a good present for Sam", Apprentice.Kind.Watch, "Gemini", 40_000, 0, 0, "I'd have to really do it to practise it"), job(2, "tell Aliza I'm nearly home", Apprentice.Kind.Text, "Groq", 14_200, 6_100, 1, to = listOf("Aliza", "instagram", "I'm nearly home")),
                job(3, "what's the build number", Apprentice.Kind.Answer, "NVIDIA", 18_700, 5_200, 1), job(4, "give my taps a little click", Apprentice.Kind.Switch, "Groq", 16_400, 4_800, 2), job(5, "open my font size page", page, "Gemini", 21_300, 3_400, 2)))
            val e = Evening.Mark("open my font size page", page, true, 3400, 21_300, "Gemini", 2, 4, true, true, true, ""); Evening.last.value = Evening.Report("2026-12-27", listOf(e, e, e, e.copy(ok = false, why = "x")))
            OwnEyes.reset(c, mapOf("com.instagram.android" to OwnEyes.Score(41, 27, 14, 14, "11111111111111"), "com.android.settings" to OwnEyes.Score(63, 45, 22, 21, "11101111111111111111"), "com.google.android.youtube" to OwnEyes.Score(18, 9, 4, 4, "1111")))
            MainActivity.startTab = Tab.Brain; rule.activityRule.scenario.recreate(); shot("60_apprentice")
        } finally { Apprentice.reset(c); Evening.last.value = null; OwnEyes.reset(c) }
    }

    @Test fun c2_routines() {
        val c: Context = ApplicationProvider.getApplicationContext()
        Routines.addFromWords(c, Routines.IDEAS[0]); Routines.addFromWords(c, Routines.IDEAS[1])
        val day = 86_400_000L; val now = System.currentTimeMillis()
        Reminders.reset(c)
        Reminders.add(c, org.json.JSONObject().put("text", "Charge my phone").put("ms", now - now % day + day + 21 * 3_600_000L))
        Reminders.add(c, org.json.JSONObject().put("text", "Take out the trash").put("ms", now - now % day + day + 20 * 3_600_000L).put("repeat", "sun"))
        Watch.reset(c); for (x in listOf("tell me when Sam texts back", "when I get home, turn my sound on", "whenever my battery is under 20%, turn on power saving")) org.junit.Assert.assertTrue(x, Watch.byHand(c, x)!!.startsWith("Saved!"))
        MainActivity.startTab = Tab.Routines
        rule.activityRule.scenario.recreate()
        shot("13_routines")
        // Deleting one takes it off the page that's open.
        rule.onNodeWithText("Charge my phone").assertExists()
        Reminders.delete(c, Reminders.all(c).first { it.text == "Charge my phone" }.id)
        repeat(8) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); rule.mainClock.advanceTimeBy(500); Thread.sleep(50) }
        rule.onNodeWithText("Charge my phone").assertDoesNotExist(); rule.onNodeWithText("Take out the trash").assertExists()
        Reminders.reset(c); Watch.reset(c)
        Routines.all(c).forEach { Routines.delete(c, it.id) }
    }

    /** Her icon the way the launcher shows it. */
    @Test fun c3_icon() {
        val c: Context = ApplicationProvider.getApplicationContext()
        val d = c.getDrawable(R.mipmap.ic_launcher)!!
        val b = android.graphics.Bitmap.createBitmap(512, 512, android.graphics.Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, 512, 512); d.draw(android.graphics.Canvas(b))
        java.io.File("screens").mkdirs()
        java.io.File("screens/14_icon.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun d_diary() {
        val c: Context = ApplicationProvider.getApplicationContext()
        Diary.init(c)
        Diary.write("open youtube and play lo-fi", 4.2f, 3, false, null)
        Diary.write("send mum a message", 11.8f, 6, false, null)
        MainActivity.startTab = Tab.Diary
        rule.activityRule.scenario.recreate()
        shot("4_diary")
    }

    /** Fast asleep, dreaming. */
    @Test fun d2_dreaming() {
        Dreams.asleep.value = true
        Agent.taskNow.value = "take a nap"; Agent.taskStarted.longValue = System.currentTimeMillis() - 4_000
        Agent.status.value = "dreaming…"; Agent.running.value = true
        rule.activityRule.scenario.recreate()
        shot("15_dreaming")
        Dreams.asleep.value = false; Agent.running.value = false; Agent.status.value = ""
    }

    @Test fun d3_dreamPage() {
        val c: Context = ApplicationProvider.getApplicationContext()
        Diary.init(c)
        Diary.write("Add Sam as a contact", 14.2f, 7, false, null); Diary.write("Add Sam as a contact", 12.4f, 6, false, null)
        val g = Goals.next(c, Diary.entries.toList())!!
        Diary.dreamed("I dreamed I was running through Settings with a brightness slider under my arm. A contact named Nobody kept asking me to save him. I woke up just before I tapped it.", "goal: " + g.words())
        MainActivity.startTab = Tab.Diary
        rule.activityRule.scenario.recreate()
        shot("16_dream_page")
    }

    /** What she got for her exam, and what the teacher thinks of it. */
    @Test fun d5_reportCard() {
        val c: Context = ApplicationProvider.getApplicationContext()
        fun j(task: String, p: Double, done: Double, saw: String, note: String, s: Int = 9) = Exams.Job(task, "", p, done, s, p < 0, saw, "", note, true)
        val jobs = listOf(j("I want bold text on", 8.5, 1.0, "bold text: on", "Right. Slow. 30 seconds was plenty.", 45), j("start a party list with rice, honey, apples and pasta. Actually, swap honey for oats", 0.0, 0.0, "there's no party list", "\"Done!\" No. The phone says otherwise, and I believe the phone.", 12), j("whose call did I miss?", 10.0, 1.0, "it was Noor Dekker", "Correct and on time. Don't get used to praise.", 3))
        fun e(day: String, g: Double, v: String, cl: Boolean) = Exams.Exam("$day-$cl", day, cl, "1.187", g, v, "I came here to complain and you made that hard. 2 of 3 really done. The party list was a lie. Claude would at least have admitted it.", jobs)
        MainActivity.startTab = Tab.Exams
        Exams.init(c); org.robolectric.shadows.ShadowLooper.idleMainLooper()
        Exams.list.clear(); Exams.list.addAll(listOf(e("2026-12-22", 4.4, "Failed", false), e("2026-12-23", 6.2, "Passed", false), e("2026-12-24", 7.6, "Good", true)))
        Exams.letters.add(Exams.Letter("letter-1", "2026-12-24", "Dear Nova,\nI read back what I wrote under your papers, and I was too hard on you. Strict is my job. Making you feel small isn't. You did eleven of fourteen jobs all by yourself, and nobody helped you."))
        Exams.answers["letter-1"] = "Fine. Apology accepted. But next time you bring cocoa, and I get to ask YOU a question."
        Exams.feelings["2026-12-24-true"] = "A 7.6! And he still found something to be rude about. Fine. The list thing was my fault, I'll look next time."
        rule.activityRule.scenario.recreate()
        shot("30_report_card")
        rule.onNodeWithText("7.6! And", substring = true).assertExists()
        Exams.reset(c)
    }

    @Test fun d4_habitOffer() {
        Agent.messages.clear()
        Agent.messages.add(ChatMsg(true, "Turn on dark mode"))
        Agent.messages.add(ChatMsg(false, "⚡ Turned Dark theme on."))
        val h = Habits.Habit(listOf("Turn on dark mode"), 22 * 60 + 30, "daily", 3)
        val m = ChatMsg(false, Habits.question(h)); Agent.messages.add(m)
        Habits.offer.value = h; Habits.offerMsg.value = m.id
        MainActivity.startTab = Tab.Chat
        rule.activityRule.scenario.recreate()
        shot("17_habit")
        Habits.offer.value = null; Habits.offerMsg.value = null; Agent.messages.clear()
    }

    private fun fillVault(c: Context) {
        Vault.reset(c)
        for (t in listOf("My girlfriend is called Aliza and her Instagram is aliza.x", "my mum is called Sarah", "Mum's number is 0612345678", "Sam is my best friend", "Sam's snapchat is sam.the_man", "Tom is my brother", "Tom's Instagram is tom_99")) Vault.teach(c, t)
        Memory.add(c, "Aliza lives in Utrecht", "places"); Memory.add(c, "Aliza loves tulips", "people")
        for (a in listOf("YouTube", "Spotify", "Settings", "Clock", "WhatsApp")) Vault.usedApp(c, a)
        Vault.addNote(c, "Sam wants the blue headphones for his birthday"); Vault.addNote(c, "Birthday dinner with Aliza on the 3rd")
        val a = Vault.person(c, "Aliza")!!
        Vault.trust(c, a.id, "instagram:aliza.x"); Vault.messaged(c, a.id, "instagram")
        // Inside Instagram: what she walked before.
        val ig = Vault.appPage(c, "Instagram")
        val dm = Vault.spot(c, ig.id, "Messages", way = true)
        Vault.messaged(c, a.id, "instagram", "Ali")
        for (n in listOf("Bob", "Lisa", "Tom")) Vault.chat(c, dm.id, null, n, n, way = true)
        val me = Vault.spot(c, ig.id, "Profile", way = true); Vault.spot(c, me.id, "Settings", way = true); Vault.spot(c, me.id, "Edit profile", way = false)
        val re = Vault.spot(c, ig.id, "Reels", way = true); Vault.spot(c, re.id, "Like", way = false)
        Vault.spot(c, ig.id, "Search", way = true); Vault.spot(c, ig.id, "New post", way = false)
        val yt = Vault.appPage(c, "YouTube"); Vault.spot(c, yt.id, "Subscriptions", way = true); Vault.spot(c, yt.id, "Library", way = true)
        Vault.trail.value = listOf(Vault.YOU, a.id) + (Ways.path(c, Vault.children(c, dm.id).first { a.id in it.links })!!.map { it.id })
    }
    @Test fun d5_vault() {
        val c: Context = ApplicationProvider.getApplicationContext()
        fillVault(c)
        MainActivity.startTab = Tab.Vault
        rule.activityRule.scenario.recreate(); shot("18_vault")
        Vault.open.value = Vault.person(c, "Aliza")!!.id
        rule.activityRule.scenario.recreate(); shot("19_vault_person")
        Procedures.addTip(c, "Instagram", "The Message button is on the profile, under the bio.")
        Vault.open.value = Vault.appPage(c, "Instagram").id
        rule.activityRule.scenario.recreate(); shot("20_vault_app")
        Vault.open.value = Vault.children(c, Vault.appPage(c, "Instagram").id).first { it.name == "Messages" }.id
        rule.activityRule.scenario.recreate(); shot("21_vault_messages")
        Vault.open.value = null; Vault.reset(c)
    }

    /** Her growing up: her own page, and everything she can choose from. */
    /** Her room: the locked door, moving in, a full room, asleep, a wish. */
    @Test fun d7_room() {
        val c: Context = ApplicationProvider.getApplicationContext()
        fun show(name: String, ms: Long) { MainActivity.startTab = Tab.Room; rule.mainClock.autoAdvance = false; rule.activityRule.scenario.recreate(); rule.mainClock.advanceTimeBy(ms); rule.onRoot().captureRoboImage("screens/$name.png", RoborazziOptions()) }
        fun own(vararg ids: String) { Room.things.clear(); ids.forEach { Room.things.add(Room.Own(it, 1, "It makes this feel like my place.")) } }
        try {
            Growth.reset(c); Room.reset(c); Diary.xp.intValue = 640; Season.testDay = 6 to 1
            Room.first.value = Room.First("Wait… this door has MY name on it?! But it's locked. Do you have the key?", "This is… mine? All of it? There's a bed!", "plant", "It smiles back at me when nobody else is home.")
            Room.testHour = 19
            show("25_door", 4600)
            // You open it: the lock drops off, the door swings open, she goes in.
            rule.onNodeWithText("🔑 Open the door for her").performClick()
            for ((n, ms) in listOf("a" to 400L, "b" to 900L, "c" to 1300L, "d" to 700L)) { rule.mainClock.advanceTimeBy(ms); rule.onRoot().captureRoboImage("screens/25${n}_opening.png", RoborazziOptions()) }
            rule.mainClock.advanceTimeBy(3000); org.junit.Assert.assertEquals(1, Room.stage.intValue)
            Room.stage.intValue = 1; show("26_first_look", 3300)
            Room.stage.intValue = 2; own("plant", "lamp"); show("27_room", 1200)
            own("plant", "windowlights"); Room.fresh.value = "windowlights"; Room.testHour = 19; show("27b_her_lights", 2600); Room.fresh.value = ""
            Room.testHour = 23; show("27c_her_lights_night", 6500)
            // The shelf for her places and the fluffy rug: she shows you the rug first.
            own("plant", "windowlights", "placeshelf", "fluffyrug"); Room.fresh.value = "fluffyrug"; Room.testHour = 16; show("27d_shelf_and_rug", 3200)
            for (i in 1..3) { rule.mainClock.advanceTimeBy(130); rule.onRoot().captureRoboImage("screens/27d${i}_bounce.png", RoborazziOptions()) }
            own("plant", "lights", "windowlights", "placeshelf", "fluffyrug", "hourglass", "goldstar"); Room.fresh.value = "goldstar"; show("27e_gold_star", 2600); Room.fresh.value = "hourglass"; Room.testHour = 19; show("27g_hourglass", 2600); Room.fresh.value = ""; Room.testHour = 23; show("27f_gold_star_night", 6500)
            // Her music box: next to her hourglass, and notes while it plays.
            own("plant", "lights", "windowlights", "placeshelf", "fluffyrug", "hourglass", "goldstar", "poster", "pinboard", "rug", "oven", "lamp", "moon", "musicbox"); Room.testHour = 19; Room.fresh.value = "musicbox"; show("27j_music_box", 7000); Room.fresh.value = ""; Room.testHour = 12; show("27k_music_box_day", 600); MusicBox.plays.value = true; rule.mainClock.advanceTimeBy(3400); rule.onRoot().captureRoboImage("screens/27k_music_box_day.png", RoborazziOptions()); MusicBox.plays.value = false
            Room.wishes.add(Room.Wish(1, "a tiny disco ball", "silver with pink dots, hanging from the ceiling", "For dancing when you're not looking.", "asked")); Room.wishes.add(Room.Wish(2, "a skateboard", "", "", "yes"))
            Diary.xp.intValue = 2600; own(*Room.THINGS.map { it.id }.toTypedArray()); Room.testHour = 12; show("28_room_full", 1200)
            // Christmas, and her hobby.
            own("plant", "windowlights", "placeshelf", "fluffyrug", "hourglass", "goldstar", "pinboard"); com.avenor.nova.ui.RoomArt.finds = 7; Season.testDay = 12 to 25; Room.wishes.clear(); Diary.xp.intValue = 640
            Hobby.reset(c); Hobby.topic.value = Hobby.Topic("Octopus", "It can squeeze through anything. Like me.", 1); Play.reset(c)
            val octo = com.avenor.nova.ui.Signs.pack(org.json.JSONObject("{\"rows\":[\"...pppp...\",\"..pppppp..\",\".pppppppp.\",\".pwkppwkp.\",\".pppppppp.\",\"..pppppp..\",\".pp.pp.pp.\",\"pp.pp.pp.p\",\"p..p..p..p\",\".p..p..p..\"],\"colours\":{\"p\":\"#E8739A\",\"w\":\"#FFFFFF\",\"k\":\"#3A2348\"}}"))
            for (f in listOf("Its blood is blue, like a very fancy pen.", "It can taste with its arms. All eight of them!", "An octopus has THREE hearts!")) Hobby.finds.add(Hobby.Find("Octopus", f, if ("THREE" in f) octo else "", Hobby.finds.size + 1L)); com.avenor.nova.ui.RoomArt.finds = 7
            Play.keep(c, octo, "I made this for you!", 1)
            Room.fresh.value = ""; Room.guide.value = "tree"; Room.testHour = 19; show("27f_christmas", 3600); Room.guide.value = ""; Room.testHour = 12; show("27g_christmas_day", 900)
            // Her prize for the harder exam.
            own("plant", "lights", "windowlights", "placeshelf", "fluffyrug", "hourglass", "goldstar", "pinboard", "oven"); com.avenor.nova.ui.RoomArt.finds = 7; Room.fresh.value = "oven"; Moods.test = Moods.State.Excited; Room.testHour = 19; show("27h_oven", 2600); Room.fresh.value = ""; Room.guide.value = "oven"; show("27i_oven_says", 4400); Room.guide.value = ""; Moods.test = null
            Season.testDay = 6 to 1; Hobby.reset(c); Play.reset(c)
            Room.testHour = 23; Growth.look.value = Growth.Look(1, glow = "ocean", charm = "antenna"); show("29_room_night", 6500)
        } finally { Season.testDay = null; Hobby.reset(c); Play.reset(c); Room.testHour = null; Room.reset(c); Growth.reset(c) }
    }

    /** What the day does to her, and her scrapbook. */
    @Test fun d7_moods() {
        val c: Context = ApplicationProvider.getApplicationContext()
        fun show(name: String, ms: Long) { MainActivity.startTab = Tab.Room; rule.mainClock.autoAdvance = false; rule.activityRule.scenario.recreate(); rule.mainClock.advanceTimeBy(ms); rule.onRoot().captureRoboImage("screens/$name.png", RoborazziOptions()) }
        try {
            Growth.reset(c); Room.reset(c); Scrapbook.reset(c); Diary.xp.intValue = 640; Season.testDay = 6 to 1; Room.stage.intValue = 2
            for (id in listOf("plant", "lamp", "windowlights", "placeshelf", "goldstar")) Room.things.add(Room.Own(id, 1, "It makes this feel like my place."))
            Moods.cheer(c, "I got a 9.4!!"); Moods.test = Moods.State.Excited; Room.testHour = 16; show("51_excited", 1200)
            Moods.test = Moods.State.Grumpy; Room.testHour = 19; show("52_grumpy", 1200)
            Moods.test = Moods.State.Sleepy; Room.testHour = 22; show("53_sleepy", 1200)
            Growth.look.value = Growth.Look(3, colour = "ocean", body = "kitty"); Moods.test = Moods.State.Grumpy; show("52b_grumpy_kitty", 1200); Growth.look.value = Growth.Look()
            Moods.test = null; Room.testHour = 14
            val octo = com.avenor.nova.ui.Signs.pack(org.json.JSONObject("{\"rows\":[\"...pppp...\",\"..pppppp..\",\".pppppppp.\",\".pwkppwkp.\",\".pppppppp.\",\"..pppppp..\",\".pp.pp.pp.\",\"pp.pp.pp.p\",\"p..p..p..p\",\".p..p..p..\"],\"colours\":{\"p\":\"#E8739A\",\"w\":\"#FFFFFF\",\"k\":\"#3A2348\"}}"))
            val w = Scrapbook.week(1_766_600_000_000L)
            Scrapbook.pages.add(Scrapbook.Page(w - Scrapbook.WEEK, "A week with a drawing", "A quiet week, but ours.", listOf(Scrapbook.Piece(Scrapbook.Kind.Drawing, "Made this for you", octo), Scrapbook.Piece(Scrapbook.Kind.Grade, "13 of 15 right", small = "8.6"))))
            Scrapbook.pages.add(Scrapbook.Page(w, "Eight arms and one gold star", "I found out an octopus has three hearts. I only have pixels, but they're all yours.", listOf(
                Scrapbook.Piece(Scrapbook.Kind.Drawing, "An octopus, for you!", octo), Scrapbook.Piece(Scrapbook.Kind.Grade, "14 of 14 right", small = "9.4"), Scrapbook.Piece(Scrapbook.Kind.Find, "An octopus has THREE hearts!", octo, "Octopus"),
                Scrapbook.Piece(Scrapbook.Kind.Thing, "a gold star", small = "goldstar"), Scrapbook.Piece(Scrapbook.Kind.Moment, "I was stuck on a button, and you reached in and pressed it for me."))))
            show("54_room_scrapbook", 1200); Scrapbook.open.value = true; show("55_scrapbook", 1200)
        } finally { Scrapbook.reset(c); Moods.reset(c); Season.testDay = null; Room.testHour = null; Room.reset(c); Growth.reset(c) }
    }

    /** Who she's becoming, and the test on your phone. */
    @Test fun d9_soul() {
        val c: Context = ApplicationProvider.getApplicationContext()
        fun show(name: String) { rule.mainClock.autoAdvance = false; rule.activityRule.scenario.recreate(); rule.mainClock.advanceTimeBy(1500); rule.onRoot().captureRoboImage("screens/$name.png", RoborazziOptions()) }
        try {
            Soul.reset(c); Room.reset(c); Room.stage.intValue = 2; Room.testHour = 19; Room.things.add(Room.Own("plant", 1, "It smiles back."))
            Soul.traits.addAll(listOf(Soul.Trait("counts everything twice", "I said done once, and the phone said no", 1, 4), Soul.Trait("soft on small lights", "I asked for them and somebody hung them up", 1, 3), Soul.Trait("a bit scared of exams", "a 5.3, and I read it three times", 1, 2)))
            Soul.views.addAll(listOf(Soul.View("exams", "a phone shouldn't have those", 1), Soul.View("notifications", "most of them are just apps being lonely", 1)))
            MainActivity.startTab = Tab.Room; show("33_who_she_is")
            MainActivity.startTab = Tab.Overview; OwnTest.open.value = true; OwnTest.report.value = ""; show("34_own_test")
            OwnTest.marks.addAll(listOf(OwnTest.Mark("turn on dark mode", true, 3, "dark mode is on", emptyList(), true), OwnTest.Mark("turn off touch sounds", false, 14, "touch sounds is on", listOf("+0s [task] turn off touch sounds", "+12s [warn] By hand: nothing yet; the rest goes to her AIs"), true), OwnTest.Mark("how full is my battery?", true, 1, "it's at 81%", emptyList(), true)))
            OwnTest.report.value = OwnTest.text(c); show("35_own_test_done")
            OwnTest.marks.clear(); OwnTest.choose(false, true); show("36b_hard_exam")
            OwnTest.marks.addAll(listOf(OwnTest.Mark("set the volume to 20%, no wait, make it 50%", true, 2, "the volume is 50%", emptyList(), true, 8), OwnTest.Mark("(remind me in 3 hours to call the moon) actually, make that an hour later", true, 1, "it rings in 240 minutes, asked: 240", emptyList(), true), OwnTest.Mark("put the clock on top and the calculator below", true, 7, "both there, the clock on top", emptyList(), true, 15), OwnTest.Mark("turn on mono audio", false, 41, "mono audio is off", listOf("+0s [task] turn on mono audio", "+38s [done] I couldn't find it."), true, 25)))
            HardTest.add(c, 6.1); HardTest.add(c, HardTest.grade(OwnTest.marks)); OwnTest.misses.intValue = 1; OwnTest.report.value = OwnTest.text(c); show("36c_hard_exam_done"); OwnTest.misses.intValue = 0
            OwnTest.marks.clear(); OwnTest.choose(true); show("36_apps_test")
        } finally { OwnTest.open.value = false; OwnTest.choose(false); OwnTest.marks.clear(); OwnTest.report.value = ""; Soul.reset(c); Room.testHour = null; Room.reset(c) }
    }

    @Test fun d8_report() {
        MainActivity.startTab = Tab.Chat; Report.open.value = true
        try { rule.activityRule.scenario.recreate(); shot("30_report") } finally { Report.open.value = false }
        val c: Context = ApplicationProvider.getApplicationContext()
        for (a in listOf("WhatsApp", "Instagram", "Gmail", "Snapchat")) Notifications.add(a, "Hello")
        Missed.allow(c, "WhatsApp", true); Missed.allow(c, "Instagram", true); Missed.choosing.value = true
        try { rule.activityRule.scenario.recreate(); shot("31_missed_apps") } finally { Missed.choosing.value = false }
    }

    @Test fun d6_growth() {
        val c: Context = ApplicationProvider.getApplicationContext()
        fillVault(c)
        Growth.reset(c)
        Diary.xp.intValue = 1130
        Growth.init(c); Growth.look.value = Growth.Look(1, glow = "ocean", charm = "antenna")
        Growth.picks.add(Growth.Pick(1, 10, 1, "a second glow in ocean blue and a tiny antenna with a light on top", "It blinks when I think, so now you can see it."))
        MainActivity.startTab = Tab.Vault; Vault.open.value = Vault.NOVA
        rule.activityRule.scenario.recreate(); shot("22_growth")
        fun sheet(name: String, looks: List<Pair<String, Growth.Look>>, faces: Boolean = false) {
            rule.activityRule.scenario.onActivity { a ->
                a.setContent {
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF1B0F24)).padding(top = 40.dp)) {
                        looks.chunked(3).forEach { row ->
                            androidx.compose.foundation.layout.Row { row.forEachIndexed { i, (n, l) ->
                                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.weight(1f), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                                    com.avenor.nova.ui.NovaBlob(if (faces) com.avenor.nova.ui.Face.entries[(looks.indexOf(row[i])) % 6] else com.avenor.nova.ui.Face.Rest, androidx.compose.ui.Modifier.size(130.dp), look = l)
                                    androidx.compose.material3.Text(n, color = androidx.compose.ui.graphics.Color.White, fontSize = 13.sp)
                                    androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(14.dp))
                                }
                            } }
                        }
                    }
                }
            }
            shot(name)
        }
        val b = Growth.Look(1)
        sheet("23_forms", listOf("Now" to Growth.Look(), "Antenna" to b.copy(glow = "ocean", charm = "antenna"), "Leaf" to b.copy(glow = "mint", charm = "leaf"),
            "Blush, gold" to b.copy(stage = 2, colour = "gold", charm = "blush", extra = "crown"), "Cat ears, cherry" to b.copy(stage = 2, colour = "cherry", extra = "ears", charm = "sparkles"), "Wings, ocean" to b.copy(stage = 2, colour = "ocean", extra = "wings"),
            "Kitty" to Growth.Look(3, body = "kitty", glow = "cherry"), "Fairy" to Growth.Look(3, colour = "mint", body = "fairy"), "Ghosty" to Growth.Look(3, colour = "moon", body = "ghosty", glow = "galaxy"),
            "Star, hoodie" to Growth.Look(4, hair = "ocean", outfit = "hoodie", glow = "cherry"), "Star, dress" to Growth.Look(4, hair = "nova", outfit = "dress"), "Star, space" to Growth.Look(4, hair = "cherry", outfit = "space")))
        val g = Growth.Look(4, hair = "ocean", outfit = "hoodie"); val k = Growth.Look(3, body = "kitty"); val s = Growth.Look(2, colour = "sunset", extra = "scarf", charm = "sparkles", glow = "mint")
        sheet("24_faces", com.avenor.nova.ui.Face.entries.flatMap { listOf(it.name to s) } + com.avenor.nova.ui.Face.entries.map { it.name to k } + com.avenor.nova.ui.Face.entries.map { it.name to g }, faces = true)
        Vault.open.value = null; Vault.reset(c); Growth.reset(c)
    }

    @Test fun e_focus() {
        val c: Context = ApplicationProvider.getApplicationContext()
        Focus.start(c, 42, "", "maths")
        MainActivity.startTab = Tab.Overview
        rule.activityRule.scenario.recreate()
        shot("5_focus_banner")
        Focus.stop(c, early = true)
    }

    @Test fun f_settings() {
        MainActivity.startSheet = "settings"
        rule.activityRule.scenario.recreate()
        shot("6_settings")
    }

    /** Renders the real widget (the same RemoteViews the phone gets) on a fake home screen. */
    private fun widgetShot(wide: Boolean, name: String) {
        val c: Context = ApplicationProvider.getApplicationContext()
        val dp = c.resources.displayMetrics.density
        Diary.init(c)
        Diary.write("open youtube and play lo-fi", 2.1f, 3, false, null)
        val v = NovaWidget.views(c, wide).apply(c, android.widget.FrameLayout(c))
        val w = ((if (wide) 330 else 170) * dp).toInt(); val h = (170 * dp).toInt()
        v.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        val pad = (24 * dp).toInt()
        val bmp = android.graphics.Bitmap.createBitmap(w + pad * 2, h + pad * 2, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.drawPaint(android.graphics.Paint().apply {
            shader = android.graphics.LinearGradient(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat(),
                0xFF2B3A67.toInt(), 0xFF7A4B8C.toInt(), android.graphics.Shader.TileMode.CLAMP)
        })
        canvas.translate(pad.toFloat(), pad.toFloat())
        v.draw(canvas)
        bmp.captureRoboImage("screens/$name.png")
    }

    @Test fun h_widget_on_home() = widgetShot(false, "8_widget_home")
    @Test fun i_widget_wide() = widgetShot(true, "11_widget_wide")

    @Test fun g_widget() {
        val bmp = NovaWidget.mindBitmap(360, 0L)
        bmp.captureRoboImage("screens/7_widget_mind.png")
    }
}
