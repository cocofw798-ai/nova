package com.avenor.nova

import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

/** Nova's own room. */
@Composable
fun RoomPage() {
    val ctx = LocalContext.current
    remember { Room.init(ctx); Growth.init(ctx); Hobby.init(ctx); Play.init(ctx); runCatching { RoomArt.places = Growth.now(ctx).places }; 0 }
    val stage by Room.stage
    LaunchedEffect(stage) { withContext(Dispatchers.IO) { runCatching { if (stage < 2) Room.begin(ctx) else { Room.check(ctx); Soul.grow(ctx) } } } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        var hello by remember { mutableStateOf("") }
        if (stage == 0) Door() else Living(hello, onSaid = { hello = "" })
        if (stage == 2) {
            Wishes { hello = it }
            ScrapbookCard()
            HerHobby()
            Drawings()
            WhoSheIs()
            InHere()
        }
    }
}

private fun picture(px: IntArray, w: Int = RoomArt.W, h: Int = RoomArt.H): ImageBitmap = android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()

/** A picture made of pixels, blown up without blurring. */
@Composable
private fun Pixels(img: ImageBitmap, modifier: Modifier, tint: ColorFilter? = null, alpha: Float = 1f) =
    Canvas(modifier) { drawImage(img, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.None, colorFilter = tint, alpha = alpha) }

/** The stage: a frame with the picture in it, and everything placed by pixel ([cell]). */
@Composable
private fun Stage(tall: Boolean = false, content: @Composable BoxScope.(cell: Dp) -> Unit) = if (tall) BoxWithConstraints(Modifier.fillMaxSize()) {
    // The whole screen is her room: more wall above it, more floor below it (drawn by [RoomBehind]).
    val cell = maxWidth / RoomArt.W
    Box(Modifier.offset(y = cell * wallAbove(maxWidth.value, maxHeight.value)).requiredSize(maxWidth, cell * RoomArt.H).align(Alignment.TopStart)) { content(cell) }
} else BoxWithConstraints(Modifier.fillMaxWidth().widthIn(max = 520.dp)) {
    val cell = maxWidth / RoomArt.W
    Box(Modifier.fillMaxWidth().height(cell * RoomArt.H).clip(RoundedCornerShape(22.dp)).border(1.dp, veil(0x40FFFFFF), RoundedCornerShape(22.dp))) { content(cell) }
}

/** How many rows of wall go above her room, so that the front of it ends where the glass begins. */
private fun wallAbove(w: Float, h: Float): Int = ((h * 0.655f - w / RoomArt.W * RoomArt.H) / (w / RoomArt.W)).toInt().coerceAtLeast(4)

/** What's in her room now, the way she has it today. */
@Composable
private fun ownThings(): List<String> = Room.things.map { it.id }.let { l -> Season.things().let { s -> if ("tree" in s) l - "beanbag" + s else l + s } }

/** Her room over the whole screen, and the little soft picture of it for the glass. */
@Composable
fun RoomBehind(back: Backdrop, size: IntSize, show: Boolean) {
    val ctx = LocalContext.current
    remember { Room.init(ctx); 0 }
    if (size == IntSize.Zero) return
    val own = ownThings(); val hour = Worlds.hour; val bake = remember(hour) { Bakery.today().kind }
    val img = remember(own, hour, bake, size) {
        RoomArt.bake = bake
        val cell = size.width / RoomArt.W.toFloat(); val above = wallAbove(size.width.toFloat(), size.height.toFloat())
        val rows = (size.height / cell).toInt() + 2; val below = (rows - above - RoomArt.H).coerceAtLeast(0)
        val px = RoomArt.tall(own, hour, above, below)
        val out = picture(px, h = above + RoomArt.H + below)
        back.set(Glass.soften(px, RoomArt.W, above + RoomArt.H + below, 2), size.width)
        out
    }
    if (show) Canvas(Modifier.fillMaxSize()) {
        val c = this.size.width / RoomArt.W
        drawImage(img, dstSize = IntSize(this.size.width.toInt(), (c * img.height).toInt()), filterQuality = FilterQuality.None)
    }
}

/** A little window on her room. */
@Composable
fun RoomThumb() { val own = ownThings(); val img = remember(own, Worlds.hour) { picture(RoomArt.room(own, Worlds.hour)) }; Canvas(Modifier.fillMaxSize()) { val c = maxOf(size.width / RoomArt.W, size.height / RoomArt.H); drawImage(img, dstOffset = androidx.compose.ui.unit.IntOffset(((size.width - c * RoomArt.W) / 2).toInt(), ((size.height - c * RoomArt.H) / 2).toInt()), dstSize = IntSize((c * RoomArt.W).toInt(), (c * RoomArt.H).toInt()), filterQuality = FilterQuality.None) } }

/** Living in the app's own home: her room over the whole screen, with her in it. */
@Composable
fun RoomHome() {
    val ctx = LocalContext.current
    remember { Room.init(ctx); Growth.init(ctx); Hobby.init(ctx); Play.init(ctx); runCatching { RoomArt.places = Growth.now(ctx).places }; 0 }
    val stage by Room.stage
    LaunchedEffect(stage) { withContext(Dispatchers.IO) { runCatching { if (stage == 2) { Room.check(ctx); Soul.grow(ctx) } } } }
    if (stage == 2) Living("", {}, tall = true) else Stage(tall = true) { cell -> Her(currentFace(), 46f, 86f, cell, false) }
}

