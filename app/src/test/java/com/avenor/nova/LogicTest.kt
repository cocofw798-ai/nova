package com.avenor.nova

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LogicTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun teachTrigger() {
        assertEquals("order my usual coffee", Teach.taskFrom("watch me order my usual coffee"))
        assertEquals("post a story", Teach.taskFrom("Let me show you how to post a story."))
        assertEquals("", Teach.taskFrom("watch me"))
        assertNull(Teach.taskFrom("watch a video on youtube"))
        assertNull(Teach.taskFrom("open whatsapp"))
    }

    @Test fun lists() {
        assertTrue(Lists.add(ctx, "shopping", "milk, eggs, bread").startsWith("Added 3"))
        assertTrue(Lists.add(ctx, "Shopping list", "Milk, cheese").startsWith("Added 1"))
        assertTrue(Lists.show(ctx, "shopping").contains("• cheese"))
        assertEquals("Ticked off eggs.", Lists.toggle(ctx, "shopping", "egg"))
        assertTrue(Lists.show(ctx, "").contains("✓ eggs"))
        assertEquals("Removed it from shopping.", Lists.remove(ctx, "shopping", "bread"))
        assertEquals("Deleted the shopping list.", Lists.remove(ctx, "shopping", ""))
        assertEquals("No lists yet.", Lists.show(ctx, ""))
    }

    @Test fun taughtRecipeReplaysWithoutAi() {
        Procedures.addTaught(ctx, "order my usual coffee", listOf("open Starbucks", "tap \"Order\"", "tap \"Usual\""))
        val r = Procedures.replayable(ctx, "order my usual coffee")
        assertNotNull(r)
        assertEquals(1, r!!.uses)
        assertEquals(3, r.steps.size)
    }

    @Test fun diaryXpAndMood() {
        Diary.init(ctx)
        val before = Diary.xp.intValue
        Diary.write("open youtube", 2f, 1, false, null)
        assertTrue("a finished task earns XP", Diary.xp.intValue > before)
        val after = Diary.xp.intValue
        Diary.write("open youtube", 30f, 9, true, null)
        assertTrue("a failed task loses XP", Diary.xp.intValue < after)
        assertNotNull(Diary.feeling())
    }

    @Test fun mediaFallsBackToNowPlaying() {
        assertEquals("Nothing is playing.", Media.act(ctx, "now_playing"))
    }

    @Test fun focusStatusWhenOff() {
        assertEquals("Focus mode is off.", Focus.status(ctx))
        assertEquals("Focus mode isn't on.", Focus.stop(ctx, early = true))
    }
}
