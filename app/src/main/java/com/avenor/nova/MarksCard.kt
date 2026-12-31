package com.avenor.nova

import com.avenor.nova.ui.hs
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.Nova
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun one(x: Float) = String.format(java.util.Locale.US, "%.1f", x)
private fun two(x: Float) = String.format(java.util.Locale.US, "%.2f", x)

/** Her marks: the line she climbed at school, what happened since she's yours, and an exam you can watch. */
@Composable
fun MarksCard() {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val v by OwnBrain.version
    val school = remember { Marks.school(ctx) }; val since = remember(v) { Marks.since(ctx) }; val now = since.lastOrNull() ?: school.lastOrNull()
    val asked = remember(v) { Marks.questions(ctx) }; var paper by remember { mutableStateOf(asked) }
    LaunchedEffect(OwnBrain.awake) { if (OwnBrain.awake && Marks.since(ctx).lastOrNull()?.lessons != OwnBrain.lessons(ctx).size) withContext(Dispatchers.Default) { OwnBrain.exam(ctx) } }
    // The exam, played back at a speed you can follow.
    var at by remember { mutableIntStateOf(-1) }; var good by remember { mutableStateOf(BooleanArray(0)) }; var done by remember { mutableStateOf("") }; var reading by remember { mutableStateOf(false) }
    fun sit() { if (at >= 0 || reading) return; done = ""; paper = asked; reading = true; scope.launch {
        val r = BooleanArray(paper.size); val t0 = System.nanoTime(); val m = withContext(Dispatchers.Default) { OwnBrain.exam(ctx) { i, ok -> r[i] = ok } }; reading = false; if (m == null) return@launch; val ms = (System.nanoTime() - t0) / 1_000_000
        good = r; for (i in r.indices) { at = i; if (i < 12) delay(140) else if (i % 6 == 0) delay(70) }; delay(300); at = -1
        done = "${m.right} of ${m.asked} understood. ${if (ms < 1500) "(I had read them before, so it really went a lot faster than this.)" else "Reading them all took me ${one(ms / 1000f)} seconds."}" } }

    GlassCard(Modifier.fillMaxWidth().padding(bottom = 10.dp), padding = 16.dp) {
        Text("My marks", fontFamily = Nova.Serif, fontSize = 24.hs, color = Nova.Text)
        Row(verticalAlignment = Alignment.Bottom) {
            val run = at >= 0; val right = if (run) (0..at).count { good.getOrElse(it) { false } } else 0
            Text(if (run) "$right" else now?.let { two(it.mark) } ?: "–", fontFamily = Nova.Serif, fontSize = 54.hs, color = Nova.PinkLight)
            Text(if (run) " of ${at + 1}" else " / 10", color = Nova.Muted, fontSize = 15.sp, modifier = Modifier.padding(bottom = 12.dp))
            Spacer(Modifier.weight(1f))
            if (OwnBrain.awake && !run) Box(Modifier.padding(bottom = 8.dp)) { Pill(if (reading) "Reading the questions…" else "Sit the exam", true) { sit() } }
        }
        if (at >= 0) { val ok = good.getOrElse(at) { false }
            Text("${if (ok) "✓" else "✗"}  “${paper.getOrNull(at)?.second.orEmpty()}”", color = if (ok) Nova.Text else Nova.Pink, fontSize = 14.sp, maxLines = 1, modifier = Modifier.padding(vertical = 6.dp)) }
        if (done.isNotEmpty()) Text(done, color = Nova.PinkLight, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(vertical = 6.dp))
        Curve(school, since)
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { Dot(Nova.Violet, "at school"); Dot(Nova.Pink, "with you") }
        now?.let { p ->
            Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Small("${Math.round(p.understood)}%", "understood", Modifier.weight(1f)); Small("${Math.round(p.alone)}%", "of jobs done alone", Modifier.weight(1f)); Small("${p.oops}", "did something wrong", Modifier.weight(1f)) }
        }
        val yours = remember(v) { Marks.yours(ctx) }
        if (yours.length >= 5) Text("Your own way of saying things: I got ${yours.takeLast(20).count { it == '1' }} of the last ${minOf(20, yours.length)} the first time.", color = Nova.Text, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 10.dp))
        Text("Always the same ${asked.size} questions from my teacher, and I never get to learn from them (teach me one by accident and it stops counting). So when this goes up, I really got better. Doing nothing at all already gives you a 3: some of them aren't jobs.", color = Nova.Faint, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable private fun Small(n: String, what: String, m: Modifier) = Column(m) { Text(n, fontFamily = Nova.Serif, fontSize = 22.hs, color = Nova.Text); Text(what, color = Nova.Muted, fontSize = 11.sp, lineHeight = 14.sp) }
@Composable private fun Dot(c: Color, what: String) = Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(c)); Text(" $what", color = Nova.Muted, fontSize = 11.sp) }