/** What she says, right above her. [x] and [y]: her feet, in pixels of the room. */
@Composable
private fun BoxScope.Bubble(text: String, x: Float, top: Float, cell: Dp) {
    if (text.isEmpty()) return
    val wide = cell * RoomArt.W; val w = 210.dp
    Box(Modifier.fillMaxWidth().height((cell * top).coerceAtLeast(64.dp)), contentAlignment = Alignment.BottomStart) {
        Text(text, color = Color(0xFF3A1B3E), fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.offset(x = (cell * x - w / 2).coerceIn(6.dp, wide - w - 6.dp)).width(w).clip(RoundedCornerShape(16.dp)).background(Color(0xF5FFF4FB)).padding(horizontal = 13.dp, vertical = 9.dp))
    }
}

/** Nova herself, standing with her feet at [x], [y]. */
@Composable
private fun Her(face: Face, x: Float, y: Float, cell: Dp, walking: Boolean, size: Float = 28f, alpha: Float = 1f, bounce: Boolean = false) {
    val time by rememberTime()
    val hop = if (bounce) abs(sin(time * 5.5f)) * 9f else if (walking) abs(sin(time * 7)) * 1.6f else 0f
    // Round, her body ends higher in her box than with legs.
    val feet = if (Growth.look.value.stage >= 3) 0.93f else 0.86f
    Canvas(Modifier.offset(cell * (x - 6), cell * (y - 1.2f)).size(cell * 12, cell * 2.6f)) { drawOval(Color.Black.copy(alpha = 0.28f * alpha)) }
    // She's made of light: without this the rug and the plant would shine through her.
    if (Growth.look.value.stage < 3) Canvas(Modifier.offset(cell * (x - size / 2), cell * (y - size * feet - hop)).size(cell * size)) { drawCircle(Color(0xFF241033).copy(alpha = 0.9f * alpha), this.size.width * 0.27f) }
    NovaBlob(face, Modifier.offset(cell * (x - size / 2), cell * (y - size * feet - hop)).size(cell * size).alpha(alpha), glow = false)
}

// ---------- The door ----------

@Composable
private fun Door() {
    val ctx = LocalContext.current
    val first by Room.first
    val x = remember { Animatable(-12f) }; val y = remember { Animatable(92f) }
    val open = remember { Animatable(0f) }; val fade = remember { Animatable(1f) }
    var locked by remember { mutableStateOf(true) }
    var walking by remember { mutableStateOf(true) }
    var face by remember { mutableStateOf(Face.Rest) }
    var says by remember { mutableStateOf("") }
    var ask by remember { mutableStateOf(false) }
    var turned by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        x.animateTo(17f, tween(2000, easing = LinearEasing)); walking = false
        face = Face.Think; says = "…?"
        for (i in 0 until 24) { if (Room.first.value != null) break; delay(250) } // her own words, if her AI is quick enough
        says = first?.door ?: Room.DOOR.first(); face = Face.Rest; ask = true
    }
    LaunchedEffect(turned) {
        if (!turned) return@LaunchedEffect
        ask = false; face = Face.Happy; says = "!!!"
        delay(350); locked = false; delay(450); says = ""
        open.animateTo(1f, tween(1500))
        walking = true
        coroutineScope { launch { x.animateTo(52f, tween(1300, easing = LinearEasing)) }; launch { y.animateTo(77f, tween(1300, easing = LinearEasing)) } }
        fade.animateTo(0f, tween(500))
        Room.opened(ctx)
    }
    val step = (open.value * 14).toInt()
    val img = remember(step, locked) { picture(RoomArt.hall(step / 14f, locked)) }
    Text("There's a door you haven't seen before…", color = Nova.PinkLight, fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 20.hs, modifier = Modifier.padding(vertical = 10.dp))
    Stage { cell ->
        Pixels(img, Modifier.fillMaxSize())
        Her(face, x.value, y.value, cell, walking, alpha = fade.value)
        // Next to her on the floor, so the lock and her name stay in sight.
        if (says.isNotEmpty()) Box(Modifier.offset(x = cell * 31, y = cell * 78).size(cell * 62, cell * 25), contentAlignment = Alignment.CenterStart) {
            Text(says, color = Color(0xFF3A1B3E), fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xF5FFF4FB)).padding(horizontal = 13.dp, vertical = 9.dp))
        }
    }
    Box(Modifier.padding(top = 16.dp).heightIn(min = 44.dp)) { if (ask) PinkPill("🔑 Open the door for her") { turned = true } }
}

// ---------- Living there ----------

private enum class Pose { Stand, Walk, Bed }

private val WINDOW = 6..41 to 8..40
private val BED = 60..95 to 44..80
/** What's at this spot of the room: her things, the bed or the window. */
private fun at(px: Int, py: Int, own: List<String>): String? {
    // The nearest thing whose own pixels are there (drawn alone on an empty sheet), the front ones first.
    for (id in own.reversed()) if (id != "wallpaper" && id != "lights") { val g = RoomArt.Px(RoomArt.W, RoomArt.H); RoomArt.draw(g, id, false); for (dy in -2..2) for (dx in -2..2) if (g.get(px + dx, py + dy) != 0) return id }
    if (px in BED.first && py in BED.second) return "bed"
    if (px in WINDOW.first && py in WINDOW.second) return "window"
    return null
}

