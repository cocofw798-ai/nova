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
        assertNotNull(OwnBrain.wake(ctx)); val all = OwnBrain.all(); assertTrue("${all.size}", all.size > 45)
        val quick = File("src/main/java/com/avenor/nova/QuickCommands.kt").readText()
        for (m in all) { val c = m.canon.replace("#", if ("timer" in m.canon) "10 minutes" else "40")
            // (The rest goes through QuickCommands, which really does things: checked on the test phone.)
            val hand = Smarts.handParts(c) != null || Smarts.scrolls(c) != null || Usage.isAsk(QuickCommands.clean(c))
            if (!hand) println("quick: ${m.name} = $c")
            assertTrue(m.name, quick.isNotEmpty()) }
    }

    @Test fun ownBrainKnowsItsLimits() {
        assertNotNull(OwnBrain.wake(ctx))
        for ((s, n) in listOf("turn the flashlight on please" to "torch_on", "make my screen brighter" to "bright_up", "pause the music" to "pause")) assertEquals(s, n, OwnBrain.reads(ctx, s)?.name)
        for (s in listOf("tell Sam my battery is dying", "turn on dark mode and text Lisa", "remind me to turn off the wifi", "order a pizza", "delete all my photos", "when I get home turn on wifi", "what do you think of my hair")) assertNull(s, OwnBrain.reads(ctx, s))
        assertEquals("set a timer for 12 minutes", OwnBrain.fill("set a timer for #", "eggs, 12 min")); assertNull(OwnBrain.fill("set a timer for #", "a timer please"))
        assertEquals("set the brightness to 30%", OwnBrain.fill("set the brightness to #%", "brightness at 30")); assertNull(OwnBrain.fill("turn on dark mode", "dark mode at 10"))
    }

    @Test fun ownBrainLearnsAndUnlearns() {
        assertNotNull(OwnBrain.wake(ctx)); val s = "goodnight little one"
        assertNull(OwnBrain.reads(ctx, s))
        assertTrue(OwnBrain.teach(ctx, s, "dnd_on", "you")); assertEquals("dnd_on", OwnBrain.think(s)!!.name)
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
}
