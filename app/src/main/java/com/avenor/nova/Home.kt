package com.avenor.nova

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.*
import kotlinx.coroutines.delay
import kotlin.math.sin

/** What you can do from her home. */
class HomeActs(val run: (String) -> Unit, val write: (String) -> Unit, val go: (Tab) -> Unit)

// ---------- Pieces of glass ----------

/** A piece of glass you can press: it gives a little under your finger. */
@Composable
fun Pane(modifier: Modifier = Modifier, r: Dp = 28.dp, bend: Dp = 24.dp, onClick: (() -> Unit)? = null, label: String? = null, content: @Composable BoxScope.() -> Unit) {
    val src = remember { MutableInteractionSource() }
    val down by src.collectIsPressedAsState()
    val k by animateFloatAsState(if (down) 0.965f else 1f, spring(dampingRatio = 0.5f, stiffness = 600f), label = "press")
    Box(
        modifier.graphicsLayer { scaleX = k; scaleY = k }.glass(r, bend).clip(RoundedCornerShape(r))
            .then(if (onClick != null) Modifier.clickable(src, null, onClickLabel = label, onClick = onClick) else Modifier)
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
        content = content,
    )
}

@Composable
fun RoundPane(icon: String, label: String, size: Dp = 46.dp, onClick: () -> Unit) =
    Pane(Modifier.size(size), r = size / 2, bend = 14.dp, onClick = onClick, label = label) { Box(Modifier.align(Alignment.Center)) { Icon24(icon, size = size * 0.46f) } }

/**
 * The big button. A tap: she listens until you're quiet. Held: she listens until you let go.
 * While she works it stops her. Solid in her own room, a lens elsewhere.
 */