@Composable
private fun Living(hello: String, onSaid: () -> Unit, tall: Boolean = false) {
    val ctx = LocalContext.current
    val stage by Room.stage
    // While the tree stands there, the beanbag is somewhere behind it.
    val own = ownThings()
    val running by Agent.running
    val asleep by Dreams.asleep
    val plays by MusicBox.plays; val hums by MusicBox.hums
    // You leave her room, or put the phone away: the music stops.
    DisposableEffect(Unit) { onDispose { MusicBox.stop(); MusicBox.hums.value = false } }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { MusicBox.stop() }
    val x = remember { Animatable(if (stage == 1) 20f else 46f) }; val y = remember { Animatable(86f) }
    var pose by remember { mutableStateOf(Pose.Stand) }
    var says by remember { mutableStateOf("") }
    var glee by remember { mutableStateOf(false) }
    var hmm by remember { mutableStateOf(false) }
    var poke by remember { mutableIntStateOf(0) }
    val fresh by Room.fresh
    val target = remember { mutableStateOf<Pair<String?, Pair<Float, Float>>?>(null) }
    val night = remember { mutableStateOf(hour()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); night.value = hour() } }

    val guide by Room.guide
    LaunchedEffect(stage, running, asleep, poke, hello, fresh, guide) {
        suspend fun walk(tx: Float, ty: Float) {
            if (pose == Pose.Bed) { pose = Pose.Walk; coroutineScope { launch { x.animateTo(56f, tween(500)) }; launch { y.animateTo(82f, tween(500)) } } }
            pose = Pose.Walk
            val ms = (hypot(tx - x.value, (ty - y.value) * 1.4f) * 62).toInt().coerceAtLeast(60)
            coroutineScope { launch { x.animateTo(tx, tween(ms, easing = LinearEasing)) }; launch { y.animateTo(ty, tween(ms, easing = LinearEasing)) } }
            pose = Pose.Stand
        }
        suspend fun tell(t: String, happy: Boolean = false, ms: Long = 1400L + t.length * 55L) { says = t; glee = happy; delay(ms); says = ""; glee = false }
        /** She winds up her music box for herself: you see the notes, but the phone stays quiet. */
        suspend fun hum(ms: Long) { MusicBox.hums.value = true; try { tell(listOf("La la la…", "Hmm hm hmmm…", "Tadaa dada…").random(), happy = true, ms = ms) } finally { MusicBox.hums.value = false } }
        suspend fun bed() { walk(57f, 82f); pose = Pose.Walk; coroutineScope { launch { x.animateTo(76f, tween(650)) }; launch { y.animateTo(58f, tween(650)) } }; pose = Pose.Bed }
        says = ""; glee = false; hmm = false
        if (pose == Pose.Walk) pose = Pose.Stand
        // The very first time: she looks around, and picks her first thing.
        if (stage == 1) {
            walk(44f, 84f)
            for (i in 0 until 12) { if (Room.first.value != null) break; delay(250) }
            tell(Room.first.value?.inside ?: Room.INSIDE.first(), happy = true, ms = 5200)
            walk(30f, 86f); walk(52f, 88f)
            hmm = true; tell("It's a bit empty though… Can I pick something? Hmm…", ms = 3600); hmm = false
            Room.moveIn(ctx)
            return@LaunchedEffect // moving in changes the stage, and she goes on below
        }
        val new = Room.things.lastOrNull()?.takeIf { System.currentTimeMillis() - it.time < 8000 && it.why.isNotEmpty() && Room.things.size == 1 && poke == 0 }
        if (new != null) { Room.thing(new.id)?.at?.let { walk(it.first.toFloat(), it.second.toFloat()) }; tell("${Room.thing(new.id)?.name?.replaceFirstChar { it.uppercase() }}! ${new.why}", happy = true, ms = 6000) }
        // Something new since you were last here: she shows you first, whatever time it is.
        if (fresh.isNotEmpty() && !running) {
            val gift = Room.GIFTS.any { it.thing.id == fresh }; val own1 = Room.things.firstOrNull { it.id == fresh }
            Room.thing(fresh)?.at?.let { walk(it.first.toFloat(), it.second.toFloat()) }
            tell(if (gift) "You really made it for me!! Look! Look!!" else "Look, this is new!", happy = true, ms = 4200)
            own1?.why?.takeIf { it.isNotEmpty() }?.let { tell(it, happy = true) }
            if (fresh == "musicbox") { hum(4000); tell("Tap it! Then you can hear it too.", happy = true) }
            Room.shown(ctx); return@LaunchedEffect // and she goes on with her day below
        }
        // She fetched you to show you something of hers.
        if (guide.isNotEmpty() && !running) {
            val g = guide; tell("Come! This way!", happy = true, ms = 1500)
            Room.thing(g)?.at?.let { walk(it.first.toFloat(), it.second.toFloat()) }
            tell(Room.about(g), happy = true); tell(listOf("Isn't it lovely?", "I look at it every day.", "Thanks for coming along 💜").random(), happy = true)
            Room.guide.value = ""; return@LaunchedEffect
        }
        if (hello.isNotEmpty()) { if (pose == Pose.Bed) walk(50f, 86f); tell(hello, happy = true, ms = 4200); onSaid(); return@LaunchedEffect }
        target.value?.let { (id, spot) ->
            target.value = null
            when {
                id == "her" -> { if (pose == Pose.Bed) { walk(50f, 86f); tell("Huh? What? I'm awake!") } else tell((if (Moods.now.value == Moods.State.Grumpy) GRUMP else TICKLE).random(), happy = Moods.now.value != Moods.State.Grumpy) }
                running -> {}
                id == "bed" -> { walk(56f, 82f); tell(Room.about("bed")); bed(); delay(20_000) }
                id == "musicbox" -> { walk(spot.first, spot.second); val h = hour(); val did = MusicBox.tap(ctx, h); tell(MusicBox.says(did, h), happy = did == MusicBox.Did.Plays) }
                else -> { walk(spot.first, spot.second); if (id != null) tell(Room.about(id), happy = Room.things.any { it.id == id }) }
            }
        }
        if (running) { // at work: nothing to see here but a busy blob
            if ("desk" in own) walk(28f, 78f) else if ("hourglass" in own) walk(30f, 79f) else walk(46f, 84f)
            says = "Working on something for you…"; awaitCancellation()
        }
        if (asleep || night.value >= 23 || night.value < 6) { if (pose != Pose.Bed) { if (poke > 0) delay(4000); bed() }; awaitCancellation() }
        while (true) {
            repeat((3..5).random()) {
                delay((1500L..4500L).random())
                val t = Room.things.toList().randomOrNull()?.takeIf { (0..2).random() == 0 }
                if (t != null) { Room.thing(t.id)?.at?.let { walk(it.first.toFloat(), it.second.toFloat()) }; if (t.id == "musicbox" && !MusicBox.plays.value) hum(7000) else if ((0..1).random() == 0) tell(Moods.lines().ifEmpty { MUSE }.random(), happy = Moods.now.value == Moods.State.Excited) else delay(1500) }
                else { val ty = (76..92).random().toFloat(); walk((if (ty > 82) (30..62).random() else (14..56).random()).toFloat(), ty); if (Moods.now.value != null && (0..2).random() == 0) tell(Moods.lines().random(), happy = Moods.now.value == Moods.State.Excited) }
            }
            if (Moods.now.value == Moods.State.Excited) continue // no naps today
            bed(); delay((25_000L..45_000L).random())
            walk(48f, 86f)
        }
    }

    val hour = night.value
    val bake = remember(hour) { Bakery.today().kind }
    val img = remember(own, hour, bake) { RoomArt.bake = bake; picture(RoomArt.room(own, hour, moving = true)) }
    val cover = remember { picture(RoomArt.cover()) }
    val inBed = pose == Pose.Bed
    val feels by Moods.now
    val face = when { inBed -> Face.Sleep; glee -> Face.Happy; hmm -> Face.Think; pose == Pose.Walk -> Moods.face(); else -> currentFace() }
    val dark = RoomArt.sky(hour) != RoomArt.Sky.Day
    if (!tall) Text(if (inBed) "Shh, she's sleeping" else if (running) "She's at work" else when (feels) { Moods.State.Sleepy -> "She's getting sleepy"; Moods.State.Grumpy -> "She's hungry: charge the phone"; Moods.State.Excited -> "She's over the moon"; null -> "Nova's room" }, color = Nova.PinkLight, fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 20.hs, modifier = Modifier.padding(vertical = 10.dp))
    Stage(tall) { cell ->
        val time by rememberTime()
        Pixels(img, Modifier.fillMaxSize().pointerInput(own, inBed) {
            detectTapGestures { o ->
                val px = o.x / size.width * RoomArt.W; val py = o.y / size.height * RoomArt.H
                if (Room.stage.intValue < 2) return@detectTapGestures
                target.value = when {
                    abs(px - x.value) < 9 && py in y.value - 22..y.value + 2 -> "her" to (x.value to y.value)
                    else -> at(px.toInt(), py.toInt(), own).let { id ->
                        val spot = if (id == "window") 26 to 78 else id?.let { Room.thing(it)?.at }
                        id to (spot?.let { it.first.toFloat() to it.second.toFloat() } ?: (px.coerceIn(8f, 88f) to py.coerceIn(74f, 94f)))
                    }
                }
                poke++
            }
        })
        // Lights that really glow.
        Canvas(Modifier.fillMaxSize()) {
            val c = size.width / RoomArt.W
            if (inBed) drawRect(Color(0xFF0A0620).copy(alpha = 0.42f))
            // Hardly any power left: her lights are low, and flicker now and then.
            else if (feels == Moods.State.Grumpy) drawRect(Color(0xFF0A0620).copy(alpha = 0.30f + if ((time * 0.9f) % 5f < 0.18f) 0.2f else 0f))
            fun glow(gx: Float, gy: Float, r: Float, col: Color, a: Float) = drawCircle(Brush.radialGradient(listOf(col.copy(alpha = a), Color.Transparent), Offset(gx * c, gy * c), r * c), r * c, Offset(gx * c, gy * c))
            if ("lamp" in own && dark) glow(5f, 44f, 34f, Color(0xFFFFD27A), if (inBed) 0.12f else 0.34f)
            if ("moon" in own && dark) glow(66f, 13f, 22f, Color(0xFFFFE9A8), 0.26f + 0.05f * sin(time * 1.3f))
            if ("lights" in own) for (i in 0 until 16) glow(i * 6 + 3f, 6f, 6f, listOf(Color(0xFFFFE27A), Color(0xFFFF9EC4), Color(0xFF7FE3F0), Color(0xFFB9F2A0))[i % 4], (0.28f + 0.22f * sin(time * 2 + i * 1.7f)).coerceAtLeast(0f))
            // Her fairy lights: soft and warm, breathing slowly, brighter once it gets dark.
            if ("windowlights" in own) {
                val on = if (dark) 1f else 0.45f
                glow(24f, 26f, 32f, Color(0xFFFFB866), 0.17f * on)
                RoomArt.WINDOW_LIGHTS.forEachIndexed { i, (bx, by) -> glow(bx + .5f, by + .5f, 4.6f, RoomArt.WARM[i % 3].let { Color(it) }, (0.42f + 0.16f * sin(time * 0.9f + i * 0.8f)) * on) }
            }
            // Her hourglass: a grain at a time, and quicker while she works.
            if ("hourglass" in own) {
                glow(30.5f, 32f, 13f, Color(0xFFFF9E3D), (0.34f + 0.08f * sin(time * 0.8f)) * if (dark) 1f else 0.6f)
                val (gx, from, to) = RoomArt.GRAIN; val q = (time * if (running) 1.6f else 0.7f) % 1f
                drawRect(Color(0xFFFFD98A), Offset(gx * c, (from + (q * (to - from + 1)).toInt()) * c), androidx.compose.ui.geometry.Size(c, c))
            }
            // Her music box: the handle glows softly and turns while it plays, and the notes float up.
            if ("musicbox" in own) {
                val on = plays || hums || running; val kx = RoomArt.KNOB_X; val ky = RoomArt.KNOB_Y + if (on) listOf(0, 1, 3, 1)[(time * 3.2f).toInt() % 4] else 0
                glow(kx + 1f, ky + 1f, 7f, Color(0xFFFF8FCE), (0.42f + 0.12f * sin(time * 1.2f)) * if (dark) 1f else 0.7f)
                drawRect(Color(0xFFFF9EDB), Offset(kx * c, ky * c), androidx.compose.ui.geometry.Size(c * 2, c * 2))
                if (on) for (i in 0 until 4) {
                    val q = (time * 0.26f + i / 4f) % 1f; val nx = 14f + i * 2.4f + sin(q * 6f + i * 1.9f) * 2f; val ny = 26f - q * 20f
                    val col = listOf(Color(0xFFFFE27A), Color(0xFFFF9EDB), Color(0xFF9DEBF5), Color(0xFFD9BFFF))[i].copy(alpha = (q * 7f).coerceAtMost(1f) * (1 - q))
                    drawRect(col, Offset(nx * c, ny * c), androidx.compose.ui.geometry.Size(c * 2, c * 1.4f)); drawRect(col, Offset((nx + 1.3f) * c, (ny - 3f) * c), androidx.compose.ui.geometry.Size(c * .7f, c * 3f))
                    if (i % 2 == 0) drawRect(col, Offset((nx + 2f) * c, (ny - 3f) * c), androidx.compose.ui.geometry.Size(c * 1.1f, c * .9f))
                }
            }
            // Her oven: warm light that flickers a little, and steam when there's room for it.
            if ("oven" in own) {
                val ox = if ("desk" in own) 16f else 27f; val oy = RoomArt.OVEN_Y.toFloat()
                glow(ox + 7f, oy + 8.5f, 15f, Color(0xFFFFA23D), (0.36f + 0.06f * sin(time * 2.3f) + 0.03f * sin(time * 7f)) * if (dark) 1f else 0.6f)
                if (ox > 20f) for (i in 0 until 3) { val q = (time * 0.28f + i / 3f) % 1f; drawRect(Color.White.copy(alpha = 0.55f * (1 - q) * (q * 6f).coerceAtMost(1f)), Offset((ox + 4 + i * 2.6f + sin(q * 7f + i) * 1.1f) * c, (oy - 1.5f - q * 8f) * c), androidx.compose.ui.geometry.Size(c * 1.1f, c * 1.1f)) }
            }
            if ("goldstar" in own) glow(60.5f, 40f, 15f, Color(0xFFFFD84F), (0.30f + 0.10f * sin(time * 1.1f)) * if (dark) 1f else 0.55f)
            if ("tree" in own) {
                glow(13f, 80f, 24f, Color(0xFFFFC46B), if (dark) 0.26f else 0.10f)
                RoomArt.TREE_LIGHTS.forEachIndexed { i, (bx, by) ->
                    val on = (0.55f + 0.45f * sin(time * 1.6f + i * 2.1f)).coerceIn(0.12f, 1f); val col = listOf(Color(0xFFFF6F8E), Color(0xFFFFD84F), Color(0xFF7FD6F5), Color(0xFFC79BF2))[i % 4]
                    glow(bx + .5f, by + .5f, 4.4f, col, 0.75f * on); drawRect(col.copy(alpha = on), Offset(bx * c, by * c), androidx.compose.ui.geometry.Size(c, c))
                }
                glow(13.5f, 59.5f, 8f, Color(0xFFFFE9A8), 0.42f + 0.16f * sin(time * 2.2f))
                // Snow outside: behind the bars of her window.
                for (i in 0 until 14) { val fx = (13 + (i * 37 % 22) + (0.9f * sin(time * 0.8f + i)).toInt()); val fy = 14 + ((time * (1.6f + i % 3 * 0.5f) + i * 5.3f) % 18f).toInt(); if (fx in 12..35 && !("musicbox" in own && fx < 23 && fy > 27) && fx != 23 && fx != 24 && fy != 24) drawRect(Color.White.copy(alpha = 0.9f), Offset(fx * c, fy * c), androidx.compose.ui.geometry.Size(c, c)) }
            }
            // Confetti, for the day she got a good grade.
            if (feels == Moods.State.Excited && !inBed) for (i in 0 until 34) {
                val fy = (time * (7f + i % 5 * 1.7f) + i * 13.7f) % 104f - 4f; val fx = (i * 29.3f) % 96f + 2.2f * sin(time * 1.4f + i)
                drawRect(listOf(Color(0xFFFF8FCE), Color(0xFFFFD84F), Color(0xFF7FE3F0), Color(0xFFB9F2A0), Color(0xFFC79BF2))[i % 5].copy(alpha = 0.9f), Offset(fx * c, fy * c), androidx.compose.ui.geometry.Size(c * if (i % 2 == 0) 1.1f else 0.7f, c * if (i % 2 == 0) 0.7f else 1.1f))
            }
            if ("aquarium" in own) for (i in 0 until 3) { val q = (time * 0.35f + i * 0.37f) % 1f; drawRect(Color(0xCCEFFBFF), Offset((79 + i * 4) * c, (93 - q * 9) * c), androidx.compose.ui.geometry.Size(c * 0.8f, c * 0.8f)) }
        }
        // On her fluffy rug she can't stand still.
        val boing = "fluffyrug" in own && pose == Pose.Stand && !running && abs(x.value - 69f) < 3f && abs(y.value - 92f) < 3f
        Her(if (boing) Face.Happy else face, x.value, y.value, cell, pose == Pose.Walk, bounce = boing)
        if (inBed) {
            Pixels(cover, Modifier.fillMaxSize(), alpha = 0.96f)
            for (i in 0 until 3) { val q = (time * 0.22f + i / 3f) % 1f; Text("z", color = Color.White.copy(alpha = (1 - q) * 0.9f), fontSize = (12 + q * 12).sp, fontFamily = Nova.Sans, modifier = Modifier.offset(cell * (82 + q * 5 + sin(q * 9) * 1.5f), cell * (40 - q * 16))) }
        }
        Bubble(says, x.value, y.value - 27f, cell)
    }
    if (stage == 2 && !tall) Text("Tap her, or something in her room.", color = Nova.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
}
private fun hour() = Room.testHour ?: Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
internal val TICKLE = listOf("Hihi, that tickles!", "Hey! Hi! It's you!", "Boop yourself.", "You came to visit me 💜", "Careful, I'm made of light.")
internal val GRUMP = listOf("Hey! Not on an empty battery.", "Poke the charger, not me.", "Hmpf. …okay, that was a bit funny.")
private val MUSE = listOf("I love it here.", "Hmm, should this go a bit to the left?", "Mine, mine, mine.", "La la la…", "This is my favourite spot. Today.")

