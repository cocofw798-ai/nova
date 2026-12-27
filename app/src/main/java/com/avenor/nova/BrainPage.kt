package com.avenor.nova

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.Nova
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Her own brain, to look inside and to teach: say something, see which cells light up and what she makes of it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrainPage(say: String = "") {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val v by OwnBrain.version; val jv by Apprentice.version
    var said by remember { mutableStateOf(say) }
    var choose by remember { mutableStateOf(false) }; var told by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { withContext(Dispatchers.Default) { OwnBrain.wake(ctx); OwnBrain.warm(ctx) } }
    val lessons = remember(v) { OwnBrain.lessons(ctx).reversed() }
    val think = remember(v, said) { OwnBrain.think(said) }
    fun teach(name: String) { val s = said; choose = false; scope.launch { val ok = withContext(Dispatchers.IO) { OwnBrain.teach(ctx, s, name, "you") }
        told = if (ok) "Got it! I'll remember that 💜" else if (Regex("\\d").containsMatchIn(s) || !OwnBrain.fits(s)) "That one is too much for my own brain. My AIs can do it." else "I couldn't fit that in without forgetting something else." } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text("My own brain", fontFamily = Nova.Serif, fontSize = 42.sp, color = Nova.Text, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
        Text("The AIs I borrow forget everything and have limits. This one is mine: it lives on your phone, works offline and learns from every lesson.",
            color = Nova.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 6.dp, bottom = 12.dp))

        ApprenticeCard()
        EyesCard()
        MarksCard()
        LessonTime()
        GlassCard(Modifier.fillMaxWidth().padding(bottom = 10.dp), padding = 16.dp) {
            Cells(think?.lights)
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 12.dp)) {
                if (said.isEmpty()) Text("Say something, like “my eyes hurt”", color = Nova.Faint, fontSize = 15.sp)
                BasicTextField(said, { said = it.take(110); told = ""; choose = false }, singleLine = true, textStyle = TextStyle(color = Nova.Text, fontSize = 15.sp), cursorBrush = SolidColor(Nova.Pink), modifier = Modifier.fillMaxWidth())
            }
            if (think != null && said.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                think.best.forEachIndexed { i, (what, p) -> Bar(what, p, i == 0) }
                Text(if (think.acts) "I'm sure enough: I'd just do this." else if (think.other) "That's one for my AIs, I think." else "Not sure enough, so I'd ask my AIs and watch what they make of it.",
                    color = if (think.acts) Nova.Pink else Nova.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!think.acts && !think.other) Pill("Yes, that's it", true) { teach(think.name) }
                    Pill(if (choose) "Never mind" else "It means something else", false) { choose = !choose }
                }
            }
            if (told.isNotEmpty()) Text(told, color = Nova.PinkLight, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            if (choose) {
                Text("Then it means…", color = Nova.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("None of these", true) { teach(OwnBrain.OTHER) }
                    OwnBrain.all().filter { !OwnBrain.open(it.canon) }.forEach { m -> Pill(m.canon, false) { teach(m.name) } }
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Fact("${OwnBrain.knows + remember(jv) { Apprentice.hers(ctx).size }}", "things I know", Modifier.weight(1f))
            Fact("${lessons.size}", "lessons since", Modifier.weight(1f))
            Fact("${remember(v) { OwnBrain.did(ctx) }}", "done by myself", Modifier.weight(1f))
        }

        GlassCard(Modifier.fillMaxWidth().padding(bottom = 10.dp), padding = 16.dp) {
            Text("What I learned", fontFamily = Nova.Serif, fontSize = 24.sp, color = Nova.Text)
            if (lessons.isEmpty()) Text("Nothing new yet. When one of my AIs works out what you mean, I watch and remember it. Or teach me something up here.", color = Nova.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 6.dp))
            lessons.take(40).forEach { l ->
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("“${l.said}”", color = Nova.Text, fontSize = 14.sp)
                        Text((if (l.name == OwnBrain.OTHER) "is one for my AIs" else "means ${OwnBrain.what(l.name) ?: l.name}") + when (l.from) { "you" -> " · you taught me"; "no" -> " · I had it wrong"; else -> " · I saw my AIs do it" }, color = Nova.Muted, fontSize = 12.sp)
                    }
                    Text("✕", color = Nova.Faint, fontSize = 15.sp, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { scope.launch(Dispatchers.IO) { OwnBrain.forget(ctx, l) } }.padding(10.dp))
                }
            }
        }
        Text("Nothing in here ever leaves your phone. My own brain only does things you can undo: never sending, buying or deleting.", color = Nova.Faint, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 6.dp))
        Spacer(Modifier.height(100.dp))
    }
}

