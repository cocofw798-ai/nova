package com.avenor.nova

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.Face
import com.avenor.nova.ui.Nova
import com.avenor.nova.ui.NovaBlob
import com.avenor.nova.ui.Pal
import com.avenor.nova.ui.currentFace
import com.avenor.nova.ui.rememberTime
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** Her past tasks, read back from the activity log: what, when, how long, how many steps, and whether it worked. */
object Runs {
    data class Run(val task: String, val start: Long, val end: Long, val ok: Boolean, val steps: Int, val answer: String = "") {
        val secs get() = ((end - start) / 1000).coerceAtLeast(1)
    }

    private val FAILED = Regex("(?i)\\b(couldn'?t|can'?t|unable|sorry|failed)\\b")

    /** Newest first. */
    fun from(entries: List<ActivityLog.Entry>): List<Run> {
        val out = ArrayList<Run>()
        var task: String? = null; var start = 0L; var steps = 0
        for (e in entries) when (e.kind) {
            "task" -> { task = e.text.removePrefix("🎙 ").trim(); start = e.time; steps = 0 }
            "act" -> steps++
            "done", "error" -> task?.let {
                val stopped = e.text.startsWith("Stopped")
                if (!stopped) out.add(Run(it, start, e.time, e.kind == "done" && !FAILED.containsMatchIn(e.text.take(120)), steps, e.text))
                task = null
            }
        }
        return out.asReversed()
    }

    /** The mission a reply of hers finished, if any (to head it as a report). */
    fun forReply(runs: List<Run>, reply: String): Run? {
        val r = reply.trim().removePrefix("⚡ ").take(50)
        if (r.length < 3) return null
        return runs.firstOrNull { it.answer.trim().removePrefix("Switch by hand: ").take(50).let { a -> a.isNotEmpty() && (a == r || r.startsWith(a) || a.startsWith(r)) } }
    }

    /** The jobs you give her most, as one-tap missions; ideas fill the gaps. */
    fun missions(runs: List<Run>, n: Int = 4): List<String> {
        val mine = runs.filter { it.ok && it.task.length in 4..60 && !it.task.endsWith("?") }
            .groupBy { it.task.lowercase().trim().trimEnd('.', '!') }
            .entries.sortedWith(compareByDescending<Map.Entry<String, List<Run>>> { it.value.size }.thenByDescending { it.value.first().start })
            .map { it.value.first().task.trim().trimEnd('.', '!') }
        return (mine + IDEAS).distinctBy { it.lowercase() }.take(n)
    }

    val IDEAS = listOf("Turn on dark mode", "Set a timer for 10 minutes", "How much storage is left?", "What's the weather today?")

    /** A small picture for a mission. */
    fun icon(task: String): String {
        val t = task.lowercase()
        return when {
            "dark" in t || "night" in t -> "🌙"
            "timer" in t || "alarm" in t || "remind" in t -> "⏱"
            "weather" in t -> "⛅"
            "storage" in t || "space" in t -> "💾"
            "battery" in t -> "🔋"
            "wifi" in t || "wi-fi" in t || "bluetooth" in t || "airplane" in t -> "📶"
            "message" in t || "reply" in t || "text" in t || "whatsapp" in t -> "💬"
            "call" in t || "contact" in t -> "📞"
            "music" in t || "song" in t || "spotify" in t || "youtube" in t -> "🎵"
            "photo" in t || "camera" in t || "screenshot" in t -> "📷"
            else -> "✦"
        }
    }
}

// ---------- Look ----------

private val Mono = FontFamily.Monospace
private val Ok = Color(0xFF7FE0A8)
private val Warn = Color(0xFFFFC27A)
private val Bad = Color(0xFFFF8FA3)

