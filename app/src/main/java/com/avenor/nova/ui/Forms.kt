package com.avenor.nova.ui

import androidx.compose.ui.graphics.Color
import com.avenor.nova.Growth
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/** What Nova can look like (see [Growth]): her colours, the little extras on her round shape, and her later bodies. */
object Forms {
    const val N = 32
    private val PALETTES = mapOf(
        "ocean" to listOf(0xFF4FE3FF, 0xFF4F8BFF, 0xFF7A6BFF), "mint" to listOf(0xFF7CF5C4, 0xFF3FD1C0, 0xFF8FE8FF), "sunset" to listOf(0xFFFFB36B, 0xFFFF7A8A, 0xFFC86EFF),
        "gold" to listOf(0xFFFFE38A, 0xFFFFC24F, 0xFFFF9E6B), "cherry" to listOf(0xFFFF8FB8, 0xFFFF4F8B, 0xFFFF9ECF), "moon" to listOf(0xFFF0F3FF, 0xFFB9C4FF, 0xFF9AA6E8),
        "galaxy" to listOf(0xFF6A5BFF, 0xFFB14FFF, 0xFFFF5FD2),
    ).mapValues { (_, l) -> l.map { Color(it) }.let { it + it.first() } }

    /** Her colour at [t], like [Pal.at] but in the palette she chose. */
    fun at(palette: String, t: Float): Color {
        val s = PALETTES[palette] ?: return Pal.at(t)
        val x = ((t % 1f) + 1f) % 1f * (s.size - 1); val i = x.toInt().coerceAtMost(s.size - 2); val f = x - i
        val a = s[i]; val b = s[i + 1]
        return Pal.mood(Color(a.red + (b.red - a.red) * f, a.green + (b.green - a.green) * f, a.blue + (b.blue - a.blue) * f))
    }
    fun mul(c: Color, k: Float) = Color(min(1f, c.red * k), min(1f, c.green * k), min(1f, c.blue * k), c.alpha)

    // ---------- Extras on the round shape. x and y as in Blob, y measured from her middle. ----------

    private val GOLD = Color(0xFFFFE27A); private val PINK = Color(0xFFFF9EC4)

    /** What's at this spot behind her (wings), or null. */
    fun behind(l: Growth.Look, x: Float, y: Float, t: Float): Color? {
        if (l.extra != "wings") return null
        val ax = abs(x) - 0.52f; val ay = y - 0.02f + 0.05f * sin(t * 6)
        val d = ax * ax / 0.05f + ay * ay / 0.045f
        return if (d < 1f) if (d > 0.55f) Color(0xFFD6F4FF) else Color(0xFF8FB9D9) else null
    }
    /** What's at this spot on top of her, or null. */
    fun front(l: Growth.Look, x: Float, y: Float, t: Float, cell: Float): Color? {
        val ax = abs(x)
        when (l.extra) {
            "ears" -> if (y in -0.66f..-0.2f && ax in 0.12f..0.46f) { val w = (y + 0.66f) * 0.42f; if (abs(ax - 0.33f + (y + 0.66f) * 0.12f) < w + cell * 0.3f && y < -0.3f) return if (abs(ax - 0.31f) < w * 0.4f && y > -0.52f) PINK else mul(at(l.colour, t * 0.04f + x * 0.25f + y * 0.18f), 1.15f) }
            "crown" -> if (y in -0.62f..-0.4f && ax < 0.24f && (y > -0.5f || (ax * 12).toInt() % 2 == 0)) return GOLD
            "scarf" -> if (y in 0.2f..0.31f && ax < 0.4f || x in 0.1f..0.22f && y in 0.3f..0.5f) return if (((x + 1f) / 0.12f).toInt() % 2 == 0) Color(0xFFFF6E8E) else Color(0xFFFFD9E4)
        }
        when (l.charm) {
            "antenna" -> { val s = -0.4f - y; if (s in 0f..0.2f && abs(x - 0.02f - s * 0.35f) < cell * 0.55f) return Color(0xFFE8D6FF); val dx = x - 0.1f; val dy = y + 0.64f; if (dx * dx + dy * dy < 0.0052f) return mul(GOLD, 0.85f + 0.25f * sin(t * 4)) }
            "leaf" -> if (y in -0.66f..-0.38f) { if (abs(x) < cell * 0.55f && y > -0.5f) return Color(0xFF5CB87A); val dx = x - 0.12f; val dy = y + 0.55f; if (dx * dx / 0.016f + (dy + dx * 0.4f) * (dy + dx * 0.4f) / 0.005f < 1f) return Color(0xFF86E39A) }
            "blush" -> { val dx = ax - 0.25f; val dy = y - 0.09f; if (dx * dx / 0.006f + dy * dy / 0.003f < 1f) return PINK }
            "sparkles" -> for (i in 0 until 4) { val a = t * 0.5f + i * (PI.toFloat() / 2); val sx = kotlin.math.cos(a) * 0.64f; val sy = sin(a) * 0.56f; val dx = abs(x - sx); val dy = abs(y - sy); val r = cell * (0.6f + 0.9f * abs(sin(t * 3 + i))); if (dx < cell * 0.55f && dy < r || dy < cell * 0.55f && dx < r) return Color(0xFFFFF6C8) }
        }
        return null
    }

