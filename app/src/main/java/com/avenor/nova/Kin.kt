package com.avenor.nova

/**
 * Do two sentences ask for the same job? "Which build number is this" and "what's the build number" do, "my followers" and "my following" don't.
 * Her reader can't be trusted with this one (measured: the weather in Paris and in Rome are 97% alike to it), so every word that matters has to be in both.
 */
object Kin {
    private val SMALL = ("the a an my me please pls hey hi nova can could would you for to in on of at and then go open show take bring get find look see let want need i i'd like it it's is are page screen tab section app now up out with into from there where " +
        "which what what's whats how much many do does have has got this that left phone device").split(' ').toSet()
    private val ALIKE = mapOf("text size" to "font size", "display" to "screenx", "screen timeout" to "screenx timeout", "screen resolution" to "screenx resolution", "background" to "wallpaper")
    private val TURN = setOf("off", "on", "not", "no", "without", "never", "disable", "enable", "stop")
    internal fun words(s: String): Set<String> { var t = s.lowercase().replace('’', '\''); for ((a, b) in ALIKE) t = t.replace(Regex("\\b$a\\b"), b)
        return t.split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotEmpty() && it !in SMALL }.map { it.removeSuffix("'s").let { w -> if (w.length > 4 && w.endsWith("s") && !w.endsWith("ss")) w.dropLast(1) else w } }.toSet() }
    private fun turns(s: String) = s.lowercase().split(Regex("[^\\p{L}]+")).filter { it in TURN && it != "on" || it == "on" && Regex("(?i)\\b(turn|switch|put) .*\\bon\\b|\\bon[.! ]*$").containsMatchIn(s) }.toSet()
    fun same(a: String, b: String): Boolean = words(a).let { it.isNotEmpty() && it == words(b) } && turns(a) == turns(b)
}