/** A HUD panel: dark glass, a thin pink edge and corner brackets. */
@Composable
fun HudPanel(title: String, modifier: Modifier = Modifier, tag: String = "", content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier.clip(shape).background(Brush.verticalGradient(listOf(Color(0x1AFF9AD5), Color(0x0A1A0F22))))
            .border(0.8.dp, Pal.Pink.copy(alpha = 0.18f), shape)
            .drawBehind {
                val l = 9.dp.toPx(); val w = 2.dp.toPx(); val c = Pal.Pink.copy(alpha = 0.85f)
                drawLine(c, Offset(0f, w / 2), Offset(l, w / 2), w); drawLine(c, Offset(w / 2, 0f), Offset(w / 2, l), w)
                val r = size.width; val b = size.height
                drawLine(c, Offset(r - l, b - w / 2), Offset(r, b - w / 2), w); drawLine(c, Offset(r - w / 2, b - l), Offset(r - w / 2, b), w)
            }
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title.uppercase(), color = Color(0xFFB79CCB), fontSize = 9.sp, letterSpacing = 1.8.sp, fontFamily = Mono)
            Spacer(Modifier.weight(1f))
            if (tag.isNotEmpty()) Text(tag, color = Nova.Faint, fontSize = 9.sp, fontFamily = Mono)
        }
        Spacer(Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun Dot(color: Color, size: Dp = 7.dp, pulse: Boolean = false) {
    val t = rememberTime()
    Canvas(Modifier.size(size + 6.dp)) {
        val c = Offset(this.size.width / 2, this.size.height / 2)
        if (pulse) drawCircle(color.copy(alpha = 0.25f + 0.25f * sin(t.value * 6)), this.size.minDimension / 2, c)
        drawCircle(color, size.toPx() / 2, c)
    }
}

/** Little bars, e.g. tasks per day this week. */
@Composable
private fun Bars(values: List<Float>, modifier: Modifier, highlightLast: Boolean = true) {
    Canvas(modifier) {
        val n = values.size.coerceAtLeast(1)
        val gap = 3.dp.toPx(); val w = (size.width - gap * (n - 1)) / n
        values.forEachIndexed { i, v ->
            val h = (size.height * v.coerceIn(0.04f, 1f))
            val col = if (highlightLast && i == n - 1) Pal.Pink else Pal.at(0.2f + i * 0.04f).copy(alpha = 0.55f)
            drawRoundRect(col, Offset(i * (w + gap), size.height - h), Size(w, h), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
        }
    }
}

/** A ring gauge, 0..1. */
@Composable
private fun Ring(v: Float, modifier: Modifier, color: Color = Pal.Pink) {
    Canvas(modifier) {
        val st = 4.dp.toPx()
        val r = Size(size.width - st, size.height - st)
        drawArc(Color(0x22FFFFFF), 0f, 360f, false, Offset(st / 2, st / 2), r, style = Stroke(st))
        drawArc(Brush.sweepGradient(listOf(Pal.Purple, color, Pal.Purple)), -90f, 360f * v.coerceIn(0f, 1f), false, Offset(st / 2, st / 2), r,
            style = Stroke(st, cap = StrokeCap.Round))
    }
}

private fun hm(t: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

// ---------- The hero: Nova herself, her brains around her ----------

@Composable
fun MissionHero(name: String?, onTap: () -> Unit) {
    val ctx = LocalContext.current
    val face = currentFace()
    val running by Agent.running
    val status by Agent.status
    val active by Router.active
    val drivers = remember { Agent.configFrom(ctx).drivers }
    val t = rememberTime()
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(250.dp), contentAlignment = Alignment.Center) {
            // HUD rings turning around her
            Canvas(Modifier.size(236.dp)) {
                val c = Offset(size.width / 2, size.height / 2)
                val r = size.minDimension / 2
                val spin = t.value * (if (running) 40f else 12f)
                drawCircle(Pal.Pink.copy(alpha = 0.14f), r - 2, c, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 10f))))
                val tl = Offset(c.x - r * 0.86f, c.y - r * 0.86f); val sz = Size(r * 1.72f, r * 1.72f)
                drawArc(Pal.Pink.copy(alpha = 0.6f), spin, 50f, false, tl, sz, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                drawArc(Pal.Cyan.copy(alpha = 0.45f), spin + 180f, 28f, false, tl, sz, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                for (k in 0 until 48) {
                    val a = Math.toRadians((k * 7.5 - spin * 0.3)).toFloat()
                    val inner = if (k % 6 == 0) r * 0.92f else r * 0.95f
                    drawLine(Color.White.copy(alpha = if (k % 6 == 0) 0.35f else 0.12f), Offset(c.x + cos(a) * inner, c.y + sin(a) * inner),
                        Offset(c.x + cos(a) * r * 0.985f, c.y + sin(a) * r * 0.985f), 1.dp.toPx())
                }
            }
            NovaBlob(face, Modifier.size(170.dp).clip(CircleShape).clickable(onClick = onTap), cells = 26)
            // Her brains, floating around her
            val spots = listOf(Alignment.TopStart, Alignment.CenterEnd, Alignment.BottomStart, Alignment.TopEnd, Alignment.BottomEnd)
            drivers.take(5).forEachIndexed { i, id ->
                val h = Router.health(id)
                val col = when { h.out || h.left < 0.1 -> Bad; h.fail > 0.45 -> Warn; else -> Ok }
                val on = active == id && running
                Row(
                    Modifier.align(spots[i]).padding(horizontal = 4.dp, vertical = 14.dp).clip(RoundedCornerShape(50))
                        .background(if (on) Pal.Pink.copy(alpha = 0.22f) else Color(0x14FFFFFF))
                        .border(0.8.dp, if (on) Pal.Pink else Color(0x22FFFFFF), RoundedCornerShape(50))
                        .padding(start = 4.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Dot(col, pulse = on)
                    Text(Agent.label(id), color = Nova.Text, fontSize = 11.sp)
                }
            }
        }
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greet = when (hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; in 18..22 -> "Good evening"; else -> "Good night" }
        Text(
            (if (name != null) "$greet, $name" else greet).uppercase() + " · " + SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date()).uppercase(),
            color = Nova.Muted, fontSize = 10.sp, letterSpacing = 1.6.sp, fontFamily = Mono,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                running -> status.ifEmpty { "thinking…" }.replaceFirstChar { it.uppercase() }
                face == Face.Sleep -> "Dreaming… 💤"
                face == Face.Happy -> "Done ✓"
                face == Face.Stuck -> "That one didn't work"
                drivers.isEmpty() -> "Give me a brain in Settings"
                else -> "Ready when you are"
            },
            fontFamily = Nova.Serif, fontSize = 32.sp, color = Nova.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---------- While she works: the live plan ----------

@Composable
fun LivePanel() {
    val running by Agent.running
    AnimatedVisibility(running, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        val steps by Agent.planSteps
        val at by Agent.planAt
        val start by Agent.taskStarted
        val task by Agent.taskNow
        val active by Router.active
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
        val logStart by Agent.taskLogStart
        val acts = ActivityLog.entries.drop(logStart).filter { it.kind == "act" }
        val secs = ((now - start) / 1000).coerceAtLeast(0)
        HudPanel("Mission · live", Modifier.fillMaxWidth(), tag = "%d:%02d".format(secs / 60, secs % 60)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(task, color = Nova.Text, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Bad.copy(alpha = 0.15f)).border(0.8.dp, Bad.copy(alpha = 0.5f), RoundedCornerShape(50))
                        .clickable { Agent.stop() }.padding(horizontal = 14.dp, vertical = 7.dp),
                ) { Text("■ Stop", color = Nova.Text, fontSize = 12.sp) }
            }
            Spacer(Modifier.height(10.dp))
            val rows: List<Pair<String, Int>> = if (steps.isNotEmpty()) steps.mapIndexed { i, s -> s to (if (i < at) 0 else if (i == at) 1 else 2) }
            else acts.takeLast(4).mapIndexed { i, e -> stepText(e.text) to (if (i == acts.takeLast(4).lastIndex) 1 else 0) }
                .ifEmpty { listOf("Looking at the screen" to 1) }
            rows.forEach { (s, state) ->
                Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(18.dp).clip(CircleShape).background(
                            when (state) { 0 -> Ok.copy(alpha = 0.18f); 1 -> Pal.Pink; else -> Color.Transparent },
                        ).border(0.8.dp, if (state == 2) Color(0x44FFFFFF) else Color.Transparent, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { if (state == 0) Text("✓", color = Ok, fontSize = 10.sp) else if (state == 1) Text("●", color = Color.White, fontSize = 8.sp) }
                    Spacer(Modifier.width(10.dp))
                    Text(s, color = when (state) { 0 -> Nova.Muted; 1 -> Nova.Text; else -> Nova.Faint }, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (active.isNotEmpty()) MiniChip("${Agent.label(active)} thinking", Pal.Pink)
                MiniChip("${acts.size} action${if (acts.size == 1) "" else "s"}", Pal.Cyan)
                MiniChip("🛡 no money · no passwords", Nova.Muted)
            }
        }
    }
}

@Composable
private fun MiniChip(text: String, dot: Color) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Color(0x12FFFFFF)).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(5.dp))
        Text(text, color = Nova.Text, fontSize = 10.sp, maxLines = 1)
    }
}

