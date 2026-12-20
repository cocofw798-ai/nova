package com.avenor.nova

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.AreaChart
import com.avenor.nova.ui.Gauge
import com.avenor.nova.ui.Nova
import com.avenor.nova.ui.SegmentBar
import com.avenor.nova.ui.Sparkline
import com.avenor.nova.ui.shimmer
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class Tab(val title: String) { Overview("Overview"), Chat("Chat"), Inbox("Inbox"), Activity("Activity"), Routines("Routines"), Lists("Lists"), Diary("Diary") }

// ---------- Building blocks ----------

private val CardShape = RoundedCornerShape(26.dp)

/** Frosted glass card with a faint light from the top, like the reference. */
@Composable
fun GlassCard(modifier: Modifier = Modifier, padding: Dp = 18.dp, content: @Composable ColumnScope.() -> Unit) {
    val sweep = androidx.compose.animation.core.rememberInfiniteTransition(label = "shine")
    val t by sweep.animateFloat(0f, 7f, androidx.compose.animation.core.infiniteRepeatable(tween(7000, easing = androidx.compose.animation.core.LinearEasing)), label = "t")
    Column(
        modifier.clip(CardShape)
            .background(Brush.verticalGradient(listOf(Color(0x1FFFFFFF), Color(0x0AFFFFFF))))
            .border(1.dp, Brush.verticalGradient(listOf(Color(0x40FFFFFF), Color(0x10FFFFFF))), CardShape)
            .shimmer(t)
            .padding(padding),
        content = content,
    )
}

@Composable
private fun Label(text: String) {
    Text(text.uppercase(), color = Nova.Muted, fontSize = 10.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun Chip(text: String, highlighted: Boolean = false) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .then(if (highlighted) Modifier.background(Nova.PinkGradient) else Modifier.background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50)))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) { Text(text, fontSize = 11.sp, color = if (highlighted) Nova.OnPink else Nova.Text, fontWeight = FontWeight.Medium) }
}

@Composable
fun Initials(name: String, size: Dp = 38.dp) {
    val letters = name.split(' ', '-', '_').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "•" }
    Box(
        Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFFF8CFE4), Color(0xFFE58BBE)))),
        contentAlignment = Alignment.Center,
    ) { Text(letters, color = Nova.OnPink, fontSize = (size.value * 0.36f).sp, fontWeight = FontWeight.SemiBold) }
}

/** Fades and rises into place, one after another. */
@Composable
private fun Rise(index: Int, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    AnimatedVisibility(
        shown,
        enter = fadeIn(tween(500, delayMillis = index * 70)) +
            slideInVertically(tween(600, delayMillis = index * 70, easing = FastOutSlowInEasing)) { it / 4 },
    ) { content() }
}

