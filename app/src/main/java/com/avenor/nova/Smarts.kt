package com.avenor.nova

/**
 * Small helpers that make Nova's thinking sharper. Kept free of Android so they can be tested.
 */
object Smarts {

    /** "Keep going", "continue", "finish it": carry on with the last task instead of starting a new one. */
    val CONTINUE = Regex("(?i)^\\s*(please\\s+)?(keep going|continue|carry on|go on|finish it|finish the task|resume|try again|again|do it again|one more time)[.!]*\\s*(please)?[.!]*\\s*$")

    private val APP = Regex("^Current app: (.+?)(?: \\(.*\\))?$", RegexOption.MULTILINE)

    /** One screen line without its id and position, so the same thing matches across screens. */
    private fun key(line: String) = line.replace(Regex("^\\[\\d+]\\s*"), "").replace(Regex("\\s*@\\d+,\\d+$"), "")
        .replace(Regex(",?focused"), "").trim()

    private fun items(screen: String) = screen.lines().filter { it.startsWith("[") }.map(::key).filter { it.isNotEmpty() }

    /**
     * What changed between two screen reads, in one line, so she notices the effect of her action
     * (or that it did nothing) instead of guessing.
     */
    fun diff(before: String, after: String): String {
        if (before.isBlank()) return ""
        val a1 = APP.find(before)?.groupValues?.get(1)
        val a2 = APP.find(after)?.groupValues?.get(1)
        if (a1 != null && a2 != null && a1 != a2) return "Change: you're now in $a2 (was $a1)."
        val old = items(before).toSet()
        val new = items(after)
        if (new.toSet() == old) return "Change: nothing on screen changed."
        val added = new.filter { it !in old }
        val gone = old.count { it !in new.toSet() }
        val texts = added.mapNotNull { Regex("\"([^\"]{2,60})\"").find(it)?.groupValues?.get(1) }.distinct().take(4)
        return "Change: ${added.size} new, $gone gone" +
            if (texts.isEmpty()) "." else ". New: " + texts.joinToString(", ") { "\"$it\"" } + "."
    }
}
