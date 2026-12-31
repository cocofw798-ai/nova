package com.avenor.nova

import com.avenor.nova.ui.film
import com.avenor.nova.ui.ink
import com.avenor.nova.ui.veil
import com.avenor.nova.ui.hs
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

private val Mono get() = Nova.Sans
private val Ok get() = Nova.Ok
private val Warn get() = Nova.Warn
private val Bad get() = Nova.Danger

/** A panel with a small title, and something about it on the right. */
@Composable
fun HudPanel(title: String, modifier: Modifier = Modifier, tag: String = "", content: @Composable ColumnScope.() -> Unit) = GlassCard(modifier, padding = 14.dp) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Nova.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        if (tag.isNotEmpty()) Text(tag, color = Nova.Muted, fontSize = 12.sp)
    }
    Spacer(Modifier.height(8.dp))
    content()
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
        drawArc(veil(0x22FFFFFF), 0f, 360f, false, Offset(st / 2, st / 2), r, style = Stroke(st))
        drawArc(Brush.sweepGradient(listOf(Pal.Purple, color, Pal.Purple)), -90f, 360f * v.coerceIn(0f, 1f), false, Offset(st / 2, st / 2), r,
            style = Stroke(st, cap = StrokeCap.Round))
    }
}

private fun hm(t: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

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
        Text("What you ask her", color = Nova.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
        val all = list.map { it to false } + ("Teach her a new one" to true)
        all.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (m, teach) ->
                    val count = runs.count { it.ok && it.task.equals(m, true) }
                    Column(
                        Modifier.weight(1f).height(78.dp).clip(RoundedCornerShape(16.dp))
                            .background(if (teach) film(0x0AFFFFFF) else film(0x14FFFFFF))
                            .border(0.8.dp, if (teach) Pal.Pink.copy(alpha = 0.35f) else veil(0x1FFFFFFF), RoundedCornerShape(16.dp))
                            .clickable { if (teach) onTeach() else onRun(m) }.padding(12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (teach) "＋" else Runs.icon(m), fontSize = 14.sp, color = Nova.Pink)
                            Spacer(Modifier.weight(1f))
                            Text(if (teach) "Teach" else if (count > 1) "$count times" else if (count == 1) "Once" else "Try", color = Nova.Faint, fontSize = 11.sp, fontFamily = Mono)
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
                    Text(Agent.label(id).take(12), color = if (on) Nova.Text else ink(0xFFD9CBE4), fontSize = 11.sp, fontFamily = Mono,
                        modifier = Modifier.width(92.dp))
                    // Free use left today, in 10 blocks
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        val n = (h.left * 10).toInt().coerceIn(0, 10)
                        for (k in 0 until 10) Box(
                            Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(1.dp))
                                .background(if (k < n) Pal.at(0.05f + k * 0.03f).copy(alpha = if (on) 1f else 0.75f) else veil(0x18FFFFFF)),
                        )
                    }
                    Text(
                        if (h.out) " out" else " %.1fs".format(h.ms / 1000), color = Nova.Muted, fontSize = 12.sp, fontFamily = Mono,
                        modifier = Modifier.width(40.dp),
                    )
                }
            }
            Text(
                if (active.isNotEmpty()) "last answer from ${Agent.label(active)} · bars = free use left today" else "bars = free use left today",
                color = Nova.Faint, fontSize = 11.sp, fontFamily = Mono, modifier = Modifier.padding(top = 4.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(IntrinsicSize.Min)) {
            HudPanel("Record", Modifier.weight(1f).fillMaxHeight(), tag = "last ${recent.size}") {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(rate?.toString() ?: "–", fontSize = 30.sp, color = Nova.Text, fontWeight = FontWeight.Light, lineHeight = 30.sp)
                    Text("%", fontSize = 14.sp, color = Nova.Muted, modifier = Modifier.padding(bottom = 4.dp))
                }
                Text("missions done right", color = Nova.Muted, fontSize = 12.sp, fontFamily = Mono)
                Spacer(Modifier.height(6.dp))
                // One block per recent mission: green worked, red didn't
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    recent.take(12).reversed().forEach { r -> Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(1.dp)).background(if (r.ok) Ok.copy(alpha = 0.8f) else Bad)) }
                    repeat((12 - recent.size).coerceAtLeast(0)) { Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(1.dp)).background(film(0x18FFFFFF))) }
                }
                Spacer(Modifier.height(6.dp))
                Text(avg?.let { "avg ${it}s · best ${recent.filter { r -> r.ok }.minOf { r -> r.secs }}s" } ?: "no missions yet", color = Nova.Faint, fontSize = 11.sp, fontFamily = Mono)
            }
            HudPanel("Today", Modifier.weight(1f).fillMaxHeight(), tag = "7 days") {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${today.size}", fontSize = 30.sp, color = Nova.Text, fontWeight = FontWeight.Light, lineHeight = 30.sp)
                    Text(" missions", fontSize = 11.sp, color = Nova.Muted, modifier = Modifier.padding(bottom = 4.dp))
                }
                Text("${today.sumOf { it.steps }} taps for you", color = Nova.Muted, fontSize = 12.sp, fontFamily = Mono)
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
                        Text("Battery", color = Nova.Faint, fontSize = 11.sp, fontFamily = Mono)
                        Text(if (battery.charging) "charging" else "on battery", color = Nova.Text, fontSize = 11.sp)
                        Text(alarm?.let { "⏰ ${hm(it)}" } ?: "no alarm", color = Nova.Muted, fontSize = 12.sp, fontFamily = Mono)
                    }
                }
                Spacer(Modifier.height(8.dp))
                val used = if (storage.totalGb > 0f) (storage.usedGb / storage.totalGb).coerceIn(0f, 1f) else 0f
                Text(if (storage.totalGb > 0f) "Storage %.0f of %.0f GB".format(storage.usedGb, storage.totalGb) else "Storage –", color = Nova.Faint, fontSize = 11.sp, fontFamily = Mono)
                Box(Modifier.padding(top = 3.dp).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(film(0x18FFFFFF))) {
                    Box(Modifier.fillMaxWidth(used).fillMaxHeight().background(Pal.Accent))
                }
            }
            HudPanel("Mind", Modifier.weight(1f).fillMaxHeight().clickable(onClick = onMemory), tag = "tap") {
                val facts = remember { Memory.facts(ctx).size }
                val skills = remember { Procedures.all(ctx).size }
                val routines = remember { Routines.all(ctx).size }
                listOf("knows" to facts, "skills" to skills, "routines" to routines).forEach { (k, v) ->
                    Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(k.replaceFirstChar { it.uppercase() }, color = Nova.Faint, fontSize = 11.sp, fontFamily = Mono, modifier = Modifier.width(66.dp))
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
                    Text(hm(r.start), color = Nova.Faint, fontSize = 12.sp, fontFamily = Mono)
                    Spacer(Modifier.width(8.dp))
                    Text(if (r.ok) "✓" else "✕", color = if (r.ok) Ok else Bad, fontSize = 11.sp, fontFamily = Mono)
                    Spacer(Modifier.width(6.dp))
                    Text(r.task, color = Nova.Text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(" ${r.secs}s · ${r.steps}", color = Nova.Muted, fontSize = 12.sp, fontFamily = Mono)
                    Text("  ↻", color = Pal.Pink.copy(alpha = 0.7f), fontSize = 11.sp)
                }
            }
        }
    }
}