private fun timeText(t: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

fun userName(ctx: android.content.Context): String? {
    val re = Regex("(?i)(?:user'?s name is|name is|called|i am|i'm)\\s+([A-Z][a-zA-Z]+)")
    return Memory.facts(ctx).filter { it.kind == "me" }.firstNotNullOfOrNull { re.find(it.text)?.groupValues?.get(1) }
}

// ---------- Overview ----------

@Composable
fun Overview(onAsk: () -> Unit, onInbox: () -> Unit, onReply: (String) -> Unit, onMemory: () -> Unit, onTab: (Tab) -> Unit = {}, onSuggest: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val statsV by Stats.version
    val memV by Memory.version
    val notesV by Notifications.version
    LaunchedEffect(Unit) { Stats.sampleBattery(ctx) }

    val battery = remember(statsV) { Stats.battery(ctx) }
    val history = remember(statsV) { Stats.batteryHistory(ctx) }
    val tasks = remember(statsV) { Stats.tasksWeek(ctx) }
    val storage = remember { Stats.storage() }
    val alarm = remember(statsV) { Stats.nextAlarm(ctx) }
    val facts = remember(memV) { Memory.facts(ctx) }
    val name = remember(memV) { userName(ctx) }
    val inbox = remember(notesV) { Notifications.items() }
    val today = remember(notesV) {
        val start = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0) }.timeInMillis
        inbox.count { it.time >= start }
    }
    val date = remember { SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(Date()).uppercase() }
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val greet = when (hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; in 18..22 -> "Good evening"; else -> "Good night" }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        UpdateCard()
        // Greeting
        Rise(0) {
            Column(Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(date, color = Nova.Muted, fontSize = 11.sp, letterSpacing = 2.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (name != null) "$greet, $name" else greet,
                            fontFamily = Nova.Serif, fontSize = 42.sp, lineHeight = 44.sp, color = Nova.Text,
                        )
                    }
                    com.avenor.nova.ui.MiniMind(
                        Agent.mood.value,
                        Modifier.size(130.dp).clip(CircleShape).clickable(onClick = onAsk),
                    )
                }
                val parts = buildList {
                    add(if (today == 1) "1 new message" else "$today new messages")
                    alarm?.let { add("alarm ${timeText(it)}") }
                    add("battery ${battery.percent}%")
                }
                Text(parts.joinToString(" · "), color = Nova.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(Nova.PinkGradient).clickable(onClick = onAsk)
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                    ) { Text("✦  Ask Nova", color = Nova.OnPink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
                            .clickable(onClick = onInbox).padding(horizontal = 18.dp, vertical = 10.dp),
                    ) { Text("Inbox", color = Nova.Text, fontSize = 14.sp) }
                }
            }
        }

        // Nova herself: level, XP, mood and quick actions
        Rise(1) { NovaCard(onTab, onSuggest) }

        // Battery hero card
        Rise(1) {
            GlassCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Battery · last 24 hours")
                    Spacer(Modifier.weight(1f))
                    Chip(if (battery.charging) "Charging" else "On battery", highlighted = battery.charging)
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${battery.percent}", fontFamily = Nova.Serif, fontSize = 52.sp, lineHeight = 52.sp, color = Nova.Text)
                    Text("%", fontFamily = Nova.Serif, fontSize = 26.sp, color = Nova.Muted, modifier = Modifier.padding(bottom = 6.dp, start = 2.dp))
                    Spacer(Modifier.width(10.dp))
                    val first = history.firstOrNull()?.second
                    if (first != null) {
                        val d = battery.percent - first
                        Text(
                            (if (d >= 0) "▲ $d%" else "▼ ${-d}%") + " since ${timeText(history.first().first)}",
                            color = if (d >= 0) Color(0xFF9FE0B5) else Nova.Pink, fontSize = 12.sp, modifier = Modifier.padding(bottom = 10.dp),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                val values = if (history.size >= 2) history.map { it.second / 100f } else listOf(battery.percent / 100f, battery.percent / 100f)
                AreaChart(values, Modifier.fillMaxWidth().height(130.dp))
                if (history.size < 3) {
                    Text("Nova draws this as the day goes on.", color = Nova.Faint, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }

        // Storage gauge
        Rise(2) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text("Storage", color = Nova.Text, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                Text("How full your phone is", color = Nova.Muted, fontSize = 12.sp)
                val used = (storage.usedGb / storage.totalGb).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.BottomCenter) {
                    Gauge(used, Modifier.size(220.dp, 150.dp))
                    Text(
                        "${(used * 100).toInt()}%", fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 30.sp, color = Nova.Text,
                        modifier = Modifier.padding(bottom = 0.dp),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MiniStat("%.0f GB".format(storage.totalGb - storage.usedGb), "Free", Modifier.weight(1f))
                    MiniStat("%.0f GB".format(storage.usedGb), "Used", Modifier.weight(1f))
                    MiniStat("%.0f GB".format(storage.totalGb), "Total", Modifier.weight(1f))
                }
            }
        }

        // Tiles
        Rise(3) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassCard(Modifier.weight(1f).height(150.dp), padding = 16.dp) {
                    Label("Tasks this week")
                    Text("${tasks.sum()}", fontFamily = Nova.Serif, fontSize = 36.sp, color = Nova.Text)
                    Spacer(Modifier.weight(1f))
                    Sparkline(tasks.map { it.toFloat() / (tasks.maxOrNull()?.coerceAtLeast(1) ?: 1) }, Modifier.fillMaxWidth().height(40.dp))
                }
                GlassCard(Modifier.weight(1f).height(150.dp), padding = 16.dp) {
                    Label("Messages today")
                    Text("$today", fontFamily = Nova.Serif, fontSize = 36.sp, color = Nova.Text)
                    Spacer(Modifier.weight(1f))
                    val canReply = inbox.count { it.canReply }
                    Text(if (canReply > 0) "$canReply Nova can answer" else "Nova reads them for you", color = Nova.Muted, fontSize = 12.sp)
                }
            }
        }
        Rise(4) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassCard(Modifier.weight(1f).height(150.dp).clickable(onClick = onMemory), padding = 16.dp) {
                    Label("Nova knows")
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("${facts.size}", fontFamily = Nova.Serif, fontSize = 36.sp, color = Nova.Text)
                        Text(" things", color = Nova.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    val colors = listOf(Nova.Rose, Color(0xFFE2B45A), Color(0xFFB57BE6), Color(0xFF7FD1A8), Nova.PinkLight, Nova.Muted)
                    val total = facts.size.coerceAtLeast(1).toFloat()
                    val parts = Memory.kinds.mapIndexed { i, k -> facts.count { it.kind == k } / total to colors[i] }.filter { it.first > 0f }
                    SegmentBar(parts.ifEmpty { listOf(0f to Nova.Rose) }, Modifier.fillMaxWidth().height(8.dp))
                }
                GlassCard(Modifier.weight(1f).height(150.dp), padding = 16.dp) {
                    Label("Next alarm")
                    Text(alarm?.let { timeText(it) } ?: "None", fontFamily = Nova.Serif, fontSize = 36.sp, color = Nova.Text)
                    Spacer(Modifier.weight(1f))
                    Text(
                        alarm?.let { SimpleDateFormat("EEEE", Locale.getDefault()).format(Date(it)) } ?: "Say \"set an alarm for 7\"",
                        color = Nova.Muted, fontSize = 12.sp,
                    )
                }
            }
        }

        // Inbox preview
        Rise(5) {
            GlassCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent messages", color = Nova.Text, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                    Spacer(Modifier.weight(1f))
                    Text("See all", color = Nova.Pink, fontSize = 13.sp, modifier = Modifier.clickable(onClick = onInbox))
                }
                Spacer(Modifier.height(8.dp))
                if (inbox.isEmpty()) {
                    Text(
                        "New messages will show up here once they arrive.",
                        fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 17.sp, color = Nova.PinkLight,
                    )
                }
                inbox.take(4).forEach { MessageRow(it, onReply) }
            }
        }
        Text(
            "Made by Avenor Digital Studios", color = Nova.Faint, fontSize = 11.sp,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun MiniStat(value: String, label: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(16.dp))
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, color = Nova.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Text(label, color = Nova.Muted, fontSize = 11.sp)
    }
}

