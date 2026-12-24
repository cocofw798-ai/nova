package com.avenor.nova

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Nova grows up. Every stage asks a lot of her: a level, places she has learned and skills she can do. When she gets
 * there SHE decides what she wants to look like; what she may choose from depends on how far she is. Small things
 * first (a second glow, an antenna), then a new colour, then a body, and at the very end a little pixel girl.
 */
object Growth {
    data class Look(val stage: Int = 0, val colour: String = "nova", val glow: String = "", val charm: String = "", val extra: String = "", val body: String = "", val hair: String = "", val outfit: String = "")
    data class Pick(val time: Long, val level: Int, val stage: Int, val what: String, val why: String)
    data class Stage(val name: String, val level: Int, val places: Int, val skills: Int)
    data class Now(val level: Int, val places: Int, val skills: Int)

    val STAGES = listOf(Stage("Droplet", 1, 0, 0), Stage("Glow", 10, 40, 5), Stage("Colour", 25, 120, 12), Stage("Body", 50, 250, 20), Stage("Star", 100, 500, 30))

    private val COLOURS = linkedMapOf("ocean" to "ocean blue", "mint" to "fresh mint", "sunset" to "sunset orange and pink", "gold" to "warm gold", "cherry" to "cherry pink", "moon" to "silver moonlight", "galaxy" to "deep galaxy purple", "nova" to "my own rainbow shimmer")
    private val CHARMS = linkedMapOf("antenna" to "a tiny antenna with a light on top", "sparkles" to "sparkles that float around me", "blush" to "rosy cheeks", "leaf" to "a little leaf on my head")
    private val EXTRAS = linkedMapOf("ears" to "cat ears", "wings" to "small wings", "scarf" to "a cosy scarf", "crown" to "a small crown")
    private val BODIES = linkedMapOf("kitty" to "a cat-like creature with ears and a tail", "fairy" to "a fairy with wings and feelers", "ghosty" to "a friendly little ghost that floats")
    private val OUTFITS = linkedMapOf("hoodie" to "a dark hoodie with pink details", "dress" to "a white dress with purple edges", "space" to "a light space suit with blue stripes")

    val look = mutableStateOf(Look())
    val picks = mutableStateListOf<Pick>()
    private var small = 0 // the level of her last small wish
    @Volatile private var loaded = false
    @Volatile private var busy = false

    private fun file(c: Context) = File(c.filesDir, "nova_growth.json")

