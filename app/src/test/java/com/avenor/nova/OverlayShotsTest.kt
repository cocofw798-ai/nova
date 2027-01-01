package com.avenor.nova

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures of what floats over other apps: the "Nova is…" island and the teach pill. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h300dp-night-xxhdpi")
class OverlayShotsTest {
    @get:Rule val rule = createComposeRule()

    private fun shot(name: String) {
        rule.mainClock.advanceTimeBy(1500)
        rule.onRoot().captureRoboImage("screens/$name.png")
    }

    @Test fun island() {
        ActivityLog.log("act", "open_app {\"name\":\"YouTube\"} → Opened YouTube.")
        ActivityLog.log("act", "click {\"id\":4,\"label\":\"Search\"} → Done.")
        ActivityLog.log("result", "Check: search results for lo-fi are showing")
        WorkOverlay.status.value = "picking a video for you"
        rule.mainClock.autoAdvance = false // her animations never stop, so drive the clock by hand
        rule.setContent {
            Box(Modifier.fillMaxSize().background(Color(0xFF3A4A5A)).padding(12.dp)) { WorkOverlay.Island() }
        }
        shot("9_island_working")
    }

    @Test fun ownPill() {
        WorkOverlay.status.value = "setting the screen timeout"; rule.mainClock.autoAdvance = false
        rule.setContent { Box(Modifier.fillMaxSize().background(Color(0xFF3A4A5A)).padding(12.dp)) { WorkOverlay.Pill() } }
        shot("62_own_pill")
    }

    @Test fun teachPill() {
        Teach.begin("order my usual coffee", emptyMap(), emptySet())
        rule.mainClock.autoAdvance = false // her animations never stop, so drive the clock by hand
        rule.setContent {
            Box(Modifier.fillMaxSize().background(Color(0xFF3A4A5A)).padding(12.dp), contentAlignment = Alignment.CenterEnd) { WorkOverlay.TeachPill() }
        }
        shot("10_teach_pill")
        Teach.active.value = false
    }

