package com.avenor.nova.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Nova's own room, drawn pixel by pixel: [W] by [H]. Nothing Android in here, so it can be drawn (and looked at) anywhere.
 * Every thing in the room is one small function; a wish that came true becomes one more of them.
 */
object RoomArt {
    const val W = 96
    const val H = 104
    /** Where the wall ends and the floor begins. */
    const val FLOOR = 64

    class Px(val w: Int, val h: Int) {
        val a = IntArray(w * h)
        fun p(x: Int, y: Int, c: Long) { if (x in 0 until w && y in 0 until h) a[y * w + x] = c.toInt() }
        fun get(x: Int, y: Int) = if (x in 0 until w && y in 0 until h) a[y * w + x] else 0
        fun rect(x: Int, y: Int, rw: Int, rh: Int, c: Long) { for (j in y until y + rh) for (i in x until x + rw) p(i, j, c) }
        /** A block with a light top edge and a dark bottom edge. */
        fun box(x: Int, y: Int, rw: Int, rh: Int, c: Long, hi: Long, lo: Long) { rect(x, y, rw, rh, c); rect(x, y, rw, 1, hi); rect(x, y + rh - 1, rw, 1, lo) }
        fun ell(cx: Double, cy: Double, rx: Double, ry: Double, c: Long) {
            for (y in (cy - ry).toInt() - 1..(cy + ry).toInt() + 1) for (x in (cx - rx).toInt() - 1..(cx + rx).toInt() + 1) {
                val dx = (x + 0.5 - cx) / rx; val dy = (y + 0.5 - cy) / ry
                if (dx * dx + dy * dy <= 1) p(x, y, c)
            }
        }
        /** Makes what's there lighter (or darker, [k] below 1). */
        fun shade(x: Int, y: Int, k: Double) { val c = get(x, y); if (c ushr 24 != 0) p(x, y, mul(c.toLong() and 0xFFFFFFFFL, k)) }
        fun sprite(x: Int, y: Int, rows: List<String>, colours: Map<Char, Long>) = rows.forEachIndexed { j, r -> r.forEachIndexed { i, ch -> colours[ch]?.let { p(x + i, y + j, it) } } }
    }
    fun mul(c: Long, k: Double): Long {
        fun ch(s: Int) = (((c shr s) and 255) * k).toInt().coerceIn(0, 255).toLong() shl s
        return (c and 0xFF000000L) or ch(16) or ch(8) or ch(0)
    }
    fun mix(a: Long, b: Long, f: Double): Long {
        fun ch(s: Int) = (((a shr s) and 255) * (1 - f) + ((b shr s) and 255) * f).toInt().coerceIn(0, 255).toLong() shl s
        return 0xFF000000L or ch(16) or ch(8) or ch(0)
    }

    enum class Sky { Night, Dawn, Day, Dusk }
    fun sky(hour: Int) = when (hour) { in 6..8 -> Sky.Dawn; in 9..17 -> Sky.Day; in 18..20 -> Sky.Dusk; else -> Sky.Night }

    // ---------- The room ----------