@Composable
fun TalkButton(modifier: Modifier, mood: Mood, level: Float, running: Boolean, label: String, solid: Boolean, onTap: () -> Unit, onHold: () -> Unit, onLet: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val down by src.collectIsPressedAsState()
    var held by remember { mutableStateOf(false) }
    val busy = running || mood == Mood.Speaking || mood == Mood.Listening
    var since by remember { mutableLongStateOf(0L) }
    // A slow tap is still a tap: letting go only sends it when you really held on.
    LaunchedEffect(down) { if (down) { if (!busy) { delay(330); held = true; since = System.nanoTime(); onHold() } } else if (held) { if (System.nanoTime() - since > 700_000_000L) onLet(); delay(80); held = false } }
    val loud by animateFloatAsState(if (mood == Mood.Listening) level else 0f, tween(110), label = "loud")
    val k by animateFloatAsState(if (down) 0.96f else 1f, spring(dampingRatio = 0.5f, stiffness = 600f), label = "press")
    val col = if (solid) Nova.OnPink else Nova.Text
    val r = 44.dp
    Box(
        modifier.graphicsLayer { scaleX = k + loud * 0.05f; scaleY = k + loud * 0.05f }
            .then(if (solid) Modifier.clip(RoundedCornerShape(r)).background(Nova.PinkGradient) else Modifier.glass(r, 30.dp, 14.dp).clip(RoundedCornerShape(r)))
            .clickable(src, null) { if (!held) onTap() },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (mood == Mood.Listening) Bars(level, col) else Icon24(if (busy) Ic.stop else Ic.mic, col, 25.dp, 2.1f)
            Text(if (running) "Stop" else if (mood == Mood.Listening) "Listening" else if (mood == Mood.Speaking) "Quiet" else label, color = col, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun Bars(level: Float, col: Color) {
    val t = rememberTime(); val lv by animateFloatAsState(level, tween(90), label = "lv")
    Canvas(Modifier.size(26.dp, 24.dp)) {
        val w = size.width / 9f
        for (i in 0 until 5) { val h = size.height * (0.22f + (0.18f + 0.6f * lv) * (0.5f + 0.5f * sin(t.value * 9f + i * 1.3f))); drawRoundRect(col, Offset(i * w * 2, (size.height - h) / 2), androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(w / 2)) }
    }
}

/** A step of her job: done, busy, or still to come. */
@Composable
private fun StepRow(text: String, state: Int, size: Int = 17) = Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    when (state) { 0 -> Icon24(Ic.ok, Nova.Muted, 22.dp); 1 -> Busy(Nova.Text); else -> Canvas(Modifier.size(22.dp)) { drawCircle(Nova.Faint, 8.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx())) } }
    Text(text, color = if (state == 1) Nova.Text else Nova.Muted, fontSize = (if (state == 1) size + 2 else size).sp, fontWeight = if (state == 1) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Busy(col: Color) { val t = rememberTime(); Canvas(Modifier.size(22.dp)) { val s = androidx.compose.ui.graphics.drawscope.Stroke(2.4.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round); val o = 3.dp.toPx(); drawArc(col.copy(alpha = 0.25f), 0f, 360f, false, Offset(o, o), androidx.compose.ui.geometry.Size(size.width - 2 * o, size.height - 2 * o), style = s); drawArc(col, t.value * 260f % 360f, 100f, false, Offset(o, o), androidx.compose.ui.geometry.Size(size.width - 2 * o, size.height - 2 * o), style = s) } }

/** The steps that fit: the one she's on, what she just did and what's next. */
private fun Live.window(n: Int): List<Pair<String, Int>> { if (steps.size <= n) return steps; val i = steps.indexOfFirst { it.second == 1 }.coerceAtLeast(0); val a = (i - (n - 1) / 2).coerceIn(0, steps.size - n); return steps.subList(a, a + n) }

// ---------- What she said last ----------

object HomeNote {
    /** Read and put away. */
    val gone = mutableLongStateOf(0L)
    /** Her latest answer, for a quarter of an hour or until you put it away. */
    fun of(now: Long = System.nanoTime()): ChatMsg? = Agent.messages.lastOrNull()?.takeIf { !it.fromUser && it.id != gone.longValue && now - it.id in 0 until 15 * 60_000_000_000L }
}

@Composable
private fun Answer(m: ChatMsg, most: Dp, acts: HomeActs) = Column(Modifier.fillMaxWidth()) {
    Column(Modifier.heightIn(max = most).verticalScroll(rememberScrollState())) { Text(remember(m.text, Worlds.look) { md(m.text) }, color = Nova.Text, fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium) }
    AnswerButtons(m)
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { QuietPill("Open chat") { acts.go(Tab.Chat) }; QuietPill("Got it") { HomeNote.gone.longValue = m.id } }
}

// ---------- The three homes ----------

/**
 * Her home: her, your day, and what she's doing. [dock] is the bar with the big button, [ask] is a question of hers that waits
 * for your yes or no, [notices] are cards that need you (an update, her permission), [hears] is what she's hearing right now.
 */
@Composable
fun HomePage(name: String?, hears: String?, hint: String, typing: Boolean, acts: HomeActs, notices: @Composable () -> Unit, ask: @Composable () -> Unit, dock: @Composable () -> Unit) {
    val today by rememberToday()
    val live = rememberLive()
    val now = rememberNow(20_000)
    val note = HomeNote.gone.longValue.let { HomeNote.of() }
    when (Worlds.now) {
        World.Sky -> SkyHome(name, hears, hint, typing, acts, notices, ask, dock, today, live, now, note)
        World.Home -> RoomSheet(name, hears, hint, typing, acts, notices, ask, dock, today, live, now, note)
        World.Liquid -> LiquidHome(name, hears, hint, typing, acts, notices, ask, dock, today, live, now, note)
    }
}

@Composable
private fun WorldButton() { val c = LocalContext.current; RoundPane(Ic.globe, "Next world") { Worlds.pick(c, World.entries[(Worlds.now.ordinal + 1) % 3].name) } }

/** Nova, big, without a box around her. Tap her and she says something. */
@Composable
private fun HerFloating(size: Dp, modifier: Modifier = Modifier, drift: Float = 1f) {
    val t = rememberTime()
    var says by remember { mutableStateOf("") }
    LaunchedEffect(says) { if (says.isNotEmpty()) { delay(2600); says = "" } }
    val h = LocalContext.current.resources.displayMetrics.density
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        NovaBlob(currentFace(), Modifier.fillMaxSize().graphicsLayer { translationY = sin(t.value * 0.9f) * 5f * h * drift }.clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Poke Nova") { says = (if (Moods.now.value == Moods.State.Grumpy) GRUMP else TICKLE).random() }, cells = 26, glow = false, solid = true)
        if (says.isNotEmpty()) Text(says, color = Color(0xFF3A1B3E), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.TopCenter).offset(y = (-6).dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFFFFF7FC)).padding(horizontal = 14.dp, vertical = 9.dp))
    }
}

@Composable
private fun JobTile(j: Today.Job, modifier: Modifier, acts: HomeActs, r: Dp = 28.dp) = Pane(modifier, r = r, onClick = { acts.run(j.task) }, label = j.task) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Icon24(Ic.of(j.task)); Spacer(Modifier.weight(1f))
        Text(j.task, color = Nova.Text, fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(j.sub, color = Nova.Muted, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun WatchTile(t: Today, modifier: Modifier, acts: HomeActs, r: Dp = 28.dp) = Pane(modifier, r = r, onClick = { if (t.watch.isEmpty()) acts.write("Tell me when ") else acts.go(Tab.Routines) }, label = "What she's watching for") {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Icon24(Ic.eye); Spacer(Modifier.weight(1f))
        Text(if (t.watch.isEmpty()) "Watch for something" else "Watching until ${t.watch}", color = Nova.Text, fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(if (t.watch.isEmpty()) "I'll come and tell you" else if (t.watches > 1) "And ${t.watches - 1} more" else "I'll come and tell you", color = Nova.Muted, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
    }
}

private fun heading(name: String?, hears: String?, live: Live?, today: Today, now: Long, asleep: Boolean) = when { hears != null -> hears.ifEmpty { "I'm listening" }; live != null -> live.title; asleep -> "Shh, she's\nsleeping"; else -> today.title(now, name) }

@Composable
private fun SkyHome(name: String?, hears: String?, hint: String, typing: Boolean, acts: HomeActs, notices: @Composable () -> Unit, ask: @Composable () -> Unit, dock: @Composable () -> Unit, today: Today, live: Live?, now: Long, note: ChatMsg?) {
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 26.dp, end = 18.dp, top = 14.dp)) {
            val h = heading(name, hears, live, today, now, Dreams.asleep.value)
            Text(h, color = Nova.Text, fontFamily = Nova.Serif, fontSize = if (h.length > 44) 27.sp else 36.sp, lineHeight = if (h.length > 44) 31.sp else 39.sp, letterSpacing = (-0.8).sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(10.dp)); WorldButton()
        }
        notices()
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val s = if (typing) minOf(maxHeight, 190.dp) else minOf(maxHeight - 20.dp, maxWidth * 0.66f)
            if (s > 60.dp) HerFloating(s, Modifier.align(Alignment.Center))
        }
        if (hint.isNotEmpty()) Text(hint, color = Nova.Text, fontSize = 16.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp))
        val side = Modifier.fillMaxWidth().padding(horizontal = 18.dp)
        if (live != null) Pane(side, r = 32.dp) {
            Column(Modifier.padding(horizontal = 22.dp, vertical = 16.dp)) {
                live.window(4).forEach { (s, st) -> StepRow(s, st) }
                Row(Modifier.padding(top = 6.dp)) { Text(live.who(), color = Nova.Muted, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text(live.time(), color = Nova.Muted, fontSize = 14.sp) }
            }
        } else if (note != null) Pane(side, r = 32.dp) { Column(Modifier.padding(20.dp)) { Answer(note, 210.dp, acts) } }
        else if (!typing) Column(side, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            NextPane(today, now, acts)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { WatchTile(today, Modifier.weight(1f).height(138.dp), acts); today.jobs.firstOrNull()?.let { JobTile(it, Modifier.weight(1f).height(138.dp), acts) } }
        }
        ask(); dock()
    }
}

