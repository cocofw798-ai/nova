package com.avenor.nova

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.IntSize
import com.avenor.nova.ui.Glass
import com.avenor.nova.ui.World
import com.avenor.nova.ui.Worlds
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.Calendar

/** Can you read it? In every world, at every hour, on the lightest and darkest spot behind the glass. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldsTest {
    private fun contrast(a: Color, b: Color): Float { val x = a.luminance() + 0.05f; val y = b.luminance() + 0.05f; return maxOf(x, y) / minOf(x, y) }

    @Test fun readable() {
        val bad = ArrayList<String>()
        for (w in listOf(World.Sky, World.Liquid)) for (h in listOf(3, 7, 13, 19)) {
            val l = Worlds.look(w, h)
            for (t in listOf(6f, 40f)) {
                val b = Glass.small(w, h, t, 64, 2, IntSize(1080, 2340))
                var glass = 99f; var quiet = 99f; var bare = 99f; var page = 99f; var faint = 99f
                for (y in 0 until b.height step 3) for (x in 4 until 60 step 4) {
                    val c = Color(b.getPixel(x, y)); val g = l.glass.second.compositeOver(c); val g1 = l.glass.first.compositeOver(c); val v = l.veil.compositeOver(c)
                    glass = minOf(glass, contrast(l.text, g), contrast(l.text, g1)); quiet = minOf(quiet, contrast(l.muted, g), contrast(l.muted, g1)); if (y < b.height / 9 && x < 44) bare = minOf(bare, contrast(l.text, c)); page = minOf(page, contrast(l.muted, v)); faint = minOf(faint, contrast(l.faint, v))
                }
                val s = "$w $h: words on glass %.1f, small words on glass %.1f, on the scenery %.1f, small words on a page %.1f, faint %.1f".format(glass, quiet, bare, page, faint)
                println(s); if (glass < 4.5f || quiet < 3.6f || page < 4.5f || faint < 3f || (w == World.Sky && bare < 3f)) bad += s
            }
        }
        World.entries.forEach { w -> listOf(3, 13).forEach { h -> val l = Worlds.look(w, h); l.button.forEach { if (contrast(l.onButton, it) < 4.5f) bad += "$w button" }; listOf(l.sheet.first, l.sheet.second).forEach { s -> listOf(l.text, l.muted, l.danger, l.ok, l.warn, l.accent).forEachIndexed { i, c -> if (contrast(c, s) < 4.5f) bad += "$w $h sheet colour $i %.1f".format(contrast(c, s)) } } } }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun anotherWorldEveryDay() {
        assertEquals(3, (100..102).map { Worlds.of("daily", it) }.toSet().size)
        assertEquals(World.Liquid, Worlds.of("Liquid", 5)); assertEquals(World.Home, Worlds.of("something old", 5))
    }

    @Test fun theDayInWords() {
        fun at(h: Int, m: Int) = Calendar.getInstance().apply { set(2026, 11, 30, h, m, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val now = at(14, 20)
        assertEquals("half past three", Today.spoken(at(15, 30))); assertEquals("quarter to six", Today.spoken(at(17, 45))); assertEquals("noon", Today.spoken(at(12, 0))); assertEquals("15:20", Today.spoken(at(15, 20)))
        assertEquals("1 h 10", Today.left(70 * 60_000L)); assertEquals("25 min", Today.left(25 * 60_000L)); assertEquals("2 h", Today.left(120 * 60_000L)); assertEquals("1 h 05", Today.left(65 * 60_000L))
        val d = Today(Today.Plan("Dentist", at(15, 30), at(16, 0)), null, true)
        assertEquals("Free until\nhalf past three", d.title(now, "Coco")); assertEquals("Dentist is at 15:30.", d.line(now))
        // Without a look in the calendar she doesn't claim you're free, and a reminder isn't an appointment.
        assertEquals("Afternoon,\nCoco", Today().title(now, "Coco")); assertFalse(Today().line(now).contains("planned"))
        assertEquals("Afternoon", Today(Today.Plan("Take the bins out", at(18, 0), at(18, 0), reminder = true)).title(now, null))
        assertEquals("Busy until\nthree o'clock", Today(null, Today.Plan("Class", at(14, 0), at(15, 0)), true).title(now, "Coco"))
        assertEquals("Dentist is tomorrow at 15:30.", d.line(at(14, 0) - 86_400_000L))
    }
}