    // ---------- Bodies: 32 by 32 pixels. The left half is drawn here, the right half mirrors it. ----------

    private val GIRL = """
................|............HHHH|..........HHHHHH|.........HHHhhHH|........HHHhhhHH|.......HHHHhhHHH|......KHHHHHHHHH|......KHHHHHHHHH
.......HHHHHHHHH|.......HHHSHHHSH|.......HHSSSHSSS|.......HSSSSSSSS|.......HSSSSSSSS|.......HSSSSSSSS|.......HSSSSSSSS|.......HSCCSSSSM
........HSSSSSSS|.........SSSSSSS|.............sss|..........OOOOTT|.........OOOOOOT|.........OO.OOOO|.........SS.OOOO|...........TTTTT
..........OOOOOO|.........OOOOOOO|.........TTTTTTT|...........SS...|...........SS...|...........OO...|..........TOO...|................"""
    private val BODY = """
................|................|................|..........AAAAAA|........AAaaaaaa|.......Aaaaaaaaa|......Aaaaaaaaaa|.....Aaaaaaaaaaa
.....Aaaaaaaaaaa|....Aaaaaaaaaaaa|....Aaaaaaaaaaaa|....Aaaaaaaaaaaa|....aaaaaaaaaaaa|....aaaaaaaaaaaa|....aaaaaaaaaaaa|.....aaaCCaaaaaM
.....aaaaaaaaaaa|......aaaaaaaaaa|........aaaaaaaa|...........aaaaa|..........aabbbb|.........aaabbbb|........aa.abbbb|........a..abbbb
...........aaaaa|...........aaaaa|...........aaa..|...........aa...|..........aaa...|................|................|................"""
    private fun rows(s: String) = s.trim('\n').replace('\n', '|').split('|').also { require(it.size == N && it.all { r -> r.length == N / 2 }) }
    private val girl = rows(GIRL); private val body = rows(BODY)

    private val DARK = Color(0xFF160C22)
    private val OUTFIT = mapOf("hoodie" to (Color(0xFF3A2C5C) to Color(0xFFFF8FCE)), "dress" to (Color(0xFFFFECF8) to Color(0xFFC88CFF)), "space" to (Color(0xFFE8EEFF) to Color(0xFF5AC8F0)))