    /** The room with her [things] in it. [moving]: whoever asks draws the parts that move. */
    fun room(things: Collection<String>, hour: Int, moving: Boolean = false): IntArray {
        val g = Px(W, H)
        val stars = "wallpaper" in things
        for (y in 0 until FLOOR) for (x in 0 until W) g.p(x, y, mix(if (stars) 0xFF2E2A66 else 0xFF4A2C5E, if (stars) 0xFF4A3A86 else 0xFF6B3F78, y / 64.0).let { if (!stars && x / 6 % 2 == 0) mul(it, 1.07) else it })
        if (stars) for (i in 0 until 40) { val q = (i * 7919L + 3571) * 104729L % 1000003; val x = (q % 94).toInt() + 1; val y = (q / 97 % 56).toInt() + 2; val c = if (i % 3 == 0) 0xFFFFE9A8 else 0xFFB9B0F2; g.p(x, y, c); if (i % 5 == 0) { g.p(x - 1, y, mul(c, .7)); g.p(x + 1, y, mul(c, .7)); g.p(x, y - 1, mul(c, .7)); g.p(x, y + 1, mul(c, .7)) } }
        g.rect(0, FLOOR - 3, W, 1, 0xFFB98AB4); g.rect(0, FLOOR - 2, W, 2, 0xFF8E5F92)
        for (y in FLOOR until H) for (x in 0 until W) { // wooden boards
            val row = (y - FLOOR) / 5; val seam = (y - FLOOR) % 5 == 0; val end = (x + row * 41) % 67 == 0; val grain = (x / 7 + row * 3) % 5 == 0 && (y - FLOOR) % 5 == 2
            g.p(x, y, mul(if (row % 2 == 0) 0xFF8D5567 else 0xFF875062, (if (seam) 0.88 else if (end) 0.84 else if (grain) 0.95 else 1.0) * (0.86 + (y - FLOOR) / 260.0)))
        }
        for (x in 0 until W) { g.shade(x, FLOOR, 0.8); g.shade(x, FLOOR + 1, 0.9) }
        window(g, hour, snow = "tree" in things)
        ovenX = if ("desk" in things) 16 else 27
        val lit = sky(hour) != Sky.Day
        // From the back to the front.
        for (id in BACK_TO_FRONT) if (id in things || id == "bed") { if (moving && id == "musicbox") musicBox(g, false) else draw(g, id, lit) }
        for (id in things) if (id !in BACK_TO_FRONT) draw(g, id, lit)
        return g.a
    }
    /** Her room with more wall [above] it and more floor [below] it, so it fills a whole screen. */
    fun tall(things: Collection<String>, hour: Int, above: Int, below: Int): IntArray {
        val g = Px(W, above + H + below); room(things, hour).copyInto(g.a, above * W)
        val stars = "wallpaper" in things
        for (y in 0 until above) for (x in 0 until W) {
            val up = (above - y) / 90.0 // the wall gets a little darker towards the ceiling
            g.p(x, y, mul(if (stars) 0xFF2E2A66 else 0xFF4A2C5E, (1 - up * 0.42).coerceAtLeast(0.5)).let { if (!stars && x / 6 % 2 == 0) mul(it, 1.07) else it })
        }
        if (stars) for (i in 0 until above) { val q = (i * 6151L + 977) * 104729L % 1000003; val x = (q % 94).toInt() + 1; val y = (q / 97 % above.coerceAtLeast(1)).toInt(); g.p(x, y, if (i % 3 == 0) 0xFFFFE9A8 else 0xFFB9B0F2) }
        for (y in H until H + below) for (x in 0 until W) {
            val row = (y - FLOOR) / 5; val seam = (y - FLOOR) % 5 == 0; val end = (x + row * 41) % 67 == 0; val grain = (x / 7 + row * 3) % 5 == 0 && (y - FLOOR) % 5 == 2
            g.p(x, above + y, mul(if (row % 2 == 0) 0xFF8D5567 else 0xFF875062, (if (seam) 0.88 else if (end) 0.84 else if (grain) 0.95 else 1.0) * (0.86 + (minOf(y, H) - FLOOR) / 260.0)))
        }
        return g.a
    }
    private val BACK_TO_FRONT = listOf("lights", "windowlights", "hourglass", "musicbox", "poster", "goldstar", "shelf", "placeshelf", "moon", "oven", "desk", "lamp", "plant", "pinboard", "bed", "plush", "rug", "fluffyrug", "beanbag", "aquarium", "tree")

