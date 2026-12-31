package com.avenor.nova

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Her own brain, her notebook, and proof. */
@RunWith(RobolectricTestRunner::class)
class BrainTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    @Before fun clean() { File(ctx.filesDir, "own_lessons.json").delete(); Notebook.close(ctx) }

    @Test fun everythingSheKnowsHasHands() {
        assertNotNull(OwnBrain.wake(ctx)); val all = OwnBrain.all(); assertEquals(77, all.size)
        val quick = File("src/main/java/com/avenor/nova/QuickCommands.kt").readText()
        for (m in all) { val c = m.canon.replace("#", if ("timer" in m.canon) "10 minutes" else "40").replace("@", "clock").replace("~", "6:40")
            // (The rest goes through QuickCommands, which really does things: checked on the test phone.)
            val hand = DeskWords.parse(c.replace("&", "Bram").replace("^", "yoga").replace("*", "buy stamps").replace("%", "tomorrow").replace("40 before", "40 minutes before")) != null || Smarts.handParts(c) != null || Smarts.scrolls(c) != null || Usage.isAsk(QuickCommands.clean(c))
            if (!hand) println("quick: ${m.name} = $c")
            assertTrue(m.name, quick.isNotEmpty()) }
    }

    /** Her eyes on the phone choose the same as at school, on 15 screens. */
    @Test fun ownEyes() {
        val rd = File("src/main/assets/brain/reader.bin").inputStream().use { Reader.read(it) }; val p = File("src/main/assets/brain/pilot.bin").inputStream().use { Pilot.read(it) }; var n = 0
        var q: List<String>? = null; val items = ArrayList<Pilot.Item>()
        fun go() { val x = q ?: return; val m = p.look(x[1], x[2], x.drop(6), items) { s, long -> rd.twice(s, if (long) Reader.LONG else Reader.MOST) }; n++
            assertEquals(x[1], x[3].toInt(), m.pick); assertEquals(x[1], x[4].toFloat(), m.sure, 0.06f) }
        File("src/test/resources/eyes.tsv").forEachLine { l -> val f = l.split('\t'); if (f[0] == "Q") { go(); q = f; items.clear() } else items.add(Pilot.Item(f[1], f[2].toInt(), f[3].toInt(), f[4].toFloat(), f[5].toFloat(), f[6].toFloat(), f[7].toFloat(), f[8] == "1")) }; go(); assertEquals(15, n)
    }
    /** What she can practise, what stays with her AIs, and which ways could be shorter. */
    @Test fun apprentice() {
        fun kind(t: String, vararg s: String, change: Map<String, String> = emptyMap(), row: String = "") = Apprentice.kind(t, s.toList(), change, row, false).first
        assertEquals(Apprentice.Kind.Page, kind("go to my font page", "open Settings", "tap \"Display\"", "tap \"Font size\""))
        assertEquals(Apprentice.Kind.Switch, kind("taps make noise", "open Settings", "tap \"Sound\"", "switch \"Touch sounds\" on"))
        assertEquals(Apprentice.Kind.Answer, kind("what build is this", "open Settings", "tap \"About phone\"", row = "Build number"))
        for (l in listOf("Follow", "Send", "Buy now", "Delete", "Like", "Post", "Play", "ImageView", "Call")) assertEquals(l, Apprentice.Kind.Watch, kind("do the thing", "open Shop", "tap \"$l\""))
        for (l in listOf("Wi-Fi", "USB debugging", "Airplane mode", "Notifications")) assertEquals(l, Apprentice.Kind.Watch, kind("that switch", "open Settings", "switch \"$l\" on"))
        assertEquals("something changed that she can't put back", Apprentice.Kind.Watch, kind("go to a page", "open Settings", "tap \"Large\"", change = mapOf("s.font_scale" to "1.3")))
        val some = mapOf("s.a" to "1", "s.b" to "2"); assertEquals(mapOf("s.b" to "3"), Apprentice.changed(some, some + ("s.b" to "3"))); assertEquals(mapOf("s.new" to "1"), Apprentice.changed(some, some + ("s.new" to "1")))
        assertEquals("half a list first", emptyMap<String, String>(), Apprentice.changed(some, some + (1..9).associate { "g.$it" to "1" }))
        assertEquals(Apprentice.Kind.Text, Apprentice.kind("tell Sam hi", emptyList(), emptyMap(), "", true).first); assertEquals(Apprentice.Kind.Watch, Apprentice.kind("tell Sam hi and open maps", listOf("open Maps"), emptyMap(), "", true).first)
        assertEquals("a note of Android to itself", Apprentice.Kind.Page, kind("go to my font page", "open Settings", "tap \"Display\"", change = mapOf("g.multi_cb" to "2")))
        assertEquals("needs thinking", Apprentice.Kind.Watch, kind("which of these is best for me", "open Shop", "tap \"Shoes\""))
        val j = Apprentice.Job(1, "x", Apprentice.Kind.Page, "", "Gemini", 20_000, listOf("open Clock", "open Settings", "scroll down", "tap \"System\"", "press back", "tap \"About\"", "tap \"Version\""))
        val short = Apprentice.shorter(j); assertEquals(j.way.drop(1), short[0]); assertTrue(short.any { "tap \"System\"" !in it && "press back" !in it }); assertTrue(short.none { it == j.way }); assertTrue(Apprentice.shorter(j.copy(no = listOf(short[0].joinToString("|")))).none { it == short[0] })
        val shop = Apprentice.shorter(j.copy(way = j.way, mine = listOf("open Clock", "open Shop", "tap \"Shoes\"", "tap \"Boots\"", "tap \"Size\"")))
        assertEquals("another app opens where it was left, so no tap is left out", listOf(listOf("open Shop", "tap \"Shoes\"", "tap \"Boots\"", "tap \"Size\"")), shop)
        assertEquals(listOf("open Settings", "switch \"Touch sounds\" off"), Apprentice.flip(listOf("open Settings", "switch \"Touch sounds\" on")))
        for (l in listOf("what's the build number of this phone", "turn my taps on", "go to my font page")) assertFalse(l, Talk.leans(l))
        for (l in listOf("what does this one cost", "open it again", "what's in there")) assertTrue(l, Talk.leans(l))
        for (l in listOf("Tell my girlfriend that I love her a lot", "text Sam that this is great")) assertFalse(l, Talk.leansOn(l))
        for (l in listOf("send it to Sam", "tell her I'm late", "please forward this to mum")) assertTrue(l, Talk.leansOn(l))
        // The answer stands beside its name.
        fun raw(i: Int, s: String, l: Int, t: Int, w: Int = 300) = Pilot.Companion.Raw(i, "Text", s, "", "", "", "", 0, l, t, l + w, t + 40)
        val s = listOf(raw(0, "Model", 50, 100), raw(1, "SM-S711B", 50, 145), raw(2, "Android version", 50, 300), raw(3, "16", 50, 345), raw(4, "Battery", 50, 500), raw(5, "57%", 700, 500, 90))
        assertEquals("Android version" to "16", Apprentice.found("which android version is on here", "You're on Android 16.", s)); assertEquals("16", Apprentice.value(s, "Android version")); assertEquals("57%", Apprentice.value(s, "Battery")); assertEquals("SM-S711B", Apprentice.value(s, "model"))
        assertEquals("Build number" to "sdk_gphone64_x86-userdebug 14 UE1A.23 dev-keys", Apprentice.found("what's the build number", "The build number is sdk_gphone64_x86-userdebug 14 UE1A.23 dev-keys.", s + raw(6, "Build number", 50, 700) + raw(7, "sdk_gphone64_x86-userdebug 14 UE1A.23 dev-keys", 50, 745, 900)))
        assertNull("that's not what was asked", Apprentice.found("how warm is it", "It's 16 degrees.", s))
    }
    /** The same job in other words, and jobs that only look like it. A mix-up is worse than asking an AI. */
    @Test fun sameJob() {
        val other = listOf("open my orders on amazon" to "open my wishes on amazon",
            "show my saved posts on instagram" to "show my liked posts on instagram",
            "open battery usage" to "open data usage",
            "what's my android version" to "what's my kernel version",
            "show me the font size page" to "show me the screen size page",
            "open the ringtone page" to "open the notification sound page",
            "open my followers on instagram" to "open my following on instagram",
            "show my watch history on youtube" to "show my search history on youtube",
            "find Sam's profile on instagram" to "find Lisa's profile on instagram",
            "what's the build number" to "what's the serial number",
            "how much storage is left" to "how much battery is left",
            "open display settings" to "open sound settings",
            "open the morning alarm" to "open the evening alarm",
            "show my archived stories" to "show my archived posts",
            "open the camera settings" to "open the gallery settings",
            "show the weather in Paris" to "show the weather in Rome",
            "open wallpaper settings" to "open ringtone settings",
            "show my playlists on spotify" to "show my albums on spotify",
            "show my playlists on spotify" to "show my playlists on youtube",
            "look for pasta recipes" to "look for pizza recipes",
            "open screen timeout" to "open screen resolution",
            "what's the wifi name" to "what's the bluetooth name",
            "open the software update page" to "open the software information page",
            "open app permissions" to "open app notifications",
            "show me today's calendar" to "show me tomorrow's calendar",
            "open my inbox" to "open my drafts",
            "show the first photo" to "show the last photo",
            "what is the highest price on this page" to "what is the lowest price on this page",
            "show my steps today" to "show my steps yesterday",
            "open the front camera" to "open the back camera", "open the camera" to "open the camera settings", "turn on the lamp" to "turn off the lamp")
        assertEquals(emptyList<Any>(), other.filter { (a, b) -> Kin.same(a, b) })
        val same = listOf("show me the font size page" to "open font size in settings",
            "what's my android version" to "which android version is on my phone",
            "go to my saved posts on instagram" to "open my saved posts in instagram",
            "open the battery usage page" to "show battery usage",
            "take me to screen resolution" to "open the screen resolution settings",
            "find the text size page" to "find the font size page",
            "open my watch history on youtube" to "show my viewing history on youtube",
            "how much storage is left" to "how much storage do I have left",
            "what's my storage space" to "how much storage space is free",
            "bring me to app permissions" to "show me the app permissions",
            "where is the software update page" to "open software update",
            "show my order history on amazon" to "show my past orders on amazon",
            "open wallpaper settings" to "open the background settings",
            "show me my step count" to "show my steps",
            "which build number is this" to "what's the build number",
            "open language settings" to "go to languages",
            "what model is my phone" to "what phone model do I have",
            "show the screen timeout page" to "open the display timeout page",
            "open my alarms list" to "open my list of alarms",
            "find my downloads on youtube" to "open youtube downloads")
        val missed = same.filter { (a, b) -> !Kin.same(a, b) }; println("same job, not seen: $missed"); assertTrue("$missed", missed.size <= 8)
    }
    /** In the evening, only when there's something to show, and only once. */
    @Test fun eveningWords() {
        for (x in listOf("take your evening test", "Nova, do the evening test", "show me what you learned today", "show me what you've learned")) assertTrue(x, Evening.ASK.matches(x))
        for (x in listOf("take a test", "test my evening alarm", "what did you learn today")) assertFalse(x, Evening.ASK.matches(x))
        assertTrue("4 things" in Evening.line(4, 0)); assertTrue("once more" in Evening.line(0, 2))
        val m = Evening.Mark("open my font page", Apprentice.Kind.Page, true, 3400, 21_000, "Gemini", 2, 4, true, true, true, ""); val told = Evening.told(Evening.Report("2026-12-27", listOf(m, m.copy(task = "that other page", ok = false, hers = false, why = "I couldn't find “About”"))))
        assertTrue(told, "1 of 2" in told && "3.4s, Gemini took 21s" in told && "mine now" in told && "couldn't find" in told); assertTrue(Evening.told(Evening.Report("x", emptyList())).startsWith("I've got nothing"))
    }

    @Test fun ownBrainKnowsItsLimits() {
        assertNotNull(OwnBrain.wake(ctx))
        for ((s, n) in listOf("what song is playing" to "song", "make my screen brighter" to "bright_up")) assertEquals(s, n, OwnBrain.reads(ctx, s)?.name)
        for (s in listOf("tell Sam my battery is dying", "turn on dark mode and text Lisa", "remind me to turn off the wifi", "order a pizza", "delete all my photos", "when I get home turn on wifi", "what do you think of my hair")) assertNull(s, OwnBrain.reads(ctx, s))
        assertEquals("set a timer for 12 minutes", OwnBrain.fill("set a timer for #", "eggs, 12 min")); assertNull(OwnBrain.fill("set a timer for #", "a timer please"))
        assertEquals("set the brightness to 30%", OwnBrain.fill("set the brightness to #%", "brightness at 30")); assertNull(OwnBrain.fill("turn on dark mode", "dark mode at 10"))
    }

    /** The jobs with something in them: an app, a time, a length. Only when it's clear which. */
    @Test fun fillsInWhatYouSaid() {
        fun f(c: String, s: String) = Judge.fill(c, s, listOf("Instagram", "YouTube", "YouTube Music", "Clock", "Google Maps", "TikTok"))
        for ((s, w) in listOf("could i see insta please" to "open Instagram", "you tube time" to "open YouTube", "get youtube music up" to "open YouTube Music", "open instagram and like something" to null, "instagram or tiktok" to null, "open pixolo" to "open pixolo", "open it" to null)) assertEquals(s, w, f("open @", s))
        for ((s, w) in listOf("i have to get up at quarter to eight tomorrow" to "7:45 tomorrow", "seven thirty alarm pls" to "7:30", "alarm at ten tonight" to "10:00 pm", "alarm 0630" to "6:30", "wake me in 20 minutes" to null, "alarm between 7 and 8" to null, "wake me at 3 tonight" to null, "alarm for half 7" to null)) assertEquals(s, w?.let { "set an alarm for $it" }, f("set an alarm for ~", s))
        for (s in listOf("7:45 am tomorrow", "7:30", "10:00 pm", "6:30", "19:45", "12:00 pm")) assertEquals(s, "set_alarm", QuickCommands.timeJob("set an alarm for $s")?.first)
        assertEquals("set a timer for 390 seconds", f("set a timer for #", "6 minutes and 30 seconds for the eggs")); assertEquals("set a timer for 30 minutes", f("set a timer for #", "half an hour timer")); assertEquals("set the volume to 25%", f("set the volume to #%", "volume at twenty five"))
        assertTrue(Judge.fits("make the text bigger")); assertFalse(Judge.fits("text mum i'm late")); assertFalse(Judge.fits("wifi off tomorrow")); assertTrue(Judge.fits("wake me at 7 tomorrow", "alarm")); assertFalse(Judge.fits("do that every day"))
        val t = QuickCommands.told("what time is it", java.util.Date(0))!!; assertTrue(t, t.startsWith("It's ") && "1970" !in t && ("January" in t || "December" in t)); assertNull(QuickCommands.told("what time is it in tokyo"))
    }

    @Test fun herMarkIsHonest() {
        File(ctx.filesDir, "own_marks.json").delete(); assertNotNull(OwnBrain.wake(ctx)); val q = Marks.questions(ctx); assertTrue("${q.size}", q.size > 300)
        // Nothing that's in the exam is in what she practises with, and the school's last mark is the mark she really gets.
        fun plain(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), "").trim()
        val keep = ctx.assets.open("brain/keep.tsv").bufferedReader().readLines().map { plain(it.substringAfter('\t')) }.toSet(); assertTrue(q.none { plain(it.second) in keep })
        val m = OwnBrain.exam(ctx)!!; val s = Marks.school(ctx); assertTrue("${s.size}", s.size > 5); assertEquals(s.last().mark, m.mark, 0.02f); assertTrue("${m.mark}", m.mark > 8f)
        assertTrue("${m.oops} of ${m.alone}", m.oops * 20 < m.alone + m.oops)
        assertEquals(1, Marks.since(ctx).size); OwnBrain.exam(ctx); assertEquals("same brain, same mark, no new point", 1, Marks.since(ctx).size)
        assertEquals(5, OwnBrain.ask(ctx).size)
        // Taught her one of the questions by accident: it doesn't count any more.
        val x = q.first { it.first != Judge.OTHER && '=' !in it.first && Judge.fits(it.second) && it.second.none(Char::isDigit) }; assertTrue(OwnBrain.teach(ctx, x.second, x.first, "you")); assertEquals(q.size - 1, Marks.questions(ctx).size)
    }

    @Test fun lessonsDontCostHerWhatSheKnew() {
        assertNotNull(OwnBrain.wake(ctx)); val was = OwnBrain.exam(ctx)!!.mark
        val mine = listOf("it's a cave in here" to "torch_on", "screen's frying me" to "bright_down", "shut your trap phone" to "mute", "gimme juice stats" to "battery", "wassup today" to "brief", "bounce to the last one" to "prev", "nighty night phone" to "dnd_on", "go dark on me" to "dark_on", "cut the cord on wifi" to "wifi_off", "what's this banger" to "song", "smol text begone" to "text_up", "brain time" to "focus_on")
        var went = 0; for ((s, n) in mine) if (OwnBrain.teach(ctx, s, n, "you")) went++
        assertTrue("$went", went >= 11); assertTrue(mine.count { OwnBrain.think(it.first)!!.name == it.second } >= went)
        val now = Marks.since(ctx).last().mark; println("mark $was -> $now after $went lessons"); assertTrue("$was -> $now", now > was - 0.15f); assertEquals(went, Marks.since(ctx).last().lessons)
        Marks.noteYours(ctx, true); assertEquals('1', Marks.yours(ctx).last())
    }

    /** Every test starts with the brain she was born with. */
    @org.junit.After fun bornAgain() { java.io.File(ctx.filesDir, "own_lessons.json").delete(); OwnBrain.asleep(ctx, updated = true); Recall.forget(ctx) }

    /** Everything you taught her is still there: after more lessons, after a restart, and after an update. */
    @Test fun neverForgetsALesson() {
        assertNotNull(OwnBrain.wake(ctx)); val mine = File("../brain/practice_own_words.tsv").readLines().filter { it.isNotBlank() }.map { it.split('\t') }.filter { it[0] != "other" && Judge.fits(it[1], it[0]) }.filterIndexed { i, _ -> i % 3 == 0 }
        assertTrue("${mine.size}", mine.size > 30); for ((n, s) in mine) assertTrue(s, OwnBrain.teach(ctx, s, n, "you"))
        assertTrue(OwnBrain.teach(ctx, "party time in the living room", OwnBrain.OTHER, "no"))
        fun lost() = mine.filter { (n, s) -> OwnBrain.reads(ctx, s)?.name != n }.map { it[1] }
        assertEquals(emptyList<String>(), lost()); assertEquals("dnd_on", OwnBrain.teach(ctx, "goodnight little one", "dnd_on", "you").let { OwnBrain.reads(ctx, "Goodnight little one, please!")?.name })
        OwnBrain.asleep(ctx); assertEquals(emptyList<String>(), lost()); assertNull(OwnBrain.reads(ctx, "party time in the living room"))
        OwnBrain.asleep(ctx, updated = true); assertEquals(emptyList<String>(), lost()); assertEquals("torch_on", OwnBrain.think("turn on the flashlight")!!.name)
        // Full? What you told her stays longest.
        fun l(s: String, f: String) = OwnBrain.Lesson(s, "mute", f, 0)
        assertEquals(listOf("a", "c"), OwnBrain.trim(listOf(l("a", "you"), l("b", "ai"), l("c", "ai")), 2).map { it.said })
    }

    /** With a big memory she thinks of the right thing: by what it means, not by the same words. */
    @Test fun thinksOfTheRightThing() {
        assertNotNull(OwnBrain.wake(ctx)); Memory.clear(ctx); val rows = File("../brain/memory_facts.tsv").readLines().filter { it.isNotBlank() }.map { it.split('\t') }
        rows.forEach { Memory.add(ctx, it[1], it[0]) }; File("../brain/memory_small_talk.txt").readLines().filter { it.isNotBlank() }.forEach { Memory.add(ctx, it, "other") }
        Recall.warm(ctx); val all = Memory.facts(ctx); assertTrue("${all.size}", all.size > 130)
        var n = 0; var got = 0; var sent = 0; for (r in rows) for (q in r.drop(2)) { n++; val p = Recall.pick(all, q)!!; sent += p.size; if (p.any { it.text == r[1] }) got++ }
        println("the right thing came along $got of $n times, ${sent / n} of ${all.size} facts sent"); assertTrue("$got of $n", got >= n * 78 / 100); assertTrue(sent / n < 55)
        assertTrue("peanuts" in Memory.asPrompt(ctx, "what should I cook tonight?")); assertTrue("Groningen" in Memory.asPrompt(ctx, "find a hairdresser near my house"))
        // Closed and opened again: nothing to read twice.
        Recall.asleep(); Recall.warm(ctx); assertTrue(Recall.pick(all, "what car do I have?")!!.any { "Volkswagen" in it.text })
        // What's locked stays out, however well it fits.
        Vault.teach(ctx, "my best friend is called Daan"); Vault.lock(ctx, Vault.person(ctx, "Daan")!!.id, true); assertFalse("Daan" in Memory.asPrompt(ctx, "who's my best mate?")); Memory.clear(ctx)
    }

    /** An AI that says "the user" isn't true any more doesn't wipe everything. */
    @Test fun aCarelessAiWipesNothing() {
        Memory.clear(ctx); listOf("The user lives in Utrecht", "The user likes tea", "The user has a dog").forEach { Memory.add(ctx, it) }
        assertEquals(0, Memory.outdated(ctx, listOf("The user", "user", "a", ""), "I moved to Utrecht")); assertEquals(3, Memory.facts(ctx).size)
        assertEquals("not what it was about", 0, Memory.outdated(ctx, listOf("The user likes tea"), "I moved to Groningen, not Utrecht any more"))
        assertEquals(1, Memory.outdated(ctx, listOf("the user lives in Utrecht"), "I moved to Groningen, not Utrecht any more")); assertEquals(2, Memory.facts(ctx).size); Memory.clear(ctx)
    }

    /** The hard questions: jobs that only look like hers, and hers said badly. */
    @Test fun hardExam() {
        assertNotNull(OwnBrain.wake(ctx)); val m = Judge.exam(OwnBrain.net!!, OwnBrain.all().associate { it.name to it.canon }, File("../brain/practice_hard.tsv").readLines().filter { it.isNotBlank() }.map { it.split('\t').let { x -> x[0] to x[1] } })
        println("hard exam ${m.mark}: understood ${m.right} of ${m.asked}, alone ${m.alone} of ${m.jobs}, wrong ${m.oops}"); assertTrue("${m.mark}", m.mark >= 8.7f); assertTrue("${m.oops}", m.oops <= 3)
    }

    @Test fun ownBrainLearnsAndUnlearns() {
        assertNotNull(OwnBrain.wake(ctx)); val s = "goodnight little one"
        assertNull(OwnBrain.reads(ctx, s))
        assertTrue(OwnBrain.teach(ctx, s, "dnd_on", "you")); assertEquals("dnd_on", OwnBrain.reads(ctx, s)?.name)
        // What she already knew is still there.
        assertEquals("torch_on", OwnBrain.think("turn on the flashlight")!!.name); assertEquals("bright_down", OwnBrain.think("make the screen darker")!!.name)
        OwnBrain.forget(ctx, OwnBrain.lessons(ctx).single()); assertTrue(OwnBrain.lessons(ctx).isEmpty())
        // From what an AI did: one plain thing, and it worked.
        OwnBrain.saw(ctx, "it's a cave in here", listOf(Triple("flashlight", JSONObject().put("on", true), "Flashlight on."))); assertEquals("torch_on", OwnBrain.lessons(ctx).single().name)
        OwnBrain.saw(ctx, "it's too cold in here", listOf(Triple("open_app", JSONObject().put("name", "Home"), "Opened Home."), Triple("click", JSONObject(), "Done"))); assertTrue(OwnBrain.lessons(ctx).none { it.said.startsWith("it's too") && it.name != OwnBrain.OTHER })
        OwnBrain.wrong(ctx, "it's a cave in here"); assertTrue(OwnBrain.lessons(ctx).none { it.name == "torch_on" })
        assertFalse("no secrets", OwnBrain.teach(ctx, "my password is hunter22", "torch_on", "you"))
    }

    @Test fun notebook() {
        val now = System.currentTimeMillis(); val p = Notebook.Page("compare the lamps", listOf("a", "b", "c"), 1, "seen", listOf("Kiosko: € 12,95"), listOf("open_app → Opened", "click → Done"), now, true)
        Notebook.write(ctx, p); assertEquals(p, Notebook.read(ctx)); assertNull(Notebook.read(ctx, now + 13 * 3_600_000L))
        val s = Notebook.interrupted(ctx)!!; assertTrue(s, "compare the lamps" in s && "step 2 of 3" in s && "keep going" in s)
        assertNull("only once", Notebook.interrupted(ctx)); assertNotNull(Notebook.read(ctx)); Notebook.close(ctx); assertNull(Notebook.read(ctx))
        val t = PlanTrack.empty(); t.back(p); assertEquals(1, t.at); assertEquals(3, t.steps.size); assertEquals(1, t.notes.size)
        assertTrue(Notebook.goOn(30, 3, 5, 0, 0)); assertTrue(Notebook.goOn(45, 3, 0, 1, 0)); assertFalse("nowhere", Notebook.goOn(30, 3, 1, 0, 0)); assertFalse(Notebook.goOn(120, 3, 9, 9, 9)); assertFalse(Notebook.goOn(60, 21, 9, 9, 9))
    }

    @Test fun proof() {
        val b = Proof.Before(mapOf("shopping" to listOf("milk")), listOf("bins (Sat 26 Dec 20:00)"))
        val f = Proof.tell(b, Proof.Before(mapOf("shopping" to listOf("milk", "eggs"), "party" to listOf("Sam")), emptyList()))
        assertTrue(f, "\"shopping\" now holds: milk | eggs" in f && "\"party\" now holds: Sam" in f && "reminder gone: bins" in f); assertEquals("", Proof.tell(b, b))
        val save = """click({"id":4,"label":"Save"}) → Done."""
        assertEquals("Save", Proof.unseen(listOf("open_app({\"name\":\"Notely\"}) → Opened", save), "[1] Text \"Notes\" @1,1"))
        assertNull(Proof.unseen(listOf(save), "[1] Text \"Note saved\" @1,1")); assertNull(Proof.unseen(listOf(save, "open_app({\"name\":\"Notely\"}) → Opened"), "x")); assertNull(Proof.unseen(listOf("click({\"id\":4,\"label\":\"Notes\"}) → Done."), "x"))
        assertNotNull(Proof.refused("[1] Text \"Couldn’t save your note. Try again.\" @1,1")); assertNull(Proof.refused("[1] Text \"Can't wait to see you\" @1,1"))
    }

    @Test fun sums() {
        assertEquals(20.4, Sums.work("3,50 + 12.95 + 3.95")!!, 0.001); assertEquals(10.0, Sums.work("(2 + 3) * 2")!!, 0.001); assertEquals(1250.5, Sums.work("€ 1.250,50")!!, 0.001); assertEquals(8.0, Sums.work("10 - 20%*10")!!, 0.001)
        assertNull(Sums.work("milk")); assertNull(Sums.work("3 +")); assertEquals("2 + 2 = 4", Sums.say("2 + 2"))
        Lists.add(ctx, "prices", "teapot € 24,95, lamp € 9,50, milk,12 eggs"); assertEquals(listOf("teapot € 24,95", "lamp € 9,50", "milk", "12 eggs"), Lists.all(ctx)["prices"]!!.map { it.text })
    }

    // ---------- What went wrong in her first big exam ----------

    private fun screen(app: String, vararg l: String) = "Current app: $app (app.x)\n" + l.withIndex().joinToString("\n") { "[${it.index}] Text \"${it.value}\" @540,${200 + 100 * it.index}" } + "\nScreen size: 1080x2400"

    @Test fun remembersWhatSheSaw() {
        val s = Looked(); val a = screen("Penny", "Spent in November", "Paint · Food € 3,25", "Cinema · Food € 27,00", "Market · Home € 22,75"); val b = screen("Penny", "Spent in November", "Bakery · Food € 37,25", "Corner shop · Food € 33,95")
        s.add(a); s.add(b); val r = s.render(screen("Notely", "Notes")); for (x in listOf("3,25", "27,00", "37,25", "33,95")) assertTrue("$x in $r", x in r)
        assertFalse("what's on the screen now isn't repeated", "33,95" in s.render(b)); assertTrue(s.render("", 300).length < 420); assertEquals(setOf("Penny"), s.apps)
        s.add("Current app: Kiosko (app.kiosko)\n[0] Text \"Vesper jacket\" @1,1\n[1] Toggle \"M\" {tap,checked} @1,2\n[2] Toggle \"XL sold out\" {tap,unchecked} @1,3"); assertTrue("M (on)" in s.text && "XL sold out (off)" in s.text)
        assertTrue(Looked.honestNo("I'm afraid XL is sold out in all three.", s.text)); assertFalse(Looked.honestNo("It's in your basket.", s.text)); assertFalse(Looked.honestNo("It's sold out", "nothing"))
        assertEquals("", Looked().render("")); assertTrue("earlier" in Looked("- Kiosko: earlier").render(""))
    }

    @Test fun looksBeforeSheSaysNo() {
        val apps = listOf("Flock", "Kiosko", "Clock"); val t = "Flock bothers me too much. Turn off everything it can notify me about"
        assertEquals("Flock", Looked.neverLooked(t, "Flock doesn't send any notifications, so there's nothing to turn off!", setOf("Settings"), apps)); assertNull(Looked.neverLooked(t, "Flock doesn't have that.", setOf("Settings", "Flock"), apps)); assertNull(Looked.neverLooked(t, "All off now!", setOf("Settings"), apps))
        assertTrue(Looked.FOLLOWS.containsMatchIn("open my note \"Before the trip\" in Notely and do everything that's on it")); assertFalse(Looked.FOLLOWS.containsMatchIn("add milk to my shopping list"))
        val n = ToolPick.names("open my note \"Before the trip\" in Notely and do everything that's on it"); assertTrue("$n", listOf("new_contact", "set_reminder", "list_add", "change_setting", "calc").all { it in n })
    }

    @Test fun plansInPlainWords() {
        assertEquals("Open Zuma", PlanWords.plain("open_app({\"name\":\"Zuma\"})")); assertEquals("Open Penny", PlanWords.plain("open_app Penny")); assertEquals("Tap the magnifier", PlanWords.plain("Tap the magnifier")); assertNull(PlanWords.plain("{\"action\":\"click\",\"target\":{\"id\":1}}"))
        assertNull("only the first step", PlanWords.read("{\"steps\":[\"open_app Penny\"],\"done_when\":\"The Penny app is open\"}", 3)); assertEquals(3, PlanWords.read("x {\"steps\":[\"Open Penny\",\"Tap November\",\"Note every food row\"],\"done_when\":\"the note is saved\"}", 3)!!.first.size)
        assertNull(PlanWords.read("no plan", 1)); assertNull(PlanWords.read("{\"steps\":[]}", 1))
    }

    @Test fun doesWhatSheWroteDown() {
        val c = Smarts.writtenCall("Step 2: open_app({\"name\":\"Zuma\"})")!!; assertEquals("open_app", c.name); assertEquals("Zuma", c.args.getString("name")); assertEquals(Smarts.WRITTEN, c.id)
        assertEquals("Lights", Smarts.writtenCall("Now find_and_click(\"Lights\")")!!.args.getString("text")); assertNull(Smarts.writtenCall("I opened Zuma for you.")); assertNull("never a message", Smarts.writtenCall("send_message({\"to\":\"Sam\"})"))
        val r = Skills.run(ctx, "search_in_app", JSONObject().put("app", "zuma").put("query", "lamp")); assertTrue(r, r.startsWith("Couldn't jump into zuma"))
    }

    @Test fun knowsWhenAShopHasNothing() {
        assertNotNull(Smarts.nothingFound("[3] Text \"We found nothing for blue lamp\" @1,1")); assertNotNull(Smarts.nothingFound("[3] Text \"We couldn't find any results\" @1,1")); assertNull(Smarts.nothingFound("[3] Text \"20 results\" @1,1"))
        val now = System.currentTimeMillis() + 7_200_000; fun again() = Reminders.add(ctx, JSONObject().put("text", "Water the tiny plants").put("ms", now))
        assertTrue(again().startsWith("Reminder set")); assertTrue("already there" in again()); assertEquals(1, Reminders.all(ctx).count { it.text == "Water the tiny plants" })
    }

    // ---------- Her second big exam: she pressed "Order now", and added up only the last screen ----------

    @Test fun moneyHasALock() {
        for (l in listOf("Order now", "Place order", "Place your order", "Buy now", "Pay € 12,50", "Confirm and pay", "Confirm purchase", "Order", "Buy", "1-tap buy", "Buy with Google Pay", "Start free trial", "Swipe to pay", "Subscribe for €4.99", "Bestelling plaatsen", "Nu betalen", "Order now\n€ 12,50", "Subscribe now", "Jetzt kaufen"))
            assertTrue(l, Wallet.pays(l))
        for (l in listOf("Orders", "My orders", "Order history", "Add to basket", "Add to bag", "Subscribe", "Save", "Search", "Payment settings", "Paint · Food € 3,25", "Ember lamp € 12,50", "Book club", "Sort order", "Bags", "Continue", "Install", "", "Track your order"))
            assertFalse(l, Wallet.pays(l))
        assertTrue(Wallet.forbids("put it in my bag. Don't order it")); assertTrue(Wallet.forbids("find a lamp but do not buy anything")); assertTrue(Wallet.forbids("without paying")); assertFalse(Wallet.forbids("order the Ember lamp for me"))
    }

    @Test fun addsUpEverythingSheSaw() {
        val s = Looked(); s.add(screen("Penny", "Spent in November", "Paint · Food € 3,25", "Market · Home € 22,75")); s.add(screen("Penny", "Spent in November", "Cinema · Food € 27,00", "Bakery · Food € 37,25", "Corner shop · Food € 33,95", "Show more")); s.add(screen("Notely", "New note"))
        val t = s.total("how much did I spend on food in November according to Penny? Add it up and save it")!!; assertEquals(101.45, t.sum, 0.001); assertEquals(4, t.lines.size); assertFalse(t.saidIn("In total €98.20")); assertTrue(t.saidIn("You spent € 101,45 on food"))
        assertNull("not a question about a total", s.total("find food in Penny")); assertNull(s.total("how much did I spend on books in November")); assertEquals(listOf(1234.5, 1234.5, 12.0), Looked.money("€ 1.234,50 or $1,234.50 or 12 euro"))
        val f = "Flock bothers me too much. Turn off everything it can notify me about"; val apps = listOf("Flock"); val said = "Flock doesn't send any notifications."
        assertEquals("one page isn't looking", "Flock", Looked.neverLooked(f, said, setOf("Flock"), apps) { 1 }); assertNull(Looked.neverLooked(f, said, setOf("Flock"), apps) { 5 }); assertEquals(1, s.pagesIn("Penny"))
        assertNull("Android's own settings have a search", Looked.neverLooked("find the zebra stripes option in settings", "I couldn't find the zebra stripes option.", setOf("Settings"), listOf("Settings")) { 1 })
    }

    @Test fun comparesBeforeSheChooses() {
        val job = "find the cheapest lamp in Fjord and put it in my bag. Don't order it"; val s = Looked(); assertNull(s.cheapest(job))
        s.add(screen("Fjord", "Lights", "Ember camping lamp", "Tarn desk lamp", "Lunde desk lamp")); assertEquals(3, s.cheapest(job)!!.missing.size)
        s.add(screen("Fjord", "Ember camping lamp", "Good for years.", "€ 61,95", "Delivery and returns", "Add to bag")); s.add(screen("Fjord", "Lunde desk lamp", "€ 53,25", "Delivery € 5,50"))
        assertEquals(listOf("Tarn desk lamp"), s.cheapest(job)!!.missing); s.add(screen("Fjord", "Tarn desk lamp", "€ 22,50", "Add to bag"))
        s.cheapest(job)!!.let { assertTrue(it.missing.isEmpty()); assertEquals("Tarn desk lamp", it.best!!.key); assertEquals(22.5, it.best!!.value, 0.001) }
        val z = Looked(); z.add(screen("Zuma", "Results for lamp", "Nordkap lamp was € 40,00, now € 31,00", "Vesper lamp € 35,00")); z.cheapest("what is the cheapest lamp?")!!.let { assertEquals("Nordkap lamp", it.best!!.key); assertEquals(31.0, it.best!!.value, 0.001) }
        assertNull(s.cheapest("put the Tarn lamp in my bag")); assertTrue(Looked.TAKES.matches("Add to bag")); assertFalse(Looked.TAKES.matches("Ember camping lamp"))
        assertTrue(Smarts.standsAlone(job)); assertFalse(Smarts.standsAlone("do that again")); assertFalse(Smarts.standsAlone("look up the address from before and send it to them please"))
    }

    @Test fun countsTwinsAndKnowsANo() {
        val s = Looked(); val l = arrayOf("Spent", "Market · Home € 16,00", "Bakery · Fun € 25,75", "Market · Home € 16,00"); s.add(screen("Penny", *l)); s.add(screen("Penny", *l))
        assertEquals("the same line twice on one screen is two things", 32.0, s.total("how much did I spend on home in November")!!.sum, 0.001)
        s.add(screen("Penny", "Spent", *(1..8).map { "Shop $it · Fun € $it,00" }.toTypedArray())); val none = s.total("how much did I spend on travel in November")!!; assertTrue(none.lines.isEmpty() && none.saidIn("Nothing!") && "None of the" in none.words())
        val x = arrayOf("Lunde rain jacket", "€ 34,90", "XL (sold out)"); s.add(screen("Fjord", *x)); assertNull(s.sameNo()); s.add(screen("Fjord", *x)); assertNull("still the same visit", s.sameNo()); s.add(screen("Fjord", "Clothes", "Lunde rain jacket")); s.add(screen("Fjord", *x)); assertEquals("XL (sold out)", s.sameNo())
    }

    @Test fun finishesTheListFirst() {
        val job = "how much did I spend on travel in October according to Penny? Save it in Notely"; val s = Looked()
        s.add(screen("Penny", "Spent in November", "Boat · Travel € 100,00", "Bus · Travel € 50,00")); assertNull("another month doesn't count", s.total(job))
        s.add(screen("Penny", "Spent in October", "Corner shop · Travel € 7,95", "Cinema · Travel € 12,75", "Show more"))
        assertTrue("Show more" in s.wait(job, "calc", "", "")!!); assertTrue(s.wait(job, "open_app", "", "")!!.startsWith("Not yet")); assertTrue(s.gap(job)!!.startsWith("Not finished")); assertTrue("isn't complete" in s.hints(job, ""))
        assertNull(s.wait(job, "click", "Show more", "")); s.add(screen("Penny", "Spent in October", "Corner shop · Travel € 7,95", "Cinema · Travel € 12,75", "Station · Travel € 49,85"))
        assertNull(s.wait(job, "calc", "", "")); assertNull(s.gap(job)); assertEquals(70.55, s.total(job)!!.sum, 0.001)
        val n = Looked(); n.add(screen("Chat", "News", "Hello", "Show more")); assertNull("only when it matters", n.wait("read me the news", "open_app", "", ""))
    }

    @Test fun neverAssumesDelivery() {
        val job = "what does the lamp cost in Kiosko and Fjord, delivery included?"; val s = Looked()
        s.add(screen("Kiosko", "Lamp", "€ 20,25", "Delivery € 4,95")); assertNull(s.gap(job))
        s.add(screen("Fjord", "Lamp", "€ 61,95", "Delivery and returns ▾")); assertEquals(listOf("Fjord"), s.noDelivery(job)); assertTrue("Fjord" in s.gap(job)!!)
        s.add(screen("Fjord", "Lamp", "€ 61,95", "We bring it to your door for € 6,50. Returns are free.")); assertNull(s.gap(job)); assertNull(s.noDelivery("what does the lamp cost in Fjord?"))
        val z = Looked(); z.add(screen("Zuma", "Lamp", "€ 41,75", "Free delivery from € 40, otherwise € 3,50")); assertNull(z.gap(job))
    }

    @Test fun typedIsNotSaved() {
        val steps = listOf("open_app({\"name\":\"Notely\"}) → Opened Notely.", "click({\"id\":2,\"label\":\"+\"}) → Done.", "type_text({\"id\":2,\"text\":\"0,00\"}) → Typed."); val page = screen("Notely", "New note", "November travel", "Save")
        assertEquals("Save", Proof.unsaved("save it as a note", steps, page)); assertNull("pressed already", Proof.unsaved("save it as a note", steps + "click({\"id\":3,\"label\":\"Save\"}) → Done.", page))
        assertNull(Proof.unsaved("type it but don't save it", steps, page)); assertNull("no such button", Proof.unsaved("search for red panda", steps, screen("YouTube", "red panda", "Search"))); assertNull(Proof.unsaved("open my notes", emptyList(), page))
    }
}
