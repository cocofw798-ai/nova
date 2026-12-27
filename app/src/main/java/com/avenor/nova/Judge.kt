package com.avenor.nova

/** When her own brain may act, and what an exam is worth. The same code on the phone, in the school and in the exams, so a mark means what she'd really do. */
object Judge {
    const val OTHER = "other"
    /** How sure she has to be. Cutting herself off from the internet by mistake is worse than asking. */
    const val SURE = 0.9f
    private val COSTLY = setOf("wifi_off", "data_off", "plane_on", "data_on")
    private const val VERY_SURE = 0.95f
    fun need(name: String) = if (name in COSTLY) VERY_SURE else SURE

    /** Short, one thing, nobody's words in quotes. */
    fun fits(said: String): Boolean = said.length in 2..110 && '\n' !in said && '"' !in said && '“' !in said && Cortex.words(said).size in 2..16 &&
        !Regex("(?i)\\b(and then|remind me|text|message|tell (?!me)|send|call|when i|if|every|tomorrow|tonight at|until|except|for (?:instagram|tiktok|youtube|whatsapp))\\b").containsMatchIn(said)

    private val UNIT = Regex("(?i)\\b(\\d{1,3}) ?(s|secs?|seconds?|m|mins?|minutes?|h|hrs?|hours?)\\b")
    /** Puts the number from the sentence in its place. A number that has no place: she didn't get all of it, so null. */
    fun fill(canon: String, said: String): String? {
        val nr = Regex("\\d+").findAll(said).toList()
        if ('#' !in canon) return canon.takeIf { nr.isEmpty() }
        if (nr.size != 1) return null
        if ("timer" in canon) return UNIT.find(said.replace(Regex("(\\d) more (?=min|sec|hour)"), "$1 "))?.let { canon.replace("#", "${it.groupValues[1]} ${when (it.groupValues[2][0].lowercaseChar()) { 's' -> "seconds"; 'h' -> "hours"; else -> "minutes" }}") }
        return nr[0].value.toIntOrNull()?.takeIf { it in 0..100 }?.let { canon.replace("#", "$it") }
    }

    /** [right]: understood. [alone]: did it herself, rightly. [oops]: did something nobody asked for. [mark]: 0 to 10. */
    class Mark(val asked: Int, val jobs: Int, val right: Int, val alone: Int, val oops: Int, val mark: Float, val by: Map<String, IntArray>)
    /**
     * A job she understands and does: 1 point. Understood but not sure enough, so her AIs do it: half a point. The wrong thing done: a point off.
     * Something that isn't for her: a point for keeping her hands off it.
     */
    fun exam(net: Cortex, canon: Map<String, String>, rows: List<Pair<String, String>>, each: (Int, Boolean) -> Unit = { _, _ -> }): Mark {
        var jobs = 0; var right = 0; var alone = 0; var oops = 0; var points = 0f; val by = HashMap<String, IntArray>()
        rows.forEachIndexed { i, (want, said) ->
            val (n, p) = net.guess(said)[0]; val does = n != OTHER && p >= need(n) && fits(said) && fill(canon[n].orEmpty(), said) != null; val ok = n == want
            if (want != OTHER) jobs++
            if (ok) right++; if (does && ok) alone++; if (does && !ok) oops++
            points += if (does && !ok) -1f else if (want == OTHER) 1f else if (!ok) 0f else if (does) 1f else 0.5f
            by.getOrPut(want) { IntArray(2) }.let { it[0]++; if (ok) it[1]++ }; each(i, ok)
        }
        return Mark(rows.size, jobs, right, alone, oops, (10 * points / rows.size.coerceAtLeast(1)).coerceIn(0f, 10f), by)
    }
}