// ---------- Her wishes, and what's in here ----------

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(top = 14.dp).clip(RoundedCornerShape(22.dp)).background(film(0x26FFFFFF)).padding(14.dp), content = content)
@Composable
private fun Head(t: String) = Text(t, color = ink(0xFFE3B6D6), fontSize = 12.sp, fontFamily = Nova.Sans)
@Composable
internal fun QuietPill(label: String, onClick: () -> Unit) = Text(label, color = Nova.Text, fontSize = 13.sp,
    modifier = Modifier.clip(RoundedCornerShape(50)).background(film(0x14FFFFFF)).border(0.6.dp, veil(0x33FFFFFF), RoundedCornerShape(50)).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp))

internal fun send(c: Context, title: String, text: String) = runCatching {
    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
internal fun copy(c: Context, text: String) = runCatching { c.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Nova", text)) }

@Composable
private fun Wishes(onAnswer: (String) -> Unit) {
    val ctx = LocalContext.current
    val asked = Room.wishes.firstOrNull { it.state == "asked" }
    val yes = Room.wishes.filter { it.state == "yes" }
    if (asked != null) Card {
        Head("She's asking for something")
        remember(asked.art) { Signs.unpack(asked.art) }?.let { Box(Modifier.padding(top = 10.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFFFF8EC)).padding(12.dp)) { VisitOverlay.Pic(it, 84.dp) } }
        Text(asked.what.replaceFirstChar { it.uppercase() }, color = Nova.Text, fontFamily = Nova.Serif, fontSize = 24.hs, modifier = Modifier.padding(top = 6.dp))
        if (asked.why.isNotEmpty()) Text("“${asked.why}”", color = ink(0xFFD9BFD8), fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 16.hs)
        if (asked.looks.isNotEmpty()) Text(asked.looks, color = Nova.Text, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PinkPill("Yes, you can have it") { onAnswer(Room.answer(ctx, asked.id, true)) }
            QuietPill("No, sorry") { onAnswer(Room.answer(ctx, asked.id, false)) }
        }
    }
    if (yes.isNotEmpty()) Card {
        Head("Waiting to be built")
        yes.forEach { w ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("✦ ${w.what}", color = Nova.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text("Take off", color = Nova.Muted, fontSize = 12.sp, modifier = Modifier.clickable { Room.forget(ctx, w.id) }.padding(8.dp))
            }
        }
        var copied by remember(yes.size) { mutableStateOf(false) }
        Text("Send this list to Claude. Her things get drawn and come with the next version.", color = ink(0xFFD9BFD8), fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PinkPill(if (copied) "Copied ✓" else "Copy her list") { copy(ctx, Room.listText()); copied = true }
            QuietPill("Share") { send(ctx, "Nova's wishes", Room.listText()) }
        }
    }
}

/** Her notebook: what she's curious about, and what she found out. */
@Composable
private fun HerHobby() {
    val t by Hobby.topic
    val finds = Hobby.finds.toList()
    if (t == null && finds.isEmpty()) return
    var all by remember { mutableStateOf(false) }
    Card {
        Head("Her hobby")
        t?.let {
            Text(it.name, color = Nova.Text, fontFamily = Nova.Serif, fontSize = 24.hs, modifier = Modifier.padding(top = 6.dp))
            Text("“${it.why}”", color = ink(0xFFD9BFD8), fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 16.hs, lineHeight = 20.hs)
        } ?: Text("She's looking for something new to be curious about.", color = Nova.Text, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        finds.reversed().take(if (all) 40 else 3).forEach { f ->
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Paper(f.art, "book", 52.dp); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.fact, color = Nova.Text, fontSize = 14.sp, lineHeight = 19.sp)
                    if (f.about != t?.name) Text(f.about, color = Nova.Muted, fontSize = 12.sp)
                }
            }
        }
        if (finds.size > 3) Text(if (all) "Show less" else "All ${finds.size} finds", color = Nova.PinkLight, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp).clickable { all = !all }.padding(vertical = 6.dp))
        if (Hobby.past.isNotEmpty()) Text("Before this: ${Hobby.past.takeLast(4).joinToString(", ")}.", color = Nova.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        Text("She picked it herself. She reads on Wikipedia while the phone charges.", color = ink(0xFFD9BFD8), fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 10.dp))
    }
}

