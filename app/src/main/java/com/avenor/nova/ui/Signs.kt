package com.avenor.nova.ui

import org.json.JSONObject

/**
 * What Nova holds up when she comes over: little pixel pictures instead of words. Most are fixed signs; what she wishes
 * for she draws herself ([parse]), as crooked as it comes out.
 */
object Signs {
    private fun px(rows: List<String>, colours: Map<Char, Long>) = RoomArt.Px(rows.maxOf { it.length }, rows.size).apply { sprite(0, 0, rows, colours) }
    private const val INK = 0xFF5A3A63
    private val ALL: Map<String, () -> RoomArt.Px> = mapOf(
        "gift" to { px(listOf("...rr.rr...", "..r..r..r..", "...rrrrr...", "ppppprppppp", "ppppprppppp", ".qqqqrqqqq.", ".qqqqrqqqq.", ".qqqqrqqqq.", ".qqqqrqqqq.", ".qqqqrqqqq."), mapOf('r' to 0xFFFF6FA5, 'p' to 0xFFC79BF2, 'q' to 0xFFA976DE)) },
        "door" to { px(listOf("..bbbbbbb..", ".bddddddb..", ".bdhhhhdb..", ".bdhhhhdb..", ".bddddddb..", ".bddddddb..", ".bdddddyb..", ".bddddddb..", ".bdhhhhdb..", ".bdhhhhdb..", ".bddddddb.."), mapOf('b' to 0xFF6B4226, 'd' to 0xFFC98456, 'h' to 0xFFE2A97C, 'y' to 0xFFFFD84F)) },
        "compass" to { px(listOf("...bbbbb...", "..bwwwwwb..", ".bwwwwwrwb.", "bwwwwwrrwwb", "bwwwwrrwwwb", "bwwwkkkwwwb", "bwwwkkwwwwb", "bwwkkwwwwwb", ".bwkwwwwwb.", "..bwwwwwb..", "...bbbbb..."), mapOf('b' to 0xFFD69A3C, 'w' to 0xFFFFFDF5, 'r' to 0xFFFF5F7E, 'k' to 0xFF5B7FD6)) },
        "letter" to { px(listOf("bbbbbbbbbbb", "bbwwwwwwwbb", "bwbwwwwwbwb", "bwwbwwwbwwb", "bwwwbrbwwwb", "bwwwrrrwwwb", "bwwbwrwbwwb", "bwbwwwwwbwb", "bbbbbbbbbbb"), mapOf('b' to 0xFFB58AD0, 'w' to 0xFFFFFDF5, 'r' to 0xFFFF6FA5)) },
        "book" to { px(listOf(".bbbb.bbbb.", "bwwwwbwwwwb", "bwggwbwggwb", "bwwwwbwwwwb", "bwggwbwggwb", "bwwwwbwwwwb", "bwgwwbwggwb", "bwwwwbwwwwb", ".bbbbbbbbb."), mapOf('b' to 0xFF5B7FD6, 'w' to 0xFFFFFDF5, 'g' to 0xFFB9B3C9)) },
        "star" to { px(listOf(".....h.....", "....hyo....", "....hyo....", "hhhhyyyyyoo", ".hyyyyyyyo.", "..hyyyyyo..", "..hyyyyyo..", ".hyyyoyyyo.", ".hyyo.oyyo.", ".yo.....oo."), mapOf('h' to 0xFFFFF3B8, 'y' to 0xFFFFD84F, 'o' to 0xFFE8A62E)) },
        "sprout" to { px(listOf("..ggg...gg.", ".ggggg.gggg", ".gghgggghgg", "..ggg.gggg.", ".....gg....", ".....gg....", ".....gg....", ".bbbbbbbbb.", "..nnnnnnn..", "..nnnnnnn..", "...nnnnn..."), mapOf('g' to 0xFF6FD48A, 'h' to 0xFFB9F2A0, 'b' to 0xFFE79A6B, 'n' to 0xFFCB7A50)) },
        "target" to { px(listOf("...rrrrr...", "..rwwwwwr..", ".rwwrrrwwr.", "rwwrwwwrwwr", "rwrwwrwwrwr", "rwrwrrrwrwr", "rwrwwrwwrwr", "rwwrwwwrwwr", ".rwwrrrwwr.", "..rwwwwwr..", "...rrrrr..."), mapOf('r' to 0xFFFF5F7E, 'w' to 0xFFFFFDF5)) },
        "mirror" to { px(listOf("...yyyyy...", "..ybbbbby..", ".ybbbbwbby.", ".ybbbwbbby.", ".ybbwbbbby.", ".ybbbbbbby.", "..ybbbbby..", "...yyyyy...", ".....y.....", ".....y.....", "....yyy...."), mapOf('y' to 0xFFE9B65C, 'b' to 0xFFB5E6F7, 'w' to 0xFFFFFFFF)) },
        "dim" to { px(listOf("...yyyy....", "..yyyy...s.", ".yyyy......", ".yyyy....s.", "yyyyy......", "yyyyy......", "yyyyyy....y", ".yyyyyyyyyy", ".yyyyyyyyy.", "..yyyyyyy..", "....yyy...."), mapOf('y' to 0xFFFFD36B, 's' to 0xFFB48CFF)) },
        "bright" to { px(listOf(".....y.....", ".y...y...y.", "..y.....y..", "....ooo....", "...ooooo...", "yy.ooooo.yy", "...ooooo...", "....ooo....", "..y.....y..", ".y...y...y.", ".....y....."), mapOf('y' to 0xFFFFC64A, 'o' to 0xFFFFA53D)) },
        "battery" to { px(listOf("...bbbbb...", ".bbbbbbbbb.", ".bwwwwwwwb.", ".bwwwwwwwb.", ".bwwwwwwwb.", ".bwwwwwwwb.", ".bwwwwwwwb.", ".brrrrrrrb.", ".brrrrrrrb.", ".bbbbbbbbb."), mapOf('b' to INK, 'w' to 0xFFFFFDF5, 'r' to 0xFFFF5F7E)) },
        "rotate" to { px(listOf("..bbbb.....", "..bwwb..k..", "..bwwb..kk.", "..bwwb.kkkk", "..bwwb..kk.", "..bbbb..k..", "...........", ".bbbbbbbbb.", ".bwwwwwwwb.", ".bwwwwwwwb.", ".bbbbbbbbb."), mapOf('b' to INK, 'w' to 0xFFB5E6F7, 'k' to 0xFFFF6FA5)) },
        "sound" to { px(listOf("....k......", "...kk...p..", "kkkkk.p..p.", "kkkkk..p.p.", "kkkkk..p.p.", "kkkkk..p.p.", "kkkkk.p..p.", "...kk...p..", "....k......"), mapOf('k' to INK, 'p' to 0xFFFF6FA5)) },
        "bell" to { px(listOf(".....y.....", "....yyy....", "...yhyyy...", "..yhyyyyy..", "..yhyyyyy..", "..yhyyyyy..", "..yyyyyyy..", ".ooooooooo.", "ooooooooooo", "....kkk....", ".....k....."), mapOf('y' to 0xFFFFD84F, 'h' to 0xFFFFF9D8, 'o' to 0xFFF2A93B, 'k' to INK)) },
        "help" to { px(listOf("....yyy....", "...yyyyy...", "..yyhyyyy..", "..yhyyyyy..", "..yyyyyyy..", "...yyyyy...", "....yyy....", "....kkk....", "....kkk....", ".....k....."), mapOf('y' to 0xFFFFD84F, 'h' to 0xFFFFF9D8, 'k' to INK)) },
        "heart" to { px(listOf(".pp...pp.", "phpp.pppp", "phppppppp", "ppppppppp", ".ppppppp.", "..ppppp..", "...ppp...", "....p...."), mapOf('p' to 0xFFFF6FA5, 'h' to 0xFFFFD3E4)) },
        "tree" to { px(listOf(".....y.....", "....yyy....", "....gyg....", "...ggggg...", "...rgggb...", "..ggggggg..", "..gggyggg..", ".gbgggggrg.", ".ggggggggg.", "gggrgggbggg", "ggggggggggg", "....nnn....", "....nnn...."), mapOf('g' to 0xFF3FA36C, 'y' to 0xFFFFD84F, 'r' to 0xFFFF5F7E, 'b' to 0xFF7FD6F5, 'n' to 0xFF8A5A3A)) },
        "firework" to { px(listOf(".....y.....", ".p...y...b.", "..p..y..b..", "...p...b...", ".....w.....", "yyy.www.yyy", ".....w.....", "...b...p...", "..b..y..p..", ".b...y...p.", ".....y....."), mapOf('y' to 0xFFFFC64A, 'p' to 0xFFFF6FA5, 'b' to 0xFF5B9FE6, 'w' to 0xFFFF9E3D)) },
        "cup" to { px(listOf("...hhppppd...", "...hhppppd...", "..hhpppppdd..", "..hhpppppdd..", "..wwwwwwwww..", ".hhppppppppd.", ".hhppppppppd.", ".hhppppppppd.", "hhppppppppppd", "hhppppppppppd", "hhppppppppppd", "ddddddddddddd"), mapOf('p' to 0xFFFF7FB4, 'h' to 0xFFFFB9D6, 'd' to 0xFFC94F88, 'w' to 0xFFFFF1C9)) },
        "cups" to { px(listOf("......pp......", ".....hppd.....", ".....hppd.....", "....hppppd....", "....dddddd....", "..pp......pp..", ".hppd....hppd.", ".hppd.y..hppd.", "hppppdyyhppppd", "dddddd.ydddddd"), mapOf('p' to 0xFFFF7FB4, 'h' to 0xFFFFB9D6, 'd' to 0xFFC94F88, 'y' to 0xFFFFC64A)) },
        "rock" to { px(listOf("....gggg...", "..gghhggg..", ".ghhhhgggg.", ".ghhhggggdg", "gghhggggddg", "ggggggggddg", "gggdggggddg", ".gggggdddg.", "..ggddddg.."), mapOf('g' to 0xFFA39BB8, 'h' to 0xFFD2CCE0, 'd' to 0xFF7C7394)) },
        "paper" to { px(listOf("bbbbbbbb...", "bwwwwwwbb..", "bwggggwbbb.", "bwwwwwwwwb.", "bwgggggggwb", "bwwwwwwwwwb", "bwggggggwwb", "bwwwwwwwwwb", "bwgggggggwb", "bwwwwwwwwwb", "bbbbbbbbbbb"), mapOf('b' to 0xFF5B7FD6, 'w' to 0xFFFFFFFF, 'g' to 0xFFB9C6EA)) },
        "scissors" to { px(listOf(".s.......s.", ".ss.....ss.", "..ss...ss..", "...ss.ss...", "....sks....", "....sss....", "...rr.rr...", ".rrrr.rrrr.", ".r..r.r..r.", ".r..r.r..r.", ".rrrr.rrrr."), mapOf('s' to 0xFF9FB3C8, 'k' to INK, 'r' to 0xFFFF5F7E)) },
        "cross" to { px(listOf("k.....k", "kk...kk", ".kk.kk.", "..kkk..", ".kk.kk.", "kk...kk", "k.....k"), mapOf('k' to 0xFF9A86A8)) },
    )
    val names get() = ALL.keys
    fun of(name: String): RoomArt.Px = (ALL[name] ?: ALL.getValue("gift"))()

