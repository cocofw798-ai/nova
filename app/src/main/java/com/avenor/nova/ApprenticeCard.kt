package com.avenor.nova

import com.avenor.nova.ui.hs
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.Nova
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Her jobs: what's hers, what she's still learning, and her time next to her AI's. */
@Composable
fun ApprenticeCard() {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val v by Apprentice.version; val l by Evening.last
    val jobs = remember(v) { Apprentice.all(ctx).reversed() }; val hers = jobs.filter { it.hers }; val learning = jobs.filter { !it.hers && it.kind != Apprentice.Kind.Watch }; val only = jobs.filter { it.kind == Apprentice.Kind.Watch }
    var on by remember { mutableStateOf(Evening.on(ctx)) }; var all by remember { mutableStateOf(false) }; val at by Evening.at
    val report = remember(l, v) { l ?: Evening.reports(ctx).lastOrNull() }
    GlassCard(Modifier.fillMaxWidth().padding(bottom = 10.dp), padding = 16.dp) {
        Text("Jobs I do by myself", fontFamily = Nova.Serif, fontSize = 24.hs, color = Nova.Text)
        Text("When one of my AIs does something new, I watch how. In the evening I do it alone, and I try to be quicker. Right on two evenings? Then it's mine and I don't need an AI for it.", color = Nova.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Count("${hers.size}", "mine", true, Modifier.weight(1f)); Count("${learning.size}", "learning", false, Modifier.weight(1f)); Count("${hers.count { it.beats }}", "quicker than my AI", false, Modifier.weight(1.4f))
        }
        val show = (hers + learning).let { if (all) it else it.take(4) }
        show.forEach { j -> JobRow(j) { scope.launch(Dispatchers.IO) { Apprentice.forget(ctx, j) } } }
        if (jobs.isEmpty()) Text("Nothing yet. Ask me something new, and I'll watch closely.", color = Nova.PinkLight, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
        if (hers.size + learning.size > 4) Text(if (all) "Show less" else "Show all ${hers.size + learning.size}", color = Nova.Pink, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { all = !all }.padding(vertical = 10.dp, horizontal = 4.dp))
        if (all || jobs.size < 5) only.take(6).forEach { j -> Text("“${j.task.take(60)}” stays with my AIs: ${j.why}.", color = Nova.Faint, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 6.dp)) }
        if (report != null && report.marks.isNotEmpty()) Text("Last test: ${report.right} of ${report.marks.size} right, ${report.quicker} quicker than my AIs", color = Nova.PinkLight, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (learning.isNotEmpty() || at.isNotEmpty()) Pill(if (at.isNotEmpty()) "Busy: ${at.take(28)}" else "Show me now", true) { if (at.isEmpty()) Agent.run("take your evening test", Agent.configFrom(ctx)) }
            Pill(if (on) "Asks me around nine ✓" else "Doesn't ask", false) { on = !on; Evening.set(ctx, on) }
        }
        Text("In a test I never send, buy, post or delete. A message I only write, and then I wipe it. Afterwards your phone is how it was.", color = Nova.Faint, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 10.dp))
    }
}
@Composable private fun Count(n: String, what: String, pink: Boolean, m: Modifier) = Column(m.clip(RoundedCornerShape(18.dp)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(18.dp)).padding(horizontal = 12.dp, vertical = 10.dp)) {
    Text(n, fontFamily = Nova.Serif, fontSize = 26.hs, color = if (pink) Nova.Pink else Nova.Text); Text(what, color = Nova.Muted, fontSize = 11.sp, maxLines = 1) }

