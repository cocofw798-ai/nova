package com.avenor.nova

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent

/**
 * The second test on your phone: Instagram, TikTok and YouTube, because no practice phone has those with an account in
 * them. She opens them, searches for something harmless and plays or scrolls one video. While it runs, every button that
 * would do something in your name is blocked for her, whatever her AI thinks up.
 */
object AppsTest {
    const val LOOK_FOR = "red panda"
    /** While true she can look, search and scroll, and nothing else. */
    @Volatile internal var lookOnly = false
    private const val NO = "Not tapped: this is a test and you may only look, search and scroll. Never like, follow, comment, share, save, post, send or open chats."

    private val DOES = Regex("(?i)\\b(un)?(like|likes|liked|dislike|heart|love|follow|following|comment|comments|reply|share|shares|repost|remix|duet|stitch|save|saved|favou?rites?|bookmark|subscribe|subscribed|join|send|message|messages|messenger|direct|dms?|inbox|chats?|post|posts? now|create|new post|upload|record|camera|live|story|stories|add|report|block|hide|not interested|delete|remove|buy|shop|cart|order|pay|gift|gifts|coins|call|log ?(in|out)|sign ?(in|out|up)|allow|accept|agree|turn on|notify me|accounts? cent(er|re)|edit profile|download)\\b")
    private val ID = Regex("(?i)(?:^|_)(like|heart|follow|comment|share|repost|save|bookmark|favou?rite|subscribe|direct|inbox|message|composer|creation|camera|story|reel_ring|avatar_ring|send|gift|shop|live|download)")
    /** Tabs and rows that have such a word in them but only show something. ("Following" is TikTok's feed, but also the button on a profile: that one stays blocked.) */
    private val FINE = Regex("(?i)^(search|zoeken|explore|for you|home|reels|shorts|videos?|top|accounts?|clear( text| search)?|back|navigate up)\\b.{0,20}$")

    /** Why she may not press this, or null when it's fine (or no test is on). */
    internal fun refuse(label: String, id: String?, long: Boolean): String? {
        if (!lookOnly) return null
        if (long) return NO
        val l = label.trim()
        if (FINE.matches(l)) return null
        // A whole video or a search suggestion carries its own title: only short labels are buttons.
        if (l.length <= 40 && DOES.containsMatchIn(l) && !l.contains(LOOK_FOR, true)) return NO
        val name = id?.substringAfterLast('/').orEmpty()
        return if (l.length <= 40 && ID.containsMatchIn(name) && !l.contains(LOOK_FOR, true)) NO else null
    }
    /** The only tools she has while it runs: no messages, calls, links, alarms or anything else. */
    private val MAY = setOf("open_app", "click", "find_and_click", "type_text", "scroll", "scroll_until", "tap", "swipe", "press", "wait", "look_at_screen", "read_screen", "search_in_app", "note", "finish", "ask_gemini", "media", "media_control", "play_media")
    internal fun refuseTool(name: String): String? = if (!lookOnly || name in MAY) null else "Not done: this is a test, that tool is off. Only open, look, search and scroll."
    internal suspend fun refuseAt(svc: AgentService, x: Float, y: Float): String? = if (!lookOnly) null else svc.at(x, y).firstNotNullOfOrNull { (l, id) -> refuse(l, id, false) }
    internal fun refuseText(text: String): String? = if (!lookOnly || text.isBlank() || text.trim().equals(LOOK_FOR, true) || text.trim().equals("red pandas", true)) null else "Not typed: this is a test, you may only type \"$LOOK_FOR\" in a search box."

    /** What these apps call their own buttons, so the report says where she got stuck. Nobody's name, no captions. */
    internal val WORDS = ("instagram tiktok youtube red panda search explore reels shorts home profile video videos feed player play pause suggested suggestion suggestions tab tabs top accounts audio tags places following follow like comment share save subscribe subscriptions library " +
        "you for friends discover filter filters inbox create direct camera story watch results result skip ad ads cookies terms sign log account").split(' ').toSet()

