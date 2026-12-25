package com.avenor.nova

import android.content.Context
import com.avenor.nova.ui.Signs
import java.util.Calendar

/** The time of year in her room: a tree with lights around Christmas. She puts it up and takes it down herself. */
object Season {
    /** Tests: another day than today (month from 1, day). */
    @Volatile internal var testDay: Pair<Int, Int>? = null
    private fun day(now: Long) = testDay ?: Calendar.getInstance().apply { timeInMillis = now }.let { it.get(Calendar.MONTH) + 1 to it.get(Calendar.DAY_OF_MONTH) }

    fun tree(now: Long = System.currentTimeMillis()): Boolean = day(now).let { (m, d) -> m == 12 && d >= 12 || m == 1 && d <= 6 }
    /** What's in her room only for now. */
    fun things(): List<String> = if (tree()) listOf("tree") else emptyList()

    internal fun word(now: Long): String { val (m, d) = day(now); return when { m == 12 && d in 24..26 -> "christmas"; m == 1 && d in 1..2 -> "newyear"; tree(now) -> "tree"; else -> "" } }

    /** Once each: that the tree is up, Christmas, and the new year. */
    fun check(c: Context, now: Long = System.currentTimeMillis()) {
        if (Room.stage.intValue < 2) return
        val w = word(now); if (w.isEmpty()) return
        val p = c.getSharedPreferences("nova_visits", Context.MODE_PRIVATE)
        val key = "season_${w}_${Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.YEAR)}"
        if (p.getBoolean(key, false)) return
        p.edit().putBoolean(key, true).apply()
        val until = now + 20 * 3_600_000L
        when (w) {
            "newyear" -> Visits.come(c, Visits.Visit("season", Visits.Kind.News, Signs.of("firework"), "Happy New Year! I counted down in my room. All by myself. Out loud.", "Happy New Year!", "Shh, sleepy", "🎆 Happy New Year!", until, onNo = { "Okay. Whispering: happy new year." }) { "To everything we'll do together 💜" })
            // Christmas, or the first time you see the tree.
            else -> {
                if (w == "tree") { if (now - p.getLong("tree_told", 0L) < 60 * 86_400_000L) return }
                p.edit().putLong("tree_told", now).apply()
                Visits.come(c, Visits.Visit("season", Visits.Kind.News, Signs.of("tree"), if (w == "christmas") "Merry Christmas! There's a tree in my room. With lights. Come and see!" else "I put up a tree in my room! With lights! Come and see!", "Coming!", "Later",
                    if (w == "christmas") "🎄 Merry Christmas! There's a tree in my room, with lights. Come and see!" else "🎄 I put up a tree in my room!", until, onNo = { if (w == "christmas") "Merry Christmas anyway 💜" else "It'll be there for a while!" }) { Room.guide.value = "tree"; Visits.open(it, Tab.Room); "" }) }
        }
    }
}