    /** Nova at the edge of the screen, and what she looks like once she's in. */
    private fun visit(name: String, v: Visits.Visit, step: VisitOverlay.Step, says: String = "", glad: Boolean = true) {
        VisitOverlay.step.value = step; VisitOverlay.says.value = says; VisitOverlay.glad.value = glad
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF27445C), Color(0xFF7A4E63), Color(0xFFC98A5B))))) {
                Box(Modifier.padding(top = 30.dp)) { VisitOverlay.Visitor(v, {}, {}, {}) }
            }
        }
        shot(name)
        VisitOverlay.step.value = VisitOverlay.Step.Peek; VisitOverlay.says.value = ""
    }
    private val drawn = Room.Wish(7, "a little cactus in a pink pot", "", "It doesn't need much either.", "asked", art = com.avenor.nova.ui.Signs.pack(org.json.JSONObject("{\"rows\":[\"....gg....\",\"....gg..g.\",\".g..gg..g.\",\".g..gg.gg.\",\".gggggg...\",\"....gg....\",\"....gg....\",\"..pppppp..\",\"..pppppp..\",\"...pppp...\"],\"colours\":{\"g\":\"#3FAE6B\",\"p\":\"#FF8FB8\"}}")))
    @Test fun visitPeek() = visit("40_visit_peek", Visits.wish(drawn), VisitOverlay.Step.Peek)
    @Test fun visitWish() = visit("41_visit_wish", Visits.wish(drawn), VisitOverlay.Step.In)
    @Test fun visitHelp() = visit("42_visit_help", Moments.visit(Moments.Offer("k", "sound", "TikTok at your usual volume? That's 20%.", "set the volume to 20%"), "x"), VisitOverlay.Step.In)
    @Test fun visitWatch() = visit("47_visit_watch", Visits.Visit("w", Visits.Kind.Watch, com.avenor.nova.ui.Signs.of("letter"), "Sam texted you on WhatsApp!", "Show me", "Okay") { "" }, VisitOverlay.Step.In)
    @Test fun visitCalled() = visit("48_called", Visits.Visit("called", Visits.Kind.Called, com.avenor.nova.ui.Signs.of("heart"), "Knock knock! You called?", "Yes", "") { "" }, VisitOverlay.Step.Peek)
    @Test fun visitCalledNotMe() = visit("48b_called_not_me", Visits.Visit("called", Visits.Kind.Called, com.avenor.nova.ui.Signs.of("heart"), "That tickles! You called?", "Yes", "That wasn't me") { "" }, VisitOverlay.Step.Peek)
    private fun chat(name: String, l: List<ChatMsg>, text: String = "") {
        rule.mainClock.autoAdvance = false
        rule.setContent { Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF27445C), Color(0xFF7A4E63), Color(0xFFC98A5B)))), contentAlignment = Alignment.BottomCenter) { MiniPanel.ChatCard(l, Mood.Idle, 0f, "", text, false, {}, {}, {}, {}, {}, {}) } }
        shot(name)
    }
    /** What she feels of your taps, in the settings. */
    @Config(qualifiers = "w411dp-h420dp-night-xxhdpi")
    @Test fun feels() {
        rule.mainClock.autoAdvance = false
        val r = kotlin.random.Random(4); for (i in 0 until BackTap.PIECES) BackTap.wave[i] = r.nextFloat() * .12f
        for ((k, a) in listOf(60 to 2.6f, 85 to 3.4f, 250 to 3.1f, 276 to 2.8f)) for (d in 0..3) BackTap.wave[k + d] = a * listOf(1f, .7f, .35f, .2f)[d]
        BackTap.waveAt = 399; BackTap.dots.clear(); for (k in listOf(60L, 85L, 250L, 276L)) BackTap.dots.add(k to true)
        BackTap.strongest = 3.4f; BackTap.learned.value = "Got it! Now tap twice, like you would to call me."; BackTap.said.value = "two taps!"; BackTap.open.value = true
        rule.setContent { Column(Modifier.fillMaxSize().background(Color(0xFF1A0E22)).padding(18.dp)) { TapTeach() } }
        shot("57_taps"); BackTap.learned.value = ""; BackTap.said.value = ""; BackTap.normalFelt.intValue = 7; BackTap.normalTill.longValue = System.currentTimeMillis() + 18_000; rule.mainClock.advanceTimeBy(200)
        shot("57b_taps_normal"); BackTap.normalTill.longValue = 0; BackTap.normalFelt.intValue = 0; BackTap.open.value = false
    }
    /** Her faces next to each other, close enough to see. */
    @Test fun faces() {
        rule.mainClock.autoAdvance = false
        rule.setContent { Column(Modifier.fillMaxSize().background(Color(0xFF1A0E22))) { for (l in listOf(Growth.Look(), Growth.Look(3, colour = "ocean", body = "kitty"))) for (f in listOf(com.avenor.nova.ui.Face.Rest, com.avenor.nova.ui.Face.Sleepy, com.avenor.nova.ui.Face.Grumpy).chunked(3)) androidx.compose.foundation.layout.Row { f.forEach { com.avenor.nova.ui.NovaBlob(it, Modifier.size(130.dp), look = l) } } } }
        rule.mainClock.advanceTimeBy(2000); shot("56_faces")
    }
    private fun live(start: Long) { Agent.planSteps.value = if (start > 0) listOf("Open YouTube", "Search for lo-fi", "Pick a video", "Play it") else emptyList(); Agent.planAt.intValue = 2; Agent.taskStarted.longValue = start; Agent.taskNow.value = "Play lo-fi on YouTube"; Agent.running.value = start > 0; Agent.mood.value = if (start > 0) Mood.Acting else Mood.Idle }
    /** Her little windows over other apps, in each world. */
    private fun windows(w: com.avenor.nova.ui.World, hour: Int) {
        Room.testHour = hour; com.avenor.nova.ui.Worlds.choice.value = w.name; com.avenor.nova.ui.Worlds.tick(); val start = System.currentTimeMillis() - 9_000; live(start)
        WorkOverlay.status.value = "picking a video for you"; rule.mainClock.autoAdvance = false
        rule.setContent { com.avenor.nova.ui.NovaLook { Column(Modifier.fillMaxSize().background(Color(0xFF8A9AA6)).padding(12.dp)) {
            WorkOverlay.Island()
            MiniPanel.ChatCard(listOf(ChatMsg(true, "How much storage is left?"), ChatMsg(false, "You've got 41 GB left.")), Mood.Idle, 0f, "", "", false, {}, {}, {}, {}, {}, {})
        } } }
        shot("61_windows_${w.name.lowercase()}"); live(0L); Room.testHour = null; com.avenor.nova.ui.Worlds.choice.value = "Home"; com.avenor.nova.ui.Worlds.tick()
    }
    @Test fun windowsSky() = windows(com.avenor.nova.ui.World.Sky, 14)
    @Test fun windowsHome() = windows(com.avenor.nova.ui.World.Home, 14)
    @Test fun windowsLiquid() = windows(com.avenor.nova.ui.World.Liquid, 14)

    @Test fun chatEmpty() = chat("49_little_chat", emptyList())
    @Test fun chatTalking() = chat("50_little_chat_talking", listOf(ChatMsg(true, "Open a window for YouTube"), ChatMsg(false, "⚡ YouTube has its own window now. You can drag it by its top edge.")), "And search for lofi")
    @Test fun visitExplore() = visit("45_visit_explore", Visits.explore("I keep walking past the clock. Can I peek inside for ten minutes?"), VisitOverlay.Step.In)
    @Test fun visitGlad() = visit("43_visit_glad", Visits.wish(drawn), VisitOverlay.Step.Answered, "Yesss! Thank you! I'll keep a spot free for it.")
    private val octo = Hobby.Find("Octopus", "An octopus has THREE hearts. And two of them take a break when it swims!", com.avenor.nova.ui.Signs.pack(org.json.JSONObject("{\"rows\":[\"...pppp...\",\"..pppppp..\",\".pppppppp.\",\".pwkppwkp.\",\".pppppppp.\",\"..pppppp..\",\".pp.pp.pp.\",\"pp.pp.pp.p\",\"p..p..p..p\",\".p..p..p..\"],\"colours\":{\"p\":\"#E8739A\",\"w\":\"#FFFFFF\",\"k\":\"#3A2348\"}}")), 1, Hobby.Quiz("How many hearts does an octopus have?", "Three", listOf("One", "Eight")))
    @Test fun visitHobby() = visit("46_visit_hobby", Hobby.visit(octo, true), VisitOverlay.Step.In)
    @Test fun visitQuiz() = visit("47_visit_quiz", Play.game(Play.Game.Quiz, "Quiz time!", octo), VisitOverlay.Step.Play)
    @Test fun visitCups() { PlayCard.fixed = 1; visit("48_visit_cups", Play.game(Play.Game.Cups, "x"), VisitOverlay.Step.Play); PlayCard.fixed = null }
    @Test fun visitHands() = visit("49_visit_hands", Play.game(Play.Game.Hands, "x"), VisitOverlay.Step.Play)
    @Test fun visitChristmas() = visit("50_visit_christmas", Visits.Visit("season", Visits.Kind.News, com.avenor.nova.ui.Signs.of("tree"), "Merry Christmas! There's a tree in my room. With lights. Come and see!", "Coming!", "Later") { "" }, VisitOverlay.Step.In)
    @Test fun signs() {
        val all = listOf("gift", "door", "compass", "letter", "book", "star", "sprout", "target", "mirror", "dim", "bright", "battery", "rotate", "sound", "help", "heart", "cross", "tree", "firework", "cup", "cups", "rock", "paper", "scissors")
        rule.mainClock.autoAdvance = false
        rule.setContent { Column(Modifier.fillMaxSize().background(Color(0xFFFFF8EC)).padding(10.dp)) { for (r in all.chunked(6)) Row { for (n in r) Box(Modifier.size(62.dp), contentAlignment = Alignment.Center) { VisitOverlay.Pic(com.avenor.nova.ui.Signs.of(n), 48.dp) } }; Row { for (g in listOf(9.1, 5.3, 10.0)) Box(Modifier.size(62.dp), contentAlignment = Alignment.Center) { VisitOverlay.Pic(com.avenor.nova.ui.Signs.grade(g), 48.dp) } } } }
        shot("44_signs")
    }
}