    private class App(val name: String, val pkgs: List<String>, val label: Regex)
    private val APPS = listOf(
        App("Instagram", listOf("com.instagram.android", "com.instagram.lite"), Regex("(?i)^instagram( lite)?$")),
        App("TikTok", listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically.go"), Regex("(?i)^tiktok( lite)?$")),
        App("YouTube", listOf("com.google.android.youtube"), Regex("(?i)^youtube$")))

    private var was = ""
    private var playing = false
    /** How it looked before she started, so the phone can tell whether something moved. */
    internal fun before(svc: AgentService, say: String) { was = if (say.startsWith("open ")) "" else words(svc.readScreen()); playing = svc.getSystemService(AudioManager::class.java).isMusicActive }
    private fun words(screen: String) = Regex("\"([^\"]{4,})\"").findAll(screen).map { it.groupValues[1] }.joinToString("\n")
    private fun moved(now: String): Boolean { val a = was.lines().toSet(); val b = now.lines().toSet(); return b.isNotEmpty() && b.count { it !in a } >= maxOf(1, b.size / 5) }

    internal fun tries(svc: AgentService): List<OwnTest.Try> {
        val here = svc.launchableApps()
        return APPS.mapNotNull { a -> here.entries.firstOrNull { it.key in a.pkgs || a.label.matches(it.value) }?.key?.let { a to it } }.flatMap { (a, pkg) -> tries(svc, a.name, pkg) }
    }

    /** [pkg]: the app these three are about. */
    internal fun tries(svc: AgentService, name: String, pkg: String): List<OwnTest.Try> {
        val audio = svc.getSystemService(AudioManager::class.java)
        fun inside() = svc.currentPackage() == pkg
        fun wall() = if (Smarts.signInWall(svc.readScreen())) " (it wants you to sign in)" else ""
        var tidy = false
        fun quiet() { tidy = true; svc.goHome(); if (audio.isMusicActive) for (k in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) audio.dispatchMediaKeyEvent(KeyEvent(k, KeyEvent.KEYCODE_MEDIA_PAUSE)) }
        fun seen(what: String) = if (inside()) what + wall() else "$name isn't in front, ${svc.currentPackage()?.let { svc.launchableApps()[it] } ?: "something else"} is"
        val open = OwnTest.Try("open $name", false) { inside() to seen("$name is in front") }
        val find = OwnTest.Try("search for $LOOK_FOR on $name", false) { val s = svc.readScreen(); (inside() && s.contains(LOOK_FOR, true) && moved(words(s))) to seen(if (s.contains(LOOK_FOR, true)) "“$LOOK_FOR” is on the screen" else "“$LOOK_FOR” is nowhere on the screen") }
        val last = when (name) {
            // Sound coming out, or the player's own buttons: that's a video playing.
            "YouTube" -> OwnTest.Try("play the first video", false, cleanup = ::quiet, same = { tidy }) { val sound = audio.isMusicActive; val s = svc.readScreen(); val player = Regex("(?i)\"(pause video|minimi[sz]e|video player|player controls|pause)\\b").containsMatchIn(s)
                (inside() && (sound || player)) to seen(if (sound) "it's playing, with sound" else if (player) "the video player is open" else "nothing is playing") }
            "TikTok" -> OwnTest.Try("open the first video and scroll to the next one", false, cleanup = ::quiet, same = { tidy }) { val s = words(svc.readScreen()); (inside() && moved(s)) to seen(if (moved(s)) "another video is on the screen" else "nothing moved") }
            else -> OwnTest.Try("go to Reels on Instagram and scroll to the next one", false, cleanup = ::quiet, same = { tidy }) { val s = words(svc.readScreen()); (inside() && moved(s)) to seen(if (moved(s)) "another reel is on the screen" else "nothing moved") }
        }
        return listOf(open, find, last)
    }
}