/** "find_and_click {"text":"Send"} → Done." becomes "Tap Send". */
internal fun stepText(raw: String): String {
    val name = raw.substringBefore(' ')
    val a = runCatching { org.json.JSONObject(raw.substringAfter(' ').substringBefore(" → ")) }.getOrNull()
    return when (name) {
        "open_app" -> "Open ${a?.optString("name")}"
        "open_settings" -> "Open ${a?.optString("page")?.replace('_', ' ')} settings"
        "find_and_click" -> "Tap “${a?.optString("text")}”"
        "click", "long_click" -> "Tap ${a?.optString("label").orEmpty()}".trim()
        "type_text" -> "Type"
        "scroll" -> "Scroll ${a?.optString("direction")}"
        "press" -> "Press ${a?.optString("key")}"
        "look_at_screen" -> "Look at the screen"
        else -> name.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }.take(48)
}

// ---------- Missions ----------

@Composable
fun MissionsGrid(runs: List<Runs.Run>, onRun: (String) -> Unit, onTeach: () -> Unit) {
    val list = remember(runs) { Runs.missions(runs, 3) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("MISSIONS", color = Color(0xFFB79CCB), fontSize = 9.sp, letterSpacing = 1.8.sp, fontFamily = Mono, modifier = Modifier.padding(start = 4.dp))
        val all = list.map { it to false } + ("Teach her a new one" to true)
        all.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (m, teach) ->
                    val count = runs.count { it.ok && it.task.equals(m, true) }
                    Column(
                        Modifier.weight(1f).height(78.dp).clip(RoundedCornerShape(16.dp))
                            .background(if (teach) Color(0x0AFFFFFF) else Color(0x14FFFFFF))
                            .border(0.8.dp, if (teach) Pal.Pink.copy(alpha = 0.35f) else Color(0x1FFFFFFF), RoundedCornerShape(16.dp))
                            .clickable { if (teach) onTeach() else onRun(m) }.padding(12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (teach) "＋" else Runs.icon(m), fontSize = 14.sp, color = Nova.Pink)
                            Spacer(Modifier.weight(1f))
                            Text(if (teach) "TEACH" else if (count > 0) "×$count" else "TRY", color = Nova.Faint, fontSize = 9.sp, fontFamily = Mono)
                        }
                        Spacer(Modifier.weight(1f))
                        Text(m, color = Nova.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

// ---------- The HUD ----------

@Composable
fun HudGrid(runs: List<Runs.Run>, onMemory: () -> Unit, onRun: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val statsV by Stats.version
    val active by Router.active
    val running by Agent.running
    val drivers = remember { Agent.configFrom(ctx).drivers }
    val battery = remember(statsV) { Stats.battery(ctx) }
    val storage = remember { Stats.storage() }
    val week = remember(statsV) { Stats.tasksWeek(ctx) }
    val alarm = remember(statsV) { Stats.nextAlarm(ctx) }
    val dayStart = remember { Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0) }.timeInMillis }
    val today = runs.filter { it.start >= dayStart }
    val recent = runs.take(20)
    val rate = if (recent.isEmpty()) null else recent.count { it.ok } * 100 / recent.size
    val avg = recent.filter { it.ok }.map { it.secs }.average().takeIf { !it.isNaN() }?.toInt()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Brains
        HudPanel("Brains", Modifier.fillMaxWidth(), tag = "${drivers.size} linked") {
            if (drivers.isEmpty()) Text("No AI keys yet. Add a free one in Settings.", color = Nova.Muted, fontSize = 12.sp)
            drivers.forEach { id ->
                val h = Router.health(id)
                val col = when { h.out || h.left < 0.1 -> Bad; h.fail > 0.45 -> Warn; else -> Ok }
                val on = active == id
                Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Dot(col, pulse = on && running)
                    Text(Agent.label(id).uppercase().take(10), color = if (on) Nova.Text else Color(0xFFD9CBE4), fontSize = 11.sp, fontFamily = Mono,
                        modifier = Modifier.width(92.dp))
                    // Free use left today, in 10 blocks
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        val n = (h.left * 10).toInt().coerceIn(0, 10)
                        for (k in 0 until 10) Box(
                            Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(1.dp))
                                .background(if (k < n) Pal.at(0.05f + k * 0.03f).copy(alpha = if (on) 1f else 0.75f) else Color(0x18FFFFFF)),
                        )
                    }
                    Text(
                        if (h.out) " out" else " %.1fs".format(h.ms / 1000), color = Nova.Muted, fontSize = 10.sp, fontFamily = Mono,
                        modifier = Modifier.width(40.dp),
                    )
                }
            }
            Text(
                if (active.isNotEmpty()) "last answer from ${Agent.label(active)} · bars = free use left today" else "bars = free use left today",
                color = Nova.Faint, fontSize = 9.sp, fontFamily = Mono, modifier = Modifier.padding(top = 4.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(IntrinsicSize.Min)) {
            HudPanel("Record", Modifier.weight(1f).fillMaxHeight(), tag = "last ${recent.size}") {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(rate?.toString() ?: "–", fontSize = 30.sp, color = Nova.Text, fontWeight = FontWeight.Light, lineHeight = 30.sp)
                    Text("%", fontSize = 14.sp, color = Nova.Muted, modifier = Modifier.padding(bottom = 4.dp))
                }
                Text("missions done right", color = Nova.Muted, fontSize = 10.sp, fontFamily = Mono)
                Spacer(Modifier.height(6.dp))
                // One block per recent mission: green worked, red didn't
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    recent.take(12).reversed().forEach { r -> Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(1.dp)).background(if (r.ok) Ok.copy(alpha = 0.8f) else Bad)) }
                    repeat((12 - recent.size).coerceAtLeast(0)) { Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(1.dp)).background(Color(0x18FFFFFF))) }
                }
                Spacer(Modifier.height(6.dp))
                Text(avg?.let { "avg ${it}s · best ${recent.filter { r -> r.ok }.minOf { r -> r.secs }}s" } ?: "no missions yet", color = Nova.Faint, fontSize = 9.sp, fontFamily = Mono)
            }
            HudPanel("Today", Modifier.weight(1f).fillMaxHeight(), tag = "7 days") {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${today.size}", fontSize = 30.sp, color = Nova.Text, fontWeight = FontWeight.Light, lineHeight = 30.sp)
                    Text(" missions", fontSize = 11.sp, color = Nova.Muted, modifier = Modifier.padding(bottom = 4.dp))
                }
                Text("${today.sumOf { it.steps }} taps for you", color = Nova.Muted, fontSize = 10.sp, fontFamily = Mono)
                Spacer(Modifier.height(6.dp))
                // Per day this week: what Stats counted, or the missions in the log if that's more
                val perDay = (6 downTo 0).map { d -> runs.count { it.start >= dayStart - d * 86_400_000L && it.start < dayStart - (d - 1) * 86_400_000L } }
                val days = week.zip(perDay) { a, b -> maxOf(a, b) }
                val mx = (days.maxOrNull() ?: 0).coerceAtLeast(1).toFloat()
                Bars(days.map { it / mx }, Modifier.fillMaxWidth().height(30.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(IntrinsicSize.Min)) {
            HudPanel("Phone", Modifier.weight(1f).fillMaxHeight(), tag = if (battery.charging) "⚡" else "") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Ring(battery.percent / 100f, Modifier.fillMaxSize(), if (battery.percent < 20) Bad else Pal.Pink)
                        Text("${battery.percent}", color = Nova.Text, fontSize = 13.sp, fontFamily = Mono)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("BATTERY", color = Nova.Faint, fontSize = 8.sp, fontFamily = Mono)
                        Text(if (battery.charging) "charging" else "on battery", color = Nova.Text, fontSize = 11.sp)
                        Text(alarm?.let { "⏰ ${hm(it)}" } ?: "no alarm", color = Nova.Muted, fontSize = 10.sp, fontFamily = Mono)
                    }
                }
                Spacer(Modifier.height(8.dp))
                val used = if (storage.totalGb > 0f) (storage.usedGb / storage.totalGb).coerceIn(0f, 1f) else 0f
                Text(if (storage.totalGb > 0f) "STORAGE %.0f/%.0f GB".format(storage.usedGb, storage.totalGb) else "STORAGE –", color = Nova.Faint, fontSize = 8.sp, fontFamily = Mono)
                Box(Modifier.padding(top = 3.dp).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x18FFFFFF))) {
                    Box(Modifier.fillMaxWidth(used).fillMaxHeight().background(Pal.Accent))
                }
            }
            HudPanel("Mind", Modifier.weight(1f).fillMaxHeight().clickable(onClick = onMemory), tag = "tap") {
                val facts = remember { Memory.facts(ctx).size }
                val skills = remember { Procedures.all(ctx).size }
                val routines = remember { Routines.all(ctx).size }
                listOf("knows" to facts, "skills" to skills, "routines" to routines).forEach { (k, v) ->
                    Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(k.uppercase(), color = Nova.Faint, fontSize = 9.sp, fontFamily = Mono, modifier = Modifier.width(66.dp))
                        Text("$v", color = Nova.Text, fontSize = 15.sp, fontFamily = Mono)
                    }
                }
            }
        }
        // Log
        HudPanel("Log", Modifier.fillMaxWidth(), tag = if (runs.isEmpty()) "" else "${runs.size} missions") {
            if (runs.isEmpty()) Text("Her finished missions show up here.", color = Nova.Muted, fontSize = 12.sp)
            runs.take(5).forEach { r ->
                Row(Modifier.clip(RoundedCornerShape(6.dp)).clickable { onRun(r.task) }.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(hm(r.start), color = Nova.Faint, fontSize = 10.sp, fontFamily = Mono)
                    Spacer(Modifier.width(8.dp))
                    Text(if (r.ok) "✓" else "✕", color = if (r.ok) Ok else Bad, fontSize = 11.sp, fontFamily = Mono)
                    Spacer(Modifier.width(6.dp))
                    Text(r.task, color = Nova.Text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(" ${r.secs}s · ${r.steps}", color = Nova.Muted, fontSize = 10.sp, fontFamily = Mono)
                    Text("  ↻", color = Pal.Pink.copy(alpha = 0.7f), fontSize = 11.sp)
                }
            }
        }
    }
}