@Composable
private fun MessageRow(m: Notifications.Item, onReply: (String) -> Unit) {
    val who = m.title.ifEmpty { m.app }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember(m.time) { mutableStateOf<String?>(null) }
    var thinking by remember(m.time) { mutableStateOf(false) }
    Column {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { onReply(who) }.padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Initials(who)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(who, color = Nova.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(timeText(m.time), color = Nova.Faint, fontSize = 11.sp)
            }
            Text(m.text, color = Nova.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (m.canReply) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
                    .clickable(enabled = !thinking) {
                        thinking = true
                        scope.launch {
                            draft = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SmartReply.suggest(ctx, who, m.text) }
                            thinking = false
                        }
                    }.padding(horizontal = 10.dp, vertical = 6.dp),
            ) { Text(if (thinking) "…" else "✨", fontSize = 12.sp, color = Nova.Text) }
            Spacer(Modifier.width(6.dp))
            Chip("Reply", highlighted = true)
        }
    }
    // Her suggested reply, in your style: send it as is, or dismiss.
    draft?.let { d ->
        Column(
            Modifier.fillMaxWidth().padding(start = 52.dp, end = 4.dp, bottom = 8.dp).clip(RoundedCornerShape(14.dp))
                .background(Color(0x14FFFFFF)).border(1.dp, Nova.Border, RoundedCornerShape(14.dp)).padding(12.dp),
        ) {
            Text("NOVA SUGGESTS", color = Nova.Pink, fontSize = 9.sp, letterSpacing = 1.sp)
            Text(d, color = Nova.Text, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Nova.PinkGradient)
                        .clickable { Agent.say(Notifications.reply(ctx, who, d)); draft = null }.padding(horizontal = 14.dp, vertical = 6.dp),
                ) { Text("Send", color = Nova.OnPink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
                        .clickable { draft = null }.padding(horizontal = 14.dp, vertical = 6.dp),
                ) { Text("Dismiss", color = Nova.Muted, fontSize = 12.sp) }
            }
        }
    }
    }
}

