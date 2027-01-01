package com.avenor.nova

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.avenor.nova.ui.Face
import com.avenor.nova.ui.Ic
import com.avenor.nova.ui.Spot
import com.avenor.nova.ui.Spring
import com.avenor.nova.ui.Wall
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Calendar

/** Nova as the home screen: the wall, her three windows, the notifications, typos. And pictures of all of it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-night-xxhdpi")
class HomeTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val c: Context = ApplicationProvider.getApplicationContext()
    private fun at(h: Int, m: Int, daysAgo: Int = 0) = Calendar.getInstance().apply { set(2026, 11, 31, h, m, 0); set(Calendar.MILLISECOND, 0); add(Calendar.DAY_OF_YEAR, -daysAgo) }.timeInMillis

    @org.junit.After fun tidy() { clean(); Today.test = null; Apps.list.value = emptyList(); Apps.icons.value = emptyMap(); Agent.serviceOn.value = false }
    @Before fun clean() {
        android.provider.Settings.System.putString(c.contentResolver, android.provider.Settings.System.TIME_12_24, "24")
        HomeActivity.scene.value = Scene.Home; HomeActivity.testPicks = null; HomeActivity.testNow = null; Board.testAnswer = null; Today.test = Today(); Agent.messages.clear(); Agent.running.value = false
        NovaHome.prefs(c).edit().clear().commit(); Notifications.cards().forEach { Notifications.forget(it.id) }
        c.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putBoolean("moods", false).putBoolean(WhatsNew.KEY, true).commit(); Agent.outcome.value = null; Typos.last.value = null
    }

    // ---------- Typos ----------

    private fun f(n: String) = File("src/main/assets/brain/$n").readLines().filter { it.isNotBlank() }
    private val words by lazy { Typos.Words(f("words.txt"), f("commands.txt")) }
    private fun fix(s: String) = Typos.fix(s, words, listOf("YouTube", "Instagram", "TikTok", "Duolingo", "Clash Royale"), listOf("Aliza", "Mum", "Noor", "Sam de Vries"))

    @Test fun readsTypos() {
        val bad = listOf("tunr on teh flashligth" to "turn on the flashlight", "whats teh waether tomorow" to "whats the weather tomorrow", "set an alrm fro 7" to "set an alarm for 7", "opne instagarm" to "open instagram", "turnon the wifi" to "turn on the wifi",
            "wakeme up at 7" to "wake me up at 7", "mkae the screen birghter" to "make the screen brighter", "set the volme to 40%" to "set the volume to 40%", "tkae a screenshto" to "take a screenshot", "Tunr on drak mode" to "Turn on dark mode",
            "play despacito on yuotube" to "play despacito on youtube", "remind me to call jhon tomorow at 5" to "remind me to call jhon tomorrow at 5", "opem duolingo" to "open duolingo", "csn you turn the volume up" to "can you turn the volume up").filter { fix(it.first) != it.second }
        assertTrue(bad.joinToString("\n") { "${it.first} -> ${fix(it.first)}, not ${it.second}" }, bad.isEmpty())
    }
    @Test fun leavesYourWordsAlone() {
        // Names, the words of a message, what you search for, other languages, things that are just rare.
        val same = listOf("call mmu", "text aliza hey how ar u", "text mum that im runing late", "send \"helo wrold\" to Sam", "search red pnada", "call Jaxxon", "play lofi", "add mlik to shoping list", "zet de wekker om 7 uur", "open evernote", "start clash royale", "goodnight nova", "tell noor saying i luv yuo", "remember that sarahs birthday is on 3 mrach", "ok", "message sam: teh kids are comming")
        val bad = same.filter { fix(it) != it }
        assertTrue(bad.joinToString("\n") { "$it -> ${fix(it)}" }, bad.isEmpty())
        assertEquals("text mum that im runing late", fix("tetx mum that im runing late"))
        // Two thousand normal sentences: hardly any changes.
        val all = File("src/main/assets/brain/keep.tsv").readLines().map { it.substringAfterLast('\t') }
        val n = all.count { fix(it) != it }; println("typos: $n of ${all.size} sentences changed"); assertTrue("$n changed", n < 40)
    }
    @Test fun typosCanBeOff() {
        c.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putBoolean("typos", false).commit(); assertEquals("tunr on", Typos.fix(c, "tunr on"))
        c.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putBoolean("typos", true).commit(); assertEquals("turn on the", Typos.fix(c, "tunr on teh")); assertEquals("tunr on teh", Typos.last.value?.typed)
    }

    // ---------- Movement ----------

    @Test fun springsArrive() {
        val s = Spring(0f); s.to = 10f; var top = 0f; var n = 0
        while (s.step(1 / 60f)) { top = maxOf(top, s.x); assertTrue(++n < 200) }
        assertEquals(10f, s.x, 0f); assertTrue("a little over the edge, not a lot: $top", top in 10f..11.2f); assertTrue("$n frames", n in 25..120)
        // A new place halfway: it carries on, no jump.
        val t = Spring(0f); t.to = 10f; repeat(8) { t.step(1 / 60f) }; val was = t.x; t.to = -5f; t.step(1 / 60f); assertTrue(kotlin.math.abs(t.x - was) < 1.2f)
        // A phone that hiccups doesn't throw it off.
        val z = Spring(0f); z.to = 1f; repeat(40) { z.step(3f) }; assertEquals(1f, z.x, 0.01f)
    }
    @Test fun nothingOnTheWallJumps() {
        val w = Wall(); w.fit(892f); w.show("22:41", now = true); w.snapTo(Spot(0f, 9f, 36f)); w.step(0.016f, false); w.paint()
        fun bright() = w.rgb.map { maxOf(it shr 16 and 255, it shr 8 and 255, it and 255) }
        var before = bright(); var worst = 0; var many = 0
        for (f in 1..360) {
            if (f == 40) w.go(Spot(-9f, 19f, 24f)); if (f == 140) { w.go(Spot(5f, 10f, 26f)); w.li.to = 1f }; if (f == 240) { w.la.to = 1f; w.lvl.to = 0.6f; w.look(Face.Happy) }; if (f == 100) w.show("22:42")
            w.step(1 / 60f, false); w.paint(); val b = bright(); val jump = b.indices.count { kotlin.math.abs(b[it] - before[it]) > 150 }; many = maxOf(many, jump); worst = maxOf(worst, b.indices.maxOf { kotlin.math.abs(b[it] - before[it]) }); before = b
        }
        println("wall: biggest change of one light in a frame $worst, at most $many of ${w.rgb.size} jump"); assertTrue("$many lights jump at once", many < 40)
        val t0 = System.nanoTime(); repeat(100) { w.step(1 / 60f, false); w.paint() }; println("wall: ${(System.nanoTime() - t0) / 100_000} us a frame")
        for (h in listOf(700f, 760f, 892f, 960f)) { w.fit(h); w.paint(); assertTrue(w.rows * Wall.Q + Wall.Y0 >= h) }
    }

    // ---------- What she picks ----------

    @Test fun picksWhatYouOpenNow() {
        val now = at(22, 41)
        val opens = (1..6).map { "yt" to at(22, 30, it) } + (1..6).map { "mail" to at(9, 0, it) } + (1..2).map { "tt" to at(22, 50, it) } + (1..6).flatMap { d -> listOf("mail" to at(10, 0, d)) } + (1..9).map { "bank" to at(22, 40, it) }
        val l = Picks.apps(opens, now) { it != "bank" }
        assertEquals("yt" to "most nights", l[0]); assertEquals("tt" to "at this hour", l[1]); assertEquals("mail", l[2].first); assertEquals("you open it a lot", l[2].second)
        assertEquals("mail" to "most mornings", Picks.apps(opens, at(9, 20)) { it != "bank" }[0]); assertTrue(Picks.apps(emptyList(), now) { true }.isEmpty())
    }
    @Test fun alarmNotSetYet() {
        val asked = listOf("Set an alarm for 7" to at(22, 10, 1), "wake me at 7:00" to at(23, 0, 2), "set an alarm for 9:30" to at(22, 0, 5), "turn on dark mode" to at(22, 0, 1))
        assertEquals("Alarm 7:00", Picks.alarm(asked, at(22, 41), 0L)?.name); assertNull(Picks.alarm(asked, at(14, 0), 0L)); assertNull(Picks.alarm(asked, at(22, 41), at(7, 0, -1)))
        assertNull(Picks.alarm(asked.take(1), at(22, 41), 0L))
    }
    @Test fun stepsAsideAfterTwoFalls() {
        val now = 1_000_000_000L
        assertEquals(0, NovaHome.shaky(emptyList(), now)); assertEquals(1, NovaHome.shaky(listOf(now - 5000), now)); assertEquals(2, NovaHome.shaky(listOf(now - 90_000, now - 5000), now)); assertEquals(1, NovaHome.shaky(listOf(now - 900_000, now - 5000), now))
    }

    // ---------- Notifications ----------

    private fun note(app: String, pkg: String, who: String, text: String, time: Long, reply: Boolean = false) {
        val b = Notification.Builder(c, "x").setContentTitle(who).setContentText(text).setContentIntent(PendingIntent.getActivity(c, 1, Intent("a"), PendingIntent.FLAG_IMMUTABLE))
        if (reply) b.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Reply", PendingIntent.getBroadcast(c, 2, Intent("r"), PendingIntent.FLAG_MUTABLE)).addRemoteInput(RemoteInput.Builder("t").build()).build())
        Notifications.add(app, "$who: $text", b.build(), time, "$pkg|$who", pkg)
    }
    @Test fun clearingOnlyClearsHerWindow() {
        val now = System.currentTimeMillis()
        note("WhatsApp", "com.whatsapp", "Mum", "Are you coming?", now - 60_000, true); note("WhatsApp", "com.whatsapp", "Mum", "Hello?", now - 30_000, true); note("Instagram", "com.instagram.android", "Instagram", "sam liked your photo", now - 90_000)
        val l = Board.cards(c); assertEquals(listOf("Mum", "Instagram"), l.map { it.title }); assertEquals("Hello?", l[0].text); assertEquals(2, l[0].count); assertTrue(l[0].canReply); assertFalse(l[1].canReply)
        Board.close(c, l[0]); assertEquals(listOf("Instagram"), Board.cards(c).map { it.title })
        // Something new from the same chat brings it back.
        note("WhatsApp", "com.whatsapp", "Mum", "Okay then", now + 1000, true); assertEquals("Okay then", Board.cards(c, now + 2000)[0].text)
        Board.clear(c); assertEquals(listOf("Mum"), Board.cards(c, now + 2000).map { it.title }.distinct()); assertEquals(3, Notifications.items().count { it.app == "WhatsApp" }) // she still knows them
        val old = Notifications.cards(); assertTrue(Board.left(old, 0L, emptyMap(), now + 3 * 86_400_000L).isEmpty())
    }
    @Test fun answersOnlyWhereAllowed() {
        val now = System.currentTimeMillis(); note("WhatsApp", "com.whatsapp", "Mum", "Are you coming tomorrow?", now, true); val m = Board.cards(c)[0]
        var asked = 0; Board.testAnswer = { asked++; "{\"answers\":[\"Yes, see you then!\",\"What time?\",\"http://x.y\",\"Not tomorrow, sorry\"]}" }
        assertFalse(Board.ideas(c, m).hers); assertEquals(0, asked) // you didn't pick this app: no AI reads it
        Missed.allow(c, "WhatsApp", true); val i = Board.ideas(c, m); assertTrue(i.hers); assertEquals(listOf("Yes, see you then!", "What time?", "Not tomorrow, sorry"), i.list); assertEquals(1, asked)
        note("WhatsApp", "com.whatsapp", "Ravi", "Grandpa is in the hospital", now, true); assertTrue(Board.ideas(c, Board.cards(c).first { it.title == "Ravi" }).list.isEmpty()); assertEquals(1, asked)
        note("WhatsApp", "com.whatsapp", "Shop", "Your login code is 482913", now, true); val code = Board.cards(c).first { it.title == "Shop" }; assertFalse(Board.ideas(c, code).hers); assertEquals(1, asked); assertFalse("482913" in Board.line(c, code))
        NovaHome.set(c, "words", false); assertEquals("Something new", Board.line(c, m))
        Missed.allow(c, "WhatsApp", false)
    }

    // ---------- App pictures ----------

    @Test fun iconsInHerColours() {
        val s = 48; val white = 0xFFFFFFFF.toInt(); val red = 0xFFE02020.toInt()
        val px = IntArray(s * s) { i -> val x = i % s; val y = i / s; if (x in 16..31 && y in 16..31) white else red }; Apps.repaint(px, s)
        fun lum(c: Int) = (c shr 16 and 255) + (c shr 8 and 255) + (c and 255)
        assertTrue(lum(px[24 * s + 24]) > 500); assertTrue(lum(px[2 * s + 2]) < 80)
        // White paper with a dark drawing: the drawing is what lights up.
        val p2 = IntArray(s * s) { i -> val x = i % s; val y = i / s; if (x in 16..31 && y in 16..31) red else white }; Apps.repaint(p2, s); assertTrue(lum(p2[24 * s + 24]) > 500); assertTrue(lum(p2[2 * s + 2]) < 80)
        // See-through around it.
        val p3 = IntArray(s * s) { i -> val x = i % s; val y = i / s; if (x in 12..35 && y in 12..35) red else 0 }; Apps.repaint(p3, s); assertTrue(lum(p3[24 * s + 24]) > 300); assertTrue(lum(p3[2 * s + 2]) < 80)
    }

    // ---------- Pictures ----------

    private fun icon(seed: Int) = android.graphics.Bitmap.createBitmap(132, 132, android.graphics.Bitmap.Config.ARGB_8888).also { b -> val cv = android.graphics.Canvas(b); cv.drawColor(0xFF0B0514.toInt()); val p = android.graphics.Paint(1).apply { color = 0xFFDCC2FF.toInt(); style = android.graphics.Paint.Style.STROKE; strokeWidth = 9f }
        when (seed % 5) { 0 -> cv.drawCircle(66f, 66f, 28f, p); 1 -> cv.drawRoundRect(36f, 40f, 96f, 92f, 14f, 14f, p); 2 -> { cv.drawLine(40f, 92f, 66f, 40f, p); cv.drawLine(66f, 40f, 92f, 92f, p) }; 3 -> { cv.drawCircle(66f, 66f, 30f, p); cv.drawCircle(66f, 66f, 10f, p) }; else -> cv.drawRoundRect(44f, 34f, 88f, 98f, 20f, 20f, p) } }.asImageBitmap()
    private fun phone() {
        HomeActivity.testNow = at(22, 41); val now = at(22, 41)
        val names = "Calculator,Calendar,Camera,Chrome,Clock,Contacts,Discord,Duolingo,Gallery,Gmail,Instagram,Maps,Messages,Netflix,Nova,Phone,Play Store,Settings,Snapchat,Spotify,TikTok,WhatsApp,YouTube".split(',')
        Apps.list.value = names.mapIndexed { i, n -> Apps.App(n, "p.$n", ComponentName("p.$n", "a"), Process.myUserHandle(), icon(i)) }; Apps.icons.value = Apps.list.value.associate { it.pkg to it.icon!! }
        HomeActivity.testPicks = listOf(Picks.Pick("YouTube", "most nights", "p.YouTube"), Picks.Pick("Alarm 7:00", "not set yet", icon = Ic.clock, job = "Set an alarm for 7:00"), Picks.Pick("TikTok", "at this hour", "p.TikTok"))
        note("Instagram", "p.Instagram", "Instagram", "sam liked your photo", now - 43 * 60_000); note("WhatsApp", "p.WhatsApp", "Mum", "Are you coming for dinner tomorrow?", now - 6 * 60_000, true)
        c.packageManager.setComponentEnabledSetting(ComponentName(c, HomeActivity::class.java), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        Agent.serviceOn.value = true
    }
    private fun show(name: String, before: () -> Unit = {}, then: () -> Unit = {}) {
        phone(); before(); rule.mainClock.autoAdvance = false
        ActivityScenario.launch<HomeActivity>(Intent(c, HomeActivity::class.java)).use {
            fun go() { repeat(6) { rule.mainClock.advanceTimeBy(300); Thread.sleep(60); org.robolectric.shadows.ShadowLooper.idleMainLooper() } }
            Agent.serviceOn.value = true; go(); then(); go(); go(); rule.onRoot().captureRoboImage("screens/$name.png")
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper() // nothing left waiting for the next test
    }
    @Test fun p1_home() = show("home1_home")
    @Test fun p2_apps() = show("home2_apps") { rule.onNodeWithContentDescription("All apps").performClick() }
    @Test fun p2_find() = show("home2_find", {}) { rule.onNodeWithContentDescription("All apps").performClick(); rule.mainClock.advanceTimeBy(900); rule.onNodeWithContentDescription("Find an app").performTextInput("sp"); }
    @Test fun p3_message() = show("home3_message", { Missed.allow(c, "WhatsApp", true); Board.testAnswer = { "{\"answers\":[\"Yes, see you then!\",\"What time?\",\"Not tomorrow, sorry\"]}" } }) { rule.onNodeWithContentDescription("Mum: WhatsApp").performClick() }
    @Test fun p4_talk() = show("home4_talk") { rule.onNodeWithContentDescription("Talk to Nova").performClick(); rule.mainClock.advanceTimeBy(500); rule.onNodeWithContentDescription("Message to Nova").performTextInput("wake me at 7 and play lo-fi") }
    @Test fun p5_work() = show("home5_work", { Agent.taskNow.value = "Wake me at 7, play lo-fi"; Agent.planSteps.value = listOf("Alarm set for 7:00", "Opened YouTube", "Picking a video", "Play it"); Agent.planAt.value = 2; Agent.taskStarted.value = System.currentTimeMillis() - 6000; Agent.running.value = true }) .also { Agent.running.value = false; Agent.planSteps.value = emptyList() }
    @Test fun p6_answer() = show("home6_answer") { rule.onNodeWithContentDescription("Talk to Nova").performClick(); rule.mainClock.advanceTimeBy(500); Agent.messages.add(ChatMsg(true, "What's the weather tomorrow?")); Agent.messages.add(ChatMsg(false, "Cold and dry tomorrow: 4° in the morning, 7° in the afternoon. Hardly any wind, and no rain until **Saturday**. You won't need an umbrella for dinner at your mum's.")) }
    @Test fun p7_menu() = show("home7_menu") { HomeActivity.scene.value = Scene.Menu }
    @Test fun p8_quiet() = show("home8_quiet", { Notifications.cards().forEach { Notifications.forget(it.id) } })
    @Config(qualifiers = "w411dp-h731dp-night-xhdpi")
    @Test fun p9_short() = show("home9_short")

    // ---------- In front of the lock ----------

    private fun lock(name: String, before: () -> Unit = {}, then: () -> Unit = {}) {
        phone(); before(); rule.mainClock.autoAdvance = false
        org.robolectric.Shadows.shadowOf(c.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true)
        ActivityScenario.launch<LockActivity>(Intent(c, LockActivity::class.java)).use {
            fun go() { repeat(6) { rule.mainClock.advanceTimeBy(300); Thread.sleep(60); org.robolectric.shadows.ShadowLooper.idleMainLooper() } }
            go(); then(); go(); go(); rule.onRoot().captureRoboImage("screens/$name.png")
        }
        org.robolectric.Shadows.shadowOf(c.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(false)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
    }
    @Test fun q1_lock() = lock("lock1") { rule.onNodeWithContentDescription("Mum: WhatsApp. Unlock to read it.").assertExists(); rule.onAllNodes(androidx.compose.ui.test.hasText("dinner", substring = true)).assertCountEquals(0) }
    @Test fun q2_lockQuiet() = lock("lock2_quiet", { Notifications.cards().forEach { Notifications.forget(it.id) } })
    @Config(qualifiers = "w411dp-h731dp-night-xhdpi")
    @Test fun q3_lockShort() = lock("lock3_short")
    @Test fun lockShowsWhoNeverWhat() {
        val now = at(22, 41)
        note("WhatsApp", "p.WhatsApp", "Mum", "Are you coming for dinner tomorrow?", now, true); note("News", "p.News", "Big storm on the way", "Stay inside", now); note("WhatsApp", "p.WhatsApp", "Sam", "your code is 482913", now, true)
        val l = LockScreen.lines(c, Board.cards(c, now + 1000)); assertEquals(3, l.size)
        assertEquals(setOf("Mum", "News", "WhatsApp"), l.map { it.title }.toSet())
        assertTrue(l.joinToString { it.sub }, l.none { "dinner" in it.sub || "482913" in it.sub || "storm" in it.sub.lowercase() })
        android.provider.Settings.Secure.putInt(c.contentResolver, "lock_screen_allow_private_notifications", 0)
        assertTrue(LockScreen.lines(c, Board.cards(c, now + 1000)).none { it.title == "Mum" })
        android.provider.Settings.Secure.putInt(c.contentResolver, "lock_screen_show_notifications", 0)
        assertTrue(LockScreen.lines(c, Board.cards(c, now + 1000)).isEmpty())
    }
    @Test fun lockedOnlyDoesHarmlessThings() {
        for (t in listOf("what time is it", "Nova, what time is it?", "what's the time", "what day is it", "what's the date today")) assertEquals(t, LockScreen.Free.Time, LockScreen.free(t))
        for (t in listOf("how much battery do I have left?", "how's my battery", "battery")) assertEquals(t, LockScreen.Free.Battery, LockScreen.free(t))
        for (t in listOf("turn on the flashlight", "flashlight on", "turn the torch on please", "hey nova, turn on my flashlight")) assertEquals(t, LockScreen.Free.LightOn, LockScreen.free(t))
        assertEquals(LockScreen.Free.LightOff, LockScreen.free("turn off the flashlight"))
        for (t in listOf("read my messages", "what's on my calendar today", "call mum", "text Sam hi", "turn on the flashlight and read my messages", "what time is my appointment", "what time is it in Tokyo and who texted me", "open instagram", "what did I miss", "turn off the alarm", "delete my photos", "flashlight", "")) assertEquals(t, null, LockScreen.free(t))
    }
    @Test fun herNameHasToStay() {
        fun heard(vararg s: String, end: String = ""): Int { val n = WakeService.Name(); return s.count { n.heard(it, false) } + (if (n.heard(end, true)) 1 else 0) }
        assertEquals(1, heard("hey", "hey nova", "hey nova", "hey nova", "hey nova", end = "")); assertEquals(1, heard("hey nova", end = "hey nova"))
        assertEquals(0, heard("no", "nova", "no way", "over", end = "over")); assertEquals(0, heard("nova", "nova", "now", end = "now")); assertEquals(0, heard(end = "[unk]"))
    }
}