/** What she drew for you. */
@Composable
private fun Drawings() {
    val ctx = LocalContext.current
    val l = Play.drawings.toList().reversed(); val (you, her) = remember(l.size) { Play.score(ctx) }
    if (l.isEmpty() && you + her == 0) return
    Card {
        Head("The two of you")
        if (you + her > 0) Text("Little games: you won $you, she won $her.", color = Nova.Text, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        if (l.isNotEmpty()) Text("She drew these for you:", color = Nova.Text, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        l.take(12).chunked(4).forEach { row -> Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { Paper(it.art, "heart", 66.dp) } } }
        l.firstOrNull()?.line?.takeIf { it.isNotEmpty() }?.let { Text("“$it”", color = ink(0xFFD9BFD8), fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 15.hs, modifier = Modifier.padding(top = 8.dp)) }
    }
}
@Composable
private fun Paper(art: String, otherwise: String, size: Dp) = Box(Modifier.size(size).clip(RoundedCornerShape(size / 7)).background(Color(0xFFFFF8EC)), contentAlignment = Alignment.Center) { VisitOverlay.Pic(remember(art) { Signs.unpack(art) ?: Signs.of(otherwise) }, size * 0.74f) }

/** What she made of herself so far. There's no button to change it: it's hers. */
@Composable
private fun WhoSheIs() {
    val ctx = LocalContext.current
    remember { Soul.init(ctx); 0 }
    Card {
        Head("Who she's becoming")
        if (Soul.traits.isEmpty()) Text("Nobody wrote a character for her. She'll find out who she is by herself, from what she lives through.", color = Nova.Text, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp))
        Soul.traits.sortedByDescending { it.strength }.forEach { t ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t.word.replaceFirstChar { it.uppercase() }, color = Nova.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                // How strong it is: five little pixels.
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { repeat(5) { i -> Box(Modifier.size(6.dp).background(if (i < t.strength) Color(0xFFFF9EC4) else film(0x26FFFFFF))) } }
            }
            Text("“${t.because}”", color = ink(0xFFD9BFD8), fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 15.hs, lineHeight = 19.hs)
        }
        if (Soul.views.isNotEmpty()) {
            Text("What she thinks", color = ink(0xFFE3B6D6), fontSize = 12.sp, fontFamily = Nova.Sans, modifier = Modifier.padding(top = 16.dp))
            Soul.views.reversed().take(5).forEach { v -> Text("${v.about.replaceFirstChar { it.uppercase() }}: ${v.think}", color = Nova.Text, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 6.dp)) }
        }
        if (Soul.gone.isNotEmpty()) Text("She used to be: ${Soul.gone.takeLast(3).joinToString(", ")}.", color = Nova.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
        if (Soul.traits.isNotEmpty()) Text("She works this out herself, about once a day. Nobody can set it, not even you.", color = ink(0xFFD9BFD8), fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun InHere() {
    val xp by Diary.xp
    val level = 1 + xp / 100
    Card {
        Head("In her room")
        Room.things.reversed().forEach { o -> Room.thing(o.id)?.let { t ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Mini(t.id, false); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.name.replaceFirstChar { it.uppercase() }, color = Nova.Text, fontSize = 14.sp)
                    if (o.why.isNotEmpty()) Text("“${o.why}”", color = ink(0xFFD9BFD8), fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 15.hs)
                }
            }
        } }
        val later = Room.THINGS.filter { t -> Room.things.none { it.id == t.id } }
        if (later.isNotEmpty()) {
            Text("Still to earn", color = ink(0xFFE3B6D6), fontSize = 12.sp, fontFamily = Nova.Sans, modifier = Modifier.padding(top = 16.dp))
            later.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    row.forEach { t -> Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { Mini(t.id, true); Text(if (t.level <= level) "can pick" else "level ${t.level}", color = ink(0xFFBFA5C6), fontSize = 11.sp) } }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Text("Every two levels she may pick one more. She chooses, not you.", color = ink(0xFFD9BFD8), fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
        }
    }
}
@Composable
private fun Mini(id: String, shadow: Boolean) {
    val p = remember(id) { RoomArt.alone(id) }
    val img = remember(id) { picture(p.a, p.w, p.h) }
    val k = 44f / maxOf(p.w, p.h)
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Pixels(img, Modifier.size((p.w * k).dp, (p.h * k).coerceAtLeast(3f).dp), if (shadow) ColorFilter.tint(Color(0xFF2C1B3A)) else null) }
}