// ---------- Inbox page ----------

@Composable
fun InboxPage(onReply: (String) -> Unit) {
    val v by Notifications.version
    val items = remember(v) { Notifications.items() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text("Inbox", fontFamily = Nova.Serif, fontSize = 42.sp, color = Nova.Text, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
        Text(
            "${items.size} recent notifications · tap one and Nova helps you answer",
            color = Nova.Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp, bottom = 12.dp),
        )
        GlassCard(Modifier.fillMaxWidth(), padding = 10.dp) {
            if (items.isEmpty()) {
                Text(
                    "Nothing yet. Messages that arrive while Nova is on will appear here.",
                    fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 18.sp, color = Nova.PinkLight,
                    modifier = Modifier.padding(10.dp),
                )
            }
            items.forEach { MessageRow(it, onReply) }
        }
        Spacer(Modifier.height(16.dp))
    }
}

// ---------- Update banner ----------

@Composable
private fun UpdateCard() {
    val ctx = LocalContext.current
    val latest by Updater.latest
    val status by Updater.status
    val scope = rememberCoroutineScope()
    AnimatedVisibility((latest ?: 0) > Updater.current) {
        GlassCard(Modifier.fillMaxWidth(), padding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("A new Nova is ready", color = Nova.Text, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text(status.ifEmpty { "Version 1.$latest · you have 1.${Updater.current}" }, color = Nova.Muted, fontSize = 12.sp)
                }
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Nova.PinkGradient)
                        .clickable { scope.launch { Updater.install(ctx) } }.padding(horizontal = 16.dp, vertical = 9.dp),
                ) { Text("Update", color = Nova.OnPink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

// ---------- Routines page ----------

@Composable
fun RoutinesPage(onSuggest: (String) -> Unit) {
    val ctx = LocalContext.current
    val v by Routines.version
    val list = remember(v) { Routines.all(ctx) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text("Routines", fontFamily = Nova.Serif, fontSize = 42.sp, color = Nova.Text, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
        Text(
            "Things Nova does by herself at a time, or when you say a phrase. Just ask her to make one.",
            color = Nova.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 6.dp, bottom = 12.dp),
        )
        list.forEach { r ->
            GlassCard(Modifier.fillMaxWidth().padding(bottom = 10.dp), padding = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, fontFamily = Nova.Serif, fontSize = 24.sp, color = if (r.enabled) Nova.Text else Nova.Faint)
                        Text(r.triggerText(), color = Nova.Pink, fontSize = 12.sp)
                    }
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(Nova.PinkGradient).clickable { Routines.run(ctx, r, spoken = false) },
                        contentAlignment = Alignment.Center,
                    ) { Text("▶", color = Nova.OnPink, fontSize = 14.sp) }
                }
                Text(r.task, color = Nova.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
                            .clickable { Routines.setEnabled(ctx, r.id, !r.enabled) }.padding(horizontal = 14.dp, vertical = 7.dp),
                    ) { Text(if (r.enabled) "On" else "Off", color = if (r.enabled) Nova.PinkLight else Nova.Muted, fontSize = 12.sp) }
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
                            .clickable { Routines.delete(ctx, r.id) }.padding(horizontal = 14.dp, vertical = 7.dp),
                    ) { Text("Delete", color = Nova.Danger, fontSize = 12.sp) }
                }
            }
        }
        Label(if (list.isEmpty()) "Try one of these" else "More ideas")
        Spacer(Modifier.height(8.dp))
        listOf(
            "Make a routine: every weekday at 7:30, tell me the weather, my calendar for today and my unread messages",
            "Make a routine: when I say goodnight, turn on silent mode, set an alarm for 7:00 and lower the brightness",
            "Make a routine: when I say I'm driving, open Maps and turn up the volume",
        ).forEach { idea ->
            Text(
                idea.removePrefix("Make a routine: ").replaceFirstChar { it.uppercase() },
                color = Nova.Text, fontSize = 13.sp, lineHeight = 18.sp,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(18.dp)).background(Nova.Glass)
                    .border(1.dp, Nova.Border, RoundedCornerShape(18.dp)).clickable { onSuggest(idea) }.padding(14.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}

// ---------- Activity page ----------

@Composable
fun ActivityPage() {
    val ctx = LocalContext.current
    val entries = ActivityLog.entries
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    var copied by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text("Activity", fontFamily = Nova.Serif, fontSize = 42.sp, color = Nova.Text, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
        Text(
            "Every step Nova took. If something goes wrong, tap Copy log and send it to your developer.",
            color = Nova.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 6.dp, bottom = 12.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 12.dp)) {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Nova.PinkGradient).clickable {
                    val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Nova log", ActivityLog.asText()))
                    copied = true
                }.padding(horizontal = 16.dp, vertical = 9.dp),
            ) { Text(if (copied) "Copied ✓" else "Copy log", color = Nova.OnPink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
                    .clickable { ActivityLog.clear(); copied = false }.padding(horizontal = 16.dp, vertical = 9.dp),
            ) { Text("Clear", color = Nova.Text, fontSize = 13.sp) }
        }
        GlassCard(Modifier.fillMaxWidth(), padding = 12.dp) {
            if (entries.isEmpty()) {
                Text(
                    "Nothing yet. Ask Nova to do something and her steps show up here.",
                    fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 18.sp, color = Nova.PinkLight,
                )
            }
            entries.toList().asReversed().take(150).forEach { e ->
                val (icon, color) = when (e.kind) {
                    "task" -> "›" to Nova.PinkLight
                    "ai" -> "✦" to Nova.Muted
                    "act" -> "•" to Nova.Text
                    "warn" -> "!" to Color(0xFFE2B45A)
                    "error" -> "✕" to Nova.Danger
                    "done" -> "✓" to Color(0xFF8FD6A8)
                    else -> "·" to Nova.Muted
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Text(icon, color = color, fontSize = 13.sp, modifier = Modifier.width(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.text, color = if (e.kind == "task") Nova.Text else color, fontSize = 13.sp, lineHeight = 17.sp,
                            fontWeight = if (e.kind == "task") FontWeight.Medium else FontWeight.Normal, maxLines = 6, overflow = TextOverflow.Ellipsis)
                        Text(fmt.format(Date(e.time)), color = Nova.Faint, fontSize = 10.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

// ---------- Side menu ----------

@Composable
fun NovaDrawer(
    current: Tab,
    onTab: (Tab) -> Unit,
    onMemory: () -> Unit,
    onSettings: () -> Unit,
) {
    val ctx = LocalContext.current
    val memV by Memory.version
    val notesV by Notifications.version
    val facts = remember(memV) { Memory.facts(ctx).size }
    val inbox = remember(notesV) { Notifications.items().size }
    val name = remember(memV) { userName(ctx) ?: "You" }

    Row(Modifier.fillMaxHeight().safeDrawingPadding().padding(10.dp)) {
        Column(
            Modifier.width(260.dp).fillMaxHeight().clip(RoundedCornerShape(30.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF2A1428), Color(0xFF180C19))))
                .border(1.dp, Nova.Border, RoundedCornerShape(30.dp))
                .padding(vertical = 18.dp),
        ) {
            Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(listOf(Color(0xFF8E2F6E), Color(0xFF3A1435)))),
                    contentAlignment = Alignment.Center,
                ) { Text("✦", color = Nova.PinkLight, fontSize = 18.sp) }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("Nova", fontFamily = Nova.Serif, fontSize = 22.sp, color = Nova.Text)
                    Text("Your personal AI", color = Nova.Muted, fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(22.dp))
            MenuItem("Overview", null, current == Tab.Overview) { onTab(Tab.Overview) }
            MenuItem("Chat", Agent.messages.size.takeIf { it > 0 }, current == Tab.Chat) { onTab(Tab.Chat) }
            MenuItem("Inbox", inbox.takeIf { it > 0 }, current == Tab.Inbox) { onTab(Tab.Inbox) }
            MenuItem("Routines", null, current == Tab.Routines) { onTab(Tab.Routines) }
            MenuItem("Lists", null, current == Tab.Lists) { onTab(Tab.Lists) }
            MenuItem("Activity", null, current == Tab.Activity) { onTab(Tab.Activity) }
            MenuItem("Her diary", com.avenor.nova.Diary.entries.size.takeIf { it > 0 }, current == Tab.Diary) { onTab(Tab.Diary) }
            MenuItem("Memory", facts.takeIf { it > 0 }, false, onMemory)
            MenuItem("Settings", null, false, onSettings)
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.padding(horizontal = 14.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Nova.Glass)
                    .border(1.dp, Nova.Border, RoundedCornerShape(20.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Initials(name, 36.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, color = Nova.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Avenor Digital Studios", color = Nova.Muted, fontSize = 11.sp)
                }
                Chip("Free", highlighted = true)
            }
        }
        // White rail, like the reference
        Column(
            Modifier.padding(start = 8.dp).width(52.dp).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(Color(0xFFF7EEF3))
                .padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            listOf("◎" to Tab.Overview, "✦" to Tab.Chat, "✉" to Tab.Inbox, "↻" to Tab.Routines, "☑" to Tab.Lists, "≡" to Tab.Activity, "✎" to Tab.Diary).forEach { (icon, tab) ->
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (tab == current) Nova.PinkGradient else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)))
                        .clickable { onTab(tab) },
                    contentAlignment = Alignment.Center,
                ) { Text(icon, color = if (tab == current) Nova.OnPink else Color(0xFF7A5A70), fontSize = 16.sp) }
            }
        }
    }
}

