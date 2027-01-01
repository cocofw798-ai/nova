package com.avenor.nova

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.Nova

/**
 * Better ears: Android's own way for an app to hear notifications, which only you can switch on (⚙ → Better ears). Without
 * it she hears them through the phone control, and that misses some: the silent ones, two at once, one that only changed.
 * What she may do with them stays the same: only the apps you chose go to an AI, never banks, codes or locked people.
 */
class NovaEars : NotificationListenerService() {
    override fun onListenerConnected() { instance = this; Ears.on.value = true; runCatching { Ears.catchUp(this, activeNotifications?.filterNotNull().orEmpty()) } }
    override fun onListenerDisconnected() { instance = null; Ears.on.value = false; if (Ears.allowed(this)) runCatching { requestRebind(ComponentName(this, NovaEars::class.java)) } }
    override fun onDestroy() { instance = null; Ears.on.value = false; super.onDestroy() }
    override fun onNotificationPosted(sbn: StatusBarNotification?, ranking: RankingMap?) {
        val s = sbn ?: return
        runCatching { Ears.official(this, s, silent = ranking?.let { r -> Ranking().let { if (r.getRanking(s.key, it)) it.importance <= android.app.NotificationManager.IMPORTANCE_MIN else false } } == true) }
    }
    /** You read it, or opened it: it's gone from her home screen too. Only swiped away? There it stays, until you clear it there. */
    override fun onNotificationRemoved(sbn: StatusBarNotification?, ranking: RankingMap?, reason: Int) {
        if (reason == REASON_CLICK || reason == REASON_APP_CANCEL || reason == REASON_APP_CANCEL_ALL) sbn?.key?.let { runCatching { Board.read(this, it) } }
    }
    companion object { @Volatile var instance: NovaEars? = null; private set }
}

object Ears {
    /** Android has really connected them. */
    val on = mutableStateOf(false)
    /** You switched them on in Android's settings. */
    fun allowed(c: Context) = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty().split(':').any { ComponentName.unflattenFromString(it)?.packageName == c.packageName }

    /** Android's page for it. She only opens it: the switch is yours. */
    fun ask(c: Context) {
        val me = ComponentName(c, NovaEars::class.java).flattenToString()
        val pages = listOfNotNull(
            if (Build.VERSION.SDK_INT >= 30) Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me) else null,
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), Intent(Settings.ACTION_SETTINGS))
        for (i in pages) if (runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }

    private fun app(c: Context, pkg: String) = runCatching { c.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)
    private fun words(n: Notification): String {
        val x = n.extras
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        return listOfNotNull(title, x.getCharSequence(Notification.EXTRA_TEXT)?.toString()).joinToString(": ")
    }
    /** When the last message in it was written, so "ok" twice is two messages, and the same one put up again is none. */
    @Suppress("DEPRECATION")
    private fun stamp(n: Notification): Long = (n.extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? android.os.Bundle)?.getLong("time", 0L) ?: 0L

    /** What was said last under each notification: it's put up again for every change, a download many times a second. */
    private val last = LinkedHashMap<String, String>()
    @Synchronized private fun fresh(key: String, what: String): Boolean {
        if (last[key] == what) return false
        last.remove(key); last[key] = what
        while (last.size > 200) last.remove(last.keys.first())
        return true
    }
    private fun mine(c: Context, pkg: String) = pkg == c.packageName || pkg == "android"
    private fun summary(n: Notification) = n.flags and Notification.FLAG_GROUP_SUMMARY != 0

    /** From Android's own notification access. */
    internal fun official(c: Context, s: StatusBarNotification, silent: Boolean) {
        val n = s.notification
        if (mine(c, s.packageName) || summary(n) || silent) return
        val text = words(n)
        if (text.isBlank() || !fresh(s.key, "$text|${stamp(n)}")) return
        heard(c, s.packageName, n, text, s.key)
    }
    /** Through the phone control: only while the real thing is off, or everything would come in twice. */
    fun overheard(svc: AgentService, pkg: String, n: Notification?, said: String) {
        if (on.value || mine(svc, pkg)) return
        val text = n?.let(::words).orEmpty().ifBlank { said }
        heard(svc, pkg, n, text, "")
    }
    private fun heard(c: Context, pkg: String, n: Notification?, text: String, key: String) {
        val app = app(c, pkg)
        Notifications.add(app, text, n, key = key, pkg = pkg)
        if (n == null) return
        AgentService.instance?.let { runCatching { Opinions.heard(it, app, pkg, n) } }
        runCatching { Watch.heard(c, app, pkg, n, text) }.onFailure { ActivityLog.log("warn", "Keeping an eye: ${it.javaClass.simpleName}") }
    }

    /** Just switched on, or the phone restarted: what's still up in your status bar she knows too now. No opinions, no visits about those. */
    internal fun catchUp(c: Context, l: List<StatusBarNotification>) = l.sortedBy { it.postTime }.forEach { s ->
        val n = s.notification; val text = words(n)
        if (!mine(c, s.packageName) && !summary(n) && text.isNotBlank() && fresh(s.key, "$text|${stamp(n)}")) Notifications.add(app(c, s.packageName), text, n, s.postTime, s.key, s.packageName)
    }
    internal fun reset() = synchronized(this) { last.clear() }

    val ASK = Regex("(?i)^(?:(?:turn|switch) on |enable |give you |get )?(?:your )?(?:better ears|notification access)(?: on)?[.! ]*$")
}

/** Settings row: opens Android's page, where you switch them on. */
@Composable
fun EarsAllow() {
    val ctx = LocalContext.current
    val on by Ears.on
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Better ears", color = Nova.Text, fontSize = 14.sp)
            Text(
                if (on) "On: she hears every notification. Only apps you chose ever go to an AI, and never banks or codes."
                else "Off: she misses some notifications. Tap Allow and put the switch next to Nova on. Greyed out? Open Nova's App info → ⋮ → Allow restricted settings.",
                color = Nova.Muted, fontSize = 12.sp, lineHeight = 16.sp,
            )
        }
        if (!on) Box(
            Modifier.padding(start = 10.dp).clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50)).clickable { Ears.ask(ctx) }.padding(horizontal = 14.dp, vertical = 7.dp),
        ) { Text("Allow", color = Nova.Pink, fontSize = 13.sp) }
    }
}
