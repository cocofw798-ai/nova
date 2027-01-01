package com.avenor.nova

import com.avenor.nova.ui.film
import com.avenor.nova.ui.veil
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.Nova
import com.avenor.nova.ui.Pal
import kotlinx.coroutines.delay

/**
 * Focus mode: "I'm studying for an hour". Distracting apps bounce back to the home screen,
 * notifications go quiet (if allowed), and Nova cheers you on and tells you how it went.
 */
object Focus {
    /** When focus ends (ms), or 0 when off. Drives the banner. */
    val endsAt = mutableLongStateOf(0L)

    val DISTRACTING = mapOf(
        "com.zhiliaoapp.musically" to "TikTok", "com.ss.android.ugc.trill" to "TikTok",
        "com.instagram.android" to "Instagram", "com.google.android.youtube" to "YouTube",
        "com.snapchat.android" to "Snapchat", "com.twitter.android" to "X", "com.facebook.katana" to "Facebook",
        "com.reddit.frontpage" to "Reddit", "com.netflix.mediaclient" to "Netflix", "tv.twitch.android.app" to "Twitch",
        "com.pinterest" to "Pinterest", "com.facebook.orca" to "Messenger", "com.discord" to "Discord",
    )

    private fun prefs(c: Context) = c.getSharedPreferences("nova_focus", Context.MODE_PRIVATE)
    private var lastBounce = 0L

    fun init(c: Context) {
        val e = prefs(c).getLong("ends", 0L)
        endsAt.longValue = if (e > System.currentTimeMillis()) e else 0L
    }

    fun isOn(c: Context) = prefs(c).getLong("ends", 0L) > System.currentTimeMillis()

    /** Do not disturb on or off without opening anything. Null when she isn't allowed to, or the phone didn't listen (then she does it on screen). */
    fun setSilence(c: Context, on: Boolean): String? {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) return null
        fun isOn() = nm.currentInterruptionFilter.let { it != NotificationManager.INTERRUPTION_FILTER_ALL && it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN }
        if (isOn() == on) return "Do not disturb was already ${if (on) "on" else "off"}."
        runCatching { nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL) }.getOrElse { return null }
        for (t in 0 until 8) { if (isOn() == on) return "Turned Do not disturb ${if (on) "on" else "off"}."; Thread.sleep(80) }
        return null
    }

    fun canSilence(c: Context) = (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).isNotificationPolicyAccessGranted

    fun start(svc: Context, minutes: Int, apps: String, goal: String): String {
        val mins = minutes.coerceIn(5, 480)
        val ends = System.currentTimeMillis() + mins * 60_000L
        // Apps the user named (e.g. "whatsapp, youtube") on top of the usual distractions.
        val named = apps.split(',', '&').map { it.trim().lowercase().removePrefix("and ").trim() }.filter { it.isNotEmpty() }
        val extra = if (svc is AgentService) svc.launchableApps().filter { (_, label) -> named.any { label.lowercase().contains(it) || it.contains(label.lowercase()) } }.keys else emptySet()
        val blocked = DISTRACTING.keys + extra
        val nm = svc.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        var silenced = false
        if (nm.isNotificationPolicyAccessGranted && nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL) {
            runCatching { nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY); silenced = true }
        }
        prefs(svc).edit().putLong("ends", ends).putLong("started", System.currentTimeMillis()).putInt("mins", mins)
            .putStringSet("blocked", blocked).putString("goal", goal.trim()).putInt("tries", 0).putString("tried", "")
            .putBoolean("silenced", silenced).apply()
        endsAt.longValue = ends
        schedule(svc, ends)
        Agent.background { runCatching { NovaWidget.update(svc) } }
        ActivityLog.log("task", "Focus for $mins min" + if (goal.isNotBlank()) ": $goal" else "")
        val names = (DISTRACTING.values + extra.mapNotNull { (svc as? AgentService)?.launchableApps()?.get(it) }).distinct()
        return "Focus on for $mins minutes. Blocking ${names.take(6).joinToString()}${if (names.size > 6) " and more" else ""}." +
            (if (silenced) " Notifications are quiet." else if (!nm.isNotificationPolicyAccessGranted) " (Allow \"Do not disturb\" access in Settings to also silence notifications.)" else "") +
            " Tell the user something short and encouraging."
    }

    fun stop(c: Context, early: Boolean): String {
        val p = prefs(c)
        if (p.getLong("ends", 0L) == 0L) return "Focus mode isn't on."
        val mins = ((System.currentTimeMillis() - p.getLong("started", System.currentTimeMillis())) / 60_000).toInt()
        val tries = p.getInt("tries", 0)
        val tried = p.getString("tried", "").orEmpty()
        val goal = p.getString("goal", "").orEmpty()
        if (p.getBoolean("silenced", false)) runCatching {
            (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        }
        p.edit().putLong("ends", 0L).apply()
        Agent.onMain { endsAt.longValue = 0L }
        cancel(c)
        Agent.background { runCatching { NovaWidget.update(c) } }
        val tryText = when (tries) {
            0 -> "You didn't touch a single distraction. Legend. 🏆"
            in 1..2 -> "You only tried to sneak into $tried $tries time${if (tries == 1) "" else "s"}. Not bad 😏"
            else -> "You tried to open $tried $tries times 👀 but I had your back."
        }
        return (if (early) "Focus ended after $mins min. " else "Focus done! $mins minutes ✨ ") +
            (if (goal.isNotBlank()) "($goal) " else "") + tryText
    }

    fun status(c: Context): String {
        val p = prefs(c)
        val ends = p.getLong("ends", 0L)
        if (ends <= System.currentTimeMillis()) return "Focus mode is off."
        return "Focus on: ${((ends - System.currentTimeMillis()) / 60_000) + 1} min left, ${p.getInt("tries", 0)} blocked attempts."
    }

    /** Blocked right now. Her home screen doesn't put it under your nose then. */
    fun blocks(c: Context, pkg: String) = prefs(c).let { it.getLong("ends", 0L) > System.currentTimeMillis() && pkg in it.getStringSet("blocked", emptySet()).orEmpty() }

    /** Called when an app comes to the front: bounces it if it's blocked. */
    fun onApp(svc: AgentService, pkg: String) {
        if (endsAt.longValue == 0L) return
        val p = prefs(svc)
        val ends = p.getLong("ends", 0L)
        if (ends <= System.currentTimeMillis()) { if (ends != 0L) finish(svc); return }
        if (pkg !in p.getStringSet("blocked", emptySet()).orEmpty()) return
        if (Agent.running.value) return // she's working for you: let her
        val now = System.currentTimeMillis()
        if (now - lastBounce < 1500) return
        lastBounce = now
        svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
        val name = DISTRACTING[pkg] ?: svc.launchableApps()[pkg] ?: "that"
        val tried = (p.getString("tried", "").orEmpty().split(", ").filter { it.isNotBlank() } + name).distinct().joinToString(", ")
        p.edit().putInt("tries", p.getInt("tries", 0) + 1).putString("tried", tried).apply()
        val left = ((ends - now) / 60_000) + 1
        val lines = listOf("Nope 🙅 $left min to go.", "Not now! $left min left, you've got this 💪", "Focus! $name can wait $left more min.",
            "Caught you 👀 $left min left.", "Stay with it, $left min to go ✨")
        Toast.makeText(svc, lines.random(), Toast.LENGTH_SHORT).show()
    }

    /** End of a focus session: tell the user how it went. */
    fun finish(c: Context) {
        val msg = stop(c, early = false)
        if (msg.startsWith("Focus mode isn't")) return
        Nudges.notify(c, "Focus done", msg)
        Agent.init(c)
        Agent.say(msg)
    }

    private fun pi(c: Context) = PendingIntent.getBroadcast(c, 5151, Intent(c, FocusReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun schedule(c: Context, at: Long) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setWindow(AlarmManager.RTC_WAKEUP, at, 60_000, pi(c))
    }

    private fun cancel(c: Context) = (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pi(c))
}

class FocusReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) = Focus.finish(ctx)
}

