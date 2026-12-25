package com.avenor.nova

import android.media.AudioManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Does what [Lane] understood, with her own finger, and looks after every move whether it worked. Where it doesn't, her AIs go on. */
object VideoLane {
    private val APPS = Regex("(?i)^(com\\.zhiliaoapp\\.musically.*|com\\.ss\\.android\\.ugc\\..*|com\\.instagram\\..*|com\\.google\\.android\\.youtube)$")
    /** Tests: this app counts too. */
    @Volatile internal var alsoIn: String? = null
    class Out(val did: List<Lane.Move>, val left: List<Lane.Move>)

    /** Null when she isn't in one of these apps and you didn't name one. */
    suspend fun run(svc: AgentService, p: Lane.Plan, status: (String) -> Unit): Out? {
        suspend fun front() = withContext(Dispatchers.Default) { svc.currentPackage() }
        val here = front()
        if (p.app == null && (here == null || !APPS.matches(here) && here != alsoIn)) return null
        val did = ArrayList<Lane.Move>()
        // "Here": the app in front.
        val app = p.app ?: when { here!!.contains("youtube") -> "YouTube"; Regex("musically|ugc").containsMatchIn(here) -> "TikTok"; else -> "" }
        // "Search for cats on YouTube": the app comes along with its search. Reels and Shorts need it open first.
        val moves = p.moves.let { l -> if (p.app != null && l[0] !is Lane.Move.Open && l[0] !is Lane.Move.Search && front()?.let { svc.launchableApps()[it]?.startsWith(p.app, true) } != true) listOf(Lane.Move.Open(p.app)) + l else l }
        // Opening it isn't needed when the next thing is a search: that goes there by itself.
        val todo = if (moves.size > 1 && moves[0] is Lane.Move.Open && moves[1] is Lane.Move.Search) moves.drop(1) else moves
        for ((i, m) in todo.withIndex()) {
            status(Lane.ask(m))
            val ok = when (m) {
                is Lane.Move.Open -> svc.openApp(m.app).let { r -> val pkg = svc.lastOpenedPkg; svc.lastOpenedPkg = null; if (pkg == null || Regex("(?i)couldn't|can't|no app").containsMatchIn(r)) false else { svc.settledScreen(pkg); front() == pkg } }
                is Lane.Move.Search -> if (app.isEmpty()) searchHere(svc, m.q) else Skills.searchIntent(app, m.q).let { go -> go != null && runCatching { svc.startActivity(go.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess && svc.settledScreen(go.`package`).let { s -> front() == go.`package` && !Smarts.signInWall(s) } }
                is Lane.Move.Go -> tab(svc, m.tab)
                is Lane.Move.Pick -> pick(svc, m.n)
                is Lane.Move.Next -> { var n = 0; while (n < m.times) { val r = svc.scroll(null, if (m.back) "up" else "down"); if (r.startsWith("Couldn't") || "looks the same" in r) break; n++; if (n < m.times) delay(250) }; n == m.times }
            }
            ActivityLog.log(if (ok) "act" else "warn", (if (ok) "By hand: " else "Didn't work by hand: ") + Lane.ask(m))
            if (!ok) return Out(did, todo.drop(i))
            did += m
        }
        return Out(did, emptyList())
    }

    /** An app without a straight way to its search: her finger on Search, the words, enter. */
    private suspend fun searchHere(svc: AgentService, q: String): Boolean {
        val field: (String) -> Boolean = { s -> Regex("\\{[^}\\n]*\\binput\\b").containsMatchIn(s) }
        val before = svc.read()
        if (!field(before) && (svc.pressNamed("Search") != true || svc.waitFor(3000, field) == null)) return false
        val r = svc.type(null, q, true)
        if (!r.startsWith("Typed") || "Pressed enter" !in r) return false
        val now = svc.settledScreen(null, 3000, before)
        return Ways.moved(before, now) || !Ways.same(before, now)
    }

    private suspend fun tab(svc: AgentService, t: Lane.Tab): Boolean {
        val before = svc.read()
        for (n in t.names) {
            val r = svc.pressNamed(n) ?: continue
            if (!r) continue
            val now = svc.settledScreen(null, 2500, before)
            return Ways.moved(before, now) || t == Lane.Tab.Home || !Ways.same(before, now)
        }
        return false
    }

    /** The [n]th video in a list. A list that's still loading gets a few seconds. */
    private suspend fun pick(svc: AgentService, n: Int): Boolean {
        val dm = svc.resources.displayMetrics; val audio = svc.getSystemService(AudioManager::class.java)
        var l = emptyList<Lane.Item>(); val end = System.currentTimeMillis() + 5000; var steady = 0
        while (System.currentTimeMillis() < end) {
            val now = Lane.videos(svc.itemsOnScreen(), dm.widthPixels, dm.heightPixels)
            steady = if (now.size >= n && now.size == l.size && now.zip(l).all { (a, b) -> a.top == b.top && a.left == b.left }) steady + 1 else 0
            l = now; if (steady >= 1) break
            delay(300)
        }
        val v = l.getOrNull(n - 1) ?: return false
        val before = svc.read(); val sound = audio.isMusicActive
        val opened = suspend { val now = svc.settledScreen(null, 3000, before); Ways.moved(before, now) || !sound && audio.isMusicActive }
        // Her finger, on the upper half: that's the picture, not the maker's name under it.
        if (svc.tap((v.left + v.right) / 2f, v.top + v.h * 0.4f) != "Tapped.") return false
        return opened()
    }
}
