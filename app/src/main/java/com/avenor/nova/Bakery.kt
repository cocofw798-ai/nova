package com.avenor.nova

import com.avenor.nova.ui.RoomArt

/** What's in her oven: something else every day, and always a bit strange, like her party lists. All made up on the phone. */
object Bakery {
    private val FOOD = listOf("oat", "spinach", "tomato", "cheese", "rice", "yoghurt", "apple", "coffee", "pasta", "honey", "onion", "carrot", "lemon", "butter")
    /** In the order of the drawings in [RoomArt]. */
    private val KINDS = listOf("cupcakes", "bread", "cake", "cookies")
    data class Bake(val name: String, val kind: Int)

    fun today(day: Long = System.currentTimeMillis().let { (it + java.util.TimeZone.getDefault().getOffset(it)) / 86_400_000L }): Bake {
        val r = kotlin.random.Random(day * 31 + 7); val a = FOOD[r.nextInt(FOOD.size)]; val b = (FOOD - a)[r.nextInt(FOOD.size - 1)]
        // Never the same kind two days in a row.
        val kind = Math.floorMod(day, KINDS.size.toLong()).toInt()
        return Bake("$a and $b ${KINDS[kind]}", kind)
    }
    fun says(b: Bake = today()): String = listOf("Today: ${b.name}. Don't open it yet!", "${b.name.replaceFirstChar { it.uppercase() }}. Trust me.", "Smell that? ${b.name.replaceFirstChar { it.uppercase() }}. My own recipe.", "I'm making ${b.name}. The recipe said no. I said yes.").random()
}