/** A slim bar at the top of the app while focus mode is on: time left and an End button. */
@Composable
fun FocusBanner() {
    val ends by Focus.endsAt
    if (ends == 0L) return
    val ctx = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(ends) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val left = (ends - now).coerceAtLeast(0)
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(shape)
            .background(Nova.Sheet, alpha = 0.92f).border(1.dp, Nova.Border, shape).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("🔒 Focus", color = Nova.Text, fontSize = 11.sp, fontFamily = Nova.Sans)
        Spacer(Modifier.width(10.dp))
        Text(String.format(java.util.Locale.US, "%d:%02d left", left / 60_000, (left / 1000) % 60), color = Nova.Muted, fontSize = 13.sp,
            fontFamily = Nova.Sans, modifier = Modifier.weight(1f))
        Box(
            Modifier.clip(shape).background(film(0x1AFFFFFF)).clickable { Agent.say(Focus.stop(ctx, early = true)) }
                .padding(horizontal = 14.dp, vertical = 6.dp),
        ) { Text("End", color = Nova.Text, fontSize = 12.sp) }
    }
}

/** Settings row: lets focus mode silence notifications. */
@Composable
fun FocusAllow() {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(Focus.canSilence(ctx)) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) granted = Focus.canSilence(ctx) }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Focus mode: quiet notifications", color = Nova.Text, fontSize = 14.sp)
            Text(if (granted) "On: focus mode also turns on Do not disturb" else "Off: lets focus mode turn on Do not disturb", color = Nova.Muted, fontSize = 12.sp)
        }
        if (!granted && Build.VERSION.SDK_INT >= 23) Box(
            Modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
                .clickable { runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) } }
                .padding(horizontal = 14.dp, vertical = 7.dp),
        ) { Text("Allow", color = Nova.PinkLight, fontSize = 12.sp) }
    }
}