    private val DIGITS = mapOf('0' to "xxxx.xx.xx.xxxx", '1' to ".x.xx..x..x.xxx", '2' to "xxx..xxxxx..xxx", '3' to "xxx..xxxx..xxxx", '4' to "x.xx.xxxx..x..x", '5' to "xxxx..xxx..xxxx", '6' to "xxxx..xxxx.xxxx",
        '7' to "xxx..x..x..x..x", '8' to "xxxx.xxxxx.xxxx", '9' to "xxxx.xxxx..xxxx")
    /** Her grade on a sheet of paper, the way a teacher writes it: red, with a line under it. */
    fun grade(g: Double): RoomArt.Px {
        val t = if (g >= 10) "10" else String.format(java.util.Locale.US, "%.1f", g)
        val wide = t.length * 4 - t.count { it == '.' } * 2 - 1
        val p = RoomArt.Px(wide + 6, 15)
        p.rect(0, 0, p.w, p.h, 0xFFFFFDF5); p.rect(0, p.h - 1, p.w, 1, 0xFFE0D3E8); p.rect(p.w - 1, 0, 1, p.h, 0xFFE0D3E8)
        val c = if (g >= 5.5) 0xFF3FA565 else 0xFFE5484D
        var x = 3
        for (ch in t) if (ch == '.') { p.p(x, 8, c); x += 2 } else { DIGITS.getValue(ch).forEachIndexed { i, b -> if (b == 'x') p.p(x + i % 3, 4 + i / 3, c) }; x += 4 }
        p.rect(3, 11, wide, 1, c)
        return p
    }

