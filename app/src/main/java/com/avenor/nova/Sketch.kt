package com.avenor.nova

import android.content.Context
import com.avenor.nova.ui.Signs
import org.json.JSONObject

/**
 * Nova draws. Asked for a drawing next to three other things she only made pink blobs (an axolotl, in a try-out), so a
 * drawing is a question of its own, with one good example. What isn't a drawing after two tries is never shown.
 */
object Sketch {
    internal fun question(what: String) = """
        Draw this as a tiny pixel picture, like a sprite in an old game: $what
        First think in one sentence: which shape, and which two or three details make everybody see at once what it is (ears, gills, a tail, windows…)?
        Then draw it: 11 to 14 rows, every row the SAME width (12 to 16 letters), one letter per pixel, "." is empty. Seen from the side or the front, filled in (never only an outline), as big as it fits, with a dark outline, 3 to 6 colours that belong to the thing, and eyes if it has them. No text in it.
        This is how a good one looks (a cat): {"rows":["..K......K....",".KOK....KOK...",".KOPKKKKPOK...",".KOOOOOOOOK...","KOOOOOOOOOOK..","KOKKOOOOKKOK..","KOKWOOOOKWOK.K","KOOOOPPOOOOKKO","KWWWWWWWWWWKKO",".KWWWKKWWWKOOK","..KKWWWWKKOOK.","..KOOKKOOKKK..","..KKK..KKK...."],"colours":{"K":"#4A2E3A","O":"#F2A65A","P":"#FF8FA8","W":"#FFF3E0"}}
        Answer with JSON only: {"idea":"...","rows":["..."],"colours":{"letter":"#RRGGBB"}}
    """.trimIndent()

    /** Blocking. Her drawing of [what], packed ([Signs.pack]), or empty. [first]: these AIs before the others. */
    fun of(c: Context, what: String, first: List<String> = FIRST): String {
        // Gemini is the one that can draw. Groq made a green blob of an axolotl and NVIDIA handed in the example: rather no drawing than that.
        val cfg = Agent.configFrom(c).let { if (first == FIRST && it.geminiKey.isNotBlank()) it.copy(groqKey = "", extra = emptyMap()) else it }
        if (cfg.drivers.isEmpty() || Agent.offline) return ""
        repeat(2) {
            val raw = runCatching { Agent.askText(cfg, question(what), first = first) }.getOrNull() ?: return ""
            val art = Signs.pack(runCatching { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }.getOrNull())
            if (good(art)) return art
        }
        ActivityLog.log("info", "A drawing that didn't work out")
        return ""
    }
    private val FIRST = listOf("gemini", "groq")

    /** A thing with colours in it, not an outline or a blob. */
    internal fun good(art: String): Boolean {
        val rows = art.split('|').drop(1); if (rows.size < 8) return false
        val used = rows.joinToString("").filter { it != '.' }; val wide = rows.maxOf { it.trimEnd('.').length }
        if (wide < 8 || used.length < 40 || used.length < rows.size * wide * 0.33) return false
        val most = used.groupingBy { it }.eachCount()
        return most.size >= 3 && most.values.max() < used.length * 0.85 && rows.none { r -> CAT.any { it in r } }
    }
    private val CAT = listOf("KOKKOOOOKKOK", "KOKWOOOOKWOK")
}