/** From 0 at the bottom to 10 at the top. School is one half, what she learned from you the other. */
@Composable private fun Curve(school: List<Marks.Point>, since: List<Marks.Point>) {
    val grow = remember { Animatable(0f) }; LaunchedEffect(Unit) { grow.animateTo(1f, tween(1400, easing = FastOutSlowInEasing)) }
    val mine = since.takeLast(40)
    Canvas(Modifier.fillMaxWidth().height(150.dp).padding(top = 6.dp)) {
        val pad = 6.dp.toPx(); val h = size.height - 2 * pad; val split = if (school.isEmpty()) 0f else if (mine.isEmpty()) size.width else size.width * 0.58f
        fun y(m: Float) = pad + h * (1 - m / 10f)
        for (m in listOf(0f, 5f, 10f)) drawLine(Nova.Faint.copy(alpha = 0.35f), Offset(0f, y(m)), Offset(size.width, y(m)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 10f)))
        fun line(l: List<Marks.Point>, from: Float, to: Float, c: Color) {
            if (l.isEmpty()) return; val p = l.mapIndexed { i, x -> Offset(from + (to - from) * (if (l.size == 1) 0f else i / (l.size - 1f)), y(x.mark * grow.value)) }
            val path = Path().apply { moveTo(p[0].x, p[0].y); for (i in 1 until p.size) { val m = (p[i - 1].x + p[i].x) / 2; cubicTo(m, p[i - 1].y, m, p[i].y, p[i].x, p[i].y) } }
            val under = Path().apply { addPath(path); lineTo(p.last().x, size.height); lineTo(p[0].x, size.height); close() }
            if (p.size > 1) { drawPath(under, Brush.verticalGradient(listOf(c.copy(alpha = 0.35f), Color.Transparent))); drawPath(path, c, style = Stroke(2.6f.dp.toPx(), cap = StrokeCap.Round)) }
            for (o in p) drawCircle(c, 2.6f.dp.toPx(), o); drawCircle(Color.White, 2.dp.toPx(), p.last())
        }
        line(school, pad, split - pad * 2, Nova.Violet.copy(red = 0.62f, green = 0.42f, blue = 0.95f)); line(mine, split + pad, size.width - pad, Nova.Pink)
    }
}

/** Five times "how would YOU say this?": the fastest way for her to get used to one person. */
@Composable
fun LessonTime() {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(emptyList<OwnBrain.Meaning>()) }; var i by remember { mutableIntStateOf(0) }; var said by remember { mutableStateOf("") }; var reply by remember { mutableStateOf("") }
    var first by remember { mutableIntStateOf(0) }; var before by remember { mutableFloatStateOf(0f) }; var busy by remember { mutableStateOf(false) }; var end by remember { mutableStateOf("") }
    fun start() { busy = true; end = ""; scope.launch { val l = withContext(Dispatchers.Default) { if (Marks.since(ctx).isEmpty()) OwnBrain.exam(ctx); OwnBrain.ask(ctx) }; before = Marks.since(ctx).lastOrNull()?.mark ?: 0f; i = 0; first = 0; said = ""; reply = ""; list = l; busy = false } }
    fun next() { reply = ""; said = ""; if (i + 1 < list.size) i++ else { val m = Marks.since(ctx).lastOrNull()?.mark ?: before
        end = "Lesson over! I got $first of ${list.size} the first time. " + (if (m > before + 0.004f) "My mark went from ${two(before)} to ${two(m)}!" else if (m < before - 0.004f) "My mark went from ${two(before)} to ${two(m)}: I understand you better now, and other people a tiny bit less." else "My mark stayed ${two(m)}: these were about how YOU talk."); list = emptyList() } }
    fun answer() { val w = list.getOrNull(i) ?: return; val s = said.trim(); if (s.length < 2 || busy) return; busy = true; scope.launch {
        val a = withContext(Dispatchers.Default) { OwnBrain.answered(ctx, w, s) }; if (a == "yes" || a == "nearly") first++
        val ok = a == "yes" || withContext(Dispatchers.Default) { OwnBrain.teach(ctx, s, w.name, "you") }
        reply = when { a == "yes" -> "I knew that one already! ✦"; !ok -> "That one is too hard for my own brain, so my AIs keep doing it."; a == "nearly" -> "I thought so, but I wasn't sure. Now I am."; else -> "Oh! I'd have thought: $a. Learned it 💜" }; busy = false } }

    GlassCard(Modifier.fillMaxWidth().padding(bottom = 10.dp), padding = 16.dp) {
        Text("Lesson time", fontFamily = Nova.Serif, fontSize = 24.hs, color = Nova.Text); val w = list.getOrNull(i)
        if (w == null) {
            Text(end.ifEmpty { "I ask you five things, you tell me how YOU would say them. That's how I learn to understand you, and not just people." }, color = if (end.isEmpty()) Nova.Muted else Nova.PinkLight, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(vertical = 8.dp))
            if (OwnBrain.awake) Pill(if (busy) "One moment…" else if (end.isEmpty()) "Teach me" else "Another five", true) { if (!busy) start() }
        } else {
            Text("${i + 1} of ${list.size}", color = Nova.Faint, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            Text("How would you ask me for this: ${w.what}?", color = Nova.Text, fontSize = 16.sp, lineHeight = 22.sp, modifier = Modifier.padding(vertical = 8.dp))
            if (reply.isEmpty()) {
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 12.dp)) {
                    if (said.isEmpty()) Text("The way you'd really say it", color = Nova.Faint, fontSize = 15.sp)
                    BasicTextField(said, { said = it.take(110) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("lesson"), textStyle = TextStyle(color = Nova.Text, fontSize = 15.sp), cursorBrush = SolidColor(Nova.Pink)) }
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Pill(if (busy) "Thinking…" else "That's how", true) { answer() }; Pill("Skip", false) { if (!busy) next() } }
            } else { Text("“$said”", color = Nova.Muted, fontSize = 14.sp); Text(reply, color = Nova.PinkLight, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(vertical = 8.dp)); Pill(if (i + 1 < list.size) "Next" else "Done", true) { next() } }
        }
    }
}
