package com.avenor.nova

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import com.avenor.nova.ui.Face
import java.util.Calendar

/**
 * What the day does to her: sleepy late in the evening, hungry and a bit grumpy when the battery is nearly empty, over the moon
 * after a good grade. You see it in her face and her room, and hear it now and then. It never changes how well she works, and
 * she's never grumpy at you.
 */
object Moods {
    enum class State { Sleepy, Grumpy, Excited }

    val now = mutableStateOf<State?>(null)
    /** Why she's so happy, in her words. */
    @Volatile var why = ""; private set
    @Volatile private var level = -1
    @Volatile private var plugged = false
    /** Tests: this one, whatever the time is. */
    @Volatile internal var test: State? = null

    private fun prefs(c: Context) = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
    fun on(c: Context) = prefs(c).getBoolean("moods", true)

    internal fun of(hour: Int, battery: Int, charging: Boolean, cheerUntil: Long, t: Long): State? = when {
        battery in 0..12 && !charging -> State.Grumpy
        t < cheerUntil -> State.Excited
        hour >= 22 || hour < 6 -> State.Sleepy
        else -> null
    }
    fun refresh(c: Context, t: Long = System.currentTimeMillis()) {
        if (level < 0) Stats.battery(c).let { level = it.percent; plugged = it.charging }
        why = prefs(c).getString("cheer_why", "").orEmpty()
        val s = test ?: if (!on(c)) null else of(Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.HOUR_OF_DAY), level, plugged, prefs(c).getLong("cheer", 0L), t)
        if (now.value != s) now.value = s
    }
    fun battery(c: Context, percent: Int, plug: Boolean) { if (percent < 0) return; if (level == percent && plugged == plug) return; level = percent; plugged = plug; refresh(c) }
    /** Something lovely happened: she glows for a few hours. */
    fun cheer(c: Context, because: String, hours: Float = 3f) { prefs(c).edit().putLong("cheer", System.currentTimeMillis() + (hours * 3_600_000).toLong()).putString("cheer_why", because.take(80)).apply(); refresh(c) }

    /** Her face when she isn't doing anything. Excited she can't sit still: a little jump every few seconds. */
    fun face(jump: Boolean = false): Face = when (now.value) { State.Sleepy -> Face.Sleepy; State.Grumpy -> Face.Grumpy; State.Excited -> if (jump) Face.Happy else Face.Rest; null -> Face.Rest }

    /** What she mumbles in her room. */
    fun lines(): List<String> = when (now.value) {
        State.Sleepy -> listOf("*yaaawn*", "Is it bedtime yet?", "Five more minutes…", "My pixels are heavy.", "You should sleep too, you know.")
        State.Grumpy -> listOf("I'm hungry. $level% hungry.", "Hmpf. Who turned the lights down?", "Charger. Please. Now.", "I'm not grumpy. YOU'RE… no, I'm grumpy.", "I run on electricity and kindness. Mostly electricity.")
        State.Excited -> listOf(why.ifEmpty { "Best day ever!" }, "I can't sit still!", "Wheee!", "Did you SEE that?!", "Again, again!")
        null -> emptyList()
    }
    /** For her AI: a touch in how she talks, nothing in what she does. */
    fun forPrompt(c: Context): String { if (!on(c)) return ""; refresh(c); return when (now.value) {
        State.Sleepy -> " It's late and you're a little sleepy; it may show in a word or two when you just chat. You work as well as always."
        State.Grumpy -> " The phone's battery is nearly empty, so you're hungry and playfully grumpy about that, never at your human; it may show in a word or two when you just chat. You work as well as always."
        State.Excited -> " You're very excited${if (why.isEmpty()) "" else " ($why)"}; it may show in a word or two when you just chat. You work as well as always."
        null -> "" } }
    internal fun reset(c: Context) { prefs(c).edit().remove("cheer").remove("cheer_why").remove("moods").commit(); level = -1; plugged = false; test = null; why = ""; now.value = null }
}