@Composable private fun JobRow(j: Apprentice.Job, onForget: () -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (j.kind == Apprentice.Kind.Text) "A message to ${j.to.firstOrNull().orEmpty()}" else j.task.replaceFirstChar { it.uppercase() }, color = Nova.Text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Text(if (j.hers) "mine 💜" else if (j.passes == 1) "once more" else if (j.fails > 0) "not yet" else "new", color = if (j.hers) Nova.Pink else Nova.Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Text("✕", color = Nova.Faint, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { onForget() }.padding(start = 10.dp, top = 4.dp, bottom = 4.dp, end = 4.dp)) }
    val top = maxOf(j.ms, j.aiMs).coerceAtLeast(1); if (j.ms > 0) Time("me", j.ms, top, true); Time(j.ai.ifEmpty { "my AI" }, j.aiMs, top, false)
}
@Composable private fun Time(who: String, ms: Long, top: Long, me: Boolean) = Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(who, color = if (me) Nova.Pink else Nova.Faint, fontSize = 11.sp, maxLines = 1, modifier = Modifier.width(58.dp))
    Box(Modifier.weight(1f).height(6.dp)) { Box(Modifier.fillMaxWidth((ms / top.toFloat()).coerceIn(0.03f, 1f)).fillMaxHeight().clip(RoundedCornerShape(50)).background(if (me) Nova.PinkGradient else SolidColor(Nova.Border))) }
    Text(Evening.sec(ms), color = if (me) Nova.Text else Nova.Muted, fontSize = 11.sp, modifier = Modifier.width(48.dp).padding(start = 8.dp))
}

/** What her own eyes are worth: how often she'd have pressed the same as her AI, per app, counted on this phone. */
@Composable
fun EyesCard() {
    val ctx = LocalContext.current; val v by OwnEyes.version; val s = remember(v) { OwnEyes.scores(ctx).entries.sortedByDescending { it.value.seen } }; val t = remember(v) { OwnEyes.total(ctx) }
    val names = remember(v) { runCatching { AgentService.instance?.launchableApps() }.getOrNull().orEmpty() }
    GlassCard(Modifier.fillMaxWidth().padding(bottom = 10.dp), padding = 16.dp) {
        Text("My own eyes", fontFamily = Nova.Serif, fontSize = 24.hs, color = Nova.Text)
        Text("I learned where to tap from thousands of real people, not from my AIs. While an AI works, I guess along in silence.", color = Nova.Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
        Text("At school: 61 of 100 steps exactly what a real person did. In apps nobody ever showed me: 56.", color = Nova.PinkLight, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 8.dp))
        if (t.seen == 0) Text("No guesses on this phone yet.", color = Nova.PinkLight, fontSize = 13.sp) else {
            Row(verticalAlignment = Alignment.Bottom) { Text("${Math.round(t.part * 100)}%", fontFamily = Nova.Serif, fontSize = 40.hs, color = Nova.Pink); Text("I'd have done the same, ${t.hit} of ${t.seen} times", color = Nova.Text, fontSize = 13.sp, modifier = Modifier.padding(start = 10.dp, bottom = 9.dp)) }
            if (t.sure > 0) Text("When I was sure: right ${t.sureHit} of ${t.sure} times", color = Nova.PinkLight, fontSize = 13.sp)
            s.take(5).forEach { (app, x) -> Row(Modifier.fillMaxWidth().padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(names[app] ?: app.split('.').last { it != "android" }.replaceFirstChar { it.uppercase() }, color = Nova.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(96.dp))
                Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(50)).background(Nova.Glass)) { Box(Modifier.fillMaxWidth(x.part.coerceIn(0.02f, 1f)).fillMaxHeight().clip(RoundedCornerShape(50)).background(Nova.PinkGradient)) }
                Text(if (OwnEyes.earned(ctx, app)) "I start" else "${x.hit}/${x.seen}", color = if (OwnEyes.earned(ctx, app)) Nova.Pink else Nova.Muted, fontSize = 11.sp, modifier = Modifier.width(52.dp).padding(start = 8.dp)) } }
            Text("In an app where I'm nearly always right, I do the first taps myself. My AI looks after it.", color = Nova.Faint, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 10.dp))
        }
    }
}