/** What's next, with how long it still takes. */
@Composable
private fun NextPane(today: Today, now: Long, acts: HomeActs) {
    val n = today.next
    Pane(Modifier.fillMaxWidth(), onClick = { if (n == null) acts.write("Remind me to ") else acts.run("What's on my calendar today and tomorrow?") }, label = "What's next") {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 17.dp)) {
            if (n == null) { Text(if (today.busy != null) today.busy.title else "Nothing planned", color = Nova.Text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold); Text(if (today.sees) "Shall I remind you of something?" else "I can't look in your calendar yet.", color = Nova.Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp)) }
            else {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("${n.title}, ${Today.hm(n.at)}", color = Nova.Text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); Spacer(Modifier.width(10.dp)); Icon24(if (n.reminder) Ic.bell else Ic.cal) }
                Row(Modifier.padding(top = 10.dp)) { Text(if (n.reminder) "I'll remind you" else n.place.ifEmpty { "In your calendar" }, color = Nova.Muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); Text(if (today.soon(now) != null) "${Today.left(n.at - now)} to go" else "Tomorrow", color = Nova.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

@Composable
private fun RoomSheet(name: String?, hears: String?, hint: String, typing: Boolean, acts: HomeActs, notices: @Composable () -> Unit, ask: @Composable () -> Unit, dock: @Composable () -> Unit, today: Today, live: Live?, now: Long, note: ChatMsg?) {
    Box(Modifier.fillMaxSize()) {
        RoomHome()
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), horizontalArrangement = Arrangement.End) { WorldButton() }
            notices()
            Spacer(Modifier.weight(1f))
            ask()
            Pane(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp), r = 36.dp, bend = 30.dp) {
                Column(Modifier.padding(horizontal = 18.dp).padding(top = 20.dp, bottom = 6.dp)) {
                    val h = heading(name, hears, live, today, now, Dreams.asleep.value).let { if (live == null && hears == null) (if (Dreams.asleep.value) "Shh, she's sleeping" else Today.greeting(now, name)) else it }
                    if (note == null || live != null || hears != null) Text(h, color = Nova.Text, fontFamily = Nova.Serif, fontSize = 27.sp, lineHeight = 31.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                    if (hint.isNotEmpty()) Text(hint, color = Nova.Text, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
                    else if (live != null) {
                        Column(Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) { live.window(3).forEach { (s, st) -> StepRow(s, st) } }
                        Row(Modifier.padding(horizontal = 4.dp).padding(bottom = 8.dp)) { Text(live.who(), color = Nova.Muted, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text(live.time(), color = Nova.Muted, fontSize = 14.sp) }
                    } else if (note != null && hears == null) Column(Modifier.padding(horizontal = 4.dp).padding(bottom = 10.dp)) { Answer(note, 190.dp, acts) }
                    else if (hears == null) {
                        Text(today.line(now), color = Nova.Muted, fontSize = 16.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp).padding(top = 3.dp))
                        if (!typing) Row(Modifier.padding(top = 14.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            today.jobs.take(2).forEach { j -> SmallTile(Ic.of(j.task), j.task, Modifier.weight(1f)) { acts.run(j.task) } }
                            SmallTile(Ic.eye, if (today.watch.isEmpty()) "Watch for something" else "Watching for ${if (today.watches == 1) "one thing" else "${today.watches} things"}", Modifier.weight(1f)) { if (today.watch.isEmpty()) acts.write("Tell me when ") else acts.go(Tab.Routines) }
                        }
                    }
                    dock()
                }
            }
        }
    }
}

/** A small tile on the glass sheet: glass on glass wouldn't bend anything, so it's just a lighter spot. */
@Composable
private fun SmallTile(icon: String, text: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.height(96.dp).clip(RoundedCornerShape(22.dp)).background(Color(0x24FFFFFF)).border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(22.dp)).clickable(onClick = onClick).padding(12.dp)) {
        Icon24(icon, size = 22.dp); Spacer(Modifier.weight(1f))
        Text(text, color = Nova.Text, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LiquidHome(name: String?, hears: String?, hint: String, typing: Boolean, acts: HomeActs, notices: @Composable () -> Unit, ask: @Composable () -> Unit, dock: @Composable () -> Unit, today: Today, live: Live?, now: Long, note: ChatMsg?) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        notices()
        val side = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        if (live != null) FillingGlass(live, side.weight(1f))
        else {
            val soon = today.soon(now)
            Pane(side.weight(1f), r = 40.dp, bend = 34.dp) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val s = minOf(maxHeight * 0.74f, maxWidth * 0.6f); val low = maxHeight < 190.dp; val most = (maxHeight - 170.dp).coerceAtLeast(90.dp)
                    if (note == null || note.text.length < 160 && maxHeight > 400.dp) HerFloating(s, Modifier.align(Alignment.BottomEnd).offset(x = 6.dp, y = 6.dp), 0.6f)
                    Column(Modifier.padding(horizontal = 24.dp, vertical = if (low) 14.dp else 24.dp)) {
                        if (hears != null) Text(hears.ifEmpty { "I'm listening" }, color = Nova.Text, fontFamily = Nova.Serif, fontSize = 30.sp, lineHeight = 34.sp, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 44.dp))
                        else if (note != null) Box(Modifier.padding(end = 40.dp)) { Answer(note, most, acts) }
                        else if (soon != null) { Text(Today.left(soon.at - now), color = Nova.Text, fontFamily = Nova.Serif, fontSize = if (low) 38.sp else 60.sp, lineHeight = if (low) 40.sp else 62.sp, letterSpacing = (-2).sp, maxLines = 1); Text("until ${soon.title.replaceFirstChar { if (it.isUpperCase() && soon.title.drop(1).firstOrNull()?.isUpperCase() == true) it else it.lowercaseChar() }}", color = Nova.Text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp, end = 40.dp)) }
                        else { Text(Today.greeting(now, name).replace(", ", ",\n"), color = Nova.Text, fontFamily = Nova.Serif, fontSize = 38.sp, lineHeight = 41.sp, letterSpacing = (-1).sp); Text(today.line(now), color = Nova.Text, fontSize = 16.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 8.dp).widthIn(max = 210.dp)) }
                    }
                    Box(Modifier.align(Alignment.TopEnd).padding(18.dp)) { WorldButton() }
                }
            }
            if (!typing && note == null) {
                Pane(side, r = 30.dp, onClick = { if (today.watch.isEmpty()) acts.write("Tell me when ") else acts.go(Tab.Routines) }, label = "What she's watching for") {
                    Row(Modifier.padding(horizontal = 22.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(if (today.watch.isEmpty()) "Watch for something" else "Watching until ${today.watch}", color = Nova.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(if (today.watches > 1) "And ${today.watches - 1} more" else "I'll come and tell you", color = Nova.Muted, fontSize = 15.sp) }
                        Icon24(Ic.eye)
                    }
                }
                Row(side, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Pane(Modifier.weight(1f).height(156.dp), r = 30.dp, onClick = { acts.go(Tab.Hood) }, label = "Jobs done today") {
                        Column(Modifier.fillMaxSize().padding(20.dp)) { Text("${today.done}", color = Nova.Text, fontFamily = Nova.Serif, fontSize = 52.sp, lineHeight = 52.sp, letterSpacing = (-2).sp); Text(if (today.done == 1) "job today" else "jobs today", color = Nova.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold); Spacer(Modifier.weight(1f)); Text(if (today.alone > 0) "${today.alone} without any AI" else "Give me one", color = Nova.Muted, fontSize = 14.sp) }
                    }
                    Column(Modifier.weight(1f).height(156.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        today.jobs.firstOrNull()?.let { j -> Wide(Ic.of(j.task), j.task, Modifier.weight(1f)) { acts.run(j.task) } }
                        Wide(Ic.home, "Her room", Modifier.weight(1f)) { acts.go(Tab.Room) }
                    }
                }
            }
        }
        if (hint.isNotEmpty()) Text(hint, color = Nova.Text, fontSize = 16.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        ask(); dock()
    }
}

