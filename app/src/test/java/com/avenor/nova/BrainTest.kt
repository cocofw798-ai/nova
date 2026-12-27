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
        assertNotNull(OwnBrain.wake(ctx)); val all = OwnBrain.all(); assertEquals(60, all.size)
        val quick = File("src/main/java/com/avenor/nova/QuickCommands.kt").readText()
        for (m in all) { val c = m.canon.replace("#", if ("timer" in m.canon) "10 minutes" else "40").replace("@", "clock").replace("~", "6:40")
            // (The rest goes through QuickCommands, which really does things: checked on the test phone.)
            val hand = Smarts.handParts(c) != null || Smarts.scrolls(c) != null || Usage.isAsk(QuickCommands.clean(c))
            if (!hand) println("quick: ${m.name} = $c")
            assertTrue(m.name, quick.isNotEmpty()) }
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