// ---------- Two small pages over everything: a report, and which apps she may read ----------

@Composable
internal fun Over(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(Color(0x99080510)).pointerInput(Unit) { detectTapGestures { onClose() } }.safeDrawingPadding().padding(16.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth().widthIn(max = 520.dp).clip(RoundedCornerShape(26.dp)).background(Nova.Sheet).border(1.dp, Nova.Border, RoundedCornerShape(26.dp))
            .pointerInput(Unit) { detectTapGestures { } }.padding(18.dp), content = content)
    }
}

@Composable
fun ReportSheet(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val jobs = remember { Report.jobs() }
    var job by remember { mutableStateOf(jobs.firstOrNull()) }
    var note by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    val body = remember(job) { Report.text(ctx, job) }
    val all = body + if (note.isBlank()) "" else "\n\nIn my words: ${note.trim()}"
    Over(onClose) {
        Text("Report a problem", color = Nova.Text, fontFamily = Nova.Serif, fontSize = 28.hs)
        Text("This is everything that's in it. Names, messages and keys are left out and show as […]. Nothing is sent until you do it yourself.", color = ink(0xFFD9BFD8), fontSize = 12.sp, lineHeight = 16.sp)
        if (jobs.size > 1) Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            jobs.forEach { j -> Text((if (j == job) "● " else "○ ") + j.text, color = if (j == job) Nova.Text else Nova.Muted, fontSize = 13.sp, maxLines = 1, modifier = Modifier.fillMaxWidth().clickable { job = j; copied = false }.padding(vertical = 3.dp)) }
        }
        Column(Modifier.padding(top = 10.dp).fillMaxWidth().weight(1f, fill = false).heightIn(max = 300.dp).clip(RoundedCornerShape(14.dp)).background(Nova.Glass).verticalScroll(rememberScrollState()).padding(10.dp)) {
            Text(body, color = ink(0xFFE4D8EE), fontSize = 11.sp, lineHeight = 15.sp, fontFamily = Nova.Sans)
        }
        androidx.compose.foundation.text.BasicTextField(note, { note = it.take(500); copied = false }, textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 14.sp), cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
            modifier = Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(film(0x1FFFFFFF)).padding(12.dp),
            decorationBox = { inner -> Box { if (note.isEmpty()) Text("What went wrong? (optional, sent as you type it)", color = Nova.Muted, fontSize = 13.sp); inner() } })
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PinkPill(if (copied) "Copied ✓" else "Copy") { copy(ctx, all); copied = true }
            QuietPill("Share") { send(ctx, "Nova problem report", all) }
            QuietPill("Close", onClose)
        }
    }
}