@Composable
private fun Wide(icon: String, text: String, modifier: Modifier, onClick: () -> Unit) = Pane(modifier.fillMaxWidth(), r = 28.dp, onClick = onClick, label = text) {
    Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon24(icon); Text(text, color = Nova.Text, fontSize = 16.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis) }
}

/** One tall glass that fills up while she works, with Nova afloat on it. */
@Composable
private fun FillingGlass(live: Live, modifier: Modifier) = Pane(modifier, r = 40.dp, bend = 34.dp) {
    val part by animateFloatAsState(live.part, tween(1400), label = "fill")
    val t = rememberTime()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val top = 128.dp; val room = maxHeight - top // the title stays dry
        val level = (room / maxHeight) * (0.18f + 0.74f * part)
        Canvas(Modifier.fillMaxSize()) { Scenery.liquidIn(this, level, t.value) }
        val s = minOf(maxWidth * 0.5f, 210.dp)
        HerFloating(s, Modifier.align(Alignment.TopEnd).offset(x = (-14).dp, y = (maxHeight * (1f - level) - s * 0.80f).coerceAtLeast(56.dp)))
        Text(live.title, color = Nova.Text, fontFamily = Nova.Serif, fontSize = 30.sp, lineHeight = 33.sp, letterSpacing = (-0.5).sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(24.dp))
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 24.dp, vertical = 20.dp)) {
            live.window(4).asReversed().forEach { (x, st) -> StepRow(x, st) }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(live.who(), color = Nova.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); Text(live.time(), color = Nova.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

// ---------- Everything else ----------

/** All her pages, and the worlds, over whatever is open. */
@Composable
fun Everything(current: Tab, onTab: (Tab) -> Unit, onSettings: () -> Unit, onClose: () -> Unit) {
    val c = LocalContext.current
    androidx.activity.compose.BackHandler(onBack = onClose)
    val memV by Memory.version; val notesV by Notifications.version
    val facts = remember(memV) { Memory.facts(c).size }; val inbox = remember(notesV) { Notifications.items().size }
    Box(Modifier.fillMaxSize().quiet().clickable(remember { MutableInteractionSource() }, null, onClick = onClose)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Everything", color = Nova.Text, fontFamily = Nova.Serif, fontSize = 32.sp, modifier = Modifier.weight(1f).padding(start = 6.dp)); RoundPane(Ic.close, "Close", onClick = onClose) }
            WorldPicker()
            val pages = listOf(
                Triple(Ic.star, "Home", Tab.Overview) to 0, Triple(Ic.chat, "Chat", Tab.Chat) to Agent.messages.size, Triple(Ic.home, Tab.Room.title, Tab.Room) to Room.wishes.count { it.state == "asked" },
                Triple(Ic.web, "Vault", Tab.Vault) to facts, Triple(Ic.inbox, "Inbox", Tab.Inbox) to inbox, Triple(Ic.list, "Lists", Tab.Lists) to 0,
                Triple(Ic.loop, "Routines", Tab.Routines) to 0, Triple(Ic.pen, Tab.Diary.title, Tab.Diary) to Diary.entries.size, Triple(Ic.brain, "Her brain", Tab.Brain) to 0,
                Triple(Ic.ok, "Report card", Tab.Exams) to 0, Triple(Ic.pulse, "Activity", Tab.Activity) to 0, Triple(Ic.dial, "Behind the scenes", Tab.Hood) to 0,
            )
            pages.chunked(3).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { row.forEach { (p, n) ->
                Pane(Modifier.weight(1f).height(102.dp), r = 26.dp, bend = 18.dp, onClick = { onTab(p.third) }, label = p.second) {
                    if (n > 0) Text("$n", color = Nova.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 14.dp))
                    else if (p.third == current) Box(Modifier.align(Alignment.TopEnd).padding(16.dp).size(8.dp).clip(CircleShape).background(Nova.Text))
                    Column(Modifier.fillMaxSize().padding(14.dp)) { Icon24(p.first); Spacer(Modifier.weight(1f)); Text(p.second, color = Nova.Text, fontSize = 15.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2) }
                }
            } } }
            Pane(Modifier.fillMaxWidth(), r = 26.dp, bend = 18.dp, onClick = onSettings, label = "Settings") { Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) { Icon24(Ic.sliders); Text("Settings", color = Nova.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) } }
            Text("Made by Avenor Digital Studios", color = Nova.Muted, fontSize = 13.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp, bottom = 8.dp))
        }
    }
}

/** The three worlds as little windows, and "another one every day". */
@Composable
fun WorldPicker() {
    val c = LocalContext.current; val choice by Worlds.choice
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            World.entries.forEach { w ->
                val on = choice == w.name; val shape = RoundedCornerShape(24.dp)
                Box(Modifier.weight(1f).height(118.dp).clip(shape).border(if (on) 3.dp else 1.dp, if (on) Nova.Text else Color(0x66FFFFFF), shape).clickable(onClickLabel = w.words) { Worlds.pick(c, w.name) }) {
                    if (w == World.Home) RoomThumb() else Canvas(Modifier.fillMaxSize()) { Scenery.draw(this, w, Worlds.hour, 6f) }
                    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0xB3060814))))
                    Text(w.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 10.dp))
                }
            }
        }
        val daily = choice == "daily"
        Text(if (daily) "Another world every day: on" else "Another world every day", color = Nova.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(if (daily) Nova.GlassStrong else Color.Transparent).border(1.dp, Nova.Border, RoundedCornerShape(50)).clickable { Worlds.pick(c, if (daily) Worlds.now.name else "daily") }.padding(horizontal = 16.dp, vertical = 9.dp))
    }
}