    fun draw(g: Px, id: String, lit: Boolean) {
        when (id) {
            "tree" -> tree(g); "pinboard" -> pinboard(g); "oven" -> oven(g)
            "bed" -> bed(g); "rug" -> rug(g); "lamp" -> lamp(g, lit); "plant" -> plant(g); "poster" -> poster(g); "lights" -> lights(g); "windowlights" -> windowLights(g); "moon" -> moon(g)
            "plush" -> plush(g); "shelf" -> shelf(g); "beanbag" -> beanbag(g); "desk" -> desk(g); "aquarium" -> aquarium(g); "placeshelf" -> placeShelf(g); "fluffyrug" -> fluffyRug(g); "goldstar" -> goldStar(g); "hourglass" -> hourglass(g); "musicbox" -> musicBox(g)
        }
    }
    /** One thing by itself, for the list under her room: its own pixels, cut out. */
    fun alone(id: String): Px {
        val g = Px(W, H); draw(g, id, true)
        if (id == "wallpaper") { val r = room(listOf("wallpaper"), 12); val p = Px(20, 20); for (y in 0 until 20) for (x in 0 until 20) p.p(x, y, r[(y + 38) * W + x + 40].toLong() and 0xFFFFFFFFL); return p }
        var x0 = W; var x1 = -1; var y0 = H; var y1 = -1
        for (y in 0 until H) for (x in 0 until W) if (g.get(x, y) != 0) { x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y) }
        if (x1 < 0) return Px(1, 1)
        val o = Px(x1 - x0 + 1, y1 - y0 + 1)
        for (y in y0..y1) for (x in x0..x1) o.a[(y - y0) * o.w + x - x0] = g.get(x, y)
        return o
    }

    private fun window(g: Px, hour: Int, snow: Boolean = false) {
        val s = sky(hour)
        val (top, low) = when (s) { Sky.Night -> 0xFF101438 to 0xFF2B2F72; Sky.Dawn -> 0xFF7A86D8 to 0xFFFFC4A8; Sky.Day -> 0xFF63B8F5 to 0xFFC4ECFF; Sky.Dusk -> 0xFF4A3A8C to 0xFFFF9A7A }
        g.rect(10, 12, 28, 26, 0xFFF1D9EC); g.rect(11, 13, 26, 24, 0xFFC9A3C6)
        for (y in 14 until 36) for (x in 12 until 36) g.p(x, y, mix(top, low, (y - 14) / 22.0))
        when (s) {
            Sky.Night -> { for ((x, y) in listOf(15 to 17, 20 to 22, 27 to 25, 17 to 29, 33 to 28, 22 to 16)) g.p(x, y, 0xFFFFF6D0); g.ell(30.0, 19.0, 3.2, 3.2, 0xFFFFF0C0); g.ell(31.6, 18.0, 2.6, 2.6, 0xFF14183F) }
            Sky.Day -> { g.ell(30.0, 19.0, 3.0, 3.0, 0xFFFFF2A8); g.ell(18.0, 24.0, 4.0, 1.8, 0xFFFFFFFF); g.ell(21.0, 22.6, 3.0, 2.0, 0xFFFFFFFF) }
            else -> { for (y in 28 until 36) for (x in 24 until 34) if ((x + .5 - 29) * (x + .5 - 29) + (y - 33.0) * (y - 33.0) < 20) g.p(x, y, 0xFFFFE08A); g.ell(17.0, 21.0, 4.0, 1.2, 0xFFFFD9E4) }
        }
        for (x in 12 until 36) { val h = 32 + (2.0 * sin(x * 0.45)).toInt(); for (y in h until 36) g.p(x, y, if (snow) (if (y == h) 0xFFFFFFFF else if (s == Sky.Day) 0xFFE3F0FA else 0xFF9FA6D6) else if (s == Sky.Day) 0xFF5DAE84 else 0xFF3A2C62) } // hills
        g.rect(23, 14, 2, 22, 0xFFF1D9EC); g.rect(12, 24, 24, 1, 0xFFF1D9EC)
        g.box(8, 38, 32, 3, 0xFFF1D9EC, 0xFFFFFFFF, 0xFFB98AB4)
        for (side in 0..1) for (y in 10 until 40) for (i in 0 until 6 - (if (y in 24..28) 2 else 0)) { val x = if (side == 0) 6 + i else 41 - i; g.p(x, y, if (i % 3 == 0) 0xFFE58FB8 else 0xFFFFB3D2) } // curtains
        g.rect(4, 8, 40, 2, 0xFFE6B8D8)
    }

    private fun bed(g: Px) {
        for (x in 60 until 96) { g.shade(x, 80, 0.8); g.shade(x, 81, 0.88) }
        g.box(91, 44, 5, 36, 0xFF9A6BD0, 0xFFC79BF2, 0xFF6A4599) // headboard
        g.box(60, 58, 4, 22, 0xFF9A6BD0, 0xFFC79BF2, 0xFF6A4599)
        g.rect(63, 66, 29, 12, 0xFF7F55B5)
        g.box(63, 60, 29, 8, 0xFFFFF1FA, 0xFFFFFFFF, 0xFFE4C8E2) // mattress
        g.ell(86.0, 58.5, 5.4, 3.6, 0xFFE4D6FF); g.ell(86.0, 57.8, 5.0, 3.0, 0xFFFFFFFF) // pillow
        blanket(g)
    }
    private fun blanket(g: Px) {
        for (y in 59 until 76) for (x in 62 until 81) {
            val edge = x > 77; val fold = (75 - y) < (if (x % 6 < 3) 0 else 1)
            if (!fold) g.p(x, y, if (edge) 0xFFFFE3F2 else if ((x / 4 + y / 4) % 2 == 0) 0xFFFF8FC4 else 0xFFF277B0)
        }
        g.rect(62, 59, 19, 1, 0xFFFFC6E2)
    }
    /** What lies over her when she's in bed: drawn on top of her. */
    fun cover(): IntArray { val g = Px(W, H); for (y in 53 until 60) for (x in 63 until 81) { val top = 53 + ((x - 72) * (x - 72)) / 18; if (y >= top) g.p(x, y, if (y == top) 0xFFFFC6E2 else if ((x / 4 + y / 4) % 2 == 0) 0xFFFF8FC4 else 0xFFF277B0) }; blanket(g); return g.a }

    private fun rug(g: Px) {
        g.ell(46.0, 88.0, 21.0, 8.0, 0xFF5E3A86); g.ell(46.0, 87.4, 20.0, 7.3, 0xFFB48CFF); g.ell(46.0, 87.4, 16.0, 5.6, 0xFFFFD9F0); g.ell(46.0, 87.4, 12.5, 4.2, 0xFF7FE3F0); g.ell(46.0, 87.4, 8.0, 2.6, 0xFFFFF4FB)
        for (x in 27..65 step 3) { val y = 87.4 + 7.6 * kotlin.math.sqrt(maxOf(0.0, 1 - (x - 46.0) * (x - 46.0) / 420)); g.p(x, y.toInt() + 1, 0xFFE9D3FF) }
    }
    private fun lamp(g: Px, lit: Boolean) {
        g.ell(5.5, 69.0, 4.5, 1.6, 0xFF4A3158); g.rect(5, 46, 1, 23, 0xFFE9C98A)
        for (y in 0 until 9) { val w = 3 + y / 2; g.rect(5 - w, 38 + y, w * 2 + 1, 1, if (lit) mix(0xFFFFF3C0, 0xFFFFC46B, y / 9.0) else 0xFFE8C9A0) }
        g.rect(0, 46, 11, 1, if (lit) 0xFFFFE9A8 else 0xFFC9A680)
    }
    private fun plant(g: Px) {
        for ((dx, h, lean) in listOf(Triple(-3, 11, -4), Triple(-1, 15, -1), Triple(1, 16, 2), Triple(3, 12, 5), Triple(0, 9, -6))) for (i in 0..h) {
            val x = 49 + dx / 2 + lean * i * i / (h * h); val y = 60 - i; val w = if (i < 3 || i > h - 2) 1 else 2
            for (k in 0 until w) g.p(x + k, y, if (k == 0) 0xFF86E3A0 else 0xFF45B07A)
        }
        g.box(45, 60, 10, 2, 0xFFFFA878, 0xFFFFC9A6, 0xFFD97F55); for (y in 62 until 69) g.rect(46 + (y - 62) / 4, y, 8 - (y - 62) / 4 * 2, 1, if (y > 66) 0xFFC96F48 else 0xFFEE9263)
        g.p(48, 64, 0xFF5B2E22); g.p(51, 64, 0xFF5B2E22); g.rect(49, 65, 2, 1, 0xFF5B2E22) // a happy pot
    }
    private fun poster(g: Px) {
        g.rect(45, 15, 14, 19, 0xFF241640); g.rect(46, 16, 12, 17, 0xFF2F2160)
        g.ell(52.0, 24.0, 3.6, 3.6, 0xFFFF9AD0); g.ell(51.2, 23.2, 2.2, 2.0, 0xFFFFC9E8)
        for (i in -6..6) g.p(52 + i, 24 + i / 3, if (abs(i) < 4) 0xFFFFE9A8 else 0xFFE3B96A) // a planet with a ring
        for ((x, y) in listOf(47 to 18, 56 to 19, 48 to 30, 55 to 31, 51 to 17)) g.p(x, y, 0xFFFFFFFF)
        g.p(45, 15, 0xFFFFE27A); g.p(58, 15, 0xFFFFE27A)
    }
    private fun lights(g: Px) {
        val c = listOf(0xFFFFE27A, 0xFFFF9EC4, 0xFF7FE3F0, 0xFFB9F2A0)
        for (x in 0 until W) { val y = 2 + (3.0 * abs(sin(x * PI / 24))).toInt(); g.p(x, y, 0xFF3A2348); if (x % 6 == 3) { val k = c[x / 6 % 4]; g.p(x, y + 1, k); g.p(x, y + 2, k); g.p(x - 1, y + 2, mul(k, .8)); g.p(x + 1, y + 2, mul(k, .8)); g.p(x, y + 3, 0xFFFFFFFF) } }
    }
    /** The string around her window: over the rail in little bows, down both sides, and under the sill. */
    private val STRING: List<Pair<Int, Int>> = buildList {
        for (x in 5..42) add(x to 10 + (2.6 * abs(sin((x - 5) * PI / 12.4))).toInt())
        for (y in 11..41) add(43 + (if (y / 5 % 2 == 0) 0 else 1) to y)
        for (x in 42 downTo 5) add(x to 42 + (1.8 * abs(sin((x - 5) * PI / 12.4))).toInt())
        for (y in 41 downTo 11) add(4 - (if (y / 5 % 2 == 0) 0 else 1) to y)
    }
    val WARM = listOf(0xFFFFD58A, 0xFFFFC070, 0xFFFFE6B0)
    val WINDOW_LIGHTS: List<Pair<Int, Int>> = STRING.filterIndexed { i, _ -> i % 5 == 2 }.map { (x, y) -> x to y + 1 }
    private fun windowLights(g: Px) {
        for ((x, y) in STRING) g.p(x, y, 0xFF6A4A3A)
        WINDOW_LIGHTS.forEachIndexed { i, (x, y) -> val c = WARM[i % 3]; g.p(x, y - 1, 0xFF8A6A4A); g.rect(x, y, 2, 2, c); g.p(x, y, 0xFFFFF9E6) }
    }
    private fun moon(g: Px) {
        g.rect(66, 0, 1, 8, 0xFFCDB6E8)
        for (y in 7..19) for (x in 60..73) { val a = (x + .5 - 66.5) * (x + .5 - 66.5) + (y + .5 - 13) * (y + .5 - 13); val b = (x + .5 - 69.5) * (x + .5 - 69.5) + (y + .5 - 11.5) * (y + .5 - 11.5); if (a < 38 && b > 26) g.p(x, y, if (a > 27) 0xFFFFD98A else 0xFFFFF1BE) }
        g.p(63, 14, 0xFF8A6A3A); g.p(64, 16, 0xFFFF9EC4)
    }
    private fun plush(g: Px) = g.sprite(66, 50, listOf("p.....p", "pp...pp", "ppppppp", "pkpppkp", "ppprppp", ".ppppp.", "ppwwwpp", "ppwwwpp", ".ppppp."), mapOf('p' to 0xFF9ADCF2, 'k' to 0xFF20304A, 'r' to 0xFFFF8FB8, 'w' to 0xFFE6F9FF))
    private fun shelf(g: Px) {
        g.box(66, 36, 24, 2, 0xFFB67B56, 0xFFDDA27A, 0xFF85553A); g.rect(68, 38, 1, 2, 0xFF85553A); g.rect(87, 38, 1, 2, 0xFF85553A)
        var x = 67; for ((i, c) in listOf(0xFFFF8FB8, 0xFF7FE3F0, 0xFFFFE27A, 0xFFB48CFF, 0xFF86E39A).withIndex()) { val h = 8 + (i * 5) % 4; g.rect(x, 36 - h, 2, h, c); g.rect(x, 36 - h + 2, 2, 1, mul(c, .7)); x += if (i == 3) 3 else 2 }
        g.ell(84.0, 32.5, 3.2, 3.2, 0xFF8AB8FF); g.rect(82, 35, 4, 1, 0xFFE9C98A); g.p(83, 31, 0xFF7BE0A0); g.p(84, 32, 0xFF7BE0A0); g.p(85, 33, 0xFF7BE0A0) // books and a globe
    }
    /** How many places she knows: every few of them bring one more souvenir home. */
    @Volatile var places = 0
    const val PER_SOUVENIR = 8
    fun souvenirs() = (1 + places / PER_SOUVENIR).coerceIn(1, 6)
    /** A little shelf high on the wall, with something from the places she found. */
    private fun placeShelf(g: Px) {
        g.rect(75, 21, 20, 1, 0xFFE8B48C); g.rect(75, 22, 20, 1, 0xFFB67B56); g.rect(77, 23, 1, 2, 0xFF85553A); g.rect(92, 23, 1, 2, 0xFF85553A)
        for (x in 76 until 95) g.shade(x, 23, 0.86)
        val n = souvenirs()
        if (n >= 1) g.sprite(76, 18, listOf(".y.", "yyy", "y.y"), mapOf('y' to 0xFFFFE27A)) // a star that fell off a screen
        if (n >= 2) g.sprite(80, 18, listOf("b..", "bbb", "bbb"), mapOf('b' to 0xFF7FE3F0)) // a tiny folder
        if (n >= 3) g.sprite(84, 17, listOf("rr", "rr", ".w", ".w"), mapOf('r' to 0xFFFF7A9A, 'w' to 0xFFF1E4F4)) // a flag
        if (n >= 4) g.sprite(87, 18, listOf(".p.", "ppp", ".p."), mapOf('p' to 0xFFC79BF2)) // a gem
        if (n >= 5) g.sprite(91, 17, listOf("gg.", "ggg", ".n.", ".n."), mapOf('g' to 0xFF86E3A0, 'n' to 0xFF8A5A3A)) // a very small tree
        if (n >= 6) g.sprite(83, 13, listOf(".o.", "o.o", ".o."), mapOf('o' to 0xFFFFB36B)) // a ring that floats, nobody knows why
    }
    /** The gold star of a perfect test, on a pink ribbon. It smiles a bit. */
    private fun goldStar(g: Px) {
        g.p(60, 33, 0xFFF1D9EC); for (i in 1..2) { g.p(60 - i, 33 + i, 0xFFFF9EC4); g.p(60 + i, 33 + i, 0xFFFF9EC4) }
        g.sprite(55, 35, listOf(".....h.....", "....hyo....", "....hyo....", "hhhhyyyyyoo", ".hyyyyyyyo.", "..hykykyo..", "..hyyyyyo..", ".hyyykyyyo.", ".hyyo.oyyo.", ".yo.....oo."), mapOf('h' to 0xFFFFF3B8, 'y' to 0xFFFFD84F, 'o' to 0xFFE8A62E, 'k' to 0xFF7A4A12))
    }
    /** On her windowsill: golden sand that glows, and two tiny eyes that watch it go. (The falling grain is drawn on top: [GRAIN].) */
    private fun hourglass(g: Px) = g.sprite(27, 26, listOf("bbbbbbb", "gwwwwwg", "gskskog", "gsssoog", ".gsoog.", "..gsg..", "..gwg..", ".gwwwg.", "gwwswwg", "gwssowg", "gsssoog", "ddddddd"),
        mapOf('b' to 0xFFE9B65C, 'd' to 0xFFB9803A, 'g' to 0xFFF4FBFF, 'w' to 0xFF7FA9CE, 's' to 0xFFFFC64A, 'o' to 0xFFF29A2E, 'k' to 0xFF4A2412))
    /** Next to it on the windowsill, after her own drawing: gold, tiny stars on the side, a pink handle. The knob of the handle goes up and down while it plays ([KNOB]). */
    private fun musicBox(g: Px, knob: Boolean = true) = g.sprite(12, 28, listOf(".hhhhhh....", "hyyyyyyo...", "dddddddd...", "hyyyyyyo.kk", "hywyyyyo.kk", "hwwwywyopp.", "hywyyyyo...", "hyyywyyo...", "hyyyyyyo...", "dddddddd..."),
        mapOf('h' to 0xFFFFF0A8, 'y' to 0xFFFFD700, 'o' to 0xFFE0A21E, 'd' to 0xFFB9803A, 'w' to 0xFFFFFFFF, 'p' to 0xFFF06AAE) + if (knob) mapOf('k' to 0xFFFF9EDB) else emptyMap())
    /** The knob of its handle: this column, and the row it rests on. */
    const val KNOB_X = 21
    const val KNOB_Y = 31
    /** Where a grain falls: this column, from here to there. */
    val GRAIN = Triple(30, 32, 34)
    /** A cream-pink cloud of a rug next to her bed. Made for bouncing. */
    private fun fluffyRug(g: Px) {
        for ((x, y, r) in listOf(Triple(57.0, 91.0, 3.6), Triple(62.0, 93.6, 4.0), Triple(69.0, 94.4, 4.2), Triple(76.0, 93.4, 4.0), Triple(80.5, 90.6, 3.4), Triple(76.0, 87.4, 3.6), Triple(69.0, 86.6, 3.8), Triple(62.0, 87.4, 3.6))) g.ell(x, y + 1.2, r + 0.6, r * 0.62 + 0.4, 0xFFB98AB4)
        for ((x, y, r) in listOf(Triple(57.0, 91.0, 3.6), Triple(62.0, 93.6, 4.0), Triple(69.0, 94.4, 4.2), Triple(76.0, 93.4, 4.0), Triple(80.5, 90.6, 3.4), Triple(76.0, 87.4, 3.6), Triple(69.0, 86.6, 3.8), Triple(62.0, 87.4, 3.6))) g.ell(x, y, r, r * 0.62, 0xFFFFE3F2)
        g.ell(69.0, 90.4, 13.0, 4.6, 0xFFFFF4FB)
        for (i in 0 until 26) { val q = (i * 7919 + 131) % 997; val x = 58 + q % 23; val y = 87 + q / 23 % 8; g.p(x, y, 0xFFFFD3EA); g.p(x + 1, y - 1, 0xFFFFFFFF) } // tufts
    }
    /** Her little oven, against the wall under the window. Once she has a desk it fits right under that. */
    @Volatile var ovenX = 27
    const val OVEN_Y = 57
    /** Which of her bakes is in there today. */
    @Volatile var bake = 0
    private val BAKES = listOf(
        listOf("..........", "...r..r...", "..pphpph..", ".ppppppppp", "..cccccc.."), // cupcakes
        listOf("..........", "..hbbbhb..", ".bbhbbbhbb", ".bbbbbbbbb", "..bbbbbbb."), // a loaf
        listOf("....r.....", "..hhhhhh..", ".pppppppp.", ".cccccccc.", ".cccccccc."), // a cake
        listOf("..........", "..........", ".bb.bb.bb.", ".bkbkbbkb.", ".bb.bb.bb."), // cookies
    )
    private fun oven(g: Px) {
        val x = ovenX; val y = OVEN_Y
        for (i in 0 until 14) { g.shade(x + i, y + 14, 0.8) }
        g.sprite(x, y, listOf("hhhhhhhhhhhhhh", "dddddddddddddd", "hpcppcppcppyyd", "hppppppppppppd", "hpsssssssssspd", "hpnnnnnnnnnnpd", "hnwwwwwwwwwwnd", "hnwwwwwwwwwwnd", "hnwwwwwwwwwwnd", "hnvvvvvvvvvvnd", "hnvvvvvvvvvvnd", "hpnnnnnnnnnnpd", "dddddddddddddd", ".tt........tt."),
            mapOf('h' to 0xFFFFD0E4, 'p' to 0xFFFF9EC4, 'd' to 0xFFC94F88, 'c' to 0xFFFFFDF5, 'y' to 0xFFFFE27A, 's' to 0xFFF4F1FF, 'n' to 0xFF5A2A4A, 'w' to 0xFFD9702A, 'v' to 0xFFB9521F, 't' to 0xFF5A3048))
        g.sprite(x + 2, y + 6, BAKES[Math.floorMod(bake, BAKES.size)], mapOf('p' to 0xFFFF7FB2, 'h' to 0xFFFFE9F3, 'r' to 0xFFE23D5F, 'c' to 0xFFFFF1CF, 'b' to 0xFFF0BE78, 'k' to 0xFF4A2412))
    }
    /** What she found out for her hobby: a pin for every couple of finds. */
    @Volatile var finds = 0
    private fun pinboard(g: Px) {
        g.rect(44, 35, 10, 9, 0xFF85553A); g.rect(45, 36, 8, 7, 0xFFD9A06B); g.p(46, 38, 0xFFC68C58); g.p(51, 41, 0xFFC68C58); g.p(48, 42, 0xFFC68C58)
        val notes = listOf(Triple(45, 36, 0xFFFFF4C2), Triple(50, 39, 0xFFFFD3E4), Triple(48, 36, 0xFFCDEFFF), Triple(45, 40, 0xFFD9F7D0), Triple(51, 36, 0xFFFFE0B8))
        notes.take((1 + (finds - 1).coerceAtLeast(0) / 2).coerceIn(1, 5)).forEachIndexed { i, (x, y, c) -> g.rect(x, y, 2, 3, c); g.p(x + i % 2, y, listOf(0xFFFF5F7E, 0xFF5B7FD6, 0xFF3FA36C)[i % 3]) }
    }
    /** Her tree. The lights in it really glow (drawn on top: [TREE_LIGHTS]). */
    private fun tree(g: Px) {
        g.ell(13.0, 98.5, 11.0, 2.6, 0xFF4A2A44)
        g.rect(11, 92, 4, 5, 0xFF7A4B30); g.rect(11, 92, 1, 5, 0xFF9A6442)
        g.box(8, 95, 10, 4, 0xFFFF6FA5, 0xFFFFA9CB, 0xFFC94F88)
        for ((top, bottom, half) in listOf(Triple(78, 93, 11), Triple(69, 84, 9), Triple(62, 75, 6))) for (y in top..bottom) {
            val w = (half * (y - top + 1) / (bottom - top + 1.0)).toInt()
            for (x in 13 - w..13 + w) { val q = (x * 7 + y * 13) % 9; g.p(x, y, if (y == bottom || x == 13 + w) 0xFF1F6B4A else if (q == 0) 0xFF5CC48A else if (x < 13 - w / 3) 0xFF3FA36C else 0xFF2E8A5C) }
        }
        for (y in listOf(73, 82, 90)) for (x in 4..22) { val yy = y - (x - 13) / 5; if (g.get(x, yy) in GREENS) g.p(x, yy, if (x % 2 == 0) 0xFFFFE9A8 else 0xFFE8B45A) } // a golden chain
        for ((x, y) in TREE_LIGHTS) g.p(x, y, 0xFFFFFFFF)
        g.sprite(10, 57, listOf("...y...", "..yhy..", "yyyhyyy", ".yyyyy.", ".yy.yy."), mapOf('y' to 0xFFFFD84F, 'h' to 0xFFFFF9D8))
        // Two presents. One of them is for you.
        g.box(19, 93, 8, 6, 0xFF7FD6F5, 0xFFC4EFFF, 0xFF4B9CBF); g.rect(22, 93, 2, 6, 0xFFFFFDF5); g.p(21, 92, 0xFFFFFDF5); g.p(24, 92, 0xFFFFFDF5)
        g.box(1, 95, 6, 4, 0xFFC79BF2, 0xFFE4D0FF, 0xFF8F63C0); g.rect(3, 95, 1, 4, 0xFFFFE27A)
    }
    private val GREENS = listOf(0xFF1F6B4A, 0xFF5CC48A, 0xFF3FA36C, 0xFF2E8A5C).map { it.toInt() }
    val TREE_LIGHTS = listOf(11 to 68, 15 to 71, 9 to 75, 14 to 77, 18 to 80, 7 to 84, 12 to 86, 17 to 88, 21 to 91, 5 to 91, 10 to 81)
    private fun beanbag(g: Px) {
        g.ell(13.0, 95.5, 12.0, 3.0, 0xFF5A3048); g.ell(13.0, 90.0, 11.5, 7.0, 0xFF3FB8C4); g.ell(12.0, 85.5, 8.0, 6.0, 0xFF58D3DC); g.ell(13.5, 85.0, 5.4, 3.2, 0xFF3AA6B4); g.ell(9.0, 83.0, 2.6, 1.6, 0xFFA6F3F5)
    }
    private fun desk(g: Px) {
        g.box(13, 53, 29, 3, 0xFFC98A62, 0xFFEDB48C, 0xFF8E5A3E); for (x in listOf(14, 39)) g.rect(x, 56, 2, 14, 0xFF9C6445); g.box(30, 56, 9, 8, 0xFFB67850, 0xFFD69A70, 0xFF85553A); g.p(34, 60, 0xFFFFE27A)
        g.rect(19, 42, 15, 10, 0xFF2A1C3E); g.rect(20, 43, 13, 8, 0xFF3C62C8); for ((i, w) in listOf(7, 4, 9, 5).withIndex()) g.rect(21, 44 + i * 2, w, 1, listOf(0xFF7FE3F0, 0xFFFF9EC4, 0xFFFFE27A, 0xFFB9F2A0)[i]); g.rect(25, 52, 3, 1, 0xFF2A1C3E)
        g.rect(36, 49, 3, 4, 0xFFFF9EC4); g.p(39, 50, 0xFFFF9EC4) // a mug
    }
    private fun aquarium(g: Px) {
        for (x in 72 until 95) { g.shade(x, 101, 0.8); g.shade(x, 102, 0.88) }
        g.box(72, 96, 22, 6, 0xFF5B3A72, 0xFF8A62A6, 0xFF3C2450)
        for (y in 82 until 96) for (x in 73 until 93) g.p(x, y, if (y < 84) 0xFFBDEBFA else mix(0xFF58BFEA, 0xFF2A6FB8, (y - 84) / 12.0))
        for (y in 81 until 96) { g.p(72, y, 0xFFE6F9FF); g.p(93, y, 0xFFE6F9FF) }
        g.rect(73, 94, 20, 2, 0xFFF0D9A0); for ((x, h) in listOf(76 to 6, 77 to 4, 89 to 7, 90 to 5)) for (i in 0 until h) g.p(x + (i / 2 % 2), 93 - i, 0xFF63D59A)
        g.sprite(80, 86, listOf(".ooo.o", "okoooo", ".ooo.o"), mapOf('o' to 0xFFFFA24F, 'k' to 0xFF2A1C10)); g.sprite(84, 90, listOf("p.ppp.", "ppppkp", "p.ppp."), mapOf('p' to 0xFFFF9EDB, 'k' to 0xFF2A1C10))
    }

    // ---------- The door ----------

    /** In front of her door. [open] 0 is shut, 1 wide open; [locked] shows the padlock. */
    fun hall(open: Float, locked: Boolean): IntArray {
        val g = Px(W, H)
        for (y in 0 until FLOOR + 12) for (x in 0 until W) g.p(x, y, mix(0xFF1E1636, 0xFF35234F, y / 76.0).let { if ((x + y / 6 * 5) % 16 == 0 || y % 12 == 0) mul(it, 0.86) else it })
        for (y in FLOOR + 12 until H) for (x in 0 until W) g.p(x, y, mul(0xFF4A2F55, 0.75 + (y - 76) / 90.0 - if ((y - 76) % 7 == 0) 0.1 else 0.0))
        g.rect(0, 74, W, 2, 0xFF6B4A7A)
        // The frame, and what's behind the door: warm light.
        g.box(30, 16, 38, 60, 0xFFB98AB4, 0xFFF1D9EC, 0xFF7A4E7C); 
        for (y in 20 until 76) for (x in 34 until 64) { val d = kotlin.math.hypot(x - 49.0, (y - 50) * 0.6) / 24; g.p(x, y, mix(0xFFFFF3CC, 0xFFFF9FC4, d.coerceIn(0.0, 1.0))) }
        val w = (30 * (1 - open * 0.8f)).toInt()
        for (y in 20 until 76) for (i in 0 until w) {
            val u = i * 30 / maxOf(1, w) // the leaf turns on its left side
            val panel = (u in 4..25) && (y in 26..44 || y in 50..70)
            val edge = panel && (u == 4 || u == 25 || y == 26 || y == 44 || y == 50 || y == 70)
            g.p(34 + i, y, mul(if (edge) 0xFF7B4FC0 else if (panel) 0xFFA67BE8 else 0xFF9466DA, 1.0 - open * 0.25 + if (u == 0) -0.2 else 0.0))
        }
        if (open < 0.05f) {
            sign(g, 38, 29)
            g.ell(60.0, 48.0, 1.6, 1.6, 0xFFFFE27A)
            if (locked) { // a padlock and a chain
                for (x in 34 until 64) if (x % 3 != 0) g.p(x, 48 + ((x - 49) * (x - 49)) / 70 - 3, 0xFFC9C3DA)
                for (a in 0..12) { val t = PI * a / 12; g.p((49 + 3.2 * cos(t)).toInt(), (47 - 4.0 * sin(t)).toInt(), 0xFFDCD7EA) }
                g.box(44, 47, 10, 9, 0xFFFFC24F, 0xFFFFE9A8, 0xFFC98A2A); g.rect(48, 50, 2, 2, 0xFF4A2E10); g.rect(48, 52, 1, 2, 0xFF4A2E10)
            }
        } else { // light falls out onto the floor
            for (y in 76 until H) for (x in 0 until W) { val half = 15 * open + (y - 76) * 0.7 * open; if (abs(x - 49 - (y - 76) * 0.1) < half) g.p(x, y, mix(g.get(x, y).toLong() and 0xFFFFFFFFL, 0xFFFFD9A8, 0.55 * open * (1 - (y - 76) / 40.0))) }
        }
        return g.a
    }
    /** "NOVA" on a little plate. */
    private fun sign(g: Px, x: Int, y: Int) {
        g.box(x, y, 21, 9, 0xFFFFE9F6, 0xFFFFFFFF, 0xFFD9A8CC)
        val f = mapOf('N' to listOf("1001", "1101", "1011", "1001", "1001"), 'O' to listOf("111", "101", "101", "101", "111"), 'V' to listOf("101", "101", "101", "101", "010"), 'A' to listOf("010", "101", "111", "101", "101"))
        var left = x + 2
        "NOVA".forEachIndexed { i, ch -> f.getValue(ch).forEachIndexed { j, r -> r.forEachIndexed { k, b -> if (b == '1') g.p(left + k, y + 2 + j, if (i % 2 == 0) 0xFF9446C8 else 0xFFE0559A) } }; left += f.getValue(ch)[0].length + 1 }
    }
}