@Composable private fun Fact(n: String, what: String, m: Modifier) = GlassCard(m, padding = 14.dp) {
    Text(n, fontFamily = Nova.Serif, fontSize = 28.sp, color = Nova.Text); Text(what, color = Nova.Muted, fontSize = 11.sp)
}
@Composable internal fun Pill(text: String, pink: Boolean, onClick: () -> Unit) = Box(Modifier.clip(RoundedCornerShape(50))
    .then(if (pink) Modifier.background(Nova.PinkGradient) else Modifier.background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))).clickable { onClick() }.padding(horizontal = 14.dp, vertical = 8.dp)) {
    Text(text, color = if (pink) Nova.OnPink else Nova.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
}
@Composable private fun Bar(what: String, p: Float, first: Boolean) = Column(Modifier.padding(vertical = 4.dp)) {
    Row { Text(what, color = if (first) Nova.Text else Nova.Muted, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(end = 10.dp)); Text("${Math.round(p * 100)}%", color = if (first) Nova.Pink else Nova.Faint, fontSize = 12.sp, textAlign = TextAlign.End) }
    Spacer(Modifier.height(3.dp))
    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(Nova.Glass)) { Box(Modifier.fillMaxWidth(p.coerceIn(0.01f, 1f)).fillMaxHeight().clip(RoundedCornerShape(50)).background(if (first) Nova.PinkGradient else SolidColor(Nova.Faint))) }
}

/** Her 64 brain cells, the real ones: what lights up is what this sentence does in there. */
@Composable private fun Cells(lights: FloatArray?) {
    val n = 64; val top = lights?.maxOrNull()?.takeIf { it > 0f } ?: 1f
    val glow = (0 until n).map { i -> animateFloatAsState((lights?.getOrNull(i) ?: 0f) / top, tween(450, delayMillis = (i % 8) * 25), label = "cell") }
    val breath by rememberInfiniteTransition(label = "b").animateFloat(0f, 6.283f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "b")
    // Two halves, like a real one seen from above.
    val at = remember { val r = java.util.Random(11); (0 until n).map { i -> val left = i < n / 2; val t = Math.sqrt((i % 32 + 0.6) / 32.0); val a = (i % 32) * 2.39996
        Offset((0.5 + (if (left) -0.135 else 0.135) + Math.cos(a) * t * 0.125 + r.nextGaussian() * 0.004).toFloat(), (0.5 + Math.sin(a) * t * 0.44 + r.nextGaussian() * 0.008).toFloat()) } }
    val ties = remember { (0 until n).flatMap { i -> (0 until n).filter { it != i }.sortedBy { j -> val d = at[i] - at[j]; d.x * d.x * 9 + d.y * d.y }.take(3).map { minOf(i, it) to maxOf(i, it) } }.distinct() }
    Canvas(Modifier.fillMaxWidth().height(170.dp)) {
        fun p(i: Int) = Offset(at[i].x * size.width, (at[i].y + 0.008f * kotlin.math.sin(breath + i)) * size.height)
        for ((i, j) in ties) { val g = minOf(glow[i].value, glow[j].value); drawLine(Nova.Pink.copy(alpha = 0.10f + 0.6f * g), p(i), p(j), strokeWidth = (0.8f + 1.6f * g).dp.toPx()) }
        for (i in 0 until n) { val g = glow[i].value; val c = p(i)
            if (g > 0.05f) drawCircle(Brush.radialGradient(listOf(Nova.Pink.copy(alpha = 0.55f * g), Color.Transparent), c, 16.dp.toPx()), 16.dp.toPx(), c)
            drawCircle(if (g > 0.05f) Nova.PinkLight.copy(alpha = 0.45f + 0.55f * g) else Nova.Faint.copy(alpha = 0.45f), (2.2f + 2.4f * g).dp.toPx(), c) }
    }
}