    // ---------- What she draws herself ----------

    const val MAX = 16
    /** Her drawing as she gave it ({"rows":[…],"colours":{…}}), tidied up and packed in one line. Empty when it isn't a drawing. */
    fun pack(o: JSONObject?): String {
        val rows = o?.optJSONArray("rows") ?: return ""
        val cols = o.optJSONObject("colours") ?: o.optJSONObject("colors") ?: return ""
        val c = LinkedHashMap<Char, String>()
        for (k in cols.keys()) if (k.length == 1 && k[0] != '.' && k[0] != ' ' && k[0] !in "|;=") Regex("(?i)^#?([0-9a-f]{6})$").find(cols.optString(k).trim())?.let { c[k[0]] = it.groupValues[1].uppercase() }
        val l = (0 until rows.length()).map { rows.optString(it).take(MAX).map { ch -> if (ch in c) ch else '.' }.joinToString("") }.take(MAX).dropWhile { r -> r.all { it == '.' } }.dropLastWhile { r -> r.all { it == '.' } }
        val filled = l.sumOf { r -> r.count { it != '.' } }
        if (l.size < 5 || filled < 14 || l.count { r -> r.any { it != '.' } } < 5) return ""
        return c.entries.filter { e -> l.any { e.key in it } }.take(10).joinToString(";") { "${it.key}=${it.value}" } + "|" + l.joinToString("|")
    }
    fun unpack(s: String): RoomArt.Px? = runCatching {
        val parts = s.split('|'); val c = parts[0].split(';').associate { it[0] to (0xFF000000L or it.substring(2).toLong(16)) }
        px(parts.drop(1).also { require(it.size >= 5) }, c)
    }.getOrNull()
    /** What she's told about drawing. */
    const val HOW = "\"draw\":{\"rows\":[\"one string per row, one letter per pixel, . is empty\"],\"colours\":{\"letter\":\"#RRGGBB\"}} (your own little pixel drawing of it: 10 to 14 rows, every row equally wide, 10 to 14 letters, 2 to 5 colours, the thing itself as big as it fits, no letters or words in it)"
}