    /** The whole figure at time [t], row by row; null is empty. */
    fun figure(l: Growth.Look, face: Face, t: Float): Array<Color?> {
        val g = arrayOfNulls<Color>(N * N)
        fun put(x: Int, y: Int, c: Color) { if (x in 0 until N && y in 0 until N) g[y * N + x] = c }
        fun both(x: Int, y: Int, c: (Int) -> Color) { put(x, y, c(x)); put(N - 1 - x, y, c(N - 1 - x)) }
        val isGirl = l.stage >= 4
        val pal = if (isGirl) l.hair.ifEmpty { "ocean" } else l.colour
        fun a(x: Int, y: Int, k: Float = 1f) = mul(at(pal, x * 0.018f + y * 0.016f + t * 0.04f), k)
        val skin = Color(0xFFFFE0D0); val sad = face == Face.Stuck
        val (cloth, trim) = OUTFIT[l.outfit] ?: OUTFIT.getValue("hoodie")
        if (isGirl) for (side in 0..1) for (y in 6..28) { // two long ponytails that sway
            val q = (y - 6) / 22f
            val cx = 5.4f - 2.6f * sin(PI.toFloat() * min(1f, q * 1.1f)) + sin(t * (if (face == Face.Happy) 5f else 2f) + y * 0.28f + side) * q
            val w = 1f + 1.5f * sin(PI.toFloat() * min(1f, q * 0.85f + 0.15f))
            for (x in 0..11) { val d = x + 0.5f - cx; if (abs(d) < w) { val xx = if (side == 0) x else N - 1 - x; put(xx, y, a(xx, y, if (abs(d + 0.4f) < 0.5f) 1.15f else if (d > w - 1f) 0.78f else 0.95f)) } }
        }
        if (!isGirl) when (l.body) {
            "fairy" -> {
                val flap = sin(t * 5).let { if (it > 0.3f) 1 else if (it < -0.3f) -1 else 0 }
                for (y in 12..28) for (x in 0..12) for ((cx, cy, r) in listOf(Triple(5f, 17f, 5f to 4f), Triple(7f, 23f, 3.6f to 3f))) {
                    val d = (x - cx) * (x - cx) / (r.first * r.first) + (y - cy) * (y - cy) / (r.second * r.second)
                    if (d < 1f) both(x, y + flap) { if (d < 0.6f) Color(0xFF8FB4C4) else Color(0xFFBEF0FF) }
                }
                for ((x, y) in listOf(12 to 2, 11 to 1)) both(x, y) { a(it, 2, 1.1f) }
                both(10, 0) { GOLD }
            }
            "kitty" -> {
                for (y in 0..9) { val w = 1 + y * 0.8f; for (x in 4..13) if (x - 5 < w && x >= 5 - y / 5) both(x, y) { if (y in 3..7 && x >= 6 && x - 6 < w - 2.4f) PINK else a(it, y, 1.1f) } }
                for (i in 0..11) { val q = i / 11f; val x = 20 + q * 8; val y = 25 - q * q * 9 + sin(t * 2 + q * 3) * 1.2f * q; for (dx in 0..1) for (dy in 0..1) put(x.toInt() + dx, y.toInt() + dy, a(x.toInt(), y.toInt(), 0.95f)) }
            }
            else -> for (y in 24..30) { val q = (y - 24) / 7f; val cx = 16 + sin(t * 2 + q * 3) * 3 * q; val w = 4.6f * (1 - q) + 0.6f; for (x in 0 until N) if (abs(x + 0.5f - cx) < w) put(x, y, a(x, y, 0.9f - 0.2f * q)) }
        }
        (if (isGirl) girl else body).forEachIndexed { y, r ->
            if (!isGirl && l.body !in setOf("fairy", "kitty") && y >= 24) return@forEachIndexed
            r.forEachIndexed { x, ch ->
                if (ch != '.') both(x, y) { xx ->
                    when (ch) {
                        'H' -> a(xx, y); 'h' -> a(xx, y, 1.35f); 'K' -> Color(0xFFFFF0FA); 'S' -> skin; 's' -> mul(skin, 0.82f)
                        'C' -> if (isGirl) Color(0xFFFFA0AF) else PINK
                        'M' -> if (isGirl) Color(0xFFC85A6E) else DARK
                        'O' -> cloth; 'T' -> trim; 'A' -> a(xx, y, 1.3f); 'b' -> a(xx, y, 1.35f); else -> a(xx, y, 0.92f)
                    }
                }
            }
        }
        // Eyes: columns 9 and 10, rows 12 to 14, and their mirror.
        val closed = face == Face.Sleep || (face != Face.Happy && t % 4.2f < 0.14f) || (face == Face.Sleepy && t % 5f < 1.1f)
        when {
            closed -> for (x in 8..10) both(x, 13) { DARK }
            face == Face.Sleepy -> { for (x in 8..11) both(x, 13) { DARK }; for (x in 9..10) both(x, 14) { DARK } }
            face == Face.Grumpy -> { both(8, 10) { DARK }; both(9, 11) { DARK }; both(10, 11) { DARK }; both(11, 12) { DARK }; for (y in 13..14) for (x in 9..10) both(x, y) { DARK } }
            face == Face.Happy -> { both(8, 13) { DARK }; both(9, 12) { DARK }; both(10, 12) { DARK }; both(11, 13) { DARK } }
            else -> {
                for (y in (if (sad) 13 else 12)..14) for (x in 9..10) both(x, y) { if (isGirl && y == 14) mul(at(pal, 0.5f), 0.85f) else DARK }
                val hx = if (face == Face.Think || face == Face.Work) 10 else 9; val hy = if (sad) 13 else 12
                put(hx, hy, Color.White); put(hx + 12, hy, Color.White)
            }
        }
        if (isGirl) for ((dx, dy) in listOf(0 to 0, 1 to 0, 0 to 1, -1 to 0, 0 to -1)) put(22 + dx, 7 + dy, GOLD) // a star clip in her hair
        else for ((x, y) in listOf(9 to 5, 10 to 5, 9 to 6, 8 to 6)) put(x, y, Color(0xFFFFF0FA)) // shine
        return g
    }
}
