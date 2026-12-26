package com.avenor.nova

/**
 * Her plan while she works: the steps, which one she's on, and what she has found so far.
 * Shown to her after every action, so the plan never fades out of view in a long task.
 */
class PlanTrack(steps: List<String>, doneWhen: String) {
    var steps: List<String> = steps; private set
    var doneWhen: String = doneWhen; private set
    /** The step she's working on (0-based). steps.size means every step is done. */
    var at = 0; private set
    /** Told about every change, so the screen can show her plan live. */
    var listener: ((List<String>, Int) -> Unit)? = null
    private fun changed() { listener?.invoke(steps, at) }

    /** What she found along the way (messages seen, prices, names), for her final answer. */
    val notes = ArrayList<String>()

    /** On from her notebook. */
    fun back(p: Notebook.Page) { steps = p.steps; doneWhen = p.doneWhen; at = p.at.coerceIn(0, p.steps.size); p.notes.forEach { if (it !in notes) notes.add(it) }; changed() }

    fun replace(newSteps: List<String>, newDoneWhen: String) {
        steps = newSteps; doneWhen = newDoneWhen; at = 0
        changed()
    }

    /** "Step 3: …" in her reply means she's on step 3 now. */
    fun fromText(text: String) {
        STEP.findAll(text).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()?.let { onStep(it) }
    }

    /** She (or her checker) says step [n] (1-based) is the one to do now. Never goes backwards by more than one. */
    fun onStep(n: Int) {
        if (n < 1 || n > steps.size + 1) return
        if (n - 1 >= at - 1) at = n - 1
        changed()
    }

    /** The current step was "open X" and X is in front now: that step is done. */
    fun opened(appLabel: String?) {
        val s = steps.getOrNull(at) ?: return
        val app = AppMatch.norm(appLabel ?: return)
        if (app.length < 2 || !OPEN.containsMatchIn(s)) return
        val words = s.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        if (words.any { AppMatch.norm(it) == app } || AppMatch.norm(s).contains(app)) { at++; changed() }
    }

    fun note(text: String): String {
        val t = text.trim().take(300)
        if (t.isEmpty()) return "Nothing to note."
        if (notes.none { it.equals(t, true) }) notes.add(t)
        while (notes.sumOf { it.length } > 4000) notes.removeAt(0)
        return "Noted (${notes.size} note${if (notes.size == 1) "" else "s"} so far)."
    }

    /** Short enough to repeat after every action. */
    fun render(): String = buildString {
        if (steps.isNotEmpty()) {
            if (at >= steps.size) append("Your plan: all ${steps.size} steps done. Check the screen, then finish.\n")
            else append("Your plan (you're on step ${at + 1} of ${steps.size}):\n")
            steps.forEachIndexed { i, s ->
                append(when { i < at -> "✓ "; i == at -> "→ "; else -> "  " }).append(i + 1).append(". ").append(s.take(120)).append('\n')
            }
            if (doneWhen.isNotBlank()) append("Done when: ").append(doneWhen.take(160)).append('\n')
            append("When you move to another step, start your reply with \"Step N:\". If the plan doesn't fit the screen, adapt it.\n")
        }
        if (notes.isNotEmpty()) {
            append("Your notes so far (use them in your final answer):\n")
            notes.forEach { append("- ").append(it).append('\n') }
        }
    }.trimEnd()

    companion object {
        private val STEP = Regex("(?i)\\bstep\\s*(\\d{1,2})\\b")
        private val OPEN = Regex("(?i)\\b(open|launch|go (to|on|into))\\b")

        /** Notes only, for tasks with no plan. */
        fun empty() = PlanTrack(emptyList(), "")
    }
}