@Composable
private fun MenuItem(label: String, badge: Int?, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.padding(horizontal = 12.dp, vertical = 3.dp).fillMaxWidth().clip(shape)
            .then(if (active) Modifier.background(Color(0xFFF7EEF3)) else Modifier.background(Nova.Glass).border(1.dp, Nova.Border, shape))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = if (active) Nova.OnPink else Nova.Text, fontSize = 14.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
        if (badge != null) {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(if (active) Nova.OnPink else Color(0xFFE2B45A)).padding(horizontal = 8.dp, vertical = 2.dp),
            ) { Text("$badge", color = if (active) Color.White else Color(0xFF2B1A05), fontSize = 11.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}


/** Her level, XP to the next level, mood and streak, plus one-tap focus / teach / lists. */
@Composable
private fun NovaCard(onTab: (Tab) -> Unit, onSuggest: (String) -> Unit) {
    val ctx = LocalContext.current
    val xp by com.avenor.nova.Diary.xp
    val streak by com.avenor.nova.Diary.streak
    val focusEnds by Focus.endsAt
    val feeling = com.avenor.nova.Diary.feeling()
    GlassCard(Modifier.fillMaxWidth().clickable { onTab(Tab.Diary) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Nova · level ${1 + xp / 100}")
            Spacer(Modifier.weight(1f))
            Chip(if (streak > 1) "🔥 $streak streak" else "feeling ${feeling.word}", highlighted = streak > 1)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text("$xp", fontFamily = Nova.Serif, fontSize = 40.sp, lineHeight = 40.sp, color = Nova.Text)
            Text(" XP", fontFamily = Nova.Serif, fontSize = 20.sp, color = Nova.Muted, modifier = Modifier.padding(bottom = 4.dp))
            Spacer(Modifier.weight(1f))
            Text("${100 - xp % 100} to level ${2 + xp / 100}", color = Nova.Faint, fontSize = 11.sp, modifier = Modifier.padding(bottom = 6.dp))
        }
        Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x1FFFFFFF))) {
            Box(Modifier.fillMaxWidth((xp % 100) / 100f).fillMaxHeight().background(com.avenor.nova.ui.Pal.Accent))
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickPill(if (focusEnds > 0) "🔒 Focusing" else "🔒 Focus 25m", Modifier.weight(1f)) {
                if (focusEnds == 0L) Agent.say(Focus.start(ctx, 25, "", "").substringBefore(" Tell the user") + " You've got this 💪")
                onTab(Tab.Chat)
            }
            QuickPill("👀 Teach her", Modifier.weight(1f)) { onSuggest("Watch me ") }
            QuickPill("☑ Lists", Modifier.weight(1f)) { onTab(Tab.Lists) }
        }
    }
}

@Composable
private fun QuickPill(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Nova.Text, fontSize = 12.sp, maxLines = 1) }
}