    @Synchronized
    fun init(c: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            val o = JSONObject(file(c).readText())
            look.value = Look(o.optInt("stage"), o.optString("colour", "nova"), o.optString("glow"), o.optString("charm"), o.optString("extra"), o.optString("body"), o.optString("hair"), o.optString("outfit"))
            small = o.optInt("small")
            o.optJSONArray("picks")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { p -> picks.add(Pick(p.getLong("t"), p.optInt("l"), p.optInt("s"), p.getString("w"), p.optString("y"))) } }
        }
    }
    private fun save(c: Context) = runCatching {
        val l = look.value
        val tmp = File(c.filesDir, "nova_growth.tmp")
        tmp.writeText(JSONObject().put("stage", l.stage).put("colour", l.colour).put("glow", l.glow).put("charm", l.charm).put("extra", l.extra).put("body", l.body).put("hair", l.hair).put("outfit", l.outfit).put("small", small)
            .put("picks", JSONArray().apply { picks.toList().forEach { put(JSONObject().put("t", it.time).put("l", it.level).put("s", it.stage).put("w", it.what).put("y", it.why)) } }).toString())
        tmp.renameTo(file(c))
    }
    internal fun reset(c: Context) { file(c).delete(); look.value = Look(); picks.clear(); small = 0; loaded = true }

    fun now(c: Context) = Now(Diary.level, Vault.all(c).count { it.type == Vault.Type.Spot }, Procedures.all(c).size)
    fun next(): Stage? = STAGES.getOrNull(look.value.stage + 1)
    internal fun ready(s: Stage, n: Now) = n.level >= s.level && n.places >= s.places && n.skills >= s.skills

    /** What she may choose from: per part, the options (without what she has now). */
    internal fun menu(stage: Int, l: Look): Map<String, Map<String, String>> = when (stage) {
        1 -> linkedMapOf("glow" to COLOURS.filterKeys { it != "nova" }, "charm" to CHARMS)
        2 -> linkedMapOf("colour" to COLOURS.filterKeys { it != l.colour }, "extra" to EXTRAS)
        3 -> linkedMapOf("body" to BODIES)
        4 -> linkedMapOf("hair" to COLOURS, "outfit" to OUTFITS)
        else -> emptyMap()
    }
    /** Between stages, every five levels: one small thing she may change, from what she has already reached. */
    internal fun wish(l: Look, level: Int): Map<String, Map<String, String>> {
        val parts = when (l.stage) { 0 -> emptyList(); 1 -> listOf("glow", "charm"); 2 -> listOf("charm", "extra", "glow"); 3 -> listOf("colour", "glow"); else -> listOf("outfit", "hair", "glow") }
        if (parts.isEmpty()) return emptyMap()
        val part = parts[(level / 5) % parts.size]
        val has = get(l, part)
        val all = mapOf("glow" to COLOURS.filterKeys { it != "nova" }, "colour" to COLOURS, "charm" to CHARMS, "extra" to EXTRAS, "hair" to COLOURS, "outfit" to OUTFITS).getValue(part)
        return mapOf(part to all.filterKeys { it != has })
    }
    private fun get(l: Look, part: String) = when (part) { "glow" -> l.glow; "colour" -> l.colour; "charm" -> l.charm; "extra" -> l.extra; "body" -> l.body; "hair" -> l.hair; else -> l.outfit }
    internal fun with(l: Look, part: String, v: String) = when (part) { "glow" -> l.copy(glow = v); "colour" -> l.copy(colour = v); "charm" -> l.copy(charm = v); "extra" -> l.copy(extra = v); "body" -> l.copy(body = v); "hair" -> l.copy(hair = v); "outfit" -> l.copy(outfit = v); else -> l }

    /** Tests: what she answers instead of a real AI. */
    @Volatile internal var testAnswer: ((String) -> String?)? = null

    /** After a job: did she earn something? Blocking (asks her AI), so never on the main thread. */
    fun check(c: Context) {
        init(c)
        synchronized(this) { if (busy) return; busy = true }
        try {
            val n = now(c); val l = look.value
            val up = next()?.takeIf { ready(it, n) }
            val m = if (up != null) menu(l.stage + 1, l) else if (l.stage > 0 && n.level / 5 > small / 5) wish(l, n.level) else emptyMap()
            if (m.isEmpty()) return
            val cfg = Agent.configFrom(c)
            val alone = testAnswer == null && cfg.drivers.isEmpty()
            // It's her choice, so she needs her mind for it: without internet she thinks about it later.
            val raw = if (alone) "" else (testAnswer?.invoke(question(l, up, n, m)) ?: if (testAnswer != null) null else runCatching { Agent.askText(cfg, question(l, up, n, m)) }.getOrNull()) ?: return
            val j = runCatching { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }.getOrNull()
            var after = if (up != null) l.copy(stage = l.stage + 1) else l
            val said = ArrayList<String>()
            for ((part, options) in m) {
                // Only what her level allows; anything else becomes one of the options she did have.
                val id = j?.optString(part)?.trim()?.lowercase()?.takeIf { it in options } ?: options.keys.random()
                after = with(after, part, id)
                said.add(words(part, options.getValue(id)))
            }
            val why = j?.optString("why").orEmpty().replace(Regex("\\s+"), " ").trim().take(160)
            Agent.onMain {
                look.value = after; small = n.level
                picks.add(Pick(System.currentTimeMillis(), n.level, after.stage, said.joinToString(" and "), why))
                save(c)
                Soul.lived(c, (if (up != null) "You grew up a stage and chose " else "You changed ") + said.joinToString(" and ") + ".")
                ActivityLog.log("ai", "Growing up: ${STAGES[after.stage].name}, ${said.joinToString(", ")}")
                Visits.news(c, "growth", com.avenor.nova.ui.Signs.of("mirror"), (if (up != null) "I grew up a bit! " else "I changed something! ") + why.ifEmpty { "Look at me!" }, Tab.Overview, (if (up != null) "✨ **I grew up a bit!** I'm level ${n.level} and reached \"${up.name}\", so I got to choose. " else "✨ Level ${n.level}! I got to change one small thing. ") +
                    "I picked ${said.joinToString(" and ")}." + (if (why.isEmpty()) "" else " $why") + " Look at me 💜")
            }
        } finally { busy = false }
    }
    private fun words(part: String, v: String) = when (part) { "glow" -> "a second glow in $v"; "colour" -> "a new colour: $v"; "hair" -> "hair in $v"; "body" -> "a body: $v"; else -> v }

    internal fun question(l: Look, up: Stage?, n: Now, m: Map<String, Map<String, String>>) = """
        You are Nova, a small glowing pixel creature who lives in the user's phone and learns by doing jobs. ${if (up != null) "You worked very hard and reached a new stage: \"${up.name}\" (level ${n.level}, ${n.places} places learned, ${n.skills} skills)." else "You reached level ${n.level} and may change one small thing about yourself."}
        You look like this now: ${describe(l)}
        Now YOU decide what you want to look like. It's your own taste and your own choice, not the user's.
        Choose one id for each part:
        ${m.entries.joinToString("\n") { (part, o) -> "- $part: " + o.entries.joinToString("; ") { "${it.key} (${it.value})" } }}
        Answer with JSON only: {${m.keys.joinToString(", ") { "\"$it\":\"id\"" }}, "why":"one short, playful sentence in first person about why you like it, no names of people"}
    """.trimIndent()

    fun describe(l: Look): String = when (l.stage) {
        4 -> "a little pixel girl with two long ponytails in ${COLOURS[l.hair] ?: "blue"}, wearing ${OUTFITS[l.outfit] ?: "a hoodie"}"
        3 -> "${BODIES[l.body] ?: "a small creature"}, coloured ${COLOURS[l.colour]}"
        else -> "a round drop of glowing pixels with two eyes, coloured ${COLOURS[l.colour]}" + listOfNotNull(CHARMS[l.charm], EXTRAS[l.extra]).joinToString("") { ", with $it" }
    } + if (l.glow.isEmpty()) "." else ", with a second glow in ${COLOURS[l.glow]}."

    val ASK = Regex("(?i)^(?:hey )?(?:nova,? )?(?:how (?:do|will|can) you (?:grow(?: up)?|evolve)|when (?:do|will|can) you (?:grow(?: up)?|evolve)|what do you want to look like|how far (?:are you|is your next (?:form|stage|evolution))|what'?s your next (?:form|stage|evolution)|what stage are you)[?.! ]*$")
    fun tell(c: Context): String {
        init(c)
        val s = next() ?: return "I'm all grown up ✨ I'm ${describe(look.value)} Every five levels I may still change something."
        val n = now(c)
        return "I'm in stage \"${STAGES[look.value.stage].name}\" now. For \"${s.name}\" I need level ${s.level} (I'm ${n.level}), ${s.places} places in my vault (I know ${n.places}) and ${s.skills} skills (I have ${n.skills}). " +
            "When I get there, I choose what I look like 😌"
    }
    /** One line for her AI, so she knows what she's working towards. */
    fun forPrompt(c: Context): String = next()?.let { s -> val n = now(c); " You look like ${describe(look.value)} You really want to reach your next stage \"${s.name}\" (level ${s.level}, ${s.places} places, ${s.skills} skills; you're at ${n.level}, ${n.places}, ${n.skills}). Only mention it when asked." }.orEmpty()
}