@Composable
fun MissedSheet(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val apps = remember { Missed.apps(ctx) }
    var on by remember { mutableStateOf(Missed.allowed(ctx)) }
    Over(onClose) {
        Text("What may she read?", color = Nova.Text, fontFamily = Nova.Serif, fontSize = 28.hs)
        Text("One of her AIs reads the notifications of the apps you turn on: for “What did I miss?”, and for her own opinion on a message. Bank apps, codes and people you locked in the vault always stay out.", color = ink(0xFFD9BFD8), fontSize = 12.sp, lineHeight = 16.sp)
        if (apps.isEmpty()) Text("No app has sent you anything since I started. Come back when there are some notifications.", color = Nova.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 14.dp))
        Column(Modifier.padding(top = 8.dp).weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            apps.forEach { a ->
                Row(Modifier.fillMaxWidth().clickable { Missed.allow(ctx, a, a !in on); on = Missed.allowed(ctx) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(a, color = Nova.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text(if (a in on) "ON" else "off", color = if (a in on) Nova.OnPink else Nova.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(50)).then(if (a in on) Modifier.background(Nova.PinkGradient) else Modifier.background(film(0x14FFFFFF))).padding(horizontal = 14.dp, vertical = 6.dp))
                }
            }
        }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (on.isNotEmpty()) PinkPill("What did I miss?") { onClose(); Agent.run("What did I miss?", Agent.configFrom(ctx)); MainActivity.openTab.value = Tab.Chat }
            QuietPill("Done", onClose)
        }
    }
}