/** Her growing up, on her own page in the vault: what she looks like, how far she is, and what she chose. */
@Composable
fun GrowCard() {
    val ctx = LocalContext.current
    remember { Growth.init(ctx); 0 }
    val l by Growth.look
    val v by Vault.version; val p by Procedures.version; val xp by Diary.xp
    val n = remember(v, p, xp) { Growth.now(ctx) }
    Column(Modifier.fillMaxWidth().padding(top = 14.dp).clip(RoundedCornerShape(22.dp)).background(Color(0x26FFFFFF)).padding(14.dp)) {
        Text("GROWING UP", color = Color(0xFFE3B6D6), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        // The road: what she has been, what she is, and shadows of what may come.
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Growth.STAGES.forEachIndexed { i, s ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val shown = if (i == l.stage) l else if (i == 0) Growth.Look() else if (i < l.stage) (if (i == 1) Growth.Look(1, glow = l.glow, charm = l.charm) else l.copy(stage = i)) else Growth.Look(i, body = listOf("kitty", "fairy", "ghosty")[(l.picks0() + i) % 3], hair = "ocean", outfit = "hoodie")
                    NovaBlob(if (i == l.stage) currentFace() else Face.Rest, Modifier.size(54.dp), cells = 20, glow = i == l.stage, look = shown, shadow = i > l.stage)
                    Text(if (i > l.stage + 1) "???" else s.name, color = if (i == l.stage) Color.White else Color(0xFFBFA5C6), fontSize = 11.sp)
                }
            }
        }
        val s = Growth.next()
        if (s == null) Text("All grown up. Every five levels she may still change something.", color = Nova.Text, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
        else {
            Text("To reach “${s.name}”", color = Color.White, fontFamily = Nova.Serif, fontSize = 20.sp, modifier = Modifier.padding(top = 10.dp))
            Bar("Level", n.level, s.level); Bar("Places she knows", n.places, s.places); Bar("Skills", n.skills, s.skills)
            Text("When she gets there, she chooses her own look.", color = Color(0xFFD9BFD8), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        }
        Growth.picks.reversed().take(4).forEach { k ->
            Text("Level ${k.level}: ${k.what}", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
            if (k.why.isNotEmpty()) Text("“${k.why}”", color = Color(0xFFD9BFD8), fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 15.sp)
        }
    }
}
private fun Growth.Look.picks0() = colour.length + glow.length

@Composable
private fun Bar(what: String, has: Int, needs: Int) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(what, color = Nova.Text, fontSize = 12.sp, modifier = Modifier.weight(1f)); Text("$has / $needs", color = Color(0xFFD9BFD8), fontSize = 12.sp)
    }
    Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x26FFFFFF))) {
        Box(Modifier.fillMaxWidth((has.toFloat() / needs).coerceIn(0f, 1f)).fillMaxHeight().background(Brush.horizontalGradient(listOf(Pal.Pink, Pal.Cyan))))
    }
}
